package com.xbta.shellstore.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xbta.shellstore.core.*
import com.xbta.shellstore.data.ApkExporter
import com.xbta.shellstore.data.EntryShortcuts
import com.xbta.shellstore.core.RunHost
import com.xbta.shellstore.core.RunProfile
import com.xbta.shellstore.data.ShellExec
import com.xbta.shellstore.data.ShizukuRunner
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.IconSize
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.Tones
import com.xbta.shellstore.ui.theme.TypeScale
import kotlinx.coroutines.Dispatchers
import rikka.shizuku.Shizuku
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DetailScreen(entryId: String, onBack: () -> Unit, onOpen: (Page) -> Unit = {}) {
    val entry = Store.entryById(entryId)
    val favs by Store.favs.collectAsState()
    val settings by Store.settings.collectAsState()
    val ctx = LocalContext.current

    if (entry == null) {
        Column(Modifier.fillMaxSize()) {
            TopBar("未找到", onBack = onBack)
            EmptyState("条目不存在", "可能已被源移除")
        }
        return
    }

    var values by remember(entry.id) {
        mutableStateOf(entry.params.associate { it.key to it.default })
    }
    var variantIndex by remember(entry.id) { mutableIntStateOf(-1) }
    var menuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var execResult by remember { mutableStateOf<ShellExec.Result?>(null) }
    // 导出 APK 的状态机：false + null = 未开始；exporting = 进行中；result/error = 结束
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ApkExporter.Result?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    // 动作表单目标："" = 关闭；apk / shortcut / tile。三种出口共用同一个表单与 ExportSpec
    var actionMode by remember { mutableStateOf("") }
    // 非命令类条目点「复制」时的选择框：复制内容 / 复制为 Shell 命令
    var copyChooser by remember { mutableStateOf(false) }
    // 「执行方式」选择框：手动指定用哪个模板跑这次
    var pickRun by remember { mutableStateOf(false) }
    // 导出后自动保存到用户选的目录：成功给路径，失败给原因
    var exportSavedTo by remember { mutableStateOf<String?>(null) }
    var exportSaveErr by remember { mutableStateOf<String?>(null) }

    // 放在函数顶层而不是底部操作栏的 lambda 里：导出对话框在顶层，作用域要够得着
    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    // 结果对话框要显示「真正执行的命令」（非 shell 条目执行的是生成的 am 命令）
    var executedCmd by remember { mutableStateOf("") }

    val text = remember(entry, values, variantIndex) {
        CommandRenderer.primaryText(entry, values, variantIndex)
    }

    // Shizuku 的授权结果从 binder 线程回来，切回主线程再提示
    // 授权状态缓存一份：组合期每次重组都调 pingBinder 是 IPC，没必要
    var shizukuReady by remember { mutableStateOf(ShizukuRunner.hasPermission()) }

    val permListener = remember {
        Shizuku.OnRequestPermissionResultListener { code, grant ->
            if (code == ShizukuRunner.REQ_CODE) {
                scope.launch {
                    toast(
                        if (grant == PackageManager.PERMISSION_GRANTED) {
                            shizukuReady = true
                            "已授权给 Shizuku，再点一次「执行方式」选 Shizuku 就能跑"
                        } else "Shizuku 授权被拒绝"
                    )
                }
            }
        }
    }
    DisposableEffect(Unit) {
        runCatching { Shizuku.addRequestPermissionResultListener(permListener) }
        onDispose { runCatching { Shizuku.removeRequestPermissionResultListener(permListener) } }
    }

    /**
     * 提权执行时用的命令：shell/script 直接跑正文；
     * url scheme / activity / intent / broadcast / service 必须先转成等价的 am 命令，
     * 否则把 `openapp.jdmobile://...` 当命令丢给 sh 必然失败。
     */
    fun privilegedCommand(): String =
        if (entry.type == EntryType.SHELL || entry.type == EntryType.SCRIPT) text
        else CommandRenderer.toAdb(entry, values)

    /** 用指定的执行方式跑一次（自定义模板也能这么手动指定） */
    fun runWith(profile: RunProfile) {
        val cmd = privilegedCommand()
        if (cmd.isBlank()) {
            toast("这个条目没有等价的命令，没法用命令通道执行")
            return
        }
        if (profile.host == RunHost.SHIZUKU) {
            if (!ShizukuRunner.isInstalled(ctx)) { toast("没装 Shizuku：装好并启动后再回来"); return }
            if (!ShizukuRunner.isRunning()) { toast("Shizuku 服务没在运行，打开 Shizuku 点「启动」"); return }
            if (!ShizukuRunner.hasPermission()) {
                ShizukuRunner.requestPermission()
                toast("已发起授权请求，允许之后再点一次")
                return
            }
            shizukuReady = true
        }
        executedCmd = cmd
        scope.launch {
            running = true
            val r = withContext(Dispatchers.IO) {
                ShellExec.runProfiles(
                        ctx, cmd, listOf(profile),
                        entryId = entry.id, title = entry.title
                    )
            }
            running = false
            execResult = r
        }
    }

    /** 条目类型 → 导出默认动作类型 */
    fun exportType(): String = when (entry.type) {
        EntryType.SHELL, EntryType.SCRIPT -> ExportSpec.TYPE_SHELL
        EntryType.URLSCHEME -> ExportSpec.TYPE_URL
        EntryType.ACTIVITY, EntryType.INTENT -> ExportSpec.TYPE_ACTIVITY
        EntryType.BROADCAST -> ExportSpec.TYPE_BROADCAST
        EntryType.SERVICE -> ExportSpec.TYPE_SERVICE
    }

    /**
     * 按目标动作类型算出导出的默认参数。
     *
     * 关键：这里会把「一条 am 命令」拆成 value / action / component / data，
     * 导出的 App 直接用 Intent 打开目标，不经过任何 shell —— 用户要的是点开即跳转。
     */
    fun exportDefaults(type: String): AdbIntent.Normalized = AdbIntent.normalize(
        type = type,
        value = text,
        action = entry.intent?.action.orEmpty(),
        component = entry.intent?.component.orEmpty(),
        extras = entry.intent?.extras
            ?.filter { it.key.isNotBlank() }
            ?.joinToString("\n") { "${it.key}=${it.value}" }
            .orEmpty(),
        data = entry.intent?.data.orEmpty()
    )

    fun exportApk(spec: ExportSpec) {
        if (exporting) return
        exporting = true
        exportResult = null
        exportError = null
        exportSavedTo = null
        exportSaveErr = null
        // 目录要在开始前读好：导出过程中用户可能还在改设置
        val saveDir = settings.exportDirUri
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    ApkExporter.export(ctx, spec) { }
                }
            }
            r.onSuccess { res ->
                exportResult = res
                exporting = false
                if (saveDir.isNotBlank()) {
                    // 缓存那份用于安装/分享，这里再存一份到用户选的目录留档
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            ApkExporter.saveToFolder(ctx, res.file, saveDir, spec.title)
                        }.getOrNull()
                    }
                    if (saved != null) exportSavedTo = saved
                    else exportSaveErr = "没有写入权限，或目录已被删除"
                }
            }.onFailure {
                exporting = false
                exportError = it.message ?: it.javaClass.simpleName
            }
        }
    }

    // 只有选了「通知」才需要：Android 13+ 未授权时通知会被系统直接丢掉
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    /** 桌面快捷方式 / 控制中心磁贴：按同一份规格生成，图标现场画好再交出去 */
    fun pinOut(spec: ExportSpec, tile: Boolean) {
        if (spec.resultMode == ExportSpec.RESULT_NOTIFICATION &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        scope.launch {
            val icon = withContext(Dispatchers.IO) { EntryShortcuts.iconFor(spec) }
            val err = withContext(Dispatchers.IO) {
                if (tile) EntryShortcuts.addTile(ctx, spec, icon)
                else EntryShortcuts.pinToHome(ctx, spec, icon)
            }
            toast(
                err ?: if (tile) "已请求添加磁贴，确认即可"
                else "已请求添加到桌面，确认即可"
            )
        }
    }

    val fav = favs.isFav(entry.id)

    /**
     * 复制。
     * @param asShell true = 复制成等价的 Shell / adb 命令（带前缀）；false = 只复制内容本身
     *                （scheme、原始写法、Intent 字段），不加任何前缀，贴到别处就能直接用
     */
    fun copy(asShell: Boolean) {
        val raw = if (asShell) {
            CommandRenderer.toAdb(entry, values).ifBlank { text }
        } else {
            CommandRenderer.contentText(entry, values, variantIndex).ifBlank { text }
        }
        // 只有「当命令用」的文本才加前缀（sudo / termux 之类），原始内容不加
        val out = if (asShell) CopyPrefixes.render(settings.copyPrefixItem, raw) else raw
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(if (asShell) "命令" else "内容", out))
        // Toast 把复制到的内容回显出来：一眼能确认复制的是什么
        val first = out.lineSequence().firstOrNull().orEmpty().trim()
        val preview = when {
            first.isEmpty() -> ""
            first.length > 42 -> first.take(42) + "…"
            else -> first
        }
        val head = if (asShell) "已复制命令" else "已复制内容"
        Toast.makeText(
            ctx,
            if (preview.isEmpty()) head else "$head　$preview",
            Toast.LENGTH_SHORT
        ).show()
        Store.recordRecent(entry.id)
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            title = entry.title,
            onBack = onBack,
            actions = {
                Box {
                    IconBtn("⋯") { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("复制为 SMD 片段", fontSize = TypeScale.body) },
                            onClick = {
                                menuOpen = false
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("SMD", SmdWriter.entry(entry)))
                                Toast.makeText(ctx, "已复制 SMD 片段，可直接贴进订阅源", Toast.LENGTH_SHORT).show()
                                Store.recordRecent(entry.id)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("复制标题", fontSize = TypeScale.body) },
                            onClick = {
                                menuOpen = false
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("标题", entry.title))
                                Toast.makeText(ctx, "已复制标题", Toast.LENGTH_SHORT).show()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("编辑内容", fontSize = TypeScale.body) },
                            onClick = {
                                menuOpen = false
                                onOpen(Page.Editor(entry.id, null))
                            }
                        )
                    }
                }
                IconBtn(if (fav) "★" else "☆") { Store.toggleFavSmart(entry) }
            }
        )

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = Space.page, end = Space.page, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MutedBadge(typeLabel(entry.type))
                    Spacer(Modifier.width(5.dp))
                    if (Store.isLocal(entry.id)) {
                        MutedBadge("本地")
                        Spacer(Modifier.width(5.dp))
                    }
                    RiskBadge(entry.risk)
                    if (entry.need != Need.NONE) {
                        Spacer(Modifier.width(5.dp))
                        MutedBadge(entry.need.label)
                    }
                    if (entry.categoryId.isNotBlank()) {
                        Spacer(Modifier.width(5.dp))
                        MutedBadge(entry.categoryId)
                    }
                }
            }

            if (entry.risk == Risk.DANGER) {
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(Tones.dangerBg)
                            .padding(horizontal = 11.dp, vertical = 9.dp)
                    ) {
                        Text(
                            "⚠ 高风险操作。执行前请确认命令内容确实符合预期，误操作可能造成数据丢失或系统异常。",
                            fontSize = TypeScale.small,
                            color = Tones.danger,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            if (entry.variants.isNotEmpty()) {
                item { SectionLabel("变体") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        FilterChip("默认", variantIndex == -1) { variantIndex = -1 }
                        entry.variants.forEachIndexed { i, v ->
                            FilterChip(v.name, variantIndex == i) { variantIndex = i }
                        }
                    }
                }
            }

            item {
                if (entry.type.hasBody || entry.type == EntryType.URLSCHEME) {
                    SectionLabel(if (entry.type == EntryType.SCRIPT) "命令（脚本）" else "命令")
                } else {
                    SectionLabel("等价 adb 命令")
                }
            }

            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.md))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onOpen(Page.Editor(entry.id)) }
                        .padding(12.dp)
                ) {
                    Column {
                        Text(
                            text.ifBlank { "（无内容）" },
                            fontFamily = FontFamily.Monospace,
                            fontSize = TypeScale.codeLarge,
                            lineHeight = 19.sp,
                            color = Tones.codeFg
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "点击编辑",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.weight(1f))
                            Text("${text.lines().size} 行 · ${text.length} 字符", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }

            val spec = entry.intent
            if (!entry.type.hasBody && spec != null) {
                item { SectionLabel("Intent 字段") }
                item { IntentFieldTable(spec) }
                // data 里带 query 的（content:// 带 id、https:// 带参数）同样拆成一行一个参数
                if (spec.data.contains('?')) {
                    item {
                        val dps = remember(spec.data) { SchemeParse.parse(spec.data) }
                        if (dps.params.isNotEmpty()) {
                            Column {
                                SectionLabel("data 参数（${dps.params.size} 个）")
                                SchemeSummary(dps)
                                SchemeParamList(dps.params) { v ->
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("参数值", v))
                                    toast("已复制　" + v.take(24).replace("\n", " "))
                                }
                            }
                        }
                    }
                }
            }

            if (entry.params.isNotEmpty()) {
                item { SectionLabel("参数") }
                entry.params.forEach { p ->
                    item {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(p.label, fontSize = TypeScale.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(9.dp))
                                BasicTextField(
                                    value = values[p.key] ?: "",
                                    onValueChange = { values = values + (p.key to it) },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                if ((values[p.key] ?: "").isNotEmpty()) {
                                    AppIcon(
                                        "✕",
                                        size = IconSize.inline,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.clickable { values = values + (p.key to "") }.padding(4.dp)
                                    )
                                }
                            }
                            if (p.note.isNotBlank()) {
                                Text(
                                    p.note,
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 15.sp,
                                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (entry.example.isNotBlank()) {
                item { SectionLabel("示例") }
                item { CodeBlock(entry.example, fontSize = 11) }
            }

            if (entry.desc.isNotBlank()) {
                item { SectionLabel("说明") }
                item {
                    Text(
                        entry.desc,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // url scheme：把 ?a=1&b=2 拆成一行一个参数，可展开看全文、可一键解码/编码
            if (entry.type == EntryType.URLSCHEME) {
                item {
                    val parts = remember(text) { SchemeParse.parse(text) }
                    if (parts.params.isNotEmpty()) {
                        Column {
                            SectionLabel("参数（${parts.params.size} 个）")
                            SchemeSummary(parts)
                            SchemeParamList(parts.params) { v ->
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("参数值", v))
                                toast("已复制　" + v.take(24).replace("\n", " "))
                            }
                        }
                    }
                }
            }

            if (entry.origin.isNotBlank()) {
                item { SectionLabel("原始写法") }
                item { CodeBlock(entry.origin, fontSize = 11) }
            }

            // 执行命令：复制一条能直接跑这个条目的 scheme（原先进「点 id 复制」的位置）
            item {
                val runCmd = DeepLink.runCommand(entry.id)
                Column {
                    SectionLabel("执行命令 · 点按复制")
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.sm))
                            .background(Tones.codeBg)
                            .clickable {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("执行命令", runCmd))
                                Toast.makeText(ctx, "已复制　$runCmd", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            runCmd,
                            fontFamily = com.xbta.shellstore.ui.theme.LocalCodeFont.current,
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item {
                val src = Store.sourceOf(entry.sourceId)
                val meta = src?.name ?: "内置命令集"
                val ver = Store.sourceVersion.collectAsState().value
                Text(
                    "来源　$meta" + (if (ver.isNotBlank() && src?.type == com.xbta.shellstore.core.SourceType.BUILTIN) " · v$ver" else ""),
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }

        // 底部操作栏：能执行的给「执行」，能触发的给「打开 / 发送 / 启动」，其余只有复制
        val runnable = entry.type == EntryType.SHELL || entry.type == EntryType.SCRIPT
        val triggerable = IntentLauncher.canTrigger(entry)
        // 命令类只有一个「内容」（就是命令本身）；其它类型要区分「复制内容」还是「复制为 Shell」
        fun onCopyClick() {
            if (runnable) copy(true) else copyChooser = true
        }
        val primary = MaterialTheme.colorScheme.primary
        val onPrimary = MaterialTheme.colorScheme.onPrimary
        val variant = MaterialTheme.colorScheme.surfaceVariant
        val onVariant = MaterialTheme.colorScheme.onSurfaceVariant


        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = Space.page, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
        // 第一行：主操作 + 复制 + 收藏（大小与位置保持原样）
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            if (runnable) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(if (running) variant else primary)
                        .clickable(enabled = !running) {
                            executedCmd = text
                            scope.launch {
                                running = true
                                val r = withContext(Dispatchers.IO) {
                                    ShellExec.runProfiles(
                                        ctx, text, Store.runProfilesFor(entry.id),
                                        entryId = entry.id, title = entry.title
                                    )
                                }
                                running = false
                                execResult = r
                                Store.recordRecent(entry.id)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (running) "执行中…" else "执行",
                        fontSize = TypeScale.body,
                        fontWeight = FontWeight.Bold,
                        color = if (running) onVariant else onPrimary
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(variant)
                        .clickable { onCopyClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("复制", fontSize = TypeScale.body, fontWeight = FontWeight.Bold, color = onVariant)
                }
            } else if (triggerable) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(primary)
                        .clickable {
                            val err = IntentLauncher.trigger(ctx, entry, values)
                            if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
                            else {
                                Toast.makeText(ctx, "${IntentLauncher.actionLabel(entry)}成功", Toast.LENGTH_SHORT).show()
                                Store.recordRecent(entry.id)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        IntentLauncher.actionLabel(entry),
                        fontSize = TypeScale.body,
                        fontWeight = FontWeight.Bold,
                        color = onPrimary
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(variant)
                        .clickable { onCopyClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("复制", fontSize = TypeScale.body, fontWeight = FontWeight.Bold, color = onVariant)
                }
            } else {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(primary)
                        .clickable { onOpen(Page.Editor(entry.id)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "编辑",
                        fontSize = TypeScale.body,
                        fontWeight = FontWeight.Bold,
                        color = onPrimary
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .background(variant)
                        .clickable { onCopyClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("复制", fontSize = TypeScale.body, fontWeight = FontWeight.Bold, color = onVariant)
                }
            }
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(variant)
                    .clickable { Store.toggleFavSmart(entry) },
                contentAlignment = Alignment.Center
            ) {
                AppIcon(
                    if (fav) "★" else "☆",
                    size = IconSize.action,
                    color = if (fav) androidx.compose.ui.graphics.Color(0xFFF2A93B) else onVariant
                )
            }
        }

            // 第二行：5 个扩展能力，全部摆在明面（不进菜单）
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ActionChip(
                    glyph = "⚡",
                    label = "执行方式",
                    onClick = { pickRun = true },
                    tint = if (shizukuReady) primary else null
                )
                ActionChip(glyph = "⇩", label = "导出APK", onClick = { actionMode = MODE_APK }, enabled = !exporting)
                ActionChip(glyph = "⌂", label = "桌面", onClick = { actionMode = MODE_SHORTCUT })
                ActionChip(glyph = "▣", label = "磁贴", onClick = { actionMode = MODE_TILE })
            }
        }
    }

    if (actionMode.isNotEmpty()) {
        val defType = exportType()
        val def = exportDefaults(defType)
        val mode = actionMode
        ExportApkDialog(
            defaultTitle = entry.title,
            defaultType = defType,
            defaultValue = def.value,
            defaultAction = def.action,
            defaultComponent = def.component,
            defaultData = def.data,
            defaultExtras = def.extras,
            // shell 类型必须有身份；其余类型默认不勾选（直接调 Intent）
            defaultExec = if (defType == ExportSpec.TYPE_SHELL) ExportSpec.EXEC_SHELL else "",
            onDismiss = { actionMode = "" },
            onConfirm = { spec ->
                actionMode = ""
                when (mode) {
                    MODE_SHORTCUT -> pinOut(spec, tile = false)
                    MODE_TILE -> pinOut(spec, tile = true)
                    else -> exportApk(spec)
                }
            },
            mode = mode
        )
    }

    // 非命令类条目点「复制」：先选清楚要复制的是内容还是命令
    if (pickRun) {
        val profiles = Store.runProfilesFor(entry.id)
        AlertDialog(
            onDismissRequest = { pickRun = false },
            title = { Text("用哪种方式执行", fontSize = TypeScale.body) },
            text = {
                Column {
                    if (profiles.isEmpty()) {
                        Text(
                            "没有可用的执行方式，去「设置 › 运行方式」里启用。",
                            fontSize = TypeScale.small
                        )
                    }
                    profiles.forEach { p ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.md))
                                .clickable {
                                    pickRun = false
                                    runWith(p)
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = TypeScale.small, fontWeight = FontWeight.Medium)
                                Text(
                                    p.templateOrPlain,
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1
                                )
                            }
                            Text(p.host.label, fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickRun = false }) { Text("取消") } }
        )
    }

    if (copyChooser) {
        val content = CommandRenderer.contentText(entry, values, variantIndex)
        val shellCmd = CommandRenderer.toAdb(entry, values)
        AlertDialog(
            onDismissRequest = { copyChooser = false },
            title = { Text("复制方式", fontSize = TypeScale.body) },
            text = {
                Column {
                    CopyOption(
                        title = "复制内容",
                        fallback = "原始写法，贴到别处直接能用",
                        preview = content
                    ) {
                        copyChooser = false
                        copy(false)
                    }
                    Spacer(Modifier.height(12.dp))
                    CopyOption(
                        title = "复制为 Shell",
                        fallback = "等价 adb 命令，可在终端 / Shizuku 里跑",
                        preview = shellCmd
                    ) {
                        copyChooser = false
                        copy(true)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { copyChooser = false }) { Text("取消") }
            }
        )
    }

    if (exporting || exportResult != null || exportError != null) {
        AlertDialog(
            onDismissRequest = {
                if (!exporting) {
                    exportResult = null; exportError = null
                    exportSavedTo = null; exportSaveErr = null
                }
            },
            title = {
                Text(
                    when {
                        exportError != null -> "导出失败"
                        exporting -> "正在生成 APK"
                        else -> "导出完成"
                    },
                    fontSize = TypeScale.body
                )
            },
            text = {
                when {
                    exporting -> Text(
                        "正在改写包名、写入命令并重新签名，几秒钟。",
                        fontSize = TypeScale.small
                    )
                    exportError != null -> Text(
                        "导出失败：$exportError\n\n" +
                            "详细堆栈已记到「我的 › 关于 › 崩溃日志」，需要我排查就复制过来。",
                        fontSize = TypeScale.small
                    )
                    else -> {
                        val res = exportResult!!
                        Column {
                            Text(
                                "已生成 ${res.file.name}\n包名 ${res.pkg}",
                                fontSize = TypeScale.small
                            )
                            if (exportSavedTo != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "已保存到：\n$exportSavedTo",
                                    fontSize = TypeScale.small,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (exportSaveErr != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "保存到目录失败：$exportSaveErr\n缓存里那份仍可安装或分享。",
                                    fontSize = TypeScale.small,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "装上就能用：点开图标直接执行，不需要 Shell 商店在后台。",
                                fontSize = TypeScale.small
                            )
                        }
                    }
                }
            },
            confirmButton = {
                when {
                    exporting -> TextButton(onClick = { }) { Text("请稍候") }
                    exportError != null -> TextButton(onClick = { exportError = null }) { Text("知道了") }
                    else -> TextButton(onClick = {
                        exportResult?.let { res ->
                            runCatching { ctx.startActivity(ApkExporter.installIntent(ctx, res.file)) }
                                .onFailure { toast("没有找到可用的安装器") }
                        }
                    }) { Text("安装") }
                }
            },
            dismissButton = if (!exporting && exportResult != null) {
                {
                    TextButton(onClick = {
                        exportResult?.let { res ->
                            runCatching { ctx.startActivity(ApkExporter.shareIntent(ctx, res.file, entry.title)) }
                                .onFailure { toast("分享失败") }
                        }
                    }) { Text("分享") }
                }
            } else null
        )
    }

    val r = execResult
    if (r != null) {
        ExecResultDialog(
            result = r,
            command = executedCmd.ifBlank { text },
            onCopy = {
                val text = listOf(r.out, r.err).filter { it.isNotBlank() }.joinToString("\n")
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("输出", text))
                // 输出通常很长：回显首行 + 总字数，比一句「已复制」有用
                val first = text.lineSequence().firstOrNull().orEmpty().trim()
                    .let { if (it.length > 30) it.take(30) + "…" else it }
                Toast.makeText(
                    ctx,
                    if (first.isEmpty()) "已复制输出" else "已复制输出　$first（共 ${text.length} 字）",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onOpenTermux = { ShellExec.openTermux(ctx) },
            onDismiss = { execResult = null }
        )
    }
}

/** 执行结果。输出可能很长，内部滚动，不撑破屏幕。 */
@Composable
internal fun ExecResultDialog(
    result: ShellExec.Result,
    command: String,
    onCopy: () -> Unit,
    onOpenTermux: () -> Unit,
    onDismiss: () -> Unit
) {
    val ok = result.ok
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(Radius.lg))
                .background(MaterialTheme.colorScheme.surface)
                .padding(Space.lg)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ok) "执行完成" else "执行失败",
                    fontSize = TypeScale.title,
                    fontWeight = FontWeight.Bold,
                    color = if (ok) Tones.safe else Tones.danger
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "通道 " + result.profileName.ifBlank { result.channel.label } + if (!ok) " · 返回码 ${result.code}" else "",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (result.note.isNotBlank()) {
                Spacer(Modifier.height(Space.sm))
                Text(
                    result.note,
                    fontSize = TypeScale.small,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (result.out.isNotBlank()) {
                Spacer(Modifier.height(Space.md))
                SectionLabel("标准输出")
                Spacer(Modifier.height(Space.xs))
                Box(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    CodeBlock(result.out, fontSize = 12)
                }
            }

            if (result.err.isNotBlank()) {
                Spacer(Modifier.height(Space.md))
                SectionLabel(if (result.out.isBlank()) "输出" else "错误输出")
                Spacer(Modifier.height(Space.xs))
                Box(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                    CodeBlock(result.err, fontSize = 12, background = Tones.dangerBg)
                }
            }

            if (result.out.isBlank() && result.err.isBlank() && result.note.isBlank()) {
                Spacer(Modifier.height(Space.md))
                Text("命令没有任何输出。", fontSize = TypeScale.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(Space.lg))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (!ok) {
                    Text(
                        "打开 Termux",
                        fontSize = TypeScale.body,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable { onOpenTermux() }
                            .padding(horizontal = Space.sm, vertical = Space.xs)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "复制输出",
                    fontSize = TypeScale.body,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable { onCopy() }
                        .padding(horizontal = Space.sm, vertical = Space.xs)
                )
                Text(
                    "关闭",
                    fontSize = TypeScale.body,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable { onDismiss() }
                        .padding(horizontal = Space.sm, vertical = Space.xs)
                )
            }
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = TypeScale.caption,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Space.md, start = Space.xs)
    )
}

@Composable
private fun IntentFieldTable(spec: IntentSpec) {
    val rows = buildList {
        add("action" to spec.action)
        add("component" to spec.component)
        add("data" to spec.data)
        add("mime" to spec.mime)
        add("package" to spec.packageName)
        add("category" to spec.categories.joinToString(", "))
        add("extras" to spec.extras.joinToString("\n") {
            "${it.key} (${it.type.name.lowercase()}) = ${it.value}"
        })
        add("flags" to spec.flags.joinToString(", "))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        rows.forEachIndexed { i, pair ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp)) {
                Text(
                    pair.first,
                    fontSize = TypeScale.small,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(72.dp)
                )
                Text(
                    pair.second.ifBlank { "—" },
                    fontSize = TypeScale.small,
                    fontFamily = FontFamily.Monospace,
                    color = if (pair.second.isBlank()) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.onSurface,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            if (i != rows.lastIndex) Divider()
        }
    }
}

/** 复制方式里的一行：标题 + 内容预览（预览为空时显示说明） */
@Composable
private fun CopyOption(
    title: String,
    fallback: String,
    preview: String,
    onClick: () -> Unit
) {
    val first = preview.lineSequence().firstOrNull().orEmpty().trim()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable { onClick() }
            .padding(vertical = 8.dp)
    ) {
        Text(
            title,
            fontSize = TypeScale.small,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(3.dp))
        Text(
            (if (first.isEmpty()) fallback else first).let {
                if (it.length > 80) it.take(80) + "…" else it
            },
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}
