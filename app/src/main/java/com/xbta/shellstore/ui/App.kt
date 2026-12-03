package com.xbta.shellstore.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xbta.shellstore.BuildConfig
import com.xbta.shellstore.core.Changelog
import com.xbta.shellstore.core.DeepLink
import com.xbta.shellstore.core.Entry
import com.xbta.shellstore.core.LegalText
import com.xbta.shellstore.data.DeepLinkBus
import com.xbta.shellstore.data.DeepLinkHandler
import com.xbta.shellstore.data.Net
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.data.UpdateCenter
import com.xbta.shellstore.data.ThemeMode
import com.xbta.shellstore.ui.theme.AppTheme
import com.xbta.shellstore.ui.theme.Dimen
import com.xbta.shellstore.ui.theme.IconSize
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.TypeScale
import com.xbta.shellstore.ui.theme.LocalCodeFont
import com.xbta.shellstore.ui.theme.resolveCodeFont
import com.xbta.shellstore.ui.theme.resolveUiFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LocalContext 可能被包在 ContextWrapper 里，直接 as? Activity 会拿到 null */
private fun findActivity(c: android.content.Context?): android.app.Activity? {
    var cur = c
    while (cur is android.content.ContextWrapper) {
        if (cur is android.app.Activity) return cur
        cur = cur.baseContext
    }
    return null
}

sealed interface Page {
    data object AllCats : Page
    data class CatList(val cat: String) : Page
    data class Detail(val entryId: String) : Page
    data class FavFolder(val folderId: String?) : Page
    data object TagView : Page
    data object AllFav : Page
    data object Recent : Page
    data object Settings : Page
    /** 界面与显示（设置里的二级页：主题 / 字号 / 缩放 / 列表样式 / 字体） */
    data object Appearance : Page
    /** 运行方式：宿主 + 命令模板，顺序即依次尝试顺序 */
    data object RunProfiles : Page
    /** 执行历史：跑过什么、结果如何 */
    data object History : Page
    /** 全局变量：{{name}} 跨条目引用 */
    data object Vars : Page
    /** 桌面小部件管理 */
    data object Widgets : Page
    data object Sources : Page
    data object Backup : Page
    data object Cloud : Page
    data object About : Page
    /** 历史更新日志（从关于页进去） */
    data object Changelog : Page
    data object Help : Page
    data object SourceHelp : Page
    /** shellstore:// 协议说明（内容由 DeepLink.ALL 生成） */
    data object SchemeHelp : Page
    /** 功能总览：一页看完 App 能做什么 */
    data object Features : Page
    data class Legal(val kind: String) : Page
    /** 组合（多步骤复合卡片）列表 */
    data object Combos : Page
    /** 组合编辑器：comboId 为空 = 新建 */
    data class ComboEditor(val comboId: String? = null, val kind: String? = null) : Page
    /** entryId 为空 = 新建；folderId 决定新条目落在哪个文件夹；draft 用于粘贴导入时预填 */
    data class Editor(
        val entryId: String? = null,
        val folderId: String? = null,
        val draft: Entry? = null
    ) : Page
}

@Composable
fun App() {
    val settings by Store.settings.collectAsState()
    val dark = when (settings.theme) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val uiFont = remember(settings.uiFont, settings.customFontPath) {
        resolveUiFont(settings.uiFont, settings.customFontPath)
    }
    val codeFont = remember(settings.codeFont, settings.customFontPath) {
        resolveCodeFont(settings.codeFont, settings.customFontPath)
    }
    CompositionLocalProvider(LocalCodeFont provides codeFont) {
        AppTheme(darkTheme = dark, fontFamily = uiFont) {
            val d = LocalDensity.current
            // 界面缩放作用在 density 上（dp 与 sp 一起变大）；字号只作用在 fontScale 上，
            // 两者独立，1.20 缩放 + 140% 字号 = 既有大控件也有大字号。
            CompositionLocalProvider(
                LocalDensity provides Density(
                    d.density * settings.uiScale,
                    d.fontScale * settings.fontScale
                )
            ) {
                // 导航内页面、首次协议页及协议详情统一消费安全区域。
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                ) {
                    Root()
                }
            }
        }
    }
}

@Composable
private fun Root() {
    val appSettings by Store.settings.collectAsState()
    val sourceList by Store.sources.collectAsState()
    val basicMode by Store.basicMode.collectAsState()

    // 协议门控：未同意（或条款升级）先进同意页，同意前不发生任何联网
    if (appSettings.agreedVersion < LegalText.LEGAL_VERSION && !basicMode) {
        AgreementScreen(
            onAgree = { Store.agreeLegal() },
            onDecline = { Store.declineLegal() }
        )
        return
    }
    // 老用户已有源，直接算作已初始化，不打扰
    LaunchedEffect(appSettings.onboarded, sourceList.size) {
        if (!appSettings.onboarded && sourceList.isNotEmpty()) {
            Store.updateSettings(Store.settings.value.copy(onboarded = true))
        }
    }
    // 首次启动不再拦路要用户点「启用官方源」：后台自动打开「小贝塔订阅源」并加默认项，
    // 失败（比如没网）就不置 onboarded，下次启动再试
    LaunchedEffect(Unit) {
        if (appSettings.onboarded || !Store.netAllowed) return@LaunchedEffect
        val err = withContext(Dispatchers.IO) { Store.bootstrapOnboarding() }
        if (err == null) {
            Store.updateSettings(Store.settings.value.copy(onboarded = true))
        }
    }

    // 云备份：数据一变就重新计时 30 秒，静默期内不再变更才真正上传。
    // collectLatest 会取消上一次的 delay，等价于防抖；上传本身用 NonCancellable 保护不被截断。
    LaunchedEffect(Unit) {
        var first = true
        combine(Store.settings, Store.favs, Store.sources, Store.recent) { s, f, src, r ->
            listOf(s.hashCode(), f.hashCode(), src.hashCode(), r.hashCode())
        }.collectLatest {
            if (first) {
                first = false
                return@collectLatest
            }
            delay(30_000)
            withContext(NonCancellable) { Store.autoBackup() }
        }
    }

    var tab by remember { mutableIntStateOf(0) }
    var stack by remember { mutableStateOf<List<Page>>(emptyList()) }
    val current = stack.lastOrNull()

    val ctx = LocalContext.current
    val upState by UpdateCenter.state.collectAsState()
    val srcDiffs by Store.pendingUpdates.collectAsState()
    val holder = rememberSaveableStateHolder()

    // 启动后静默检查：先看自身有没有新版本（下完再弹窗），再看订阅源有没有变化
    // 只有同意协议后才联网：检查更新 + 检查源变化
    LaunchedEffect(Unit) {
        if (!Store.netAllowed) return@LaunchedEffect
        // 用户关掉「启动时检查更新」就真的不查（以前这个开关只在设置页存了个值，没人读）
        if (!Store.settings.value.checkUpdateOnStart) return@LaunchedEffect
        delay(2000)
        val st = Store.settings.value
        // 移动网络下只检查、不自动下 9MB，交给顶部提示条由用户点
        val allow = !(st.wifiOnlyUpdate && !Net.isUnmetered(ctx))
        withContext(Dispatchers.IO) {
            UpdateCenter.checkAndDownload(ctx, BuildConfig.APP_VERSION, allow)
        }
    }
    LaunchedEffect(Unit) {
        if (!Store.netAllowed) return@LaunchedEffect
        delay(3500)
        withContext(Dispatchers.IO) { Store.checkSourceUpdates() }
    }

    fun push(p: Page) { stack = stack + p }
    fun pop() { if (stack.isNotEmpty()) stack = stack.dropLast(1) }

    // ---------------- 外部 deep link（shellstore://） ----------------
    // 导航类在这里直接改 tab 与页面栈；其余动作交给 DeepLinkHandler，结果用 Toast 回执。
    // singleTask + onNewIntent 保证 App 已在前台时链接作用在当前界面上。
    fun navForLink(c: DeepLink.Cmd): Pair<Int, List<Page>>? = when (c.name) {
        "shop" -> 0 to emptyList()
        "favorite" -> 1 to emptyList()
        "me" -> 2 to emptyList()
        "cats" -> 0 to listOf(Page.AllCats)
        "cat" -> c.s("name")?.takeIf { it.isNotBlank() }?.let { 0 to listOf(Page.CatList(it)) }
            ?: (0 to listOf(Page.AllCats))
        "tags" -> 0 to listOf(Page.TagView)
        "recent" -> 0 to listOf(Page.Recent)
        "favs" -> 1 to listOf(Page.AllFav)
        "folder" -> 1 to listOf(Page.FavFolder(c.id()))
        "entry" -> c.id()?.let { 0 to listOf(Page.Detail(it)) }
        "new" -> 0 to listOf(Page.Editor(null, c.id()))
        "edit" -> c.id()?.let { 0 to listOf(Page.Editor(it)) }
        "search" -> 0 to emptyList()
        "settings" -> 2 to listOf(Page.Settings)
        "appearance" -> 2 to listOf(Page.Settings, Page.Appearance)
        "runprofiles" -> 2 to listOf(Page.Settings, Page.RunProfiles)
        "history" -> 2 to listOf(Page.History)
        "vars" -> 2 to listOf(Page.Settings, Page.Vars)
        "widgets" -> 2 to listOf(Page.Widgets)
        "combos" -> 2 to listOf(Page.Combos)
        "combo" -> c.id()?.let { 2 to listOf(Page.Combos, Page.ComboEditor(it)) } ?: (2 to listOf(Page.Combos))
        "sources" -> 2 to listOf(Page.Sources)
        "backup" -> 2 to listOf(Page.Backup)
        "cloud" -> 2 to listOf(Page.Cloud)
        "about" -> 2 to listOf(Page.About)
        "changelog" -> 2 to listOf(Page.Changelog)
        "help" -> 2 to listOf(Page.Help)
        "sourcehelp" -> 2 to listOf(Page.SourceHelp)
        "schemehelp" -> 2 to listOf(Page.SchemeHelp)
        "legal" -> 2 to listOf(Page.Legal(c.s("kind") ?: "user"))
        else -> null
    }

    val linkEvent by DeepLinkBus.events.collectAsState()
    LaunchedEffect(linkEvent) {
        val ev = linkEvent ?: return@LaunchedEffect
        DeepLinkBus.consume(ev)
        val c = ev.cmd
        val nav = navForLink(c)
        if (nav != null) {
            tab = nav.first
            stack = nav.second
            // 搜索词要等 HomeScreen 组合后才吃得进搜索框，用 Store 中转一次
            if (c.name == "search") c.s("q")?.let { Store.requestSearch(it) }
            return@LaunchedEffect
        }
        val msg = runCatching { DeepLinkHandler.handle(ctx, c) }
            .getOrElse { "执行失败：${it.message.orEmpty().take(60)}" }
        if (!msg.isNullOrBlank()) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    // 「分享到 ShellStore」送进来的草稿：直接打开编辑器，标题类型可改
    val sharedDraft by Store.pendingDraft.collectAsState()
    LaunchedEffect(sharedDraft) {
        val d = sharedDraft ?: return@LaunchedEffect
        Store.consumeDraft()
        tab = 0
        stack = listOf(Page.Editor(null, null, d))
    }

    // 更新后首次打开：弹一次「本次更新内容」。
    // 首次安装（lastSeenVersionCode == 0）不弹，免得新用户一进来先看一屏更新说明；
    // 内容取自 assets/changelog.md 当前版本那一段，与「关于 › 更新日志」同源。
    var whatsNew by remember { mutableStateOf<Changelog.Version?>(null) }
    fun markVersionSeen() {
        Store.updateSettings(
            Store.settings.value.copy(lastSeenVersionCode = BuildConfig.APP_VERSION_CODE)
        )
    }
    LaunchedEffect(Unit) {
        val s = Store.settings.value
        val cur = BuildConfig.APP_VERSION_CODE
        // lastSeenVersionCode 为 0 有两种情况：
        //   · 老用户从旧版本升上来 —— 要弹本次更新内容；
        //   · 新装用户 —— 同意协议那一刻已把当前版本写进去了（Store.agreeLegal），走不到这里。
        if (s.lastSeenVersionCode < cur) {
            val md = runCatching {
                ctx.assets.open("changelog.md").bufferedReader().use { it.readText() }
            }.getOrNull()
            val first = md?.takeIf { it.isNotBlank() }?.let { Changelog.parse(it).firstOrNull() }
            if (first != null) whatsNew = first else markVersionSeen()
        }
    }

    // 返回：有子页面就退一层；已经在 Tab 根页时才走「再按一次退出」，
    // 避免误触直接关掉 App。内层页面自己的 BackHandler（搜索、多选、弹窗）
    // 在组合树里更靠内，会先于这里拿到事件。
    var backArmed by remember { mutableStateOf(false) }
    val backScope = rememberCoroutineScope()
    BackHandler {
        if (stack.isNotEmpty()) {
            pop()
            backArmed = false
        } else if (backArmed) {
            findActivity(ctx)?.finish()
        } else {
            backArmed = true
            Toast.makeText(ctx, "再按一次退出", Toast.LENGTH_SHORT).show()
            backScope.launch {
                delay(2000)
                backArmed = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val downloading = upState as? UpdateCenter.State.Downloading
        if (downloading != null) {
            DownloadBar(
                pct = downloading.pct,
                line = downloading.line,
                index = downloading.index,
                lines = downloading.lines,
                bytes = downloading.bytes,
                total = downloading.total
            )
        }
        // 移动网络下发现新版本：只提示，不自动耗流量
        val upAvail = upState as? UpdateCenter.State.Available
        if (upAvail != null && Store.netAllowed) {
            UpdateAvailableBar(
                tag = upAvail.info.version,
                onDownload = {
                    backScope.launch {
                        withContext(Dispatchers.IO) { UpdateCenter.downloadNow(ctx) }
                    }
                },
                onDismiss = { UpdateCenter.dismiss() }
            )
        }

        // 启动时自动更新下载失败：给一行可重试的提示，不弹窗打断
        val upFailed = upState as? UpdateCenter.State.Failed
        if (upFailed != null && Store.netAllowed) {
            UpdateFailBar(
                message = upFailed.message,
                onRetry = {
                    backScope.launch {
                        withContext(Dispatchers.IO) {
                            UpdateCenter.retry(ctx, BuildConfig.APP_VERSION)
                        }
                    }
                },
                onDismiss = { UpdateCenter.dismiss() }
            )
        }

        // 基础模式：不同意隐私政策时进入，联网全部关闭，这里给一条恢复入口
        if (basicMode) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable { Store.exitBasicMode() }
                    .padding(horizontal = Space.page, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "未同意隐私政策，联网功能已关闭",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "去同意 ›",
                    fontSize = TypeScale.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            // 记住每页的滚动位置与临时状态：从详情返回列表不会跳回顶部
            holder.SaveableStateProvider(current?.toString() ?: "tab$tab") {
            if (current == null) {
                when (tab) {
                    0 -> HomeScreen(onOpen = ::push)
                    1 -> FavScreen(onOpen = ::push)
                    else -> MeScreen(onOpen = ::push)
                }
            } else {
                when (val p = current) {
                    is Page.AllCats -> AllCatsScreen(onBack = ::pop, onOpenCat = { push(Page.CatList(it)) })
                    is Page.CatList -> CatListScreen(p.cat, onBack = ::pop, onOpen = ::push)
                    is Page.Detail -> DetailScreen(p.entryId, onBack = ::pop, onOpen = ::push)
                    is Page.FavFolder -> FavFolderScreen(p.folderId, onBack = ::pop, onOpen = ::push)
                    is Page.TagView -> TagScreen(onBack = ::pop, onOpen = ::push)
                    is Page.AllFav -> AllFavScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Recent -> RecentScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Settings -> SettingsScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Appearance -> AppearanceScreen(onBack = ::pop)
                    is Page.RunProfiles -> RunProfilesScreen(onBack = ::pop)
                    is Page.Combos -> CombosScreen(onBack = ::pop, onOpen = ::push)
                    is Page.ComboEditor -> ComboEditorScreen(p.comboId, p.kind, onBack = ::pop, onSaved = ::pop)
                    is Page.History -> HistoryScreen(onBack = ::pop, onOpenEntry = { push(Page.Detail(it)) })
                    is Page.Vars -> VarsScreen(onBack = ::pop)
                    is Page.Widgets -> WidgetsScreen(onBack = ::pop)
                    is Page.Sources -> SourcesScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Backup -> BackupScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Cloud -> CloudBackupScreen(onBack = ::pop)
                    is Page.About -> AboutScreen(onBack = ::pop, onOpen = ::push)
                    is Page.Changelog -> ChangelogScreen(onBack = ::pop)
                    is Page.Help -> HelpScreen(onBack = ::pop)
                    is Page.SourceHelp -> SourceHelpScreen(onBack = ::pop)
                    is Page.SchemeHelp -> SchemeHelpScreen(onBack = ::pop)
                    is Page.Features -> FeaturesScreen(onBack = ::pop)
                    is Page.Legal -> LegalScreen(p.kind, onBack = ::pop)
                    is Page.Editor -> EntryEditorScreen(
                        p.entryId, p.folderId, p.draft, onBack = ::pop,
                        onNewCombo = { kind -> push(Page.ComboEditor(null, kind)) }
                    )
                }
            }
            }
        }
        // 底部 tab 只在首页（三个 tab 的根页）显示。进了详情 / 分类 / 设置这类子页面就收起，
        // 整屏让给内容——子页面本身已有顶部返回，不需要再占一条底栏
        if (stack.isEmpty()) {
            TabBar(current = tab) {
                tab = it
                stack = emptyList()
            }
        }
    }

    // 本次更新内容
    whatsNew?.let { v ->
        WhatsNewDialog(
            version = v,
            onShowAll = {
                whatsNew = null
                markVersionSeen()
                push(Page.Changelog)
            },
            onShowFeatures = {
                whatsNew = null
                markVersionSeen()
                tab = 2
                stack = listOf(Page.Features)
            },
            onDismiss = {
                whatsNew = null
                markVersionSeen()
            }
        )
    }

    // 点星标后选文件夹（全局只此一处，各列表的星标都走 Store.toggleFavSmart）
    val favPickEntry by Store.favPicker.collectAsState()
    val favsData by Store.favs.collectAsState()
    favPickEntry?.let { e ->
        FavFolderPickerDialog(
            entry = e,
            favs = favsData,
            onPick = { folderId, dontAsk -> Store.pickFavFolder(e, folderId, dontAsk) },
            onDismiss = { Store.cancelFavPick() }
        )
    }

    // 启动检查的两个提示：先自身更新，再订阅源差异
    val st = upState
    if (st is UpdateCenter.State.Ready) {
        UpdateReadyDialog(
            tag = st.tag,
            currentVersion = BuildConfig.APP_VERSION,
            onInstall = {
                val err = UpdateCenter.install(ctx)
                if (err != null) {
                    // 校验不过/安装器唤不起来：留在 Failed 态，顶部条可以重试下载
                    android.widget.Toast.makeText(ctx, err, android.widget.Toast.LENGTH_LONG).show()
                } else {
                    UpdateCenter.dismiss()
                }
            },
            onLater = { UpdateCenter.dismiss() }
        )
    } else if (srcDiffs.isNotEmpty()) {
        SourceUpdateDialog(
            diffs = srcDiffs,
            onConfirm = { Store.applySourceUpdates() },
            onCancel = { Store.dismissSourceUpdates() }
        )
    }
}

@Composable
private fun TabBar(current: Int, onSelect: (Int) -> Unit) {
    // 浮动胶囊 dock：不贴边、带阴影，落到页面底色上，才有「浮起来」的层次。
    // 图标与标签共享中心轴，选中态用颜色和导航语义表达。
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimen.tabBar)
                .height(IntrinsicSize.Min)
                .shadow(10.dp, RoundedCornerShape(Radius.lg), clip = false)
                .clip(RoundedCornerShape(Radius.lg))
                .background(MaterialTheme.colorScheme.surface),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("▦" to "商店", "☆" to "收藏", "◍" to "我的").forEachIndexed { i, pair ->
                val on = i == current
                val fg = if (on) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f)
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(i) })
                        .padding(vertical = Space.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // 选中态只用颜色区分，不加托盘/胶囊底（避免看起来像一块椭圆阴影）
                    Box(
                        Modifier.widthIn(min = 58.dp).heightIn(min = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AppIcon(pair.first, size = IconSize.tab, color = fg)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        pair.second,
                        fontSize = TypeScale.small,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = fg
                    )
                }
            }
        }
    }
}
