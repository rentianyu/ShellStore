package com.xbta.shellstore.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xbta.shellstore.core.Combo
import com.xbta.shellstore.core.ComboKind
import com.xbta.shellstore.core.ComboPlan
import com.xbta.shellstore.core.ComboStep
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.TypeScale

/**
 * 组合卡片编辑器。
 *
 * 交互取舍：
 *  · 步骤列表常驻可见，每步一行展开，不点「展开」才知道内容
 *  · 延迟/超时按「秒」填，内部存毫秒
 *  · 选条目走一个搜索对话框，不跳页面（避免编辑态丢失）
 */
@Composable
fun ComboEditorScreen(comboId: String?, kind: String? = null, onBack: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    var draft by remember(comboId, kind) {
        mutableStateOf(
            comboId?.let { Store.comboById(it) }
                ?: ComboPlan.blank(
                    if (kind.isNullOrBlank()) ComboKind.SWITCH else ComboKind.of(kind),
                    Store.newComboId()
                )
        )
    }
    var pickerFor by remember { mutableStateOf<String?>(null) }
    var showPreview by remember { mutableStateOf(false) }

    fun save() {
        val fatal = ComboPlan.validate(draft).firstOrNull { it.level == 1 }
        if (fatal != null) {
            Toast.makeText(ctx, fatal.message, Toast.LENGTH_SHORT).show()
            return
        }
        Store.saveCombo(draft)
        onSaved()
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            if (comboId == null) "新建组合" else "编辑组合",
            onBack = onBack,
            actions = { TextButton(onClick = { save() }) { Text("保存") } }
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 32.dp)
        ) {
            OutlinedTextField(
                value = draft.title,
                onValueChange = { draft = draft.copy(title = it) },
                label = { Text("卡片名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = Space.sm)
            )

            Spacer(Modifier.height(Space.lg))
            Text("类型", fontSize = TypeScale.caption, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Space.sm))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(ComboKind.entries.toList()) { k ->
                    FilterChip(k.label, draft.kind == k) {
                        draft = retype(draft, k)
                    }
                }
            }
            Spacer(Modifier.height(Space.xs))
            Text(
                draft.kind.hint,
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(Space.lg))
            when (draft.kind) {
                ComboKind.CONDITION -> {
                    Text("判断命令（第一步）", fontSize = TypeScale.caption, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(Space.sm))
                    StepCard(
                        step = draft.steps.firstOrNull() ?: ComboStep(),
                        index = 0,
                        isProbe = true,
                        onChange = { s -> draft = draft.copy(steps = listOf(s)) },
                        onPick = { pickerFor = "probe" }
                    )
                    Spacer(Modifier.height(Space.lg))
                    SectionTitle("命中时执行")
                    StepList(
                        steps = draft.thenSteps,
                        onChange = { draft = draft.copy(thenSteps = it) },
                        onPick = { pickerFor = "then:$it" }
                    )
                    Spacer(Modifier.height(Space.lg))
                    SectionTitle("否则执行")
                    StepList(
                        steps = draft.elseSteps,
                        onChange = { draft = draft.copy(elseSteps = it) },
                        onPick = { pickerFor = "else:$it" }
                    )
                }

                ComboKind.WAIT -> {
                    Text("轮询判断（第一步）", fontSize = TypeScale.caption, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(Space.sm))
                    StepCard(
                        step = draft.steps.firstOrNull() ?: ComboStep(),
                        index = 0,
                        isProbe = true,
                        onChange = { s ->
                            val rest = draft.steps.drop(1)
                            draft = draft.copy(steps = listOf(s) + rest)
                        },
                        onPick = { pickerFor = "probe" }
                    )
                    Spacer(Modifier.height(Space.lg))
                    SectionTitle("满足后执行")
                    StepList(
                        steps = draft.steps.drop(1),
                        onChange = { rest -> draft = draft.copy(steps = listOf(draft.steps.firstOrNull() ?: ComboStep()) + rest) },
                        onPick = { pickerFor = "steps:${it + 1}" }
                    )
                    Spacer(Modifier.height(Space.lg))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumField("每隔（秒）", draft.pollMs, Modifier.weight(1f)) {
                            draft = draft.copy(pollMs = it)
                        }
                        Spacer(Modifier.width(Space.md))
                        NumField("最多等（秒）", draft.waitTimeoutSec * 1000, Modifier.weight(1f)) {
                            draft = draft.copy(waitTimeoutSec = (it / 1000).coerceAtLeast(1))
                        }
                    }
                }

                ComboKind.RETRY -> {
                    SectionTitle("要执行的命令")
                    StepList(
                        steps = draft.steps,
                        onChange = { draft = draft.copy(steps = it) },
                        onPick = { pickerFor = "steps:$it" }
                    )
                    Spacer(Modifier.height(Space.lg))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumField("最多试（次）", draft.retries * 1000L, Modifier.weight(1f)) {
                            draft = draft.copy(retries = (it / 1000).toInt().coerceIn(1, 20))
                        }
                        Spacer(Modifier.width(Space.md))
                        NumField("间隔（秒）", draft.retryGapMs, Modifier.weight(1f)) {
                            draft = draft.copy(retryGapMs = it)
                        }
                    }
                }

                else -> {
                    SectionTitle(
                        when (draft.kind) {
                            ComboKind.SWITCH -> "两态动作（开关 = 正好 2 步）"
                            ComboKind.CYCLE -> "各格动作（按顺序轮转）"
                            else -> "步骤（按顺序执行）"
                        }
                    )
                    StepList(
                        steps = draft.steps,
                        onChange = { draft = draft.copy(steps = it) },
                        onPick = { pickerFor = "steps:$it" },
                        labelHint = draft.kind == ComboKind.SWITCH || draft.kind == ComboKind.CYCLE
                    )
                }
            }

            Spacer(Modifier.height(Space.lg))
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumField("单步默认超时（秒，0=不限）", draft.defaultTimeoutSec * 1000, Modifier.weight(1f)) {
                    draft = draft.copy(defaultTimeoutSec = it / 1000)
                }
            }
            Spacer(Modifier.height(Space.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip("失败即停", draft.onFail != "continue") { draft = draft.copy(onFail = "stop") }
                Spacer(Modifier.width(Space.sm))
                FilterChip("失败继续", draft.onFail == "continue") { draft = draft.copy(onFail = "continue") }
            }

            Spacer(Modifier.height(Space.lg))
            Row {
                TextButton(onClick = { showPreview = true }) { Text("看看会怎么执行") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { save() }) { Text("保存") }
            }

            val problems = ComboPlan.validate(draft)
            problems.forEach { p ->
                Text(
                    (if (p.level == 1) "· " else "· 提醒：") + p.message,
                    fontSize = TypeScale.caption,
                    color = if (p.level == 1) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }

    // 选条目
    val pick = pickerFor
    if (pick != null) {
        EntryPickerDialog(
            onDismiss = { pickerFor = null },
            onPick = { entry ->
                val step = ComboStep(kind = "entry", ref = entry.id, label = entry.title)
                draft = when {
                    pick == "probe" -> draft.copy(steps = listOf(step.copy(expect = draft.steps.firstOrNull()?.expect.orEmpty())) + draft.steps.drop(1))
                    pick.startsWith("then:") -> {
                        val i = pick.removePrefix("then:").toIntOrNull() ?: 0
                        val list = draft.thenSteps.toMutableList()
                        if (i < list.size) list[i] = step else list.add(step)
                        draft.copy(thenSteps = list)
                    }
                    pick.startsWith("else:") -> {
                        val i = pick.removePrefix("else:").toIntOrNull() ?: 0
                        val list = draft.elseSteps.toMutableList()
                        if (i < list.size) list[i] = step else list.add(step)
                        draft.copy(elseSteps = list)
                    }
                    else -> {
                        val i = pick.removePrefix("steps:").toIntOrNull() ?: 0
                        val list = draft.steps.toMutableList()
                        if (i < list.size) list[i] = step else list.add(step)
                        draft.copy(steps = list)
                    }
                }
                pickerFor = null
            }
        )
    }

    if (showPreview) {
        AlertDialog(
            onDismissRequest = { showPreview = false },
            title = { Text("执行预览", fontSize = TypeScale.title) },
            text = {
                Column(Modifier.height(320.dp)) {
                    LazyColumn { items(ComboPlan.preview(draft)) { Text(it, fontSize = TypeScale.code) } }
                }
            },
            confirmButton = { TextButton(onClick = { showPreview = false }) { Text("好") } }
        )
    }
}

/** 切类型时补齐/裁剪步骤，保留已填内容 */
private fun retype(c: Combo, k: ComboKind): Combo {
    var s = c.steps
    s = when (k) {
        ComboKind.SWITCH -> if (s.size >= 2) s.take(2) else s + List(2 - s.size) { ComboStep() }
        ComboKind.CYCLE -> if (s.size >= 2) s else s + List(2 - s.size) { ComboStep() }
        ComboKind.CONDITION, ComboKind.RETRY -> if (s.isEmpty()) listOf(ComboStep()) else s
        ComboKind.WAIT -> if (s.size >= 2) s else s + List(2 - s.size) { ComboStep() }
        ComboKind.SEQUENCE -> if (s.isEmpty()) listOf(ComboStep(), ComboStep()) else s
    }
    return c.copy(kind = k, steps = s)
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = TypeScale.caption,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = Space.sm)
    )
}

/** 步骤列表：增删、上下移动 */
@Composable
private fun StepList(
    steps: List<ComboStep>,
    onChange: (List<ComboStep>) -> Unit,
    onPick: (Int) -> Unit,
    labelHint: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        steps.forEachIndexed { i, s ->
            StepCard(
                step = s,
                index = i,
                labelHint = labelHint,
                onPick = { onPick(i) },
                onChange = { ns ->
                    val list = steps.toMutableList()
                    if (i < list.size) list[i] = ns
                    onChange(list)
                },
                onUp = if (i > 0) ({ val l = steps.toMutableList(); val t = l[i]; l[i] = l[i - 1]; l[i - 1] = t; onChange(l) }) else null,
                onDown = if (i < steps.size - 1) ({ val l = steps.toMutableList(); val t = l[i]; l[i] = l[i + 1]; l[i + 1] = t; onChange(l) }) else null,
                onDelete = { onChange(steps.filterIndexed { j, _ -> j != i }) }
            )
        }
        TextButton(onClick = { onChange(steps + ComboStep()) }) {
            Text("＋ 加一步", fontSize = TypeScale.small)
        }
    }
}

@Composable
private fun StepCard(
    step: ComboStep,
    index: Int,
    isProbe: Boolean = false,
    labelHint: Boolean = false,
    onChange: (ComboStep) -> Unit,
    onPick: () -> Unit,
    onUp: (() -> Unit)? = null,
    onDown: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .background(cs.surfaceVariant.copy(alpha = 0.45f))
            .padding(Space.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isProbe) "判断" else "第 ${index + 1} 步",
                fontSize = TypeScale.caption,
                fontWeight = FontWeight.Bold,
                color = cs.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            if (onUp != null) TextButton(onClick = onUp, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↑", fontSize = TypeScale.small) }
            if (onDown != null) TextButton(onClick = onDown, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↓", fontSize = TypeScale.small) }
            if (onDelete != null) TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("✕", fontSize = TypeScale.small, color = cs.error)
            }
        }

        // 命令 / 条目
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip("写命令", !step.isEntry) { onChange(step.copy(kind = "cmd")) }
            Spacer(Modifier.width(Space.sm))
            FilterChip("选条目", step.isEntry) { onPick() }
        }
        Spacer(Modifier.height(Space.sm))

        if (step.isEntry) {
            val e = Store.entryById(step.ref)
            Text(
                e?.title ?: if (step.ref.isBlank()) "还没选条目" else "条目已失效（${step.ref}）",
                fontSize = TypeScale.small,
                color = if (e == null) cs.error else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (step.ref.isNotBlank()) {
                Text(
                    (e?.body ?: "").lineSequence().firstOrNull().orEmpty().take(80),
                    fontSize = TypeScale.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            OutlinedTextField(
                value = step.ref,
                onValueChange = { onChange(step.copy(ref = it)) },
                placeholder = { Text(if (isProbe) "例如：getprop sys.boot_completed" else "要执行的命令") },
                minLines = if (isProbe) 1 else 2,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(Space.sm))
        OutlinedTextField(
            value = step.label,
            onValueChange = { onChange(step.copy(label = it)) },
            label = { Text(if (labelHint) "显示名（开关写「开 / 关」，轮转写「一档」）" else "显示名（可空）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(Space.sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumField("先等（秒）", step.delayMs, Modifier.weight(1f)) { onChange(step.copy(delayMs = it)) }
            Spacer(Modifier.width(Space.md))
            NumField("本步超时（秒，0=默认）", step.timeoutSec * 1000, Modifier.weight(1f)) {
                onChange(step.copy(timeoutSec = it / 1000))
            }
        }

        if (isProbe) {
            Spacer(Modifier.height(Space.sm))
            OutlinedTextField(
                value = step.expect,
                onValueChange = { onChange(step.copy(expect = it)) },
                label = { Text("命中条件（关键字或正则，空=命令成功即命中）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun NumField(label: String, ms: Long, modifier: Modifier = Modifier, onChange: (Long) -> Unit) {
    // 以「秒」为 key 而不是毫秒：输入 1.5 的过程中 ms 会经历 1000/1500 多次变化，
    // 跟着毫秒重置会把刚敲的小数点吞掉
    var text by remember(ms / 1000) {
        mutableStateOf(if (ms <= 0) "0" else fmtSecInput(ms))
    }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            text = v.filter { it.isDigit() || it == '.' }
            val sec = text.toDoubleOrNull() ?: 0.0
            onChange((sec * 1000).toLong())
        },
        label = { Text(label, fontSize = TypeScale.caption) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

private fun fmtSecInput(ms: Long): String =
    if (ms % 1000L == 0L) (ms / 1000L).toString() else String.format("%.1f", ms / 1000.0)

/** 从已有条目里挑一条 */
@Composable
private fun EntryPickerDialog(onDismiss: () -> Unit, onPick: (com.xbta.shellstore.core.Entry) -> Unit) {
    var q by remember { mutableStateOf("") }
    val all = remember { Store.allEntries() }
    val hits = remember(q) {
        if (q.isBlank()) all.take(60)
        else all.filter {
            it.title.contains(q, true) || it.body.contains(q, true) ||
                it.tags.any { t -> t.contains(q, true) }
        }.take(60)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选一条条目", fontSize = TypeScale.title) },
        text = {
            Column(Modifier.height(400.dp)) {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    placeholder = { Text("搜标题、命令、标签") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(Space.sm))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(hits, key = { it.id }) { e ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(e) }
                                .padding(vertical = 8.dp)
                        ) {
                            Text(e.title, fontSize = TypeScale.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                e.body.lineSequence().firstOrNull().orEmpty().take(70),
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (hits.isEmpty()) item { Text("没有匹配的条目", fontSize = TypeScale.small) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
