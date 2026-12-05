package com.xbta.shellstore.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import com.xbta.shellstore.core.MarkdownHtml
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 把 Markdown 渲染成「GitHub 那种」的图片。
 *
 * 小部件是 RemoteViews，放不了 WebView，所以只能在 App 进程里用 WebView 离屏渲染，
 * 再把结果截成 Bitmap 交给小部件当图片显示（长图还能在格子里上下滑）。
 *
 * 注意几件事：
 *  - WebView 必须在主线程创建/使用，而抓取在后台线程 → 用 Handler 切主线程 + CountDownLatch 等结果；
 *  - 同一时间只渲染一张（lock），避免多个小部件同时要 WebView 抢内存；
 *  - 渲染失败 / 得到一张全白图时返回 null，调用方退回纯文本渲染（不能让小部件空白）。
 */
object MdRender {

    private val lock = Any()

    /** 内容最高渲染到这么多像素：再高解码内存吃不住，超出部分截掉（全文仍在 App 里可看） */
    private const val MAX_H = 2200

    fun renderMarkdown(
        ctx: Context,
        md: String,
        widthPx: Int,
        maxHeightPx: Int = MAX_H,
        timeoutMs: Long = 9000
    ): Bitmap? {
        val w = widthPx.coerceIn(200, 1600)
        // 字号按 density 放大：小部件按物理像素显示，CSS 里写死的 px 会显得很小
        val scale = ctx.resources.displayMetrics.density
        val html = MarkdownHtml.document(md, w, scale)
        return render(ctx, html, w, maxHeightPx.coerceAtLeast(200), timeoutMs)
    }

    private fun render(ctx: Context, html: String, w: Int, maxH: Int, timeoutMs: Long): Bitmap? {
        synchronized(lock) {
            val holder = AtomicReference<Bitmap?>(null)
            val latch = CountDownLatch(1)
            val main = Handler(Looper.getMainLooper())
            main.post {
                var wv: WebView? = null
                try {
                    wv = WebView(ctx.applicationContext).apply {
                        setBackgroundColor(Color.WHITE)
                        // 关键：离屏 WebView 默认走硬件加速，内容在 GPU 图层上，
                        // view.draw(canvas) 到软件 Bitmap 会得到全白图。强制软件渲染才能截到内容。
                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        settings.javaScriptEnabled = false
                        settings.loadsImagesAutomatically = true
                        settings.blockNetworkImage = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = false
                    }
                    val view = wv
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(v: WebView?, url: String?) {
                            // 留 300ms 给图片和字体收尾，再量高度截图
                            view.postDelayed({
                                try {
                                    val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
                                    val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                                    view.measure(wSpec, hSpec)
                                    val full = view.measuredHeight
                                    val h = full.coerceIn(1, maxH)
                                    view.layout(0, 0, w, h)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    val c = Canvas(bmp)
                                    c.drawColor(Color.WHITE)
                                    view.draw(c)
                                    if (!looksBlank(bmp)) holder.set(bmp) else bmp.recycle()
                                } catch (t: Throwable) {
                                    // 渲染失败就让调用方退回文本
                                } finally {
                                    latch.countDown()
                                    runCatching { view.destroy() }
                                }
                            }, 300)
                        }
                    }
                    wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                } catch (t: Throwable) {
                    runCatching { wv?.destroy() }
                    latch.countDown()
                }
            }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            return holder.get()
        }
    }

    /** 采样若干点，全接近白色就认为 WebView 没画出来（某些 ROM 上离屏 WebView 会白屏） */
    private fun looksBlank(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 12).coerceAtLeast(1)
        val stepY = (bmp.height / 16).coerceAtLeast(1)
        var nonWhite = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r < 245 || g < 245 || b < 245) nonWhite++
                x += stepX
            }
            y += stepY
        }
        return nonWhite < 6
    }
}
