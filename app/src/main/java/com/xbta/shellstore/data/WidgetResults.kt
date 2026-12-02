package com.xbta.shellstore.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/**
 * 小部件「上次执行结果」的落盘位置。
 *
 * 存 SharedPreferences 而不是 settings.json：结果是一次性的运行输出，
 * 变化频率远高于设置项，塞进 settings 会让每次执行都整份重写配置文件。
 *
 * key 形如 `wres_<widgetId>`（结果文本）与 `wres_<widgetId>_at`（时间戳）。
 *
 * 网址卡片抓到图片时，不放 prefs（体积大、也没法直接给 RemoteViews），
 * 而是缩到 [IMG_MAX_PX] 以内写成 cacheDir/widgets/w<id>.img：
 *   - 缩到 420px 是因为 RemoteViews 传 bitmap 走 Binder，几 MB 的原图会
 *     直接失败（FAILED BINDER TRANSACTION），420×420×4 ≈ 700KB 是安全区；
 *   - 文本与图片互斥：写文本时删图片，写图片时清文本。
 */
object WidgetResults {

    private const val PREF = "widget_results"

    /** 单条结果最多存这么多字符（约几百行，足够小部件查看；再长就截断并注明） */
    private const val MAX_LEN = 20000

    /** 图片结果的最大边长（px）：太大撑爆 Binder，太小看不清 */
    const val IMG_MAX_PX = 420

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun put(ctx: Context, widgetId: Int, text: String, at: Long = System.currentTimeMillis()) {
        val safe = if (text.length > MAX_LEN) {
            text.take(MAX_LEN) + "\n…（结果过长，只显示前 $MAX_LEN 字符）"
        } else text
        runCatching {
            prefs(ctx).edit()
                .putString("wres_$widgetId", safe)
                .putLong("wres_${widgetId}_at", at)
                .apply()
            // 文本结果覆盖掉上一次的图片
            deleteImage(ctx, widgetId)
        }
    }

    fun text(ctx: Context, widgetId: Int): String? =
        runCatching { prefs(ctx).getString("wres_$widgetId", null) }.getOrNull()?.takeIf { it.isNotBlank() }

    fun at(ctx: Context, widgetId: Int): Long =
        runCatching { prefs(ctx).getLong("wres_${widgetId}_at", 0L) }.getOrDefault(0L)

    // ------------------------------------------------------------ 图片结果

    private fun dir(ctx: Context) = File(ctx.applicationContext.cacheDir, "widgets").apply { mkdirs() }

    fun imageFile(ctx: Context, widgetId: Int): File = File(dir(ctx), "w$widgetId.img")

    fun hasImage(ctx: Context, widgetId: Int): Boolean = runCatching { imageFile(ctx, widgetId).exists() }.getOrDefault(false)

    /**
     * 存图片：先按 [IMG_MAX_PX] 缩放再落盘（原图可能几 MB，必须瘦身）。
     * @return 是否成功
     */
    fun putImage(ctx: Context, widgetId: Int, bytes: ByteArray, maxPx: Int = IMG_MAX_PX): Boolean {
        return runCatching {
            val bmp = scaleDown(bytes, maxPx) ?: return@runCatching false
            val f = imageFile(ctx, widgetId)
            FileOutputStream(f).use { out ->
                if (bmp.hasAlpha()) bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                else bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bmp.recycle()
            // 图片结果覆盖掉上一次的文本
            prefs(ctx).edit()
                .remove("wres_$widgetId")
                .putLong("wres_${widgetId}_at", System.currentTimeMillis())
                .apply()
            true
        }.getOrDefault(false)
    }

    /** 读出来给小部件（文件已经是 ≤420px 的小图，解码很快） */
    fun bitmapFor(ctx: Context, widgetId: Int): Bitmap? = runCatching {
        val f = imageFile(ctx, widgetId)
        if (!f.exists() || f.length() == 0L) null else BitmapFactory.decodeFile(f.absolutePath)
    }.getOrNull()

    fun clearImage(ctx: Context, widgetId: Int) {
        deleteImage(ctx, widgetId)
    }

    private fun deleteImage(ctx: Context, widgetId: Int) {
        runCatching { imageFile(ctx, widgetId).takeIf { it.exists() }?.delete() }
    }

    fun clear(ctx: Context, widgetId: Int) {
        runCatching {
            prefs(ctx).edit()
                .remove("wres_$widgetId")
                .remove("wres_${widgetId}_at")
                .apply()
            deleteImage(ctx, widgetId)
        }
    }

    fun clearAll(ctx: Context) {
        runCatching {
            prefs(ctx).edit().clear().apply()
            dir(ctx).listFiles()?.forEach { it.delete() }
        }
    }

    /** 按最长边缩到 maxPx；解码失败（不是图片）返回 null */
    private fun scaleDown(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val bw = bounds.outWidth
        val bh = bounds.outHeight
        if (bw <= 0 || bh <= 0) return null

        var sample = 1
        while (bw / (sample * 2) >= maxPx && bh / (sample * 2) >= maxPx) sample *= 2

        val opt = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt) ?: return null
        val long = maxOf(bmp.width, bmp.height)
        if (long <= maxPx) return bmp
        val ratio = maxPx.toFloat() / long
        val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
        val out = runCatching { Bitmap.createScaledBitmap(bmp, w, h, true) }.getOrNull() ?: return bmp
        if (out !== bmp) bmp.recycle()
        return out
    }
}
