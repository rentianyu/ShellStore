package com.xbta.shellstore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.xbta.shellstore.core.Entry
import com.xbta.shellstore.core.EntryType
import com.xbta.shellstore.core.Extra
import com.xbta.shellstore.core.ExtraType
import com.xbta.shellstore.core.IntentSpec
import com.xbta.shellstore.core.Need
import com.xbta.shellstore.core.Param
import com.xbta.shellstore.core.Risk
import com.xbta.shellstore.core.Variant
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.ui.theme.Radius
import com.xbta.shellstore.ui.theme.Space
import com.xbta.shellstore.ui.theme.Tones
import com.xbta.shellstore.ui.theme.TypeScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 新建 / 编辑一条命令。
 * entryId 非空 = 编辑收藏里的快照；为空 = 新建本地条目（直接进收藏）。
 */
@Composable
fun EntryEditorScreen(
    entryId: String? = null,
    folderId: String? = null,
    draft: Entry? = null,
    onBack: () -> Unit,
    /** 从「类型」里跳去新建组合卡片（组合不是条目，走独立编辑器） */
    onNewCombo: ((String) -> Unit)? = null
) {
    val existing = remember(entryId) { entryId?.let { Store.entryById(it) } }
    // draft 只用于预填（粘贴导入），不改变"这是新建"的语义
    val seed = existing ?: draft
    val isEditing = existing != null

    var type by remember { mutableStateOf(seed?.type ?: EntryType.SHELL) }
    var showComboPick by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf(seed?.title ?: "") }
    var desc by remember { mutableStateOf(seed?.desc ?: "") }
    var body by remember { mutableStateOf(seed?.body ?: "") }
    var risk by remember { mutableStateOf(seed?.risk ?: Risk.SAFE) }
    var need by remember { mutableStateOf(seed?.need ?: Need.NONE) }
    var tagText by remember { mutableStateOf(seed?.tags?.joinToString(" ") ?: "") }
    var example by remember { mutableStateOf(seed?.example ?: "") }
    var doc by remember { mutableStateOf(seed?.doc ?: "") }
    var adb by remember { mutableStateOf(seed?.adb ?: "") }
    var pinned by remember { mutableStateOf(seed?.pinned ?: false) }
    val variants = remember { mutableStateListOf<Variant>().apply { seed?.variants?.let { addAll(it) } } }

    val it0 = seed?.intent
    var action by remember { mutableStateOf(it0?.action ?: "") }
    var component by remember { mutableStateOf(it0?.component ?: "") }
    var pkg by remember { mutableStateOf(it0?.packageName ?: "") }
    var data by remember { mutableStateOf(it0?.data ?: "") }
    var mime by remember { mutableStateOf(it0?.mime ?: "") }
    var cats by remember { mutableStateOf(it0?.categories?.joinToString(" ") ?: "") }

    val params = remember { mutableStateListOf<Param>().apply { seed?.params?.let { addAll(it) } } }
    val extras = remember { mutableStateListOf<Extra>().apply { it0?.extras?.let { addAll(it) } } }

    var tip by remember { mutableStateOf<String?>(null) }

    fun build(): Entry {
        val base = seed ?: Entry(id = "", type = type, title = "")
        val intentSpec = if (type.hasBody) null else IntentSpec(
            action = action.trim(),
            data = data.trim(),
            mime = mime.trim(),
            component = component.trim(),
            packageName = pkg.trim(),
            categories = cats.split(' ', ',').map { it.trim() }.filter { it.isNotBlank() },
            extras = extras.filter { it.key.isNotBlank() },
            flags = it0?.flags ?: emptyList()
        )
        return base.copy(
            type = type,
            title = title.trim(),
            desc = desc.trim(),
            tags = tagText.split(' ', ',', '，').map { it.trim() }.filter { it.isNotBlank() },
            risk = risk,
            need = need,
            body = if (type.hasBody) body.trim() else "",
            params = params.filter { it.key.isNotBlank() }.map { it.copy(key = it.key.trim()) },
            example = example.trim(),
            doc = doc.trim(),
            adb = adb.trim(),
            pinned = pinned,
            variants = variants
                .filter { it.name.isNotBlank() && it.body.isNotBlank() }
                .map { it.copy(name = it.name.trim()) },
            intent = intentSpec
        )
    }

    val favs by Store.favs.collectAsState()
    val settings by Store.settings.collectAsState()
    // 条目级执行方式：空 = 跟随全局。只对命令类条目有意义
    var runPick by remember {
        mutableStateOf(entryId?.let { Store.settings.value.perEntryRun[it].orEmpty() } ?: emptyList())
    }
    val isEditedFav = entryId != null && favs.items.firstOrNull { it.entryId == entryId }?.edited == true
    val canRevert = isEditedFav && entryId != null && !Store.isLocal(entryId) && Store.isAlive(entryId)

    // ---------------- 自动保存 / 撤销 / 运行 ----------------

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 落库后的真实 id：新建时从 null 变成实际的本地条目 id
    var savedId by remember { mutableStateOf(entryId) }
    var savedAt by remember { mutableStateOf<String?>(null) }
    // 上次落盘时的表单指纹：等它和当前 stamp 不一致，就是「有改动待保存」
    var lastSavedStamp by remember { mutableStateOf<String?>(null) }
    // 撤销栈：每格是「一次改动之前」的快照
    val undoStack = remember { mutableStateListOf<Entry>() }
    // 撤销自己触发的那次落盘不压栈，否则撤销会把「撤销前的状态」又变成一步
    var suppressUndoOnce by remember { mutableStateOf(false) }
    val maxUndo = 30

    fun nowText(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())

    /** 当前表单值的指纹，用来判断这次重组是不是真的改了什么 */
    fun stampOf(): String = buildString {
        append(type.name).append('\u0001').append(title).append('\u0001').append(desc)
        append('\u0001').append(body).append('\u0001').append(risk.name).append('\u0001').append(need.name)
        append('\u0001').append(tagText).append('\u0001').append(example).append('\u0001').append(doc)
        append('\u0001').append(adb).append('\u0001').append(pinned)
        append('\u0001').append(action).append('\u0001').append(component).append('\u0001').append(pkg)
        append('\u0001').append(data).append('\u0001').append(mime).append('\u0001').append(cats)
        append('\u0001').append(runPick.joinToString(","))
        variants.forEach { append('\u0001').append(it.name).append('\u0002').append(it.body) }
        params.forEach {
            append('\u0001').append(it.key).append('\u0002').append(it.label)
                .append('\u0002').append(it.default).append('\u0002').append(it.note)
        }
        extras.forEach {
            append('\u0001').append(it.key).append('\u0002').append(it.type.name)
                .append('\u0002').append(it.value)
        }
    }

    val initialStamp = remember { stampOf() }
    val stamp = stampOf()

    /** 内容能不能落库：返回问题描述，null = 没问题 */
    fun problemOf(e: Entry): String? = when {
        e.title.isBlank() -> "标题不能为空"
        e.type.hasBody && e.body.isBlank() -> "命令内容不能为空"
        !e.type.hasBody && e.intent?.isActionable != true -> "Intent 至少要填 Action 或 Component"
        else -> null
    }

    /** 把一份快照填回所有输入框（撤销用） */
    fun applyEntry(e: Entry) {
        type = e.type
        title = e.title
        desc = e.desc
        body = e.body
        risk = e.risk
        need = e.need
        tagText = e.tags.joinToString(" ")
        example = e.example
        doc = e.doc
        adb = e.adb
        pinned = e.pinned
        variants.clear()
        variants.addAll(e.variants)
        params.clear()
        params.addAll(e.params)
        val spec = e.intent
        if (spec != null) {
            action = spec.action
            component = spec.component
            pkg = spec.packageName
            data = spec.data
            mime = spec.mime
            cats = spec.categories.joinToString(" ")
            extras.clear()
            extras.addAll(spec.extras)
        } else {
            action = ""
            component = ""
            pkg = ""
            data = ""
            mime = ""
            cats = ""
            extras.clear()
        }
    }

    /** 立即落盘，返回条目 id；内容不完整返回 null（不落盘） */
    fun persistNow(e: Entry): String? {
        if (problemOf(e) != null) return null
        val prev = savedId?.let { Store.entryById(it) }
        val id = if (savedId != null) {
            val cur = savedId!!
            // 未收藏过的源条目：先收藏再写快照，这样改动才留得住（与原来的保存逻辑一致）
            if (!Store.isFav(cur)) Store.addFav(e, folderId)
            Store.updateFavEntry(cur, e)
            cur
        } else {
            Store.addLocalEntry(e, folderId)
        }
        if (id.isBlank()) return null
        Store.setEntryRunProfiles(id, runPick)
        savedId = id
        savedAt = nowText()
        lastSavedStamp = stampOf()
        if (!suppressUndoOnce && prev != null && prev != e) {
            undoStack.add(prev)
            while (undoStack.size > maxUndo) undoStack.removeAt(0)
        }
        suppressUndoOnce = false
        return id
    }

    /** 防抖后的自动保存：内容不完整就安静地等着，不打扰用户 */
    fun autoSave() {
        val e = build()
        if (problemOf(e) != null) return
        persistNow(e)
    }

    /** 撤销一步：把上一份快照填回表单，并立刻落盘 */
    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        applyEntry(prev)
        suppressUndoOnce = true
        persistNow(build())
    }

    /** 运行：先落盘（跑的就是当前内容），再按类型执行 */
    fun runNow() {
        val e = build()
        val problem = problemOf(e)
        if (problem != null) {
            tip = "$problem，补完再运行"
            return
        }
        val id = persistNow(e)
        if (id == null) {
            tip = "保存失败，暂时无法运行"
            return
        }
        scope.launch {
            val msg = withContext(Dispatchers.IO) { EntryRunner.run(ctx, id, e.body) }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    /** 完成 = 立即保存并返回（自动保存已存过，这里兜住最后 0.9 秒内的输入） */
    fun save() {
        val e = build()
        val problem = problemOf(e)
        if (problem != null) {
            tip = problem
            return
        }
        persistNow(e)
        onBack()
    }

    // 改动停下 0.9 秒后自动落盘；进页面时的初始值不算改动
    LaunchedEffect(stamp) {
        if (stamp == initialStamp) return@LaunchedEffect
        delay(900)
        autoSave()
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            title = if (isEditing) "编辑" else "新建",
            onBack = onBack,
            actions = {
                // 撤销：没有可回退的步骤时置灰（本地新建的第一笔改动之前没有快照）
                Text(
                    "撤销",
                    fontSize = TypeScale.small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (undoStack.isEmpty()) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(enabled = undoStack.isNotEmpty()) { undo() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
                // 运行：先落盘再执行，跑的一定是当前编辑中的内容
                Row(
                    Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable { runNow() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon("▶", size = 13.dp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        "运行",
                        fontSize = TypeScale.small,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    "完成",
                    fontSize = TypeScale.small,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable { save() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        )

        // 自动保存状态条：让「改了就存」看得见
        val readyToSave = problemOf(build()) == null
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.page, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                when {
                    !readyToSave && savedAt == null -> "填完标题与命令后自动保存"
                    !readyToSave -> "内容还不完整，先不保存 · 上次 $savedAt"
                    savedAt == null -> "改动会自动保存，无需手动保存"
                    lastSavedStamp == stamp -> "已自动保存 · $savedAt"
                    else -> "有改动待保存…"
                },
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.weight(1f))
            if (undoStack.isNotEmpty()) {
                Text(
                    "可撤销 ${undoStack.size} 步",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
        ) {
            // 编辑源里尚未收藏的条目时，说明保存会落到收藏
            if (isEditing && entryId != null && favs.items.none { it.entryId == entryId }) {
                Text(
                    "这条还没收藏，保存后会加入收藏（改动只影响你的副本，不改源）",
                    fontSize = TypeScale.caption,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = Space.sm)
                )
            }

            // ---------- 类型 ----------
            GroupTitle("类型")
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EntryType.entries.forEach { t ->
                    FilterChip(typeLabel(t), type == t) { type = t }
                }
                if (onNewCombo != null) {
                    FilterChip("组合…", false) { showComboPick = true }
                }
            }

            // ---------- 基本信息 ----------
            GroupTitle("基本信息")
            GroupCard {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Field("标题", title, { title = it }, "给这条命令起个名")
                    Field("描述", desc, { desc = it }, "一句话说明它做什么（可留空）")
                }
            }

            // ---------- 内容 ----------
            GroupTitle(if (type.hasBody) "命令内容" else "Intent")
            GroupCard {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (type.hasBody) {
                        Field(
                            if (type == EntryType.URLSCHEME) "URL" else "命令",
                            body, { body = it },
                            if (type == EntryType.URLSCHEME) "scheme://host/path?k=v"
                            else "am start -n ...  或  su -c '...'",
                            mono = true, minLines = 4
                        )
                        Text(
                            "不要写开头的 adb shell，App 会自动补",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                        if (type == EntryType.URLSCHEME) {
                            UrlParamEditor(body = body, onBodyChange = { body = it })
                        }
                    } else {
                        Field("Action", action, { action = it }, "android.intent.action.VIEW")
                        Field("Component", component, { component = it }, "包名/类名")
                        Field("Package", pkg, { pkg = it }, "com.example.app")
                        Field("Data", data, { data = it }, "https://… 或 content://…")
                        if (data.contains('?')) {
                            UrlParamEditor(body = data, onBodyChange = { data = it })
                        }
                        Field("MIME", mime, { mime = it }, "text/plain")
                        Field("Category", cats, { cats = it }, "用空格分隔，如 HOME DEFAULT")

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Extras", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            Text(
                                "+ 添加",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .clickable { extras.add(Extra("", ExtraType.STRING, "")) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                        if (extras.isEmpty()) {
                            Text(
                                "广播参数，一般不用填",
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        extras.forEachIndexed { i, item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    Field("", item.key, { extras[i] = item.copy(key = it) }, "key")
                                }
                                Spacer(Modifier.width(4.dp))
                                Box(Modifier.width(84.dp)) {
                                    Text(
                                        item.type.name,
                                        fontSize = TypeScale.caption,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(Radius.sm))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .clickable {
                                                val all = ExtraType.entries
                                                extras[i] = item.copy(type = all[(all.indexOf(item.type) + 1) % all.size])
                                            }
                                            .padding(horizontal = 6.dp, vertical = 8.dp)
                                    )
                                }
                                Spacer(Modifier.width(4.dp))
                                Box(Modifier.weight(1.2f)) {
                                    Field("", item.value, { extras[i] = item.copy(value = it) }, "值")
                                }
                                AppIcon(
                                    "✕", size = 18.dp,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier
                                        .clickable { extras.removeAt(i) }
                                        .padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 参数 ----------
            GroupTitle("参数")
            GroupCard {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (params.isEmpty()) {
                        Text(
                            "有参数的命令可以在这里定义变量，执行时自动弹出输入框",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    params.forEachIndexed { i, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Field("", p.key, { params[i] = p.copy(key = it) }, "变量名")
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(Modifier.weight(1f)) {
                                Field("", p.label, { params[i] = p.copy(label = it) }, "显示名")
                            }
                            AppIcon(
                                "✕", size = 18.dp,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier
                                    .clickable { params.removeAt(i) }
                                    .padding(8.dp)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Field("", p.default, { params[i] = p.copy(default = it) }, "默认值")
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(Modifier.weight(1.4f)) {
                                Field("", p.note, { params[i] = p.copy(note = it) }, "说明（可留空）")
                            }
                        }
                    }
                    Text(
                        "+ 添加参数",
                        fontSize = TypeScale.small,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.sm))
                            .clickable { params.add(Param("", "", "", "")) }
                            .padding(vertical = 6.dp, horizontal = 2.dp)
                    )
                }
            }

            // ---------- 属性 ----------
            GroupTitle("属性")
            GroupCard {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text("风险", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Risk.entries.forEach { r ->
                            FilterChip(r.label, risk == r) { risk = r }
                        }
                    }
                    Text("运行条件", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Need.entries.forEach { n ->
                            FilterChip(n.label, need == n) { need = n }
                        }
                    }
                    Field("标签", tagText, { tagText = it }, "空格分隔，如 网络 调试")
                }
            }

            // ---------- 执行方式（仅命令类） ----------
            if (type == EntryType.SHELL || type == EntryType.SCRIPT) {
                GroupTitle("执行方式")
                GroupCard {
                    Column(Modifier.padding(Space.md)) {
                        Text(
                            "不勾 = 用全局启用的全部方式；勾了只在这几项里按全局顺序依次尝试",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.height(4.dp))
                        settings.runProfiles.forEach { p ->
                            val on = p.id in runPick
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(Radius.sm))
                                    .clickable {
                                        runPick = if (on) runPick - p.id else runPick + p.id
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(p.name, fontSize = TypeScale.small, modifier = Modifier.weight(1f))
                                Text(
                                    if (p.enabled) p.host.label else p.host.label + "（已关）",
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.outline
                                )
                                Spacer(Modifier.width(8.dp))
                                if (on) AppIcon("✓", size = 16.dp, color = MaterialTheme.colorScheme.primary)
                                else Spacer(Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // ---------- 更多 ----------
            GroupTitle("更多")
            GroupCard {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "置顶（详情页与列表优先展示）",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(if (pinned) "已置顶" else "未置顶", pinned) { pinned = !pinned }
                    }
                    Field("保真命令（可选）", adb, { adb = it }, "完整 adb shell … ，有就优先用它", mono = true)
                    Field("示例（可选）", example, { example = it }, "执行示例或用法举例", mono = true, minLines = 2)
                    Field("文档 / 说明（可选）", doc, { doc = it }, "补充说明、来源链接、注意事项", minLines = 3)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("变体（同一命令的多种写法）", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "+ 添加",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Radius.sm))
                                .clickable { variants.add(Variant("", "")) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    if (variants.isEmpty()) {
                        Text(
                            "比如「需要 root」「Termux 写法」，不填就只按上面的命令内容执行",
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    variants.forEachIndexed { i, v ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Field("", v.name, { variants[i] = v.copy(name = it) }, "变体名，如 root 版")
                            }
                            AppIcon(
                                "✕", size = 18.dp,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier
                                    .clickable { variants.removeAt(i) }
                                    .padding(8.dp)
                            )
                        }
                        Field("", v.body, { variants[i] = v.copy(body = it) }, "这条变体的完整命令", mono = true, minLines = 2)
                    }
                }
            }

            if (canRevert) {
                TextButton(
                    onClick = { Store.revertFavEntry(entryId!!); onBack() },
                    modifier = Modifier.padding(top = Space.xs)
                ) { Text("放弃改动，恢复源里的原始内容", fontSize = TypeScale.caption, color = Tones.danger) }
            }

            Spacer(Modifier.height(Space.lg))
        }
    }

    tip?.let { msg ->
        AlertDialog(
            onDismissRequest = { tip = null },
            text = { Text(msg, fontSize = TypeScale.body) },
            confirmButton = { TextButton(onClick = { tip = null }) { Text("好") } }
        )
    }

    if (showComboPick) {
        ComboKindDialog(
            onDismiss = { showComboPick = false },
            onPick = { k ->
                showComboPick = false
                onNewCombo?.invoke(k.id)
            }
        )
    }
}

// ---------------- 输入组件 ----------------

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "",
    mono: Boolean = false,
    minLines: Int = 1
) {
    Column {
        if (label.isNotBlank()) {
            Text(
                label,
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.sm))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 9.dp, vertical = 8.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = minLines == 1,
                minLines = minLines,
                textStyle = TextStyle(
                    fontSize = TypeScale.small,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                placeholder,
                                fontSize = TypeScale.small,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = if (minLines > 1) 2 else 1
                            )
                        }
                        inner()
                    }
                }
            )
        }
    }
}
