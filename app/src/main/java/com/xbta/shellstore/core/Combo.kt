package com.xbta.shellstore.core

import com.xbta.shellstore.core.JsonLite.Arr
import com.xbta.shellstore.core.JsonLite.Num
import com.xbta.shellstore.core.JsonLite.Obj
import com.xbta.shellstore.core.JsonLite.Str

/**
 * 组合卡片：把若干「步骤」编排成一张有独立语义的卡片。
 *
 * 与条目的区别：条目是「一条命令」，组合是「一串动作 + 怎么走」。
 * 六种类型覆盖四类真实需求：
 *   · 状态交替 —— SWITCH（两态开关）、CYCLE（N 态轮转）
 *   · 一次编排 —— SEQUENCE（顺序跑完，步间可等待）
 *   · 先判断后动 —— CONDITION（探针命中走 A 支，否则 B 支）
 *   · 等条件/抗失败 —— WAIT（轮询到满足再继续）、RETRY（失败重试）
 *
 * 纯 Kotlin，不依赖 android，可用 kotlinc 桌面编译 + 单测。
 */
enum class ComboKind(val id: String, val label: String, val glyph: String, val hint: String) {
    SWITCH("switch", "开关", "⇅", "两步交替：点一次换到另一态，卡片上显示当前是开还是关"),
    CYCLE("cycle", "轮转", "⟳", "多步循环：每点一次推进一格，适合档位、场景"),
    SEQUENCE("sequence", "序列", "▶", "按顺序跑完一遍，步骤之间可加等待"),
    CONDITION("condition", "条件", "⚖", "先跑探针判断，命中走一支、不命中走另一支"),
    WAIT("wait", "等待", "◷", "反复轮询探针，条件满足再往下执行，超时即放弃"),
    RETRY("retry", "重试", "↻", "执行失败就隔一会儿重试，成功即停");

    /** 每次执行只推进一格（有「当前态」概念） */
    val isLoop: Boolean get() = this == SWITCH || this == CYCLE

    /** 第一步是探针（只判断不产生副作用） */
    val hasProbe: Boolean get() = this == CONDITION || this == WAIT

    companion object {
        fun of(raw: String?): ComboKind =
            entries.firstOrNull { it.id.equals(raw?.trim(), true) } ?: SWITCH

        fun label(raw: String?): String = of(raw).label
    }
}

/**
 * 一个步骤。
 *
 * @param kind     cmd = 直接写命令；entry = 引用一条已有条目（id）
 * @param ref      命令原文或条目 id
 * @param label    显示名（开关的「开 / 关」就写在这里）
 * @param delayMs  执行这一步之前的等待，用来做「先关灯、等 2 秒、再关风扇」
 * @param timeoutSec 单步超时，0 表示继承组合默认值
 * @param expect   仅探针步骤用：命中的正则或关键字（空 = 只要命令成功即算命中）
 * @param onFail   空 = 继承组合策略；stop / continue 可单独覆盖
 */
data class ComboStep(
    val kind: String = "cmd",
    val ref: String = "",
    val label: String = "",
    val delayMs: Long = 0L,
    val timeoutSec: Long = 0L,
    val expect: String = "",
    val onFail: String = ""
) {
    val isEntry: Boolean get() = kind.equals("entry", true)
    val isEmpty: Boolean get() = ref.isBlank()

    /** 卡片上的展示名：优先 label，其次命令首行，再次占位 */
    fun display(idx: Int = 0): String {
        if (label.isNotBlank()) return label
        if (isEntry) return "条目 ${ref.takeLast(6)}"
        val first = ref.lineSequence().firstOrNull().orEmpty().trim()
        return if (first.isNotBlank()) first.take(24) else "第 ${idx + 1} 步"
    }

    fun effectiveTimeout(fallback: Long): Long = if (timeoutSec > 0) timeoutSec else fallback

    fun shouldStop(fallback: String): Boolean {
        val v = onFail.ifBlank { fallback }
        return !v.equals("continue", true)
    }

    fun toNode(): Obj = Obj(
        listOf(
            "kind" to Str(kind),
            "ref" to Str(ref),
            "label" to Str(label),
            "delayMs" to Num(delayMs.toString()),
            "timeoutSec" to Num(timeoutSec.toString()),
            "expect" to Str(expect),
            "onFail" to Str(onFail)
        )
    )

    companion object {
        fun fromNode(o: Obj): ComboStep {
            fun s(k: String, d: String = ""): String =
                (o.fields.firstOrNull { it.first == k }?.second as? Str)?.value ?: d

            fun n(k: String, d: Long = 0L): Long =
                (o.fields.firstOrNull { it.first == k }?.second as? Num)?.raw?.toLongOrNull() ?: d

            return ComboStep(
                kind = s("kind", "cmd"),
                ref = s("ref"),
                label = s("label"),
                delayMs = n("delayMs").coerceIn(0, 600_000),
                timeoutSec = n("timeoutSec").coerceIn(0, 3600),
                expect = s("expect"),
                onFail = s("onFail")
            )
        }
    }
}

/**
 * 一张组合卡片。
 *
 * steps 的角色随类型不同：
 *   SWITCH / CYCLE  steps = 各个状态的动作（SWITCH 恰为 2 个）
 *   SEQUENCE        steps = 依次执行的步骤
 *   CONDITION       steps[0] = 探针（看 expect），命中跑 thenSteps，否则 elseSteps
 *   WAIT            steps[0] = 探针（看 expect），满足后执行 steps[1..]
 *   RETRY           steps[0] = 主命令，失败按 retries / retryGapMs 重来
 */
data class Combo(
    val id: String,
    val title: String = "",
    val desc: String = "",
    val kind: ComboKind = ComboKind.SWITCH,
    val steps: List<ComboStep> = emptyList(),
    val thenSteps: List<ComboStep> = emptyList(),
    val elseSteps: List<ComboStep> = emptyList(),
    /** RETRY：最多重试次数（含首次执行）与间隔 */
    val retries: Int = 3,
    val retryGapMs: Long = 2000L,
    /** WAIT：轮询间隔与总超时 */
    val pollMs: Long = 3000L,
    val waitTimeoutSec: Long = 120L,
    /** 通用：单步默认超时、失败策略 */
    val defaultTimeoutSec: Long = 60L,
    val onFail: String = "stop",
    val createdAt: Long = 0L,
    val runs: Int = 0,
    val lastRunAt: Long = 0L,
    val lastOk: Boolean = false,
    val lastNote: String = ""
) {
    /** 校验通过且步骤齐备，可以执行 */
    val runnable: Boolean get() = ComboPlan.validate(this).none { it.level == 1 }

    fun stepAt(idx: Int): ComboStep? = steps.getOrNull(idx)

    // ---------------- JSON ----------------

    fun toNode(): Obj = Obj(
        listOf(
            "id" to Str(id),
            "title" to Str(title),
            "desc" to Str(desc),
            "kind" to Str(kind.id),
            "steps" to Arr(steps.map { it.toNode() }),
            "then" to Arr(thenSteps.map { it.toNode() }),
            "else" to Arr(elseSteps.map { it.toNode() }),
            "retries" to Num(retries.toString()),
            "retryGapMs" to Num(retryGapMs.toString()),
            "pollMs" to Num(pollMs.toString()),
            "waitTimeoutSec" to Num(waitTimeoutSec.toString()),
            "defaultTimeoutSec" to Num(defaultTimeoutSec.toString()),
            "onFail" to Str(onFail),
            "createdAt" to Num(createdAt.toString()),
            "runs" to Num(runs.toString()),
            "lastRunAt" to Num(lastRunAt.toString()),
            "lastOk" to JsonLite.Bool(lastOk),
            "lastNote" to Str(lastNote)
        )
    )

    fun toJson(): String = JsonLite.compose(toNode())

    companion object {
        private fun str(o: Obj, key: String, def: String = ""): String =
            (o.fields.firstOrNull { it.first == key }?.second as? Str)?.value ?: def

        private fun num(o: Obj, key: String, def: Long = 0L): Long =
            (o.fields.firstOrNull { it.first == key }?.second as? Num)?.raw?.toLongOrNull() ?: def

        private fun bool(o: Obj, key: String, def: Boolean = false): Boolean =
            (o.fields.firstOrNull { it.first == key }?.second as? JsonLite.Bool)?.value ?: def

        private fun steps(o: Obj, key: String): List<ComboStep> {
            val arr = o.fields.firstOrNull { it.first == key }?.second as? Arr ?: return emptyList()
            return arr.items.mapNotNull { it as? Obj }.map { ComboStep.fromNode(it) }
        }

        fun fromNode(o: Obj): Combo = Combo(
            id = str(o, "id"),
            title = str(o, "title"),
            desc = str(o, "desc"),
            kind = ComboKind.of(str(o, "kind")),
            steps = steps(o, "steps"),
            thenSteps = steps(o, "then"),
            elseSteps = steps(o, "else"),
            retries = num(o, "retries", 3).toInt().coerceIn(1, 20),
            retryGapMs = num(o, "retryGapMs", 2000).coerceIn(0, 300_000),
            pollMs = num(o, "pollMs", 3000).coerceIn(500, 300_000),
            waitTimeoutSec = num(o, "waitTimeoutSec", 120).coerceIn(1, 3600),
            defaultTimeoutSec = num(o, "defaultTimeoutSec", 60).coerceIn(0, 600),
            onFail = str(o, "onFail", "stop"),
            createdAt = num(o, "createdAt"),
            runs = num(o, "runs").toInt(),
            lastRunAt = num(o, "lastRunAt"),
            lastOk = bool(o, "lastOk"),
            lastNote = str(o, "lastNote")
        )

        /** 解析整份 combos.json；坏条目跳过，不让一条脏数据毁掉整份 */
        fun listFromJson(text: String): List<Combo> {
            val root = JsonLite.parseOrNull(text) as? Arr ?: return emptyList()
            return root.items.mapNotNull { (it as? Obj)?.let { o -> runCatching { fromNode(o) }.getOrNull() } }
                .filter { it.id.isNotBlank() }
        }

        fun listToJson(list: List<Combo>): String =
            JsonLite.compose(Arr(list.map { it.toNode() }))
    }
}
