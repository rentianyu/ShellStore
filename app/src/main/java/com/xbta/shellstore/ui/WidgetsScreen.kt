package com.xbta.shellstore.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xbta.shellstore.ShellWidgetProvider
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.data.WidgetResults
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.TypeScale

/**
 * 桌面小部件管理：列出桌面上已有的实例，各自绑定哪条命令、点一下改绑。
 * 新加小部件时由系统的配置页完成绑定，这里管「已放上去的想换一条」。
 */
@Composable
fun WidgetsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val settings by Store.settings.collectAsState()
    // entries = 订阅源条目，favs = 收藏快照（本地自建条目只在这里），两个都要订阅
    val entries by Store.entries.collectAsState()
    val favs by Store.favs.collectAsState()
    var picking by remember { mutableStateOf<Int?>(null) }
    // 点开看某个小部件的上次完整结果
    var resultView by remember { mutableStateOf<Int?>(null) }

    val ids = remember(settings.widgetEntries) {
        runCatching { ShellWidgetProvider.ids(ctx).toList() }.getOrDefault(emptyList())
    }

    picking?.let { id ->
        WidgetPickerScreen(
            title = "小部件要执行哪条命令",
            onPick = { entryId ->
                Store.setWidgetEntry(id, entryId)
                ShellWidgetProvider.update(ctx, id)
                picking = null
            },
            onBack = { picking = null }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("桌面小部件", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "长按桌面 → 小组件 → 找到「Shell 商店」，1×1 到 5×7 共 35 种尺寸都能选；拖到桌面后再挑命令。" +
                    "★ 双击（1 秒内两下）才会执行 / 刷新，单击没有反应；触发后底下会出现「正在执行…」，内容保持原样，跑完直接换结果。" +
                    "已经放上去的想换命令就点下面改；桌面支持的话，长按小部件拖边缘还能自己拉大小，内容会跟着变。" +
                    "网址卡片抓到图片时按列宽铺满显示，格子够高能直接上下滑动看全图。",
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = Space.sm)
            )

            // 结果写回开关：跑完把结果显示在格子里，代替命令预览
            GroupCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "执行结果写回小部件",
                            fontSize = TypeScale.small,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "跑完把结果显示在格子里（带时间），关掉就只显示命令预览",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Toggle(settings.widgetShowResult) { on ->
                        Store.updateSettings(Store.settings.value.copy(widgetShowResult = on))
                        ShellWidgetProvider.updateAll(ctx)
                    }
                }
                Divider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "网址卡片抓取内容",
                            fontSize = TypeScale.small,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "网址卡片点一下不打开浏览器，而是抓回内容显示：HTML 提正文、Markdown 去标记、" +
                                "JSON 美化、图片直接显示、纯文本原样。关掉就还是打开浏览器",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Toggle(settings.widgetFetchUrl) { on ->
                        Store.updateSettings(Store.settings.value.copy(widgetFetchUrl = on))
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))

            // 外观：圆角 / 内边距 / 字号缩放，改完立即刷新桌面上所有小部件
            GroupCard {
                SegRow(
                    "圆角",
                    listOf("0" to 0, "4" to 4, "8" to 8, "12" to 12, "16" to 16, "20" to 20, "24" to 24),
                    settings.widgetCornerDp
                ) { v ->
                    Store.updateSettings(Store.settings.value.copy(widgetCornerDp = v))
                    ShellWidgetProvider.updateAll(ctx)
                }
                Divider()
                SegRow(
                    "内边距",
                    listOf("0" to 0, "4" to 4, "8" to 8, "10" to 10, "14" to 14, "20" to 20),
                    settings.widgetPaddingDp
                ) { v ->
                    Store.updateSettings(Store.settings.value.copy(widgetPaddingDp = v))
                    ShellWidgetProvider.updateAll(ctx)
                }
                Divider()
                SegRow(
                    "字号（相对默认）",
                    listOf("80%" to 80, "90%" to 90, "100%" to 100, "110%" to 110, "125%" to 125, "140%" to 140),
                    (settings.widgetFontScale * 100).toInt()
                ) { v ->
                    Store.updateSettings(Store.settings.value.copy(widgetFontScale = v / 100f))
                    ShellWidgetProvider.updateAll(ctx)
                }
            }
            Spacer(Modifier.height(Space.sm))

            if (ids.isEmpty()) {
                GroupCard {
                    Column(Modifier.padding(Space.md)) {
                        Text("桌面上还没有小部件", fontSize = TypeScale.small)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "放上去之后这里会列出每个小部件当前绑定的命令",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                GroupCard {
                    ids.forEachIndexed { i, id ->
                        if (i > 0) Divider()
                        val entryId = Store.widgetEntryOf(id)
                        // entryById 覆盖源条目与本地自建条目（本地条目不在 Store.entries 里）
                        val entry = remember(entryId, entries, favs) {
                            if (entryId.isBlank()) null else Store.entryById(entryId)
                        }
                        val combo = remember(entryId) {
                            if (entryId.isBlank()) null else Store.comboById(entryId)
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { picking = id }
                                .padding(horizontal = Space.md, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "小部件 #$id",
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.weight(1f))
                                Text("改", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                when {
                                    entryId.isBlank() -> "未指定命令"
                                    combo != null -> combo.title + "（组合）"
                                    entry == null -> "命令已失效（源里删了或换了源）"
                                    else -> entry.title
                                },
                                fontSize = TypeScale.small,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            // 上次结果：小部件里只显示格子高度内能放下的部分，这里可以看全并复制
                            val res = remember(id, settings.widgetEntries, settings.widgetShowResult) {
                                WidgetResults.text(ctx, id)
                            }
                            val hasImg = remember(id, settings.widgetEntries, settings.widgetShowResult) {
                                WidgetResults.hasImage(ctx, id)
                            }
                            if (res == null && hasImg) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "上次结果是一张图片 · 点开看说明",
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(Radius.sm))
                                        .clickable { resultView = id }
                                        .padding(vertical = 2.dp)
                                )
                            }
                            if (res != null) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "上次结果 ${res.count { it == '\n' } + 1} 行 · 点开看全文",
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(Radius.sm))
                                        .clickable { resultView = id }
                                        .padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 完整结果：小部件里放不下，这里可滚动查看并复制
    resultView?.let { wid ->
        val full = WidgetResults.text(ctx, wid).orEmpty()
        AlertDialog(
            onDismissRequest = { resultView = null },
            title = { Text("小部件 #$wid 上次结果", fontSize = TypeScale.body) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        full.ifBlank {
                            if (WidgetResults.hasImage(ctx, wid))
                                "（这次抓到的是一张图片，已经直接显示在小部件上；图片不保留文本，所以这里没有可复制的内容）"
                            else "没有结果"
                        },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (full.isBlank()) {
                        Toast.makeText(ctx, "没有可复制的文本", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("小部件结果", full))
                    Toast.makeText(ctx, "已复制全部结果", Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = {
                    WidgetResults.clear(ctx, wid)
                    ShellWidgetProvider.update(ctx, wid)
                    resultView = null
                    Toast.makeText(ctx, "已清空，小部件回到命令预览", Toast.LENGTH_SHORT).show()
                }) { Text("清空结果", color = MaterialTheme.colorScheme.outline) }
            }
        )
    }
}

/** 一行「标题 + 若干段选」，用于小部件外观这种少数几档的设置 */
@Composable
private fun SegRow(
    label: String,
    options: List<Pair<String, Int>>,
    current: Int,
    onPick: (Int) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        Text(label, fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (text, value) ->
                val on = value == current
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(
                            if (on) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .clickable { onPick(value) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text,
                        fontSize = TypeScale.caption,
                        maxLines = 1,
                        color = if (on) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
