import com.xbta.shellstore.core.Combo
import com.xbta.shellstore.core.ComboKind
import com.xbta.shellstore.core.ComboPlan
import com.xbta.shellstore.core.ComboStep

/**
 * 组合卡片纯逻辑单测：序列化往返、校验、游标推进、展示文案、脚本导出。
 * 用最朴素的断言，不引 JUnit（桌面 kotlinc 直接跑）。
 */
private var pass = 0
private var fail = 0

private fun ck(name: String, cond: Boolean, detail: String = "") {
    if (cond) {
        pass++
        println("  ✓ $name")
    } else {
        fail++
        println("  ✗ $name ${if (detail.isBlank()) "" else "→ $detail"}")
    }
}

private fun eq(name: String, actual: Any?, expect: Any?) =
    ck(name, actual == expect, "实际=$actual 期望=$expect")

private fun has(name: String, hay: String, needle: String) =
    ck(name, hay.contains(needle), "输出里没有「$needle」\n----\n$hay\n----")

private fun no(name: String, hay: String, needle: String) =
    ck(name, !hay.contains(needle), "输出里不该有「$needle」")

fun main() {
    println("== 1. 模板与校验 ==")
    val sw = ComboPlan.blank(ComboKind.SWITCH, "c1")
    eq("开关模板 2 步", sw.steps.size, 2)
    // 模板是空壳：结构对、但步骤还没填命令，应当拦住
    ck("模板未填命令不可执行", ComboPlan.validate(sw).any { it.level == 1 })
    val swFilled = sw.copy(steps = listOf(ComboStep(ref = "svc wifi enable", label = "开"),
                                          ComboStep(ref = "svc wifi disable", label = "关")))
    ck("填好命令后可执行", ComboPlan.validate(swFilled).none { it.level == 1 },
        ComboPlan.validate(swFilled).joinToString { it.message })

    val sw3 = sw.copy(steps = listOf(ComboStep(ref = "a"), ComboStep(ref = "b"), ComboStep(ref = "c")))
    ck("开关 3 步报错", ComboPlan.validate(sw3).any { it.message.contains("正好 2 步") })

    val cond = ComboPlan.blank(ComboKind.CONDITION, "c2")
    ck("条件缺分支不可执行", ComboPlan.validate(cond.copy(thenSteps = emptyList(), elseSteps = emptyList()))
        .any { it.level == 1 })

    val wait1 = ComboPlan.blank(ComboKind.WAIT, "c3").copy(steps = listOf(ComboStep(ref = "true", expect = "ok")))
    ck("等待只有探针报错", ComboPlan.validate(wait1).any { it.message.contains("至少 1 步") })

    val waitNoExpect = ComboPlan.blank(ComboKind.WAIT, "c4")
        .copy(steps = listOf(ComboStep(ref = "true"), ComboStep(ref = "echo hi")))
    ck("等待缺条件报错", ComboPlan.validate(waitNoExpect).any { it.message.contains("满足条件") })

    val noTitle = sw.copy(title = "")
    ck("空标题不可执行", ComboPlan.validate(noTitle).any { it.level == 1 })

    println("== 2. JSON 往返 ==")
    val rich = Combo(
        id = "combo-abc", title = "桌面开关 \"测试\"", desc = "含特殊字符 \\ / \n 换行",
        kind = ComboKind.CONDITION,
        steps = listOf(ComboStep(kind = "entry", ref = "e1", label = "判断", expect = "enabled|on")),
        thenSteps = listOf(ComboStep(ref = "svc wifi disable", label = "关", delayMs = 1500, timeoutSec = 30)),
        elseSteps = listOf(ComboStep(ref = "echo 'already off'", label = "跳过")),
        retries = 5, retryGapMs = 800, pollMs = 2000, waitTimeoutSec = 90,
        defaultTimeoutSec = 45, onFail = "continue", createdAt = 1700000000000L,
        runs = 7, lastRunAt = 1700000001000L, lastOk = true, lastNote = "第 2 步失败"
    )
    val back = Combo.listFromJson(Combo.listToJson(listOf(rich)))
    eq("解析出 1 条", back.size, 1)
    val r = back.firstOrNull()
    eq("id 一致", r?.id, rich.id)
    eq("标题含引号与中文", r?.title, rich.title)
    eq("desc 换行保留", r?.desc, rich.desc)
    eq("kind", r?.kind, ComboKind.CONDITION)
    eq("steps 数", r?.steps?.size, 1)
    eq("step expect", r?.steps?.first()?.expect, "enabled|on")
    eq("thenSteps delay", r?.thenSteps?.first()?.delayMs, 1500L)
    eq("thenSteps timeout", r?.thenSteps?.first()?.timeoutSec, 30L)
    eq("elseSteps 命令含引号", r?.elseSteps?.first()?.ref, "echo 'already off'")
    eq("retries", r?.retries, 5)
    eq("retryGapMs", r?.retryGapMs, 800L)
    eq("pollMs", r?.pollMs, 2000L)
    eq("waitTimeoutSec", r?.waitTimeoutSec, 90L)
    eq("defaultTimeoutSec", r?.defaultTimeoutSec, 45L)
    eq("onFail", r?.onFail, "continue")
    eq("runs", r?.runs, 7)
    eq("lastOk", r?.lastOk, true)
    eq("lastNote", r?.lastNote, "第 2 步失败")
    eq("二轮往返稳定", Combo.listToJson(back), Combo.listToJson(listOf(rich)))

    println("== 3. 脏数据容错 ==")
    eq("非 JSON 返回空", Combo.listFromJson("not json").size, 0)
    eq("空数组返回空", Combo.listFromJson("[]").size, 0)
    val dirty = """[{"id":"ok1","title":"好","kind":"cycle","steps":[{"kind":"cmd","ref":"ls"}]},
      "垃圾字符串",
      {"title":"没有id"},
      {"id":"ok2","title":"也好","kind":"retry","steps":[]}]"""
    val dl = Combo.listFromJson(dirty)
    eq("跳过无 id 条目", dl.size, 2)
    eq("保留 ok1", dl.firstOrNull()?.id, "ok1")
    eq("未知 kind 回落 SWITCH", dl.firstOrNull()?.kind, ComboKind.CYCLE)
    eq("缺字段 kind 回落", Combo.listFromJson("""[{"id":"x","title":"t"}]""").first().kind, ComboKind.SWITCH)

    println("== 4. 游标与状态 ==")
    val s2 = sw.copy(steps = listOf(ComboStep(ref = "svc wifi enable", label = "开"),
                                    ComboStep(ref = "svc wifi disable", label = "关")), runs = 0)
    eq("开关推进 0→1", ComboPlan.nextCursor(s2, 0), 1)
    eq("开关推进 1→0", ComboPlan.nextCursor(s2, 1), 0)
    eq("未执行过 lastIndex=-1", ComboPlan.lastIndex(s2, 0), -1)
    eq("未执行过显示未执行", ComboPlan.stateText(s2, 0), "未执行")
    eq("执行过显示「开」", ComboPlan.stateText(s2.copy(runs = 1), 1), "开")
    eq("执行过显示「关」", ComboPlan.stateText(s2.copy(runs = 2), 0), "关")
    eq("下一格提示", ComboPlan.nextHint(s2, 0), "点一下 → 开")

    val s3 = ComboPlan.blank(ComboKind.CYCLE, "c5").copy(
        steps = listOf(ComboStep(ref = "a", label = "一档"), ComboStep(ref = "b", label = "二档"), ComboStep(ref = "c", label = "三档"))
    )
    eq("轮转 0→1", ComboPlan.nextCursor(s3, 0), 1)
    eq("轮转 2→0", ComboPlan.nextCursor(s3, 2), 0)
    eq("轮转显示 2/3", ComboPlan.stateText(s3.copy(runs = 2), 2), "2/3")

    val seq = ComboPlan.blank(ComboKind.SEQUENCE, "c6")
    eq("序列游标恒 0", ComboPlan.nextCursor(seq, 1), 0)
    eq("序列状态显示步数", ComboPlan.stateText(seq, 1), "${seq.steps.size} 步")

    println("== 5. 文案 ==")
    val sum = ComboPlan.summary(rich)
    has("摘要含类型", sum, "条件")
    has("摘要含步数", sum, "1 步")
    eq("fmtSec 整秒", ComboPlan.fmtSec(2000), "2s")
    eq("fmtSec 半秒", ComboPlan.fmtSec(1500), "1.5s")
    val pv = ComboPlan.preview(rich)
    ck("预览含判断行", pv.any { it.startsWith("判断：") })
    ck("预览含命中条件", pv.any { it.contains("命中条件") })
    ck("预览含两支", pv.any { it.contains("命中 →") } && pv.any { it.contains("否则 →") })

    println("== 6. 导出 shell ==")
    val shSeq = ComboPlan.toShell(seq.copy(steps = listOf(
        ComboStep(ref = "svc wifi disable", label = "关 wifi"),
        ComboStep(ref = "settings put global airplane_mode_on 1", label = "飞行", delayMs = 2000, timeoutSec = 30)
    )), 0) { "" }
    has("序列含第一步命令", shSeq, "svc wifi disable")
    has("序列含 sleep 2", shSeq, "sleep 2")
    has("序列含 timeout", shSeq, "timeout 30 sh -c")
    has("序列带可执行头", shSeq, "#!/system/bin/sh")

    val shCond = ComboPlan.toShell(rich, 0) { "getprop wifi.enabled" }
    has("条件含 if", shCond, "if ")
    has("条件含 grep -Eq", shCond, "grep -Eq")
    has("条件含 then/fi", shCond, "; then")
    has("条件含 fi", shCond, "fi")
    has("条件探针走 entry 解析", shCond, "getprop wifi.enabled")

    val shWait = ComboPlan.toShell(ComboPlan.blank(ComboKind.WAIT, "w").copy(
        steps = listOf(ComboStep(ref = "getprop sys.boot_completed", expect = "1"),
                       ComboStep(ref = "echo 开机完成")),
        pollMs = 3000, waitTimeoutSec = 60
    ), 0) { "" }
    has("等待含 while", shWait, "while [")
    has("等待含 break", shWait, "break")
    has("等待含后续动作", shWait, "echo 开机完成")

    val shRetry = ComboPlan.toShell(ComboPlan.blank(ComboKind.RETRY, "r").copy(
        steps = listOf(ComboStep(ref = "ping -c1 1.1.1.1")), retries = 3, retryGapMs = 1500
    ), 0) { "" }
    has("重试含 while", shRetry, "while [")
    has("重试含 && break", shRetry, "&& break")
    has("重试含间隔", shRetry, "sleep 1.5")

    val shQuote = ComboPlan.toShell(ComboPlan.blank(ComboKind.SEQUENCE, "q").copy(
        steps = listOf(ComboStep(ref = "echo 'it''s me'"))
    ), 0) { "" }
    has("单引号被安全转义", shQuote, "'\\''")

    println("== 7. 复制 ==")
    val dup = ComboPlan.duplicate(rich, "combo-new", 123L)
    eq("副本 id", dup.id, "combo-new")
    has("副本标题", dup.title, "副本")
    eq("副本执行次数清零", dup.runs, 0)
    eq("副本 lastOk 清零", dup.lastOk, false)

    println()
    println("结果：$pass 通过 / $fail 失败")
    if (fail > 0) kotlin.system.exitProcess(1)
}
