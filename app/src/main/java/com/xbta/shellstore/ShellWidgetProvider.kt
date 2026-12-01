package com.xbta.shellstore

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.xbta.shellstore.core.CommandRenderer
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.data.WidgetResults

/**
 * 桌面小部件的统一实现。
 *
 * 同一套「显示 + 点击执行」逻辑注册成 4 个尺寸（2×1 / 2×2 / 4×2 / 4×4），
 * 用户在系统的「小组件」列表里可以直接挑尺寸，不必依赖 launcher 支持自由拉伸。
 * 内容按实际格子尺寸自适应（[ShellWidgets.build] 里按 options 定行数与字号）。
 *
 * 绑定关系与执行结果都按 widgetId 存，跟尺寸无关，所以换尺寸不用重新绑。
 */
open class ShellWidgetBase : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { ShellWidgets.update(ctx, it) }
    }

    /** launcher 里拉伸/缩小格子后重排内容 */
    override fun onAppWidgetOptionsChanged(
        ctx: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(ctx, mgr, id, newOptions)
        runCatching { mgr.updateAppWidget(id, ShellWidgets.build(ctx, id)) }
    }

    /** 小部件被删掉时，顺手把绑定与上次结果清掉，避免设置里堆无用项 */
    override fun onDeleted(ctx: Context, ids: IntArray) {
        super.onDeleted(ctx, ids)
        val cur = Store.settings.value.widgetEntries.toMutableMap()
        var changed = false
        ids.forEach { id ->
            if (cur.remove(id.toString()) != null) changed = true
            WidgetResults.clear(ctx, id)
        }
        if (changed) Store.updateSettings(Store.settings.value.copy(widgetEntries = cur))
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) ShellWidgets.updateAll(ctx)
    }
}

/**
 * 2×2 —— 历史组件名，**不能改名或删除**：桌面上已有的实例属于这个 ComponentName，
 * 删掉老用户的小部件就消失了。其余尺寸都是新增的类。
 */
class ShellWidgetProvider : ShellWidgetBase() {

    companion object {
        /** 全部尺寸的实例 id（不是只有 2×2） */
        fun ids(ctx: Context): IntArray = ShellWidgets.ids(ctx)

        fun update(ctx: Context, id: Int) {
            ShellWidgets.update(ctx, id)
        }

        fun updateAll(ctx: Context) {
            ShellWidgets.updateAll(ctx)
        }

        /** 执行完把结果写回：这次点的那格 + 所有绑了同一条命令的小部件 */
        fun reportResult(ctx: Context, widgetId: Int, entryId: String, msg: String) {
            ShellWidgets.reportResult(ctx, widgetId, entryId, msg)
        }
    }
}

/** 2×1 长条 */
class ShellWidgetSmall : ShellWidgetBase()

/** 4×2 宽条 */
class ShellWidgetWide : ShellWidgetBase()

/** 4×4 大方块（命令/结果能铺开） */
class ShellWidgetLarge : ShellWidgetBase()

/**
 * 小部件的静态工具：跨 4 个尺寸找实例、构建 RemoteViews、回写结果。
 */
object ShellWidgets {

    /** 注册在 manifest 里的全部尺寸；新增尺寸时这里和 manifest 要一起加 */
    val CLASSES: List<Class<out AppWidgetProvider>> = listOf(
        ShellWidgetProvider::class.java,
        ShellWidgetSmall::class.java,
        ShellWidgetWide::class.java,
        ShellWidgetLarge::class.java
    )

    private fun component(ctx: Context, cls: Class<out AppWidgetProvider>) = ComponentName(ctx, cls)

    fun idsOf(ctx: Context, cls: Class<out AppWidgetProvider>): IntArray =
        runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(component(ctx, cls)) ?: IntArray(0)
        }.getOrDefault(IntArray(0))

    /** 桌面上的全部小部件 id（4 个尺寸都算） */
    fun ids(ctx: Context): IntArray =
        CLASSES.flatMap { idsOf(ctx, it).toList() }.toIntArray()

    /** 该 id 属于哪个尺寸的 provider；找不到返回 null */
    fun ownerOf(ctx: Context, id: Int): Class<out AppWidgetProvider>? =
        CLASSES.firstOrNull { idsOf(ctx, it).contains(id) }

    fun update(ctx: Context, id: Int): Boolean = runCatching {
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.updateAppWidget(id, build(ctx, id))
        true
    }.getOrDefault(false)

    fun updateAll(ctx: Context) {
        ids(ctx).forEach { update(ctx, it) }
    }

    /**
     * 执行完回写结果：
     * 1. 本次点击的那格；
     * 2. 兜底——所有绑定了同一条命令的小部件（旧版 PendingIntent 没带 widgetId 时也能更新到）。
     */
    fun reportResult(ctx: Context, widgetId: Int, entryId: String, msg: String) {
        runCatching {
            val targets = LinkedHashSet<Int>()
            if (widgetId >= 0) targets.add(widgetId)
            if (entryId.isNotBlank()) {
                Store.settings.value.widgetEntries.forEach { (k, v) ->
                    if (v == entryId) k.toIntOrNull()?.let { targets.add(it) }
                }
            }
            targets.forEach { id ->
                WidgetResults.put(ctx, id, msg)
                update(ctx, id)
            }
        }
    }

    fun build(ctx: Context, id: Int): RemoteViews {
        val views = RemoteViews(ctx.packageName, R.layout.widget_shell)
        // 小部件可能在 Store 初始化之前被系统刷新，这里兜底一次
        runCatching { Store.init(ctx) }
        val settings = Store.settings.value
        val entryId = settings.widgetEntries[id.toString()].orEmpty()
        // 用 entryById：本地自建条目只存在收藏里，不在 Store.entries 里
        val entry = if (entryId.isBlank()) null else Store.entryById(entryId)

        // ---- 尺寸自适应：按格子实际高度决定显示几行、字号多大 ----
        val opts = runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
        }.getOrNull()
        val h = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110) ?: 110
        val w = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110) ?: 110

        // 1 行高的格子（2×1）只放得下一行字：藏掉标题与提示，正文当标题用
        val tiny = h < 56
        val titleLines = if (h >= 200) 2 else 1
        val bodyLines = when {
            h >= 360 -> 14
            h >= 280 -> 9
            h >= 200 -> 5
            h >= 140 -> 3
            else -> 1
        }
        views.setViewVisibility(R.id.widget_title, if (tiny) View.GONE else View.VISIBLE)
        views.setInt(R.id.widget_title, "setMaxLines", titleLines)
        views.setInt(R.id.widget_cmd, "setMaxLines", if (tiny) 1 else bodyLines)
        // 太矮的格子放不下提示语，藏掉把空间留给正文
        views.setViewVisibility(R.id.widget_hint, if (h >= 90) View.VISIBLE else View.GONE)

        val titleSp = when {
            w >= 250 -> 17f
            w >= 170 -> 15f
            else -> 14f
        }
        val bodySp = when {
            tiny -> 13f
            w >= 250 -> 13f
            w >= 170 -> 12f
            else -> 11f
        }
        views.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, titleSp)
        views.setTextViewTextSize(R.id.widget_cmd, TypedValue.COMPLEX_UNIT_SP, bodySp)
        views.setTextViewTextSize(R.id.widget_hint, TypedValue.COMPLEX_UNIT_SP, bodySp)

        // ---- 内容：开了「结果写回」且跑过一次，就显示结果；否则显示命令预览 ----
        val resText = if (settings.widgetShowResult && entry != null) WidgetResults.text(ctx, id) else null
        val resAt = if (resText != null) WidgetResults.at(ctx, id) else 0L

        if (entry == null) {
            views.setTextViewText(R.id.widget_title, if (entryId.isBlank()) "未指定命令" else "命令已失效")
            views.setTextViewText(
                R.id.widget_cmd,
                if (entryId.isBlank()) "点这里选择" else entryId
            )
            views.setTextColor(R.id.widget_cmd, COLOR_BODY)
            views.setTextViewText(R.id.widget_hint, if (entryId.isBlank()) "点击选择" else "点击重新选择")
        } else {
            views.setTextViewText(R.id.widget_title, entry.title)
            if (resText != null) {
                views.setTextViewText(R.id.widget_cmd, resText)
                val failed = resText.startsWith("执行失败") || resText.startsWith("条目已失效")
                views.setTextColor(R.id.widget_cmd, if (failed) COLOR_FAIL else COLOR_BODY)
                val at = if (resAt > 0) timeText(resAt) else ""
                views.setTextViewText(
                    R.id.widget_hint,
                    if (at.isBlank()) "点击再执行" else "结果 $at · 点击再执行"
                )
            } else {
                val cmd = runCatching {
                    CommandRenderer.primaryText(entry, entry.params.associate { it.key to it.default }, -1)
                }.getOrElse { entry.body }
                views.setTextViewText(R.id.widget_cmd, cmd.trim())
                views.setTextColor(R.id.widget_cmd, COLOR_PREVIEW)
                views.setTextViewText(R.id.widget_hint, "点击执行")
            }
        }

        views.setOnClickPendingIntent(R.id.widget_root, clickIntent(ctx, id, entryId))
        return views
    }

    /** 时间戳 → HH:mm，结果行旁边那句提示用 */
    private fun timeText(at: Long): String =
        runCatching {
            java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(at))
        }.getOrDefault("")

    private val COLOR_BODY = 0xFF1B1B1F.toInt()
    private val COLOR_PREVIEW = 0xFF6B6B72.toInt()
    private val COLOR_FAIL = 0xFFC0392B.toInt()

    private fun clickIntent(ctx: Context, id: Int, entryId: String): PendingIntent {
        // 未指定（或条目失效）→ 打开 App 里的小部件设置页去选
        if (entryId.isBlank()) {
            val open = Intent(ctx, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = android.net.Uri.parse("shellstore://widgets")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                ctx, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val run = Intent(ctx, RunCommandActivity::class.java).apply {
            action = RunCommandActivity.ACTION_RUN
            putExtra(RunCommandActivity.EXTRA_ENTRY_ID, entryId)
            // 带上 widgetId：跑完把结果写回这个小部件
            putExtra(RunCommandActivity.EXTRA_WIDGET_ID, id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return PendingIntent.getActivity(
            ctx, id, run,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
