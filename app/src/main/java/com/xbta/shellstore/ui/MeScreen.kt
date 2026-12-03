package com.xbta.shellstore.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xbta.shellstore.BuildConfig
import com.xbta.shellstore.R
import com.xbta.shellstore.data.AppSettings
import com.xbta.shellstore.core.CopyPrefixItem
import com.xbta.shellstore.core.CopyPrefixes
import com.xbta.shellstore.data.FONT_SCALES
import com.xbta.shellstore.data.FontChoice
import com.xbta.shellstore.data.ListStyle
import com.xbta.shellstore.data.UI_SCALES
import com.xbta.shellstore.core.Changelog
import com.xbta.shellstore.core.Community
import com.xbta.shellstore.core.LegalText
import com.xbta.shellstore.data.SeriesSources
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.data.ThemeMode
import com.xbta.shellstore.data.Updater
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.IconSize
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.Tones
import com.xbta.shellstore.ui.theme.TypeScale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 已下/总大小，用于下载进度展示 */
private fun mbText(bytes: Long, total: Long): String {
    if (bytes <= 0L) return ""
    fun f(b: Long) = String.format("%.1f", b / 1048576.0)
    return if (total > 0) "　${f(bytes)}/${f(total)} MB" else "　已下 ${f(bytes)} MB"
}

@Composable
fun MeScreen(onOpen: (Page) -> Unit) {
    val entries by Store.entries.collectAsState()
    val srcList by Store.sources.collectAsState()
    val favs by Store.favs.collectAsState()
    val recent by Store.recent.collectAsState()
    val cats by Store.categories.collectAsState()
    val combos by Store.combos.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showUpdate by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var latest by remember { mutableStateOf<Updater.Info?>(null) }
    var updateMsg by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(-1) }
    var downloaded by remember { mutableStateOf(false) }
    var dlError by remember { mutableStateOf("") }
    var updateSub by remember { mutableStateOf("v${BuildConfig.VERSION_NAME}") }
    // 下载详情：当前线路 + 已下字节，用来判断「到底在动还是卡住」
    var dlLine by remember { mutableStateOf("") }
    var dlIndex by remember { mutableIntStateOf(0) }
    var dlLines by remember { mutableIntStateOf(0) }
    var dlBytes by remember { mutableLongStateOf(0L) }
    var dlTotal by remember { mutableLongStateOf(0L) }

    Column(Modifier.fillMaxSize()) {
        TopBar("我的")
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 20.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(Space.page),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 与桌面图标同一套图形：深色渐变底 + 青绿提示符
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(Radius.md))) {
                    Image(
                        painterResource(R.drawable.ic_launcher_background),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Image(
                        painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().scale(1.55f)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Shell 商店", fontSize = TypeScale.body, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "v${BuildConfig.VERSION_NAME} (${BuildConfig.APP_VERSION_CODE}) · ${srcList.count { it.enabled }} 个源 · ${entries.size} 条",
                        fontSize = TypeScale.small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    // 一行署名 + 可点的 QQ 群；字号放大时 QQ 群这段会自己换行，不会撑破卡片
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "By ${Community.AUTHOR}",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "点击加入Q群：${Community.QQ_GROUP}",
                            fontSize = TypeScale.caption,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(Radius.sm))
                                .clickable { openQqGroup(ctx) }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(vertical = Space.md)
            ) {
                StatCell("${favs.items.size}", "已收藏", Modifier.weight(1f))
                StatCell("${favs.folders.size}", "文件夹", Modifier.weight(1f))
                StatCell("${cats.size}", "分类", Modifier.weight(1f))
            }

            GroupTitle("内容")
            GroupCard {
                SettingRow(
                    "⚡", "组合",
                    if (combos.isEmpty()) "把多条命令拼成开关、序列、条件、等待"
                    else "${combos.size} 张卡片 · 点一下按编排执行",
                    onClick = { onOpen(Page.Combos) }
                )
                Divider()
                SettingRow(
                    "▤", "订阅源",
                    "${srcList.count { it.enabled }} 个启用 · 共 ${srcList.size} 个",
                    onClick = { onOpen(Page.Sources) }
                )
                Divider()
                SettingRow(
                    "≡", "执行历史",
                    "每条命令的执行结果、耗时与输出",
                    onClick = { onOpen(Page.History) }
                )
                Divider()
                SettingRow(
                    "◷", "最近使用",
                    if (recent.isEmpty()) "复制、执行过的条目会记在这里" else "${recent.size} 条记录",
                    onClick = { onOpen(Page.Recent) }
                )
                Divider()
                SettingRow(
                    "▣", "桌面小部件", "把命令钉在桌面，点一下就跑",
                    onClick = { onOpen(Page.Widgets) }
                )
                Divider()
                SettingRow("⇅", "备份与恢复", "本地导出 · 云备份（WebDAV / S3）", onClick = { onOpen(Page.Backup) })
            }

            GroupTitle("应用")
            GroupCard {
                SettingRow("↻", "检查更新", updateSub, onClick = {
                    showUpdate = true
                    if (!checking) {
                        checking = true
                        updateMsg = "正在检查…"
                        latest = null
                        downloaded = false
                        dlError = ""
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { Updater.checkLatest() }
                            checking = false
                            val info = r.info
                            if (info == null) {
                                updateMsg = r.error ?: "检查失败"
                                updateSub = "检查失败"
                            } else if (Updater.isNewer(info.version, BuildConfig.APP_VERSION)) {
                                latest = info
                                updateMsg = ""
                                updateSub = "发现 v${info.version}"
                                // 之前下好的包要当场验一遍，坏了就当作没下过
                                val local = withContext(Dispatchers.IO) {
                                    Updater.localCheck(ctx, info.version)
                                }
                                downloaded = local == null
                                if (!downloaded && local != "尚未下载") dlError = local.orEmpty()
                            } else {
                                updateMsg = "已是最新版本（v${info.version}）"
                                updateSub = "已是最新"
                            }
                        }
                    }
                })
                Divider()
                SettingRow("⚙", "设置", "界面 · 复制 · 安全 · 法律", onClick = { onOpen(Page.Settings) })
                Divider()
                SettingRow("ⓘ", "关于", "版本 · 更新日志 · 许可", onClick = { onOpen(Page.About) })
            }

        }
    }

    if (showUpdate) {
        AlertDialog(
            onDismissRequest = { if (progress < 0) showUpdate = false },
            title = { Text("检查更新", fontSize = TypeScale.body) },
            text = {
                Column {
                    Text(
                        "当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.APP_VERSION_CODE})",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        updateMsg.isNotBlank() -> Text(updateMsg, fontSize = 12.sp, lineHeight = 19.sp)
                        latest != null && !downloaded -> {
                            Text(
                                "发现新版本 v${latest!!.version}",
                                fontSize = TypeScale.small,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(6.dp))
                            if (dlError.isNotBlank()) {
                                Text(
                                    "上次下载没通过校验：$dlError",
                                    fontSize = TypeScale.small,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "点「重新下载」会换线路重试；已下载的部分会保留，从断点接着下，不用从头再来。",
                                    fontSize = TypeScale.small,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "下载后交由系统安装器处理，需允许「安装未知应用」。",
                                    fontSize = TypeScale.small,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        downloaded -> Text(
                            "安装包已就绪（已校验结构与签名）",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (progress >= 0) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "下载中 $progress%" + mbText(dlBytes, dlTotal),
                            fontSize = TypeScale.small,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (dlLine.isNotBlank()) {
                            Text(
                                "线路 $dlIndex/$dlLines · $dlLine（断了会从这里接着下）",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val l = latest
                if (l != null) {
                    TextButton(
                        enabled = progress < 0 && !checking,
                        onClick = {
                            if (downloaded) {
                                val err = Updater.install(ctx, l)
                                if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
                                showUpdate = false
                            } else {
                                progress = 0
                                dlBytes = 0L
                                dlTotal = 0L
                                dlLine = ""
                                val hadError = dlError.isNotBlank()
                                dlError = ""
                                updateMsg = ""
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) {
                                        // 不清缓存：已下的部分要留着续传，清了就从 0 重下
                                        Updater.download(
                                            ctx, l,
                                            onProgress = { p -> progress = p },
                                            onDetail = { line, idx, lines, bytes, total ->
                                                dlLine = line
                                                dlIndex = idx
                                                dlLines = lines
                                                dlBytes = bytes
                                                dlTotal = total
                                            }
                                        )
                                    }
                                    progress = -1
                                    if (err == null) {
                                        downloaded = true
                                        updateSub = "待安装 v${l.version}"
                                    } else {
                                        dlError = err
                                        updateSub = "下载失败"
                                    }
                                }
                            }
                        }
                    ) {
                        Text(
                            when {
                                downloaded -> "立即安装"
                                dlError.isNotBlank() -> "重试下载"
                                else -> "下载（v${latest!!.version}）"
                            }
                        )
                    }
                } else {
                    TextButton(onClick = { showUpdate = false }) { Text("关闭") }
                }
            },
            dismissButton = {
                if (latest != null) {
                    TextButton(onClick = { showUpdate = false }, enabled = progress < 0) { Text("稍后") }
                }
            }
        )
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = TypeScale.title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- 设置 ----------------

/** 「字号  100%」这种一行标题：左边名称、右边当前值 */
@Composable
private fun SliderHeader(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = TypeScale.small)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            fontSize = TypeScale.small,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Page) -> Unit = {}) {
    val settings by Store.settings.collectAsState()
    val ctx = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    // 复制前缀：null = 没在编辑；addingPrefix = 正在新增
    var editingPrefix by remember { mutableStateOf<CopyPrefixItem?>(null) }
    var addingPrefix by remember { mutableStateOf(false) }

    fun update(s: AppSettings) = Store.updateSettings(s)

    Column(Modifier.fillMaxSize()) {
        TopBar("设置", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 20.dp)
        ) {
            GroupTitle("界面")
            GroupCard {
                SettingRow(
                    "◐", "界面与显示",
                    "主题 ${settings.theme.label} · 字号 ${(settings.fontScale * 100).roundToInt()}%" +
                        " · 缩放 ${(settings.uiScale * 100).roundToInt()}% · ${ListStyle.label(settings.listStyle)}",
                    onClick = { onOpen(Page.Appearance) }
                )
            }

            GroupTitle("运行")
            GroupCard {
                SettingRow(
                    "▶", "运行方式",
                    "${settings.runProfiles.count { it.enabled }} 种依次尝试 · 模板可改",
                    onClick = { onOpen(Page.RunProfiles) }
                )
                Divider()
                SettingRow(
                    "⌘", "全局变量",
                    if (settings.globalVars.isEmpty()) "命令里用 {{名字}} 引用，一次改处处生效"
                    else "${settings.globalVars.size} 个 · {{${settings.globalVars.keys.min()}}} 等",
                    onClick = { onOpen(Page.Vars) }
                )
            }

            GroupTitle("复制")
            GroupCard {
                Column(Modifier.padding(Space.md)) {
                    Text("复制前缀", fontSize = TypeScale.small)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "复制成 Shell 命令时加在命令前面，贴到哪都能直接用。选「无」则原样复制",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(9.dp))
                    settings.copyPrefixes.forEach { p ->
                        CopyPrefixRow(
                            item = p,
                            selected = settings.copyPrefixItem?.id == p.id,
                            onSelect = { update(settings.copy(copyPrefixId = p.id)) },
                            onEdit = { editingPrefix = p }
                        )
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "预览：" + CopyPrefixes.render(settings.copyPrefixItem, CopyPrefixes.EXAMPLE),
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { addingPrefix = true },
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) { Text("+ 新增前缀", fontSize = TypeScale.caption) }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                val merged = CopyPrefixes.syncFromRunProfiles(settings.copyPrefixes, settings.runProfiles)
                                val added = merged.size - settings.copyPrefixes.size
                                if (added == 0) {
                                    Toast.makeText(ctx, "运行方式里没有可补充的前缀", Toast.LENGTH_SHORT).show()
                                } else {
                                    update(settings.copy(copyPrefixes = merged))
                                    Toast.makeText(ctx, "已从运行方式补充 $added 条", Toast.LENGTH_SHORT).show()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) { Text("从运行方式同步", fontSize = TypeScale.caption) }
                    }
                }
            }

            GroupTitle("安全")
            GroupCard {
                SettingRow(
                    "⚠", "危险操作二次确认", if (settings.confirmDanger) "已开启" else "已关闭",
                    trailing = {
                        Toggle(settings.confirmDanger) { update(settings.copy(confirmDanger = it)) }
                    }
                )
            }

            GroupTitle("其他")
            GroupCard {
                SettingRow(
                    "↻", "启动时检查更新", "",
                    trailing = {
                        Toggle(settings.checkUpdateOnStart) { update(settings.copy(checkUpdateOnStart = it)) }
                    }
                )
                Divider()
                SettingRow(
                    "⇣", "仅 Wi-Fi 自动下载",
                    "移动网络下只提示，不自动下安装包",
                    trailing = {
                        Toggle(settings.wifiOnlyUpdate) { update(settings.copy(wifiOnlyUpdate = it)) }
                    }
                )
                Divider()
                SettingRow(
                    "★", "收藏时选择文件夹",
                    "点星标后先问放到哪个文件夹；关掉则直接收进默认位置",
                    trailing = {
                        Toggle(settings.favAskFolder) { update(settings.copy(favAskFolder = it)) }
                    }
                )
                Divider()
                SettingRow("⊘", "清除收藏数据", "不可恢复", danger = true, onClick = { confirmClear = true })
            }

            GroupTitle("法律")
            GroupCard {
                SettingRow("§", "用户协议", "使用规则与免责说明", onClick = { onOpen(Page.Legal("user")) })
                Divider()
                SettingRow("§", "隐私政策", "收集什么、不收集什么", onClick = { onOpen(Page.Legal("privacy")) })
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除收藏数据", fontSize = TypeScale.body) },
            text = {
                Text(
                    "将删除全部收藏、文件夹与标签，此操作不可恢复。\n订阅源与设置不受影响。",
                    fontSize = 12.sp, lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Store.clearFavorites()
                    confirmClear = false
                    Toast.makeText(ctx, "已清除", Toast.LENGTH_SHORT).show()
                }) { Text("确认删除", color = Tones.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }

    if (addingPrefix || editingPrefix != null) {
        val cur = editingPrefix
        PrefixDialog(
            initial = cur,
            onDismiss = { addingPrefix = false; editingPrefix = null },
            onSave = { item ->
                val list = if (cur == null) settings.copyPrefixes + item
                else settings.copyPrefixes.map { if (it.id == item.id) item else it }
                // 新建的那条直接设为当前，省一次点击
                update(settings.copy(copyPrefixes = list, copyPrefixId = if (cur == null) item.id else settings.copyPrefixId))
                addingPrefix = false
                editingPrefix = null
            },
            onDelete = cur?.takeIf { !it.builtin }?.let { p ->
                {
                    val list = settings.copyPrefixes.filterNot { it.id == p.id }
                    val safe = list.ifEmpty { CopyPrefixes.defaults() }
                    update(
                        settings.copy(
                            copyPrefixes = safe,
                            copyPrefixId = if (settings.copyPrefixId == p.id) CopyPrefixes.ID_NONE else settings.copyPrefixId
                        )
                    )
                    editingPrefix = null
                    Toast.makeText(ctx, "已删除「${p.name}」", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

// ---------------- 复制前缀 ----------------

@Composable
private fun CopyPrefixRow(
    item: CopyPrefixItem,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .10f) else Color.Transparent)
            .clickable { onSelect() }
            .padding(start = 9.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (selected) "◉" else "○",
            fontSize = TypeScale.small,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                fontSize = TypeScale.small,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
            Text(
                item.summary,
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("改", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PrefixDialog(
    initial: CopyPrefixItem?,
    onDismiss: () -> Unit,
    onSave: (CopyPrefixItem) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var template by remember { mutableStateOf(initial?.template ?: "") }
    val valid = name.isNotBlank()
    val preview = CopyPrefixItem(initial?.id ?: "preview", name, template)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增复制前缀" else "编辑复制前缀", fontSize = TypeScale.body) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it },
                    label = { Text("前缀模板") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "留空 = 原样复制；\$command 代表命令本身，如 adb -s 123456 shell \$command",
                    fontSize = TypeScale.caption,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "预览：" + CopyPrefixes.render(preview, CopyPrefixes.EXAMPLE),
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val t = template.trim()
                    onSave(
                        initial?.copy(name = name.trim(), template = t)
                            ?: CopyPrefixItem(
                                id = "c" + System.currentTimeMillis().toString(36),
                                name = name.trim(),
                                template = t
                            )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("删除", color = Tones.danger) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

// ---------------- 订阅源 ----------------

@Composable
fun SourcesScreen(onBack: () -> Unit, onOpen: (Page) -> Unit) {
    val sources by Store.sources.collectAsState()
    val settings by Store.settings.collectAsState()
    val seriesItems by Store.seriesItems.collectAsState()
    val seriesError by Store.seriesError.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var addName by remember { mutableStateOf("") }
    var addUrl by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<String?>(null) }

    // 开关已开但清单还没拉到（比如刚启动）→ 进页面就补拉一次
    LaunchedEffect(settings.xbtaSeries) {
        if (settings.xbtaSeries && seriesItems.isEmpty()) {
            withContext(Dispatchers.IO) { Store.loadSeriesCatalog() }
        }
    }

    fun runAsync(tag: String, block: suspend () -> String?) {
        scope.launch {
            busy = tag
            val msg = withContext(Dispatchers.IO) { block() }
            busy = ""
            Toast.makeText(ctx, msg ?: "$tag 完成", Toast.LENGTH_SHORT).show()
        }
    }

    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runAsync("导入") {
                val text = runCatching {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (text.isNullOrBlank()) return@runAsync "读取文件失败"
                var fname = "本地源"
                runCatching {
                    ctx.contentResolver.query(uri, null, null, null, null)?.use { cur ->
                        val idx = cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && cur.moveToFirst()) fname = cur.getString(idx)
                    }
                }
                val display = fname.substringBeforeLast('.')
                Store.importLocal(display, text, fname)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            "订阅源",
            onBack = onBack,
            actions = {
                // 进度放在工具栏右侧：不占正文高度，操作时不会把下面的内容顶来顶去
                if (busy.isNotEmpty()) {
                    Text(
                        "${busy}中…",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 20.dp)
        ) {

            // 订阅源的介绍与格式说明就放在这里，不另找地方
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.md))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onOpen(Page.SourceHelp) }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon("?", size = 18.dp,
                        color = MaterialTheme.colorScheme.onPrimary)
                }
                Spacer(Modifier.width(Space.sm))
                Column(Modifier.weight(1f)) {
                    Text("怎么写自己的源", fontSize = TypeScale.body, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "格式说明 · 最小模板 · 一键复制给 AI",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AppIcon("›", size = IconSize.chevron, color = MaterialTheme.colorScheme.outline)
            }
            Spacer(Modifier.height(10.dp))

            sources.filter { it.series.isBlank() }.forEach { s ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.md))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s.name, fontSize = TypeScale.small, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            MutedBadge(s.typeLabel)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                !s.enabled -> "已停用"
                                s.error.isNotBlank() -> s.error
                                else -> "${s.count} 条" + (if (s.url.isNotBlank()) " · ${s.url.take(48)}" else "")
                            },
                            fontSize = TypeScale.caption,
                            color = if (s.error.isNotBlank()) Tones.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                    run {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable {
                                if (s.type == com.xbta.shellstore.core.SourceType.REMOTE) {
                                    runAsync("刷新") { Store.refresh(s.id)?.let { "刷新失败：$it" } ?: "刷新完成" }
                                } else {
                                    Toast.makeText(ctx, "本地源无需刷新", Toast.LENGTH_SHORT).show()
                                }
                            },
                            contentAlignment = Alignment.Center
                        ) { AppIcon("⟳", size = 15.dp, color = MaterialTheme.colorScheme.primary) }
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable {
                                pendingDelete = s.id
                            },
                            contentAlignment = Alignment.Center
                        ) { AppIcon("✕", size = 13.dp, color = MaterialTheme.colorScheme.outline) }
                    }
                    Toggle(s.enabled) { Store.toggleSource(s.id, it) }
                }
                Spacer(Modifier.height(8.dp))
            }

            GroupTitle("订阅源")
            GroupCard {
                SettingRow(
                    "✦", SeriesSources.LABEL, "",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { runAsync("刷新") { Store.refreshSeries() } },
                                contentAlignment = Alignment.Center
                            ) {
                                AppIcon("↻", size = 15.dp, color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.width(4.dp))
                            Toggle(settings.xbtaSeries) { on ->
                                Store.setXbtaSeries(on)
                                if (on) runAsync("清单") { Store.loadSeriesCatalog() }
                            }
                        }
                    }
                )
            }
            if (settings.xbtaSeries && seriesError.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "清单未更新：$seriesError",
                    fontSize = TypeScale.caption,
                    color = Tones.danger
                )
            }
            if (settings.xbtaSeries) {
                Spacer(Modifier.height(8.dp))
                if (seriesItems.isEmpty()) {
                    Text(
                        "还没有拿到清单，检查网络后重新打开这个开关。",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    GroupCard {
                        seriesItems.forEachIndexed { i, item ->
                            if (i > 0) Divider()
                            val cfg = sources.firstOrNull { it.url.trim() == item.url.trim() }
                            val on = cfg?.enabled == true
                            // 已在源列表里的直接切（纯本地，不联网），只有首次添加才需要联网拉取
                            val applySeries: (Boolean) -> Unit = { v ->
                                if (cfg != null) {
                                    Store.toggleSeriesItem(item, v)
                                } else {
                                    runAsync("添加") { Store.toggleSeriesItem(item, v) }
                                }
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { applySeries(!on) }
                                    .padding(horizontal = Space.md, vertical = Space.md),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            item.name,
                                            fontSize = TypeScale.small,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        MutedBadge(if (cfg == null) "未添加" else "在线")
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        when {
                                            cfg == null -> listOfNotNull(
                                                item.desc.takeIf { it.isNotBlank() },
                                                "开启后拉取"
                                            ).joinToString(" · ")
                                            !on -> "已停用 · ${cfg.count} 条"
                                            else -> "${cfg.count} 条" + if (item.desc.isNotBlank()) " · ${item.desc}" else ""
                                        },
                                        fontSize = TypeScale.caption,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2
                                    )
                                }
                                Spacer(Modifier.width(Space.sm))
                                Toggle(on) { v -> applySeries(v) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            GroupTitle("添加")
            GroupCard {
                SettingRow("↗", "添加在线源", "从 URL 拉取 SMD", onClick = {
                    addName = ""
                    addUrl = ""
                    showAdd = true
                })
                Divider()
                SettingRow("▣", "导入本地文件", "选择 .md / .txt / .json", onClick = {
                    importer.launch(arrayOf("*/*"))
                })
            }

            Spacer(Modifier.height(Space.md))
            Text(
                "SMD 格式：## 分类 / ### 条目 / @risk safe / 代码块装命令。\n" +
                    "也支持 ● 开头的清单直接粘贴成文件导入。\n" +
                    "在线源支持 ETag 增量更新，内容未变时不重复下载。\n" +
                    "拉不动时自动切换备用线路（共 17 条），全失败通常是网络整体出不去，" +
                    "可以在电脑上下载 .md 再传到手机用「导入本地文件」添加。",
                fontSize = TypeScale.caption,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加在线源", fontSize = TypeScale.body) },
            text = {
                Column {
                    Field("名称（可留空）", name) { name = it }
                    Spacer(Modifier.height(8.dp))
                    Field("SMD 文件地址", url) { url = it }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "例如 https://f.xbta.cc/shellstore/01-system.md",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.isBlank()) {
                        Toast.makeText(ctx, "请填写地址", Toast.LENGTH_SHORT).show()
                    } else {
                        showAdd = false
                        runAsync("拉取") { Store.addRemote(name, url.trim()) ?: "已添加" }
                    }
                }) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } }
        )
    }

    pendingDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除订阅源", fontSize = TypeScale.body) },
            text = { Text("将移除该源及其缓存，收藏里的快照不受影响。", fontSize = 12.sp, lineHeight = 19.sp) },
            confirmButton = {
                TextButton(onClick = {
                    Store.removeSource(id)
                    pendingDelete = null
                }) { Text("删除", color = Tones.danger) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label, fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---------------- 备份 ----------------

@Composable
fun BackupScreen(onBack: () -> Unit, onOpen: (Page) -> Unit = {}) {
    val favs by Store.favs.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var pendingName by remember { mutableStateOf("") }

    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    Toast.makeText(ctx, "读取文件失败", Toast.LENGTH_SHORT).show()
                } else {
                    pending = text
                    pendingName = "文件"
                }
            }
        }
    }

    val exporter = rememberSmdExporter()
    var pickingExport by remember { mutableStateOf(false) }

    fun doImport(json: String, overwrite: Boolean) {
        scope.launch {
            val err = withContext(Dispatchers.IO) { Store.importBackup(json, overwrite) }
            Toast.makeText(ctx, if (err == null) "导入完成" else "导入失败：$err", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("备份与恢复", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(bottom = 20.dp)
        ) {
            GroupTitle("云备份")
            GroupCard {
                SettingRow(
                    "⇅", "云备份",
                    "WebDAV / S3 对象存储，可自动同步",
                    onClick = { onOpen(Page.Cloud) }
                )
            }

            GroupTitle("导出")
            GroupCard {
                SettingRow("⇧", "导出为订阅源", "${favs.items.size} 条收藏 · 可选文件夹 · Markdown（SMD）", onClick = {
                    if (favs.items.isEmpty()) {
                        Toast.makeText(ctx, "还没有收藏可导出", Toast.LENGTH_SHORT).show()
                    } else {
                        pickingExport = true
                    }
                })
                Divider()
                SettingRow("⧉", "复制订阅源文本", "可直接粘贴成新的订阅源", onClick = {
                    val smd = Store.exportFavsSmd()
                    if (smd.isBlank()) {
                        Toast.makeText(ctx, "还没有收藏可导出", Toast.LENGTH_SHORT).show()
                    } else {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("shellstore-favs", smd))
                        Toast.makeText(ctx, "已复制 ${smd.length} 字符", Toast.LENGTH_SHORT).show()
                    }
                })
                Divider()
                SettingRow("⇧", "复制备份到剪贴板", "${favs.items.size} 条收藏 · JSON", onClick = {
                    val json = Store.exportBackupJson()
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("shellstore-backup", json))
                    Toast.makeText(ctx, "已复制 ${json.length} 字符", Toast.LENGTH_SHORT).show()
                })
            }

            GroupTitle("导入")
            GroupCard {
                SettingRow("⇩", "从文件导入", "选择备份的 .json", onClick = {
                    importer.launch(arrayOf("*/*"))
                })
                Divider()
                SettingRow("⧉", "从剪贴板导入", "粘贴备份 JSON", onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.text?.toString()
                    if (text.isNullOrBlank() || !text.contains("shellstore-backup")) {
                        Toast.makeText(ctx, "剪贴板里没有备份数据", Toast.LENGTH_SHORT).show()
                    } else {
                        pending = text
                        pendingName = "剪贴板"
                    }
                })
            }

            Spacer(Modifier.height(Space.lg))
            Text(
                "备份包含：收藏（含快照）、文件夹、标签、备注，以及主题/字号/复制前缀等偏好。\n" +
                    "内置源由 App 自带，不进备份；在线源只保存地址，恢复后重新拉取。\n" +
                    "合并 = 按 id 去重、保留本地；覆盖 = 清空现有收藏后重建。",
                fontSize = TypeScale.small,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    pending?.let { json ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("导入备份", fontSize = TypeScale.title) },
            text = {
                Text(
                    "来源：$pendingName（${json.length} 字符）\n\n" +
                        "合并：保留现有数据，只补充没有的条目\n" +
                        "覆盖：清空现有收藏与文件夹后重建",
                    fontSize = TypeScale.small,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { val j = json; pending = null; doImport(j, overwrite = false) }) {
                    Text("合并")
                }
            },
            dismissButton = {
                TextButton(onClick = { val j = json; pending = null; doImport(j, overwrite = true) }) {
                    Text("覆盖", color = Tones.danger)
                }
            }
        )
    }

    if (pickingExport) {
        ExportFolderDialog(
            favs = favs,
            onDismiss = { pickingExport = false },
            onConfirm = { pick ->
                pickingExport = false
                exporter(pick)
            }
        )
    }
}

// ---------------- 关于 ----------------

@Composable
fun AboutScreen(onBack: () -> Unit, onOpen: (Page) -> Unit) {
    val ctx = LocalContext.current
    // 崩溃日志：只在进入本页时读一次（很小，不联网）
    var crashCount by remember { mutableIntStateOf(com.xbta.shellstore.data.CrashLog.all(ctx).size) }
    var crashText by remember { mutableStateOf(com.xbta.shellstore.data.CrashLog.read(ctx)) }
    var showCrash by remember { mutableStateOf(false) }
    // 更新日志来自 assets/changelog.md（构建时由仓库根 CHANGELOG.md 覆盖）
    val versions = remember {
        val md = runCatching {
            ctx.assets.open("changelog.md").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        com.xbta.shellstore.core.Changelog.parse(md)
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("关于", onBack = onBack)
        Column(
            Modifier
                .padding(horizontal = Space.page)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(Radius.md))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon(">_", color = MaterialTheme.colorScheme.onPrimary, size = 18.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Shell 商店", fontSize = TypeScale.title, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "v${BuildConfig.APP_VERSION} (${BuildConfig.APP_VERSION_CODE})",
                        fontSize = TypeScale.small,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 项目简介：介绍 + 仓库 / 数据格式 / 开源协议 / 作者与群入口
            // （原先散在设置项里的「当前内容」「数据格式」「开源协议」合并到这里）
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.md))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(horizontal = Space.md, vertical = Space.md)) {
                    Text("项目简介", fontSize = TypeScale.body, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(7.dp))
                    Text(
                        Community.INTRO,
                        fontSize = TypeScale.small,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "没有服务端，数据全部保存在本机；命令来自订阅源，格式是 SMD v1" +
                            "（Markdown 的子集，代码块正文即命令）。开源协议 MIT，可自由使用与修改。",
                        fontSize = TypeScale.small,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Divider()
                SettingRow(
                    "⌂", "项目仓库", Community.REPO_SHORT,
                    onClick = { openUrl(ctx, Community.REPO) }
                )
                Divider()
                SettingRow(
                    "⌘", "数据格式", "SMD v1 · 点开看格式说明",
                    onClick = { onOpen(Page.SourceHelp) }
                )
                Divider()
                SettingRow("⚖", "开源协议", "MIT")
                Divider()
                SettingRow(
                    "✎", "作者", "${Community.AUTHOR} · 点击加入 Q 群 ${Community.QQ_GROUP}",
                    onClick = { openQqGroup(ctx) }
                )
            }

            Spacer(Modifier.height(Space.md))
            GroupCard {
                SettingRow("✦", "功能说明", "纯文字说明，讲清每项能力", onClick = { onOpen(Page.Features) })
                Divider()
                SettingRow("？", "使用帮助", "离线可用，不联网也能查", onClick = { onOpen(Page.Help) })
                Divider()
                SettingRow("⇢", "scheme 用法", "用 shellstore:// 从外部调起所有功能", onClick = { onOpen(Page.SchemeHelp) })
                Divider()
                SettingRow(
                    "!",
                    "崩溃日志",
                    if (crashCount > 0) "$crashCount 条 · 点开可复制" else "无",
                    onClick = if (crashCount > 0) ({ showCrash = true }) else null
                )
                Divider()
                SettingRow(
                    "≡",
                    "更新日志",
                    if (versions.isEmpty()) "读取失败" else "共 ${versions.size} 个版本 · 当前 v${BuildConfig.APP_VERSION}",
                    onClick = { onOpen(Page.Changelog) }
                )
                Divider()
                SettingRow("§", "用户协议", "v${LegalText.LEGAL_VERSION}", onClick = { onOpen(Page.Legal("user")) })
                Divider()
                SettingRow("§", "隐私政策", "v${LegalText.LEGAL_VERSION}", onClick = { onOpen(Page.Legal("privacy")) })

            }

            Spacer(Modifier.height(Space.md))
            Text(
                "命令与脚本均来自订阅源，App 自身不做任何联网上传。\n" +
                    "本软件不提供、不存储任何订阅源内容，订阅源由用户自行添加并负责。\n" +
                    "标注为「危险」的条目在执行前请自行确认内容，误操作造成的后果由使用者承担。",
                fontSize = TypeScale.caption,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.outline
            )

            Spacer(Modifier.height(20.dp))
        }
    }

    if (showCrash) {
        AlertDialog(
            onDismissRequest = { showCrash = false },
            title = { Text("崩溃日志", fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        crashText.ifBlank { "没有记录" },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("crash", crashText))
                    Toast.makeText(ctx, "已复制崩溃日志", Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = {
                    com.xbta.shellstore.data.CrashLog.clear(ctx)
                    crashCount = 0
                    crashText = ""
                    showCrash = false
                    Toast.makeText(ctx, "已清空", Toast.LENGTH_SHORT).show()
                }) { Text("清空") }
            }
        )
    }
}

/**
 * 历史更新日志（「我的 › 关于 › 更新日志」）。
 *
 * 数据源与「更新后首次启动弹窗」同一份：assets/changelog.md（构建时由仓库根 CHANGELOG.md 覆盖），
 * 不再在关于页里铺一长串，关于页只留一行入口。
 */
@Composable
fun ChangelogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val versions = remember {
        val md = runCatching {
            ctx.assets.open("changelog.md").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        Changelog.parse(md)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("更新日志", onBack = onBack)
        Column(
            Modifier
                .padding(horizontal = Space.page)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(8.dp))
            if (versions.isEmpty()) {
                Text(
                    "更新日志读取失败（assets/changelog.md 缺失）",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.outline
                )
            } else {
                Text(
                    "共 ${versions.size} 个版本 · 当前 v${BuildConfig.APP_VERSION} (${BuildConfig.APP_VERSION_CODE})",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(Modifier.height(10.dp))
                GroupCard {
                    versions.forEachIndexed { i, v ->
                        if (i > 0) Divider()
                        VersionBlock(v, current = v.version == BuildConfig.APP_VERSION)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** 一个版本：标题行（版本号 / 当前徽章 / 日期）+ 版本说明 + 分组列表 */
@Composable
private fun VersionBlock(v: com.xbta.shellstore.core.Changelog.Version, current: Boolean) {
    Column(Modifier.padding(horizontal = Space.md, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "v${v.version}",
                fontSize = TypeScale.body,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (current) {
                Spacer(Modifier.width(6.dp))
                Badge("当前", MaterialTheme.colorScheme.onPrimary, MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.weight(1f))
            Text(
                v.date,
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.outline
            )
        }

        if (v.lead.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            RichText(
                v.lead,
                TypeScale.caption,
                MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }

        v.sections.forEach { sec ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(11.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    sec.title,
                    fontSize = TypeScale.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(4.dp))
            sec.entries.forEach { e ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = if (e.sub) 14.dp else 0.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Text(
                        if (e.sub) "–" else "•",
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    RichText(
                        e.text,
                        if (e.sub) TypeScale.caption else TypeScale.small,
                        if (e.sub) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        lineHeight = if (e.sub) 18.sp else 21.sp
                    )
                }
            }
        }
    }
}

/** 渲染 `**加粗**` 与 `` `代码` ``，其余按普通正文 */
@Composable
private fun RichText(
    text: String,
    size: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    lineHeight: TextUnit? = null
) {
    val spans = remember(text) { com.xbta.shellstore.core.Changelog.inline(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val strong = MaterialTheme.colorScheme.onSurface
    Text(
        buildAnnotatedString {
            spans.forEach { s ->
                when {
                    s.code -> withStyle(
                        SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)
                    ) { append(s.text) }

                    s.bold -> withStyle(
                        SpanStyle(fontWeight = FontWeight.SemiBold, color = strong)
                    ) { append(s.text) }

                    else -> withStyle(SpanStyle(color = color)) { append(s.text) }
                }
            }
        },
        fontSize = size,
        lineHeight = lineHeight ?: (size * 1.45f),
        modifier = modifier
    )
}

// ---------------- 作者与社区 ----------------

/**
 * 打开 QQ 群，三级回退：
 * 1. 装了 QQ → 唤起群名片（群资料页可点加入）
 * 2. 没有 QQ / 唤起失败 → 浏览器打开 QQ 官方加群网页（带邀请 authKey）
 * 3. 连浏览器都没有 → 群号写剪贴板，提示去 QQ 搜索
 */
private fun openQqGroup(ctx: Context) {
    val app = Intent(Intent.ACTION_VIEW, Uri.parse(Community.qqGroupUri))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { ctx.startActivity(app) }.isSuccess) return

    val web = Intent(Intent.ACTION_VIEW, Uri.parse(Community.QQ_GROUP_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { ctx.startActivity(web) }.isSuccess) return

    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("QQ群号", Community.QQ_GROUP))
    Toast.makeText(
        ctx,
        "没找到 QQ 或浏览器，群号 ${Community.QQ_GROUP} 已复制，去 QQ 搜索加入",
        Toast.LENGTH_LONG
    ).show()
}

/** 用浏览器打开链接；没有浏览器就复制链接 */
private fun openUrl(ctx: Context, url: String) {
    val ok = runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
    if (!ok) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("链接", url))
        Toast.makeText(ctx, "已复制链接：$url", Toast.LENGTH_LONG).show()
    }
}
