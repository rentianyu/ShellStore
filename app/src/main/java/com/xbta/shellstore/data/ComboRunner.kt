package com.xbta.shellstore.data

import android.content.Context
import com.xbta.shellstore.core.Combo
import com.xbta.shellstore.core.ComboKind
import com.xbta.shellstore.core.ComboPlan
import com.xbta.shellstore.core.ComboStep
import com.xbta.shellstore.ui.EntryRunner

/**
 * 组合卡片的执行器：把 [Combo] 按类型展开成一次次真实执行。
 *
 * 线程约定：**阻塞**，调用方必须在 IO 线程（Store.runCombo 用 bg 协程）。
 * 纯逻辑（游标、文案、校验、导出）在 core/ComboPlan，这里只碰 Android 能力。
 */
object ComboRunner {

    /** 单步执行日志 */
    data class StepLog(
        val index: Int,
        val label: String,
        val ok: Boolean,
        val ms: Long,
        val brief: String
    )

    /** 一次组合执行的完整结果 */
    data class Report(
        val ok: Boolean,
        val toast: String,
        val detail: String,
        val steps: List<StepLog>,
        val nextCursor: Int
    )

    private const val BRIEF = 200

    fun run(ctx: Context, combo: Combo, cursor: Int): Report {
        val logs = ArrayList<StepLog>()
        var ok = true
        var note = ""

        when (combo.kind) {
            ComboKind.SWITCH, ComboKind.CYCLE -> {
                val s = combo.stepAt(cursor)
                if (s == null) {
                    ok = false
                    note = "第 ${cursor + 1} 格没有配置"
                } else {
                    val log = stepOnce(ctx, combo, s, cursor)
                    logs += log
                    ok = log.ok
                    note = if (ok) log.label else "${log.label}：${log.brief}"
                }
            }

            ComboKind.SEQUENCE -> {
                for ((i, s) in combo.steps.withIndex()) {
                    val log = stepOnce(ctx, combo, s, i)
                    logs += log
                    if (!log.ok) {
                        ok = false
                        note = "第 ${i + 1} 步（${log.label}）失败：${log.brief}"
                        if (s.shouldStop(combo.onFail)) break
                    }
                }
                if (ok && logs.isNotEmpty()) note = "共 ${logs.size} 步"
            }

            ComboKind.CONDITION -> {
                val probe = combo.steps.firstOrNull()
                if (probe == null) {
                    ok = false
                    note = "缺少判断命令"
                } else {
                    val p = stepOnce(ctx, combo, probe, 0)
                    val hit = matches(p.ok, p.brief, probe.expect)
                    logs += p.copy(label = "判断 → " + if (hit) "命中" else "未命中")
                    val branch = if (hit) combo.thenSteps else combo.elseSteps
                    for ((i, s) in branch.withIndex()) {
                        val log = stepOnce(ctx, combo, s, i + 1)
                        logs += log
                        if (!log.ok) {
                            ok = false
                            note = "分支第 ${i + 1} 步失败：${log.brief}"
                            if (s.shouldStop(combo.onFail)) break
                        }
                    }
                    if (ok) note = if (hit) "命中分支，执行 ${branch.size} 步" else "未命中分支，执行 ${branch.size} 步"
                }
            }

            ComboKind.WAIT -> {
                val probe = combo.steps.firstOrNull()
                if (probe == null) {
                    ok = false
                    note = "缺少轮询判断"
                } else {
                    val deadline = System.currentTimeMillis() + combo.waitTimeoutSec * 1000L
                    var hit = false
                    var tries = 0
                    var lastBrief = ""
                    while (System.currentTimeMillis() < deadline) {
                        tries++
                        val p = stepProbe(ctx, combo, probe)
                        lastBrief = p.brief
                        if (matches(p.ok, p.brief, probe.expect)) {
                            hit = true
                            break
                        }
                        val left = deadline - System.currentTimeMillis()
                        if (left <= 0) break
                        Thread.sleep(minOf(combo.pollMs, left))
                    }
                    logs += StepLog(0, "轮询 ${tries} 次", hit, 0L, if (hit) "已满足" else "超时：$lastBrief")
                    if (!hit) {
                        ok = false
                        note = "等了 ${combo.waitTimeoutSec}s 仍未满足条件"
                    } else {
                        for ((i, s) in combo.steps.drop(1).withIndex()) {
                            val log = stepOnce(ctx, combo, s, i + 1)
                            logs += log
                            if (!log.ok) {
                                ok = false
                                note = "第 ${i + 1} 步失败：${log.brief}"
                                if (s.shouldStop(combo.onFail)) break
                            }
                        }
                        if (ok) note = "条件已满足，执行 ${combo.steps.size - 1} 步"
                    }
                }
            }

            ComboKind.RETRY -> {
                val s = combo.steps.firstOrNull()
                if (s == null) {
                    ok = false
                    note = "缺少要执行的命令"
                } else {
                    var attempt = 0
                    var last: StepLog? = null
                    while (attempt < combo.retries) {
                        attempt++
                        last = stepOnce(ctx, combo, s, attempt - 1)
                        if (last.ok) break
                        if (attempt < combo.retries) Thread.sleep(combo.retryGapMs)
                    }
                    if (last != null) logs += last.copy(label = "${last.label}（第 $attempt 次）")
                    ok = last?.ok == true
                    note = if (ok) "第 $attempt 次成功" else "试了 $attempt 次仍失败：${last?.brief.orEmpty()}"
                }
            }
        }

        val next = ComboPlan.nextCursor(combo, cursor)
        val toast = if (ok) "✓ ${combo.title}：${note.take(60)}"
        else "✗ ${combo.title}：${note.take(80)}"
        return Report(ok, toast, render(combo, logs, ok, note), logs, next)
    }

    /** 只跑一步（供「试运行第 N 步」用） */
    fun runSingle(ctx: Context, combo: Combo, step: ComboStep, idx: Int): StepLog =
        stepOnce(ctx, combo, step, idx)

    // ---------------- 内部 ----------------

    private fun stepOnce(ctx: Context, combo: Combo, s: ComboStep, idx: Int): StepLog {
        val t0 = System.currentTimeMillis()
        if (s.delayMs > 0) Thread.sleep(s.delayMs)
        val timeout = s.effectiveTimeout(combo.defaultTimeoutSec)
        return if (s.isEntry) {
            val o = EntryRunner.runOutcome(ctx, s.ref, "", emptyMap(), timeout)
            StepLog(idx, s.display(idx), o.ok, System.currentTimeMillis() - t0,
                brief(o.output.ifBlank { o.toast }))
        } else {
            val r = runCatching {
                ShellExec.runProfiles(
                    ctx, s.ref, Store.activeRunProfiles(),
                    timeoutSec = timeout, title = combo.title
                )
            }.getOrNull()
            if (r == null) {
                StepLog(idx, s.display(idx), false, System.currentTimeMillis() - t0, "执行异常")
            } else {
                StepLog(idx, s.display(idx), r.ok, System.currentTimeMillis() - t0,
                    brief(r.out.ifBlank { r.err.ifBlank { r.note.ifBlank { "返回码 ${r.code}" } } }))
            }
        }
    }

    /** 探针：不写组合的执行次数，只拿输出判断 */
    private fun stepProbe(ctx: Context, combo: Combo, s: ComboStep): StepLog {
        val t0 = System.currentTimeMillis()
        val timeout = s.effectiveTimeout(combo.defaultTimeoutSec)
        return if (s.isEntry) {
            val o = EntryRunner.runOutcome(ctx, s.ref, "", emptyMap(), timeout)
            StepLog(0, "判断", o.ok, System.currentTimeMillis() - t0, brief(o.output.ifBlank { o.toast }))
        } else {
            val r = runCatching {
                ShellExec.runProfiles(ctx, s.ref, Store.activeRunProfiles(), timeoutSec = timeout, title = combo.title)
            }.getOrNull()
            if (r == null) StepLog(0, "判断", false, 0L, "执行异常")
            else StepLog(0, "判断", r.ok, System.currentTimeMillis() - t0,
                brief(r.out.ifBlank { r.err.ifBlank { r.note } }))
        }
    }

    /** 命中判断：优先当正则；正则写坏了退化成关键字包含 */
    fun matches(ok: Boolean, output: String, expect: String): Boolean {
        val e = expect.trim()
        if (e.isEmpty()) return ok
        val re = runCatching { Regex(e, RegexOption.IGNORE_CASE) }.getOrNull()
        return if (re != null) re.containsMatchIn(output) else output.contains(e, ignoreCase = true)
    }

    private fun brief(s: String): String =
        s.trim().lineSequence().filter { it.isNotBlank() }.take(3).joinToString(" / ").take(BRIEF)

    private fun render(combo: Combo, logs: List<StepLog>, ok: Boolean, note: String): String {
        val sb = StringBuilder()
        sb.append(combo.title).append("（").append(combo.kind.label).append("）\n")
        sb.append(if (ok) "结果：成功" else "结果：失败").append(" · ").append(note).append("\n\n")
        logs.forEachIndexed { i, l ->
            sb.append(if (l.ok) "✓ " else "✗ ").append(l.label)
            if (l.ms > 0) sb.append("（").append(l.ms).append("ms）")
            sb.append('\n')
            if (l.brief.isNotBlank()) sb.append("    ").append(l.brief.replace("\n", "\n    ")).append('\n')
        }
        return sb.toString().trimEnd()
    }
}
