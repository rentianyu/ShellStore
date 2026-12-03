package com.xbta.shellstore.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xbta.shellstore.core.Combo
import com.xbta.shellstore.core.ComboKind
import com.xbta.shellstore.core.ComboPlan
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.TypeScale

/**
 * 「组合」大类：把多条命令编排成一张卡片。
 *
 * 与条目列表的区别：点卡片就是执行，不需要进详情；
 * 开关/轮转会在卡片上直接显示当前处于哪一态。
 */
@Composable
fun CombosScreen(onBack: () -> Unit, onOpen: (Page) -> Unit) {
    val combos by Store.combos.collectAsState()
    val cursors by Store.comboCursors.collectAsState()
    val ctx = LocalContext.current

    var running by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmDel by remember { mutableStateOf<Combo?>(null) }

    fun exec(c: Combo) {
        if (running != null) return
        running = c.id
        Store.runCombo(c.id) { r ->
            running = null
            Toast.makeText(ctx, r.toast, Toast.LENGTH_SHORT).show()
            if (!r.ok || r.steps.size > 1) result = r.detail
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("组合", onBack = onBack, actions = {
            IconBtn("+") { onOpen(Page.ComboEditor(null)) }
        })

        if (combos.isEmpty()) {
            EmptyState(
                "还没有组合卡片",
                "把两条命令拼成开关、把多条串成序列，或者先判断再执行 —— 右上角 + 新建"
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = Space.page, end = Space.page, top = Space.sm, bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(Space.md)
            ) {
                item {
                    Text(
                        "点卡片直接执行；开关与轮转每点一次换一格，当前状态显示在卡片上。",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = Space.xs)
                    )
                }
                items(combos, key = { it.id }) { c ->
                    ComboCard(
                        c = c,
                        cursor = cursors[c.id] ?: 0,
                        running = running == c.id,
                        onRun = { exec(c) },
                        onMenu = { menuFor = c.id }
                    )
                }
                item {
                    TextButton(onClick = { onOpen(Page.ComboEditor(null)) }) {
                        Text("＋ 新建组合卡片", fontSize = TypeScale.small)
                    }
                }
            }
        }
    }

    // 卡片菜单
    val menuCombo = combos.firstOrNull { it.id == menuFor }
    if (menuCombo != null) {
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(menuCombo.title, fontSize = TypeScale.title) },
            text = {
                Column {
                    MenuLine("✎  编辑") { menuFor = null; onOpen(Page.ComboEditor(menuCombo.id)) }
                    MenuLine("⧉  复制一份") {
                        Store.saveCombo(ComboPlan.duplicate(menuCombo, Store.newComboId()))
                        menuFor = null
                        Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                    }
                    MenuLine("⇩  导出 shell 脚本") {
                        val sh = Store.comboShell(menuCombo.id)
                        copyText(ctx, sh)
                        menuFor = null
                        Toast.makeText(ctx, "脚本已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    }
                    MenuLine("⊘  删除", danger = true) { menuFor = null; confirmDel = menuCombo }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("关闭") } }
        )
    }

    // 删除确认
    confirmDel?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text("删除这张卡片？") },
            text = { Text("「${c.title}」及其轮转进度会被移除，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    Store.deleteCombo(c.id)
                    confirmDel = null
                    Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDel = null }) { Text("取消") } }
        )
    }

    // 执行结果
    result?.let { text ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("执行结果", fontSize = TypeScale.title) },
            text = {
                Column(Modifier.height(360.dp).fillMaxWidth()) {
                    LazyColumn { item { Text(text, fontSize = TypeScale.code) } }
                }
            },
            confirmButton = {
                TextButton(onClick = { copyText(ctx, text); Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show() }) {
                    Text("复制")
                }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("关闭") } }
        )
    }
}

@Composable
private fun MenuLine(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        fontSize = TypeScale.body,
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp)
    )
}

@Composable
private fun ComboCard(
    c: Combo,
    cursor: Int,
    running: Boolean,
    onRun: () -> Unit,
    onMenu: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(cs.surface)
            .clickable(enabled = !running) { onRun() }
            .padding(Space.lg)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(c.kind.glyph, size = com.xbta.shellstore.ui.theme.IconSize.card, color = cs.primary)
            Spacer(Modifier.width(Space.sm))
            Column(Modifier.weight(1f)) {
                Text(
                    c.title,
                    fontSize = TypeScale.body,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    ComboPlan.summary(c),
                    fontSize = TypeScale.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (running) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                IconBtn("⋯") { onMenu() }
            }
        }

        Spacer(Modifier.height(Space.md))

        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (c.runs > 0) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (c.lastOk) cs.primary else cs.error)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        ComboPlan.stateText(c, cursor),
                        fontSize = if (c.kind.isLoop) 22.sp else TypeScale.title,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                }
                Text(
                    ComboPlan.nextHint(c, cursor) +
                        if (c.runs > 0) " · 已跑 ${c.runs} 次" else "",
                    fontSize = TypeScale.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Badge(c.kind.label, cs.primary, cs.primaryContainer)
        }
    }
}

private fun copyText(ctx: Context, text: String) {
    runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ShellStore", text))
    }
}

/**
 * 新建组合前先选类型：六种卡片的步骤语义差别大，先定类型再进编辑器，
 * 比进去发现「步骤数不对」再回头改要顺。
 */
@Composable
fun ComboKindDialog(onDismiss: () -> Unit, onPick: (ComboKind) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建哪种组合", fontSize = TypeScale.title) },
        text = {
            Column(Modifier.heightIn(max = 440.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(ComboKind.entries.toList()) { k ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.sm))
                                .clickable { onPick(k) }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                k.glyph,
                                fontSize = TypeScale.title,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(28.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(k.label, fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                                Text(
                                    k.hint,
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
