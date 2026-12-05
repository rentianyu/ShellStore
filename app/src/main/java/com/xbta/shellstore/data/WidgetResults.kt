package com.xbta.shellstore.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/**
 * 小部件「上次执行结果」的落盘位置。
 *
 * 文本结果存 SharedPreferences（一次性的运行输出，变化频率远高于设置项，
 * 塞进 settings 会让每次执行都整份重写配置文件）。
 *
 * 图片结果存 cacheDir/widgets/w<id>.img：
 *   - 落盘时按「最长边 2048」保存高清原图，不再一刀切缩到 420px；
 *   - 显示时按**格子实际列宽**解码（[decodeForWidth]），宽度与列宽一致 = 铺满列宽；
 *   - 长图走 ListView 分段（[segments]），段图转 RGB_565 控制在 Binder 单次事务上限内。
 *
 * 文本与图片互斥：写文本时删图片，写图片时清文本。
 */
object WidgetResults {

    private const val PREF = "widget_results"

    /** 单条结果最多存这么多字符（约几百行，足够小部件查看；再长就截断并注明） */
    private const val MAX_LEN = 20000

    /** 落盘图片的最长边（px）：比旧版 420 高 5 倍，宽图/长图都能看清 */
    const val IMG_MAX_PX = 2048

    /** 每一段图片的字节上限；Binder 单次事务约 1MB，留一半余量给 RemoteViews 其它字段 */
    const val SEG_MAX_BYTES = 480_000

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
     * 存图片：按 [IMG_MAX_PX] 缩放后落盘（原图可能几 MB，仍要限一次上限）。
     * @return 是否成功
     */
    fun putImage(ctx: Context, widgetId: Int, bytes: ByteArray, maxPx: Int = IMG_MAX_PX): Boolean {
        return runCatching {
            val bmp = scaleDown(bytes, maxPx) ?: return@runCatching false
            val f = imageFile(ctx, widgetId)
            FileOutputStream(f).use { out ->
                if (bmp.hasAlpha()) bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                else bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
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

    /**
     * 按格子列宽解码：图片宽度 = [targetWidthPx]，高度按原始比例（可能很长）。
     * 用 inSampleSize 先降采样再精确缩放，避免大图一次解码吃满内存。
     */
    fun decodeForWidth(ctx: Context, widgetId: Int, targetWidthPx: Int): Bitmap? = runCatching {
        val f = imageFile(ctx, widgetId)
        if (!f.exists() || f.length() == 0L) return null
        val width = targetWidthPx.coerceIn(120, 1600)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 降采样到略大于目标宽度即可（|| 而不是 &&：长图/宽图都要限制）
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        val opt = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(f.absolutePath, opt) ?: return null

        if (bmp.width <= width) return bmp
        val ratio = width.toFloat() / bmp.width
        val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
        val out = runCatching { Bitmap.createScaledBitmap(bmp, width, h, true) }.getOrNull() ?: bmp
        if (out !== bmp) bmp.recycle()
        out
    }.getOrNull()

    /**
     * 把「按列宽铺满」的整图切成若干段，供 ListView 上下滑动显示。
     * 段高按字节上限反推：宽 × 高 × 2（RGB_565） ≤ [SEG_MAX_BYTES]，
     * 这样每一段经 Binder 传给 launcher 都不会触发 FAILED BINDER TRANSACTION。
     */
    fun segments(src: Bitmap, widthPx: Int): List<Bitmap> {
        val segH = (SEG_MAX_BYTES / (widthPx * 2)).coerceIn(120, 900)
        val out = ArrayList<Bitmap>()
        var y = 0
        while (y < src.height) {
            val h = minOf(segH, src.height - y)
            val part = Bitmap.createBitmap(src, 0, y, src.width, h)
            val seg = if (part.config == Bitmap.Config.RGB_565) part else {
                runCatching { part.copy(Bitmap.Config.RGB_565, false) }.getOrDefault(part)
                    .also { if (it !== part) part.recycle() }
            }
            out.add(seg)
            y += h
        }
        return out
    }

    /** 小尺寸（高度不够放下 ListView）时的降级缩略图，仍走 Binder 安全区 */
    fun bitmapFor(ctx: Context, widgetId: Int): Bitmap? = runCatching {
        val bmp = decodeForWidth(ctx, widgetId, 420) ?: return null
        val seg = if (bmp.config == Bitmap.Config.RGB_565) bmp else {
            runCatching { bmp.copy(Bitmap.Config.RGB_565, false) }.getOrDefault(bmp)
                .also { if (it !== bmp) bmp.recycle() }
        }
        seg
    }.getOrNull()

    /**
     * 存「渲染好的图」+ 一份文本：
     * 图给小部件显示（长图还能在格子里上下滑），文本给 App 内「上次结果」查看和复制。
     * 注意与 [put] / [putImage] 的互斥规则不同——这两个 key 会同时存在。
     */
    fun putRendered(ctx: Context, widgetId: Int, bmp: Bitmap, text: String): Boolean = runCatching {
        FileOutputStream(imageFile(ctx, widgetId)).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        prefs(ctx).edit()
            .putString("wres_$widgetId", if (text.length > MAX_LEN) text.take(MAX_LEN) else text)
            .putLong("wres_${widgetId}_at", System.currentTimeMillis())
            .apply()
        true
    }.getOrDefault(false)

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
        while (bw / (sample * 2) >= maxPx || bh / (sample * 2) >= maxPx) sample *= 2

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
