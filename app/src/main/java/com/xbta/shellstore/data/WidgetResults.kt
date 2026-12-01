package com.xbta.shellstore.data

import android.content.Context

/**
 * 小部件「上次执行结果」的落盘位置。
 *
 * 存 SharedPreferences 而不是 settings.json：结果是一次性的运行输出，
 * 变化频率远高于设置项，塞进 settings 会让每次执行都整份重写配置文件。
 *
 * key 形如 `wres_<widgetId>`（结果文本）与 `wres_<widgetId>_at`（时间戳）。
 */
object WidgetResults {

    private const val PREF = "widget_results"

    /** 单条结果最多存这么多字符（约几百行，足够小部件滚动查看；再长就截断并注明） */
    private const val MAX_LEN = 20000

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
        }
    }

    fun text(ctx: Context, widgetId: Int): String? =
        runCatching { prefs(ctx).getString("wres_$widgetId", null) }.getOrNull()?.takeIf { it.isNotBlank() }

    fun at(ctx: Context, widgetId: Int): Long =
        runCatching { prefs(ctx).getLong("wres_${widgetId}_at", 0L) }.getOrDefault(0L)

    fun clear(ctx: Context, widgetId: Int) {
        runCatching {
            prefs(ctx).edit()
                .remove("wres_$widgetId")
                .remove("wres_${widgetId}_at")
                .apply()
        }
    }

    fun clearAll(ctx: Context) {
        runCatching { prefs(ctx).edit().clear().apply() }
    }
}
