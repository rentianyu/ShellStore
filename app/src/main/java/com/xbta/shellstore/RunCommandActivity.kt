package com.xbta.shellstore

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.xbta.shellstore.data.ActionRunner
import com.xbta.shellstore.ui.EntryRunner

/**
 * 桌面快捷方式的执行入口。
 *
 * 透明、无界面：拿到规格 → 执行 → Toast 结果 → 结束自己。
 * 不做成页面，是因为从桌面点进来只想「跑一下就完」，多一层界面反而多一次跳转。
 *
 * 两种来源：
 *   1. 新版快捷方式（2.2.0 起）带完整 ExportSpec（名称/类型/详细内容/执行身份都可自定义）；
 *   2. 老版快捷方式只有 cmd + entryId，继续按条目类型分流（[EntryRunner]），升级不失效。
 *
 * 注意：进度与结果都在子线程里跑，只把 Toast 与 finish 切回主线程；
 * 这条路径上任何异常都不能让快捷方式卡在透明页面上（所以全程 runCatching）。
 */
class RunCommandActivity : Activity() {

    companion object {
        const val ACTION_RUN = "com.xbta.shellstore.action.RUN_CMD"
        const val EXTRA_CMD = "cmd"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_VALUES = "values"

        /** 来自桌面小部件时带的小部件 id；跑完把结果写回它的界面 */
        const val EXTRA_WIDGET_ID = "widget_id"
    }

    /** 参数值用 k=v 换行拼在 intent extra 里，省一个 JSON 解析依赖 */
    private fun parseIntentValues(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .toMap()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val spec = ActionRunner.readSpec(intent)
        val cmd = intent?.getStringExtra(EXTRA_CMD)
        val entryId = intent?.getStringExtra(EXTRA_ENTRY_ID).orEmpty()
        // 小部件点击只带 entryId（不带 cmd），所以要按「三样都没有」才算误启动
        if (spec == null && cmd.isNullOrBlank() && entryId.isBlank()) {
            finish()
            return
        }
        val values = parseIntentValues(intent?.getStringExtra(EXTRA_VALUES))
        val widgetId = intent?.getIntExtra(EXTRA_WIDGET_ID, -1) ?: -1

        /** 从小部件点进来：把这次结果写回去，并刷新那格小部件 */
        fun reportWidget(msg: String) {
            if (widgetId < 0 && entryId.isBlank()) return
            runCatching {
                // 除了这次点的格子，同一条命令绑的其它小部件（含旧版没带 widgetId 的点击）一起更新
                ShellWidgetProvider.reportResult(applicationContext, widgetId, entryId, msg)
            }
        }

        Thread {
            if (spec != null) {
                // 新版：完全按用户在表单里配的类型、执行身份、结果提示方式走
                // 注意传 this（Activity）：选「弹窗」时需要 Activity 才能弹，
                // 交给应用上下文会被降级成通知
                runCatching {
                    ActionRunner.runAndReport(this, spec) {
                        reportWidget("已执行")
                        runOnUiThread { runCatching { finish() } }
                    }
                }.onFailure { e ->
                    val msg = "执行失败：${e.message ?: e.javaClass.simpleName}"
                    reportWidget(msg)
                    runOnUiThread {
                        runCatching { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
                        finish()
                    }
                }
            } else {
                // 老版快捷方式（1.x 建的）与小部件点击，继续按条目类型分流
                // cmd 可能为空（小部件点击只带 entryId），只在条目已失效时才当兜底命令用
                val out = EntryRunner.runOutcome(applicationContext, entryId, cmd.orEmpty(), values)
                // 小部件回写完整输出（没有输出时退回那一句结论）
                reportWidget(out.output.ifBlank { out.toast })
                runOnUiThread {
                    runCatching { Toast.makeText(applicationContext, out.toast, Toast.LENGTH_LONG).show() }
                    finish()
                }
            }
        }.start()
    }
}
