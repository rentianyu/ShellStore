package com.xbta.shellstore.ui

import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import com.xbta.shellstore.data.WidgetLook
import com.xbta.shellstore.data.WidgetResults
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.TypeScale
import kotlin.math.roundToInt

/**
 * 桌面小部件管理。
 *
 * 列表只认「系统里真实登记的实例」（AppWidgetManager.getAppWidgetIds），
 * 不再按本地绑定表猜；系统里有、桌面上已经找不到的幽灵实例可以让用户「忽略」——
 * App 无权删除别人家的桌面小部件，只有 launcher 能删。
 *
 * 每个实例的外观 / 行为都单独设置（[WidgetDetailScreen]），全局那组只是「新加的小部件继承的默认值」。
 */
@Composable
fun WidgetsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val settings by Store.settings.collectAsState()

    var picking by remember { mutableStateOf<Int?>(null) }   // 选命令（覆盖在列表之上）
    var detail by remember { mutableStateOf<Int?>(null) }    // 单实例设置
    var resultView by remember { mutableStateOf<Int?>(null) }
    var showUnbound by remember { mutableStateOf(false) }
    var showDefaults by remember { mutableStateOf(false) }

    // 系统里真实存在的实例。settings 变化时重读一次（改绑/删除都会引起变化）
    val liveIds = remember(settings.widgetEntries, settings.widgetLooks, settings.widgetIgnored) {
        runCatching { ShellWidgetProvider.ids(ctx).toList() }.getOrDefault(emptyList())
    }
    // 与系统对齐：系统里已经不存在的 id，绑定 / 单独配置 / 忽略记录一起清掉。
    // 只在拿到非空清单时做，避免系统服务暂时读不到时把数据误清。
    LaunchedEffect(liveIds) {
        if (liveIds.isNotEmpty()) Store.pruneWidgetState(liveIds.map { it.toString() }.toSet())
    }

    // ---- 子页：先选命令，再单实例设置（两者都不在导航栈里，各自带返回处理）----
    picking?.let { id ->
        WidgetPickerScreen(
            title = "小部件 #$id 要执行哪条命令",
            onPick = { entryId ->
                Store.setWidgetEntry(id, entryId)
                ShellWidgetProvider.update(ctx, id)
                picking = null
            },
            onBack = { picking = null }
        )
        return
    }
    detail?.let { id ->
        WidgetDetailScreen(
            widgetId = id,
            onBack = { detail = null },
            onPickEntry = { picking = id }
        )
        return
    }

    // 系统返回 = 顶部返回箭头，不依赖外层导航栈
    BackHandler { onBack() }

    // 分区：已绑定 / 未绑定（没绑定命令的多半是加了一半取消、或 ROM 删了没通知的残留）
    val boundIds = liveIds.filter { Store.widgetEntryOf(it).isNotBlank() }
    val unboundIds = liveIds.filter {
        Store.widgetEntryOf(it).isBlank() && it.toString() !in settings.widgetIgnored
    }
    val ignoredIds = settings.widgetIgnored.filter { it.toIntOrNull() in liveIds }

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
                "长按桌面 → 小组件 → 找到「Shell 商店」，1×1 到 5×7 共 35 种尺寸都能选。" +
                    "★ 双击（1.5 秒内两下）才会执行 / 刷新，单击没有反应；触发后底下会出现「正在执行…」，内容保持原样，跑完直接换结果。" +
                    "下面每个小部件都能单独设置外观与行为。",
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = Space.sm)
            )

            // ---- 默认设置（折叠）：只影响「没有单独设置过」的小部件 ----
            GroupCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showDefaults = !showDefaults }
                        .padding(horizontal = Space.md, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("默认设置", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "新加的小部件继承这里的值；单个小部件可以在下面单独改",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Text(
                        if (showDefaults) "收起" else "展开",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (showDefaults) {
                    Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.md, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("执行结果写回小部件", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "跑完把结果显示在格子里；关掉就只显示命令预览",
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
                            Text("网址卡片抓取内容", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "网址卡片点一下不打开浏览器，而是抓回内容显示：HTML 提正文、Markdown 按 GitHub 样式渲染、JSON 美化、图片直接显示。关掉就还是打开浏览器",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Toggle(settings.widgetFetchUrl) { on ->
                            Store.updateSettings(Store.settings.value.copy(widgetFetchUrl = on))
                        }
                    }
                    Divider()
                    SegRow(
                        "圆角",
                        cornerOptions,
                        settings.widgetCornerDp
                    ) { v ->
                        Store.updateSettings(Store.settings.value.copy(widgetCornerDp = v))
                        ShellWidgetProvider.updateAll(ctx)
                    }
                    Divider()
                    SegRow(
                        "内边距",
                        paddingOptions,
                        settings.widgetPaddingDp
                    ) { v ->
                        Store.updateSettings(Store.settings.value.copy(widgetPaddingDp = v))
                        ShellWidgetProvider.updateAll(ctx)
                    }
                    Divider()
                    SegRow(
                        "字号（相对默认）",
                        fontOptions,
                        (settings.widgetFontScale * 100).roundToInt()
                    ) { v ->
                        Store.updateSettings(Store.settings.value.copy(widgetFontScale = v / 100f))
                        ShellWidgetProvider.updateAll(ctx)
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))

            // ---- 已绑定命令的实例 ----
            if (boundIds.isEmpty() && unboundIds.isEmpty()) {
                GroupCard {
                    Column(Modifier.padding(Space.md)) {
                        Text("桌面上还没有小部件", fontSize = TypeScale.small)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "长按桌面 → 小组件 → Shell 商店，选一个尺寸放上去，再挑一条命令",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                GroupCard {
                    boundIds.forEachIndexed { i, id ->
                        if (i > 0) Divider()
                        WidgetRow(
                            id = id,
                            onClick = { detail = id },
                            onResult = if (WidgetResults.hasImage(ctx, id) || WidgetResults.text(ctx, id) != null) {
                                { resultView = id }
                            } else null
                        )
                    }
                }
            }

            // ---- 未绑定：折叠，避免和正常条目混在一起 ----
            if (unboundIds.isNotEmpty()) {
                Spacer(Modifier.height(Space.sm))
                GroupCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showUnbound = !showUnbound }
                            .padding(horizontal = Space.md, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "未完成设置 · ${unboundIds.size} 个",
                                fontSize = TypeScale.small,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "还没绑命令。桌面上找不到的可以点「忽略」藏起来",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Text(
                            if (showUnbound) "收起" else "展开",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (showUnbound) {
                        unboundIds.forEach { id ->
                            Divider()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { detail = id }
                                    .padding(horizontal = Space.md, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "小部件 #$id" + sizeSuffix(ctx, id),
                                        fontSize = TypeScale.caption,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text("未指定命令", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                                }
                                Text(
                                    "忽略",
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(Radius.sm))
                                        .clickable {
                                            Store.ignoreWidget(id)
                                            Toast.makeText(ctx, "已忽略 #$id（想恢复到底部点「全部恢复」）", Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ---- 已忽略的幽灵实例：给个恢复入口 ----
            if (ignoredIds.isNotEmpty()) {
                Spacer(Modifier.height(Space.sm))
                GroupCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.md, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "已忽略 ${ignoredIds.size} 个",
                                fontSize = TypeScale.small,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "系统里还登记着、桌面上已经没有了。真正清掉要在桌面长按移除；这里只是不在列表显示",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Text(
                            "全部恢复",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Radius.sm))
                                .clickable { ignoredIds.forEach { k -> k.toIntOrNull()?.let { Store.unignoreWidget(it) } } }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    // 完整结果：小部件里放不下，这里可滚动查看并复制
    resultView?.let { wid ->
        WidgetResultDialog(wid) { resultView = null }
    }
}

/** 列表里的一行：小部件 #id · 尺寸 / 绑定的命令 */
@Composable
private fun WidgetRow(id: Int, onClick: () -> Unit, onResult: (() -> Unit)?) {
    val ctx = LocalContext.current
    val entries by Store.entries.collectAsState()
    val favs by Store.favs.collectAsState()
    val entryId = Store.widgetEntryOf(id)
    val entry = remember(entryId, entries, favs) {
        if (entryId.isBlank()) null else Store.entryById(entryId)
    }
    val combo = remember(entryId) {
        if (entryId.isBlank()) null else Store.comboById(entryId)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Space.md, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "小部件 #$id" + sizeSuffix(ctx, id),
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.weight(1f))
            Text("设置", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.primary)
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
        if (onResult != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                "上次结果 · 点开看全文",
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(onClick = onResult)
                    .padding(vertical = 2.dp)
            )
        }
    }
}

/**
 * 单个小部件的设置页。
 * 圆角 / 内边距 / 字号 / 两个行为开关都只作用于这一个实例；
 * 没动过的项跟随「默认设置」。
 */
@Composable
private fun WidgetDetailScreen(
    widgetId: Int,
    onBack: () -> Unit,
    onPickEntry: () -> Unit
) {
    val ctx = LocalContext.current
    val settings by Store.settings.collectAsState()
    val entries by Store.entries.collectAsState()
    val favs by Store.favs.collectAsState()
    var resultOpen by remember { mutableStateOf(false) }

    val entryId = Store.widgetEntryOf(widgetId)
    val entry = remember(entryId, entries, favs) {
        if (entryId.isBlank()) null else Store.entryById(entryId)
    }
    val combo = remember(entryId) {
        if (entryId.isBlank()) null else Store.comboById(entryId)
    }
    val look = Store.widgetLook(widgetId)

    fun apply(next: WidgetLook) {
        Store.setWidgetLook(widgetId, next)
        ShellWidgetProvider.update(ctx, widgetId)
    }

    BackHandler { onBack() }

    Column(Modifier.fillMaxSize()) {
        TopBar("小部件 #$widgetId", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 24.dp)
        ) {
            Spacer(Modifier.height(4.dp))

            // 绑定命令
            GroupCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onPickEntry)
                        .padding(horizontal = Space.md, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("绑定命令", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                entryId.isBlank() -> "未指定命令"
                                combo != null -> combo.title + "（组合）"
                                entry == null -> "命令已失效"
                                else -> entry.title
                            },
                            fontSize = TypeScale.small,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text("更换", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.primary)
                }
                if (entryId.isNotBlank()) {
                    Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { resultOpen = true }
                            .padding(horizontal = Space.md, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("上次结果", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.weight(1f))
                        Text("查看 / 复制", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))

            // 外观（只作用于这个小部件）
            GroupCard {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.md, vertical = 10.dp)
                ) {
                    Text("外观 · 只作用于这个小部件", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (look.isDefault) "当前全部跟随「默认设置」" else "已单独设置，其余项跟随默认",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Divider()
                SegRow("圆角", cornerOptions, Store.widgetCornerOf(widgetId)) { v ->
                    apply(look.copy(cornerDp = v))
                }
                Divider()
                SegRow("内边距", paddingOptions, Store.widgetPaddingOf(widgetId)) { v ->
                    apply(look.copy(paddingDp = v))
                }
                Divider()
                SegRow(
                    "字号（相对默认）",
                    fontOptions,
                    (Store.widgetFontScaleOf(widgetId) * 100).roundToInt()
                ) { v ->
                    apply(look.copy(fontPct = v))
                }
                if (!look.isDefault) {
                    Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { apply(WidgetLook()) }
                            .padding(horizontal = Space.md, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "恢复为默认设置",
                            fontSize = TypeScale.small,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))

            // 行为（也只作用于这个小部件）
            GroupCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("执行结果写回", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "默认：" + if (settings.widgetShowResult) "开" else "关",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Toggle(Store.widgetShowResultOf(widgetId)) { on ->
                        apply(look.copy(showResult = if (on) 1 else 0))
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
                        Text("网址卡片抓取内容", fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "默认：" + if (settings.widgetFetchUrl) "开" else "关",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Toggle(Store.widgetFetchUrlOf(widgetId)) { on ->
                        apply(look.copy(fetchUrl = if (on) 1 else 0))
                    }
                }
            }
        }
    }

    if (resultOpen) WidgetResultDialog(widgetId) { resultOpen = false }
}

/** 上次结果：完整文本可滚动查看并复制 */
@Composable
private fun WidgetResultDialog(widgetId: Int, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val full = WidgetResults.text(ctx, widgetId).orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("小部件 #$widgetId 上次结果", fontSize = TypeScale.body) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    full.ifBlank {
                        if (WidgetResults.hasImage(ctx, widgetId))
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
                WidgetResults.clear(ctx, widgetId)
                ShellWidgetProvider.update(ctx, widgetId)
                onDismiss()
                Toast.makeText(ctx, "已清空，小部件回到命令预览", Toast.LENGTH_SHORT).show()
            }) { Text("清空结果", color = MaterialTheme.colorScheme.outline) }
        }
    )
}

/** 粗算格子尺寸（Android 官方：n 格 ≈ 70n-30 dp），只用作列表里的辅助信息 */
private fun sizeSuffix(ctx: Context, id: Int): String {
    val o = runCatching {
        AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
    }.getOrNull() ?: return ""
    val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
    val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
    if (w <= 0 || h <= 0) return ""
    val cw = ((w + 30) / 70).coerceAtLeast(1)
    val ch = ((h + 30) / 70).coerceAtLeast(1)
    return " · ${cw}×$ch"
}

private val cornerOptions = listOf("0" to 0, "4" to 4, "8" to 8, "12" to 12, "16" to 16, "20" to 20, "24" to 24)
private val paddingOptions = listOf("0" to 0, "4" to 4, "8" to 8, "10" to 10, "14" to 14, "20" to 20)
private val fontOptions = listOf("80%" to 80, "90%" to 90, "100%" to 100, "110%" to 110, "125%" to 125, "140%" to 140)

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
