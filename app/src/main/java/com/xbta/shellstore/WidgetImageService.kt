package com.xbta.shellstore

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.xbta.shellstore.data.WidgetResults

/**
 * 长图小部件的列表数据源。
 *
 * RemoteViews 不支持 ScrollView（launcher inflate 会直接失败），但 ListView 在白名单里，
 * 所以把「按列宽铺满」的整图切成若干段，每段作为 ListView 的一行，
 * 用户就能在桌面上上下滑动看完整张图。段图转 RGB_565，单段 ≤ 480KB，不撑爆 Binder。
 */
class WidgetImageService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        WidgetImageFactory(applicationContext, intent)
}

class WidgetImageFactory(
    private val ctx: Context,
    private val intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    companion object {
        const val EXTRA_WIDGET_ID = "widgetId"
        const val EXTRA_WIDTH_PX = "widthPx"
    }

    private var segs: List<Bitmap> = emptyList()

    private val widgetId: Int get() = intent.getIntExtra(EXTRA_WIDGET_ID, -1)
    private val widthPx: Int get() = intent.getIntExtra(EXTRA_WIDTH_PX, 480).coerceIn(120, 1600)

    override fun onCreate() { reload() }

    private fun reload() {
        release()
        if (widgetId < 0) return
        val full = WidgetResults.decodeForWidth(ctx, widgetId, widthPx) ?: return
        segs = runCatching { WidgetResults.segments(full, widthPx) }.getOrDefault(emptyList())
        // segments 里已经 createBitmap 出新位图，原图可以回收
        runCatching { full.recycle() }
    }

    private fun release() {
        segs.forEach { runCatching { it.recycle() } }
        segs = emptyList()
    }

    override fun onDataSetChanged() { reload() }
    override fun onDestroy() { release() }
    override fun getCount(): Int = segs.size

    override fun getViewAt(position: Int): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_image_row)
        segs.getOrNull(position)?.let { rv.setImageViewBitmap(R.id.widget_row_img, it) }
        // 点击图片仍然触发「执行」：配合 ShellWidgets 里的 setPendingIntentTemplate。
        // 2.39.1：行根容器也挂一份 —— 有些 launcher 会给行加内边距，只挂图片时
        // 边缘那一圈点不动，表现就是「有的地方灵、有的地方不灵」。
        rv.setOnClickFillInIntent(R.id.widget_row_root, Intent())
        rv.setOnClickFillInIntent(R.id.widget_row_img, Intent())
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = true
}
