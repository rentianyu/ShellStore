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
 * 桌面小部件：一个格子里绑一条命令，点一下就跑。
 *
 * 绑定关系由 [WidgetConfigActivity]（添加小部件时）或 App 内「桌面小部件」页写入，
 * 存的是 widgetId → entryId；点击时直接把 entryId 交给已有的 [RunCommandActivity]，
 * 那条透明执行通道已经处理了类型分流、参数默认值与结果提示。
 */
class ShellWidgetProvider : AppWidgetProvider() {

    companion object {
        fun component(ctx: Context) = ComponentName(ctx, ShellWidgetProvider::class.java)

        /** 当前桌面上的全部小部件 id */
        fun ids(ctx: Context): IntArray =
            runCatching {
                AppWidgetManager.getInstance(ctx).getAppWidgetIds(component(ctx)) ?: IntArray(0)
            }.getOrDefault(IntArray(0))

        fun update(ctx: Context, id: Int) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(ctx)
                mgr.updateAppWidget(id, buildViews(ctx, id))
            }
        }

        fun updateAll(ctx: Context) {
            ids(ctx).forEach { update(ctx, it) }
        }

        private fun buildViews(ctx: Context, id: Int): RemoteViews {
            val views = RemoteViews(ctx.packageName, R.layout.widget_shell)
            // 小部件可能在 Store 初始化之前被系统刷新，这里兜底一次
            runCatching { Store.init(ctx) }
            val settings = Store.settings.value
            val entryId = settings.widgetEntries[id.toString()].orEmpty()
            // 用 entryById：本地自建条目只存在收藏里，不在 Store.entries 里
            val entry = if (entryId.isBlank()) null else Store.entryById(entryId)

            // ---- 尺寸自适应：按小部件当前格数决定显示几行、字号多大 ----
            // launcher 拉伸/缩小格子后系统会回调 onAppWidgetOptionsChanged，这里每次重建都重新读
            val opts = runCatching {
                AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
            }.getOrNull()
            val h = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110) ?: 110
            val w = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110) ?: 110

            val titleLines = if (h >= 200) 2 else 1
            val bodyLines = when {
                h >= 360 -> 14
                h >= 280 -> 9
                h >= 200 -> 5
                h >= 140 -> 3
                else -> 1
            }
            views.setInt(R.id.widget_title, "setMaxLines", titleLines)
            views.setInt(R.id.widget_cmd, "setMaxLines", bodyLines)
            // 太矮的格子放不下提示语，藏掉把空间留给正文
            views.setViewVisibility(R.id.widget_hint, if (h >= 90) View.VISIBLE else View.GONE)

            val titleSp = when {
                w >= 250 -> 17f
                w >= 170 -> 15f
                else -> 14f
            }
            val bodySp = when {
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

        /** 时间戳 → HH:mm，结果行右侧提示用 */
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

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, buildViews(ctx, it)) }
    }

    /** launcher 里拉伸/缩小格子后重排内容 */
    override fun onAppWidgetOptionsChanged(
        ctx: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(ctx, mgr, id, newOptions)
        runCatching { mgr.updateAppWidget(id, buildViews(ctx, id)) }
    }

    /** 小部件被删掉时，顺手把绑定清掉，避免设置里堆无用项 */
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
        // 条目/设置变化后由 App 主动刷新一次（见 Store.updateSettings 的调用方不需要关心，这里只兜系统广播）
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) updateAll(ctx)
    }
}
