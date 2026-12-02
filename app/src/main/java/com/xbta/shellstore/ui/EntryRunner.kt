package com.xbta.shellstore.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.xbta.shellstore.core.CommandRenderer
import com.xbta.shellstore.core.EntryType
import com.xbta.shellstore.data.ShellExec
import com.xbta.shellstore.data.Store

/**
 * 「从 App 外面执行一条条目」的统一入口：桌面快捷方式、控制中心磁贴、桌面小部件都走这里。
 *
 * 关键：必须按条目类型分流，不能一律当 shell 命令跑。
 * url scheme / activity / intent / broadcast / service 要发 Intent —— 否则会把
 * `openapp.jdmobile://...` 当成命令丢给 sh，必然报「执行失败」；只有 shell / script
 * 才走命令通道（本机 → Shizuku → root → Termux）。
 */
object EntryRunner {

    /**
     * 一次执行的完整结果。
     *
     * @param toast  一句话结论（Toast / 磁贴副标题用）
     * @param output 完整输出：shell 是 stdout + stderr（不截断行数），Intent 类是动作描述。
     *               桌面小部件「显示结果」直接用它，所以这里要尽量完整。
     */
    data class Outcome(val ok: Boolean, val toast: String, val output: String)

    /**
     * @param valuesOverride 用户在详情页填过的参数值（快捷方式/磁贴会带过来），
     *                       为空时用条目自带默认值
     */
    fun run(
        ctx: Context,
        entryId: String,
        fallbackCmd: String,
        valuesOverride: Map<String, String> = emptyMap()
    ): String = runOutcome(ctx, entryId, fallbackCmd, valuesOverride).toast

    /** 同 [run]，但把完整输出一起带回去 */
    fun runOutcome(
        ctx: Context,
        entryId: String,
        fallbackCmd: String,
        valuesOverride: Map<String, String> = emptyMap(),
        timeoutSec: Long = 0L
    ): Outcome {
        // 快捷方式与磁贴都可能是冷启动（进程新建），要先把 Store 里那份条目读回来
        runCatching { Store.init(ctx) }
        // entryById 覆盖源条目 + 收藏快照 + 本地自建条目；本地条目不在 Store.entries 里
        val entry = Store.entryById(entryId)
        if (entry == null) return runRaw(ctx, fallbackCmd)

        val values = if (valuesOverride.isNotEmpty()) valuesOverride
        else entry.params.associate { it.key to it.default }
        Store.recordRecent(entry.id)

        return when (entry.type) {
            EntryType.SHELL, EntryType.SCRIPT -> {
                val cmd = CommandRenderer.primaryText(entry, values, -1)
                val r = ShellExec.runProfiles(
                    ctx, cmd, Store.runProfilesFor(entry.id),
                    timeoutSec = timeoutSec,
                    entryId = entry.id, title = entry.title
                )
                val first = r.out.lineSequence().firstOrNull().orEmpty().trim()
                val toast = if (r.ok) {
                    if (first.isNotBlank()) "已执行：${first.take(50)}" else "已执行"
                } else {
                    "执行失败：" + r.err.ifBlank { r.note.ifBlank { "返回码 ${r.code}" } }.take(80)
                }
                Outcome(r.ok, toast, fullOutput(r.ok, r.code, r.out, r.err, r.note))
            }
            else -> {
                // newTask：磁贴是 Service 上下文，不加会抛 AndroidRuntimeException
                val err = IntentLauncher.trigger(ctx, entry, values, newTask = true)
                val label = IntentLauncher.actionLabel(entry)
                if (err != null) Outcome(false, err, err)
                else Outcome(true, label + "成功", label + "成功")
            }
        }
    }

    /** 把一次 shell 执行的输出拼成给小部件显示的完整文本 */
    private fun fullOutput(ok: Boolean, code: Int, out: String, err: String, note: String): String {
        val sb = StringBuilder()
        if (out.isNotBlank()) sb.append(out.trimEnd())
        if (err.isNotBlank()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(err.trimEnd())
        }
        if (!ok && code != 0) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("（退出码 $code）")
        }
        if (sb.isBlank()) {
            return when {
                ok -> "（无输出）"
                note.isNotBlank() -> "执行失败：$note"
                else -> "执行失败：返回码 $code"
            }
        }
        return sb.toString()
    }

    /** 条目已从源里消失（换源 / 源更新删了这条）时的兜底：按字符串长相猜 */
    private fun runRaw(ctx: Context, cmd: String): Outcome {
        if (cmd.isBlank()) return Outcome(false, "条目已失效，请重新添加", "条目已失效，请重新添加")
        if (cmd.contains("://")) {
            return runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(cmd))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                Outcome(true, "已打开", "已打开 $cmd")
            }.getOrElse {
                Outcome(false, "条目已失效，且没有应用能处理这个链接", "没有应用能处理这个链接")
            }
        }
        val r = ShellExec.runProfiles(ctx, cmd, Store.activeRunProfiles(), title = "（失效条目）")
        val toast = if (r.ok) "已执行"
        else "执行失败：" + r.err.ifBlank { r.note.ifBlank { "返回码 ${r.code}" } }.take(80)
        return Outcome(r.ok, toast, fullOutput(r.ok, r.code, r.out, r.err, r.note))
    }
}
