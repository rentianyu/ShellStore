package com.xbta.shellstore.core

/**
 * 组合卡片的纯逻辑：校验、推进、展示文案、导出成等价 shell 脚本。
 *
 * 执行本身在 data/ComboRunner（要 Context），这里只放能单测的部分。
 */
object ComboPlan {

    /** level=1 不可执行；level=0 只是提醒 */
    data class Problem(val level: Int, val message: String)

    private const val MAX_STEPS = 20

    // ---------------- 校验 ----------------

    fun validate(c: Combo): List<Problem> {
        val out = ArrayList<Problem>()
        if (c.title.isBlank()) out += Problem(1, "给卡片起个名字")
        if (c.steps.isEmpty()) out += Problem(1, "还没有步骤")
        if (c.steps.size > MAX_STEPS) out += Problem(1, "步骤最多 $MAX_STEPS 步")

        when (c.kind) {
            ComboKind.SWITCH -> if (c.steps.size != 2)
                out += Problem(1, "开关必须正好 2 步，当前 ${c.steps.size} 步")
            ComboKind.CYCLE -> if (c.steps.size < 2)
                out += Problem(1, "轮转至少 2 步")
            ComboKind.CONDITION -> {
                if (c.steps.isEmpty()) out += Problem(1, "缺少判断命令")
                else if (c.steps[0].expect.isBlank())
                    out += Problem(0, "没写命中条件，只按命令是否成功来分流")
                if (c.thenSteps.isEmpty() && c.elseSteps.isEmpty())
                    out += Problem(1, "两个分支都为空，判断完没事可做")
            }
            ComboKind.WAIT -> {
                if (c.steps.size < 2) out += Problem(1, "等待卡片 = 1 步判断 + 至少 1 步要做的动作")
                if (c.steps.isNotEmpty() && c.steps[0].expect.isBlank())
                    out += Problem(1, "等待需要写「满足条件」（关键字或正则）")
            }
            ComboKind.RETRY -> if (c.steps.isEmpty()) out += Problem(1, "缺少要执行的命令")
            ComboKind.SEQUENCE -> Unit
        }

        c.steps.forEachIndexed { i, s ->
            if (s.ref.isBlank()) out += Problem(1, "第 ${i + 1} 步没有命令")
        }
        c.thenSteps.forEachIndexed { i, s ->
            if (s.ref.isBlank()) out += Problem(1, "命中分支第 ${i + 1} 步没有命令")
        }
        c.elseSteps.forEachIndexed { i, s ->
            if (s.ref.isBlank()) out += Problem(1, "未命中分支第 ${i + 1} 步没有命令")
        }
        if (c.defaultTimeoutSec > 600) out += Problem(0, "单步超时超过 10 分钟，可能卡住很久")
        return out
    }

    // ---------------- 推进 ----------------

    /** 下次点执行时用哪个游标；只有循环类会推进 */
    fun nextCursor(c: Combo, cursor: Int): Int {
        if (!c.kind.isLoop || c.steps.isEmpty()) return 0
        val n = c.steps.size
        return ((cursor.coerceAtLeast(0)) + 1) % n
    }

    /** 上一次执行的是第几步（用于显示当前态）；没执行过返回 -1 */
    fun lastIndex(c: Combo, cursor: Int): Int {
        if (!c.kind.isLoop || c.steps.isEmpty() || c.runs <= 0) return -1
        val n = c.steps.size
        return ((cursor - 1) % n + n) % n
    }

    /** 大号状态字：开关看「开/关」，轮转看「2/3」，其余看步骤数 */
    fun stateText(c: Combo, cursor: Int): String = when (c.kind) {
        ComboKind.SWITCH -> {
            val i = lastIndex(c, cursor)
            if (i < 0) "未执行" else c.steps.getOrNull(i)?.display(i) ?: "未执行"
        }
        ComboKind.CYCLE -> {
            val i = lastIndex(c, cursor)
            if (i < 0) "未执行" else "${i + 1}/${c.steps.size}"
        }
        else -> "${c.steps.size} 步"
    }

    /** 小号提示：下一格是什么 */
    fun nextHint(c: Combo, cursor: Int): String = when (c.kind) {
        ComboKind.SWITCH, ComboKind.CYCLE -> {
            val s = c.stepAt(cursor)
            if (s == null) "未配置" else "点一下 → ${s.display(cursor)}"
        }
        ComboKind.SEQUENCE -> "顺序执行 ${c.steps.size} 步"
        ComboKind.CONDITION -> "先判断再分流"
        ComboKind.WAIT -> "最多等 ${c.waitTimeoutSec} 秒"
        ComboKind.RETRY -> "最多试 ${c.retries} 次"
    }

    /** 详情/列表用的一行摘要 */
    fun summary(c: Combo): String {
        val sb = StringBuilder()
        sb.append(c.kind.label)
        sb.append(" · ").append(c.steps.size).append(" 步")
        val maxDelay = (c.steps + c.thenSteps + c.elseSteps).maxOfOrNull { it.delayMs } ?: 0L
        if (maxDelay > 0) sb.append(" · 步间 ${fmtSec(maxDelay)}")
        if (c.defaultTimeoutSec > 0 && c.kind != ComboKind.WAIT) sb.append(" · 超时 ${c.defaultTimeoutSec}s")
        if (c.desc.isNotBlank()) sb.append(" · ").append(c.desc.take(18))
        return sb.toString()
    }

    fun fmtSec(ms: Long): String = when {
        ms % 1000L == 0L -> "${ms / 1000}s"
        else -> String.format("%.1fs", ms / 1000.0)
    }

    /** 步骤预览（编辑页与详情页共用）：每行「1. 开  +2s  超时30s」 */
    fun preview(c: Combo): List<String> {
        val out = ArrayList<String>()
        when (c.kind) {
            ComboKind.CONDITION -> {
                val p = c.steps.firstOrNull()
                out += "判断：" + (p?.let { if (it.isEntry) "条目 " + it.ref.takeLast(6) else it.ref.lineSequence().firstOrNull().orEmpty().take(30) } ?: "未设置")
                if (p != null && p.expect.isNotBlank()) out += "  命中条件：${p.expect.take(40)}"
                out += "命中 → " + branchText(c.thenSteps)
                out += "否则 → " + branchText(c.elseSteps)
            }
            ComboKind.WAIT -> {
                val p = c.steps.firstOrNull()
                out += "每 ${fmtSec(c.pollMs)} 查一次：" + (p?.ref?.take(30)?.ifBlank { "未设置" } ?: "未设置")
                out += "  满足「${p?.expect?.take(30).orEmpty()}」后继续；最多等 ${c.waitTimeoutSec}s"
                val rest = c.steps.drop(1)
                rest.forEachIndexed { i, s -> out += stepLine(i + 1, s, c) }
            }
            else -> c.steps.forEachIndexed { i, s -> out += stepLine(i, s, c) }
        }
        return out
    }

    private fun branchText(list: List<ComboStep>): String =
        if (list.isEmpty()) "什么也不做" else list.mapIndexed { i, s -> "${i + 1}.${s.display(i)}" }.joinToString(" → ")

    private fun stepLine(i: Int, s: ComboStep, c: Combo): String {
        val sb = StringBuilder()
        sb.append(i + 1).append(". ").append(s.display(i))
        if (s.delayMs > 0) sb.append("  等 ").append(fmtSec(s.delayMs))
        val to = s.effectiveTimeout(c.defaultTimeoutSec)
        if (to > 0) sb.append("  超时 ").append(to).append("s")
        if (s.onFail.isNotBlank()) sb.append("  ").append(if (s.shouldStop(c.onFail)) "失败即停" else "失败继续")
        return sb.toString()
    }

    // ---------------- 导出 ----------------

    /**
     * 导出成可直接跑在 Termux / 手机本地的 shell 脚本。
     * [resolve] 负责把 entry 类型的步骤解析成命令原文（core 层拿不到条目库）。
     */
    fun toShell(c: Combo, cursor: Int, resolve: (ComboStep) -> String): String {
        val sb = StringBuilder()
        sb.append("#!/system/bin/sh\n")
        sb.append("# ${c.title}（${c.kind.label}）由 ShellStore 导出\n")
        sb.append("# 生成于 ").append(nowText()).append("\n\n")

        fun line(s: ComboStep) {
            val cmd = if (s.isEntry) resolve(s) else s.ref
            if (cmd.isBlank()) return
            if (s.delayMs > 0) sb.append("sleep ").append(fmtSec(s.delayMs).removeSuffix("s")).append('\n')
            val t = s.effectiveTimeout(c.defaultTimeoutSec)
            if (t > 0) sb.append("timeout ").append(t).append(" sh -c ").append(shq(cmd)).append('\n')
            else sb.append(cmd).append('\n')
        }

        when (c.kind) {
            ComboKind.SWITCH, ComboKind.CYCLE -> {
                val s = c.stepAt(cursor)
                sb.append("# 本次对应第 ${cursor + 1} 格\n")
                if (s != null) line(s)
            }
            ComboKind.SEQUENCE -> c.steps.forEach { line(it) }
            ComboKind.CONDITION -> {
                val probe = c.steps.firstOrNull()
                if (probe != null) {
                    val cmd = if (probe.isEntry) resolve(probe) else probe.ref
                    sb.append("if ").append(captureTest(cmd, probe.expect)).append("; then\n")
                    c.thenSteps.forEach { s ->
                        val cc = if (s.isEntry) resolve(s) else s.ref
                        if (cc.isNotBlank()) sb.append("  ").append(cc).append('\n')
                    }
                    sb.append("else\n")
                    c.elseSteps.forEach { s ->
                        val cc = if (s.isEntry) resolve(s) else s.ref
                        if (cc.isNotBlank()) sb.append("  ").append(cc).append('\n')
                    }
                    sb.append("fi\n")
                }
            }
            ComboKind.WAIT -> {
                val probe = c.steps.firstOrNull()
                if (probe != null) {
                    val cmd = if (probe.isEntry) resolve(probe) else probe.ref
                    sb.append("i=0\n")
                    sb.append("while [ \$i -lt ").append((c.waitTimeoutSec * 1000L / c.pollMs).coerceAtLeast(1)).append(" ]; do\n")
                    sb.append("  if ").append(captureTest(cmd, probe.expect)).append("; then break; fi\n")
                    sb.append("  sleep ").append(fmtSec(c.pollMs).removeSuffix("s")).append("; i=\\$((i+1))\n")
                    sb.append("done\n")
                    c.steps.drop(1).forEach { line(it) }
                }
            }
            ComboKind.RETRY -> {
                val s = c.steps.firstOrNull()
                if (s != null) {
                    val cmd = if (s.isEntry) resolve(s) else s.ref
                    sb.append("n=0\n")
                    sb.append("while [ \$n -lt ").append(c.retries).append(" ]; do\n")
                    sb.append("  ").append(cmd).append(" && break\n")
                    sb.append("  n=\\$((n+1)); sleep ").append(fmtSec(c.retryGapMs).removeSuffix("s")).append('\n')
                    sb.append("done\n")
                }
            }
        }
        return sb.toString()
    }

    private fun captureTest(cmd: String, expect: String): String {
        if (cmd.isBlank()) return "false"
        val e = expect.trim()
        if (e.isEmpty()) return cmd
        return "(" + cmd + ") | grep -Eq " + shq(e)
    }

    private fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun nowText(): String {
        val d = java.util.Calendar.getInstance()
        return String.format(
            "%04d-%02d-%02d %02d:%02d",
            d.get(java.util.Calendar.YEAR), d.get(java.util.Calendar.MONTH) + 1,
            d.get(java.util.Calendar.DAY_OF_MONTH), d.get(java.util.Calendar.HOUR_OF_DAY),
            d.get(java.util.Calendar.MINUTE)
        )
    }

    // ---------------- 模板 ----------------

    /** 新建模板：给每种类型一套开箱即用的骨架 */
    fun blank(kind: ComboKind, id: String, now: Long = System.currentTimeMillis()): Combo = when (kind) {
        ComboKind.SWITCH -> Combo(
            id = id, title = "新开关", kind = kind, createdAt = now,
            steps = listOf(
                ComboStep(label = "开", ref = ""),
                ComboStep(label = "关", ref = "")
            )
        )
        ComboKind.CYCLE -> Combo(
            id = id, title = "新轮转", kind = kind, createdAt = now,
            steps = listOf(ComboStep(label = "一档"), ComboStep(label = "二档"), ComboStep(label = "三档"))
        )
        ComboKind.SEQUENCE -> Combo(
            id = id, title = "新序列", kind = kind, createdAt = now,
            steps = listOf(ComboStep(label = "第一步"), ComboStep(label = "第二步", delayMs = 1000L))
        )
        ComboKind.CONDITION -> Combo(
            id = id, title = "新条件", kind = kind, createdAt = now,
            steps = listOf(ComboStep(label = "判断", expect = "")),
            thenSteps = listOf(ComboStep(label = "命中后")),
            elseSteps = listOf(ComboStep(label = "否则"))
        )
        ComboKind.WAIT -> Combo(
            id = id, title = "新等待", kind = kind, createdAt = now,
            steps = listOf(ComboStep(label = "轮询判断", expect = ""), ComboStep(label = "满足后执行"))
        )
        ComboKind.RETRY -> Combo(
            id = id, title = "新重试", kind = kind, createdAt = now,
            steps = listOf(ComboStep(label = "主命令"))
        )
    }

    fun duplicate(c: Combo, newId: String, now: Long = System.currentTimeMillis()): Combo =
        c.copy(
            id = newId, title = c.title + " 副本", createdAt = now, runs = 0,
            lastRunAt = 0L, lastOk = false, lastNote = ""
        )
}
