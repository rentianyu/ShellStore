package com.xbta.shellstore

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.xbta.shellstore.core.CommandRenderer
import com.xbta.shellstore.core.Entry
import com.xbta.shellstore.core.EntryType
import com.xbta.shellstore.core.WebFetch
import com.xbta.shellstore.core.ComboPlan
import com.xbta.shellstore.data.MdRender
import com.xbta.shellstore.data.Store
import com.xbta.shellstore.data.WidgetResults
import com.xbta.shellstore.ui.EntryRunner

/**
 * 桌面小部件的统一实现。
 *
 * 同一套「显示 + 双击刷新」逻辑注册成 4 个尺寸（2×1 / 2×2 / 4×2 / 4×4），
 * 单击无反应（防误触），双击才执行命令 / 重新抓取网址并把结果写回格子，
 * 用户在系统的「小组件」列表里可以直接挑尺寸，不必依赖 launcher 支持自由拉伸。
 * 内容按实际格子尺寸自适应（[ShellWidgets.build] 里按 options 定行数与字号）。
 *
 * 绑定关系与执行结果都按 widgetId 存，跟尺寸无关，所以换尺寸不用重新绑。
 */
open class ShellWidgetBase : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { ShellWidgets.update(ctx, it) }
    }

    /** launcher 里拉伸/缩小格子后重排内容 */
    override fun onAppWidgetOptionsChanged(
        ctx: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(ctx, mgr, id, newOptions)
        runCatching { mgr.updateAppWidget(id, ShellWidgets.build(ctx, id)) }
    }

    /** 小部件被删掉时，顺手把绑定与上次结果清掉，避免设置里堆无用项 */
    override fun onDeleted(ctx: Context, ids: IntArray) {
        super.onDeleted(ctx, ids)
        val cur = Store.settings.value.widgetEntries.toMutableMap()
        var changed = false
        ids.forEach { id ->
            if (cur.remove(id.toString()) != null) changed = true
            ShellWidgets.forgetTap(id)
            WidgetResults.clear(ctx, id)
        }
        if (changed) Store.updateSettings(Store.settings.value.copy(widgetEntries = cur))
    }

    /** 最后一个实例被移除 / 宿主撤销：把双击时间戳一并清掉 */
    override fun onDisabled(ctx: Context) {
        super.onDisabled(ctx)
        ShellWidgets.forgetAllTaps()
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        // 小部件点击：走广播在后台执行，不启动任何界面（用 Activity 会把 App 整个 task 拉到前台）
        if (intent.action == ShellWidgets.ACTION_RUN) {
            val id = intent.getIntExtra(ShellWidgets.EXTRA_WIDGET_ID, -1)
            val entryId = intent.getStringExtra(ShellWidgets.EXTRA_ENTRY_ID).orEmpty()
            if (id >= 0) ShellWidgets.runFromWidget(ctx, id, entryId, goAsync())
            return
        }
        super.onReceive(ctx, intent)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) ShellWidgets.updateAll(ctx)
    }
}

/**
 * 2×2 —— 历史组件名，**不能改名或删除**：桌面上已有的实例属于这个 ComponentName，
 * 删掉老用户的小部件就消失了。其余尺寸都是新增的类。
 */
class ShellWidgetProvider : ShellWidgetBase() {

    companion object {
        /** 全部尺寸的实例 id（不是只有 2×2） */
        fun ids(ctx: Context): IntArray = ShellWidgets.ids(ctx)

        fun update(ctx: Context, id: Int) {
            ShellWidgets.update(ctx, id)
        }

        fun updateAll(ctx: Context) {
            ShellWidgets.updateAll(ctx)
        }

        /** 执行完把结果写回这一格 */
        fun reportResult(ctx: Context, widgetId: Int, text: String) {
            ShellWidgets.reportResult(ctx, widgetId, text)
        }
    }
}

/** 2×1 长条 */
class ShellWidgetSmall : ShellWidgetBase()

/** 4×2 宽条 */
class ShellWidgetWide : ShellWidgetBase()

/** 4×4 大方块（命令/结果能铺开） */
class ShellWidgetLarge : ShellWidgetBase()

/**
 * 小部件的静态工具：跨 4 个尺寸找实例、构建 RemoteViews、回写结果。
 */
object ShellWidgets {

    /** 小部件点击 → 后台执行（广播，不启动界面） */
    const val ACTION_RUN = "com.xbta.shellstore.action.WIDGET_RUN"
    const val EXTRA_WIDGET_ID = "widget_id"
    const val EXTRA_ENTRY_ID = "entry_id"

    /**
     * 小部件里执行命令的超时上限。广播的 goAsync 窗口约 60 秒（超了系统会 ANR），
     * 取 20 秒留足余量；命令本身更久的话，让用户到 App 里点运行（那里不受限制）。
     */
    private const val WIDGET_TIMEOUT_SEC = 20L

    /** 正在执行的小部件 id：连点同一格不重复跑 */
    private val running = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()

    /**
     * 双击判定的时间窗。RemoteViews 没有双击事件（只有 onClick），
     * 只能靠两次广播的间隔自己数：第一次只记时间、什么都不做，窗口内的第二次才执行。
     *
     * 单击没有任何功能，所以窗口放宽没有误触代价 —— 两次无意点击也会当成「想刷新」，
     * 正是用户要的效果。1 秒覆盖绝大多数手动双击节奏。
     *
     * 2.39.1：1 秒 → 1.5 秒。原因：这里的判定是「只记最近一次点击」，手速慢于 1 秒
     * （尤其是拿不太稳、或 launcher 自己还有几百毫秒的点击延迟）时，第二击永远落在窗口外，
     * 时间戳被不断刷新，表现出来就是「怎么点都没反应」。反正单击无功能，放宽到 1.5 秒
     * 只是让慢手速也能触发，不会误触。
     */
    private const val DOUBLE_TAP_MS = 1500L

    /** widgetId → 上一次点击的时刻（elapsedRealtime）。单击不留任何痕迹，只记最近一次 */
    private val lastTap = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /**
     * 小部件被删掉时清掉它的时间戳。否则新加的格子可能复用同一个 id，
     * 第一次点击就会和旧时间戳凑成「双击」，凭空执行一次命令。
     */
    fun forgetTap(id: Int) {
        lastTap.remove(id)
    }

    /** host 撤销全部小部件时调用，整表清空 */
    fun forgetAllTaps() {
        lastTap.clear()
    }

    private fun isDoubleTap(id: Int): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val prev = lastTap[id]
        if (prev != null && now - prev in 0..DOUBLE_TAP_MS) {
            lastTap.remove(id)
            return true
        }
        lastTap[id] = now
        return false
    }

    /** 注册在 manifest 里的全部尺寸；新增尺寸时这里和 manifest 要一起加 */
    val CLASSES: List<Class<out AppWidgetProvider>> = listOf(
        ShellWidget_1x1::class.java,
        ShellWidget_1x2::class.java,
        ShellWidget_1x3::class.java,
        ShellWidget_1x4::class.java,
        ShellWidget_1x5::class.java,
        ShellWidget_1x6::class.java,
        ShellWidget_1x7::class.java,
        ShellWidgetSmall::class.java,
        ShellWidgetProvider::class.java,
        ShellWidget_2x3::class.java,
        ShellWidget_2x4::class.java,
        ShellWidget_2x5::class.java,
        ShellWidget_2x6::class.java,
        ShellWidget_2x7::class.java,
        ShellWidget_3x1::class.java,
        ShellWidget_3x2::class.java,
        ShellWidget_3x3::class.java,
        ShellWidget_3x4::class.java,
        ShellWidget_3x5::class.java,
        ShellWidget_3x6::class.java,
        ShellWidget_3x7::class.java,
        ShellWidget_4x1::class.java,
        ShellWidgetWide::class.java,
        ShellWidget_4x3::class.java,
        ShellWidgetLarge::class.java,
        ShellWidget_4x5::class.java,
        ShellWidget_4x6::class.java,
        ShellWidget_4x7::class.java,
        ShellWidget_5x1::class.java,
        ShellWidget_5x2::class.java,
        ShellWidget_5x3::class.java,
        ShellWidget_5x4::class.java,
        ShellWidget_5x5::class.java,
        ShellWidget_5x6::class.java,
        ShellWidget_5x7::class.java
    )

    private fun component(ctx: Context, cls: Class<out AppWidgetProvider>) = ComponentName(ctx, cls)

    fun idsOf(ctx: Context, cls: Class<out AppWidgetProvider>): IntArray =
        runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(component(ctx, cls)) ?: IntArray(0)
        }.getOrDefault(IntArray(0))

    /** 桌面上的全部小部件 id（4 个尺寸都算） */
    fun ids(ctx: Context): IntArray =
        CLASSES.flatMap { idsOf(ctx, it).toList() }.toIntArray()

    /** 该 id 属于哪个尺寸的 provider；找不到返回 null */
    fun ownerOf(ctx: Context, id: Int): Class<out AppWidgetProvider>? {
        // 35 个尺寸不能逐个 getAppWidgetIds（35 次 IPC），直接问系统这个 id 属于谁
        val provider = runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)?.provider
        }.getOrNull() ?: return null
        return CLASSES.firstOrNull { ComponentName(ctx, it) == provider }
    }

    fun update(ctx: Context, id: Int): Boolean = runCatching {
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.updateAppWidget(id, build(ctx, id))
        true
    }.getOrDefault(false)

    fun updateAll(ctx: Context) {
        ids(ctx).forEach { update(ctx, it) }
    }

    /**
     * 双击已触发：只在底部小字提示「正在执行…」，主内容一个字都不动
     * （跑完 reportResult → update → build，hint 自然回到隐藏）。
     */
    private fun markRunning(ctx: Context, id: Int) {
        runCatching {
            val v = build(ctx, id)
            v.setTextViewText(R.id.widget_hint, "正在执行…")
            v.setTextColor(R.id.widget_hint, COLOR_PREVIEW)
            v.setViewVisibility(R.id.widget_hint, View.VISIBLE)
            AppWidgetManager.getInstance(ctx).updateAppWidget(id, v)
        }
    }

    /**
     * 双击小部件后的后台执行：不弹界面、不打开 App、主内容也不动，
     * 只在底部小字提示正在执行，跑完才把输出一次性替换上去。
     *
     * @param pr goAsync 拿到的 PendingResult，跑完必须 finish，否则系统会一直等这条广播
     */
    fun runFromWidget(ctx: Context, id: Int, entryId: String, pr: BroadcastReceiver.PendingResult?) {
        val app = ctx.applicationContext
        fun release() = runCatching { pr?.finish() }

        // 只认「这一格确实绑了这条命令」，防止外部伪造同样的广播来触发执行
        val bound = runCatching {
            Store.init(app)
            Store.settings.value.widgetEntries[id.toString()].orEmpty()
        }.getOrDefault("")
        if (entryId.isBlank() || bound != entryId) {
            release()
            return
        }
        // 单击无反应；窗口内的第二次点击才算刷新
        if (!isDoubleTap(id)) {
            release()
            return
        }
        // 同一格连点：忽略后面的，避免并发跑同一命令
        if (running.putIfAbsent(id, true) != null) {
            release()
            return
        }
        // 主内容保持不动，只点亮底部小字（凯哥 2026-12-04）
        markRunning(app, id)
        Thread {
            try {
                if (entryId.startsWith("combo-")) {
                    // 组合卡片：按类型跑完整编排（开关推进一格 / 序列跑全步）
                    val r = Store.runComboBlocking(entryId)
                    reportResult(app, id, r.detail.ifBlank { r.toast })
                } else {
                    // 纯网址卡片：点击不是打开浏览器，而是抓回来按类型渲染
                    val s = Store.settings.value
                    val url = if (s.widgetShowResult && s.widgetFetchUrl) webUrlOf(Store.entryById(entryId)) else null
                    if (url != null) {
                        runUrl(app, id, url)
                    } else {
                        val out = EntryRunner.runOutcome(
                            app, entryId, "", emptyMap(), timeoutSec = WIDGET_TIMEOUT_SEC
                        )
                        reportResult(app, id, out.output.ifBlank { out.toast })
                    }
                }
            } catch (e: Throwable) {
                runCatching {
                    reportResult(app, id, "执行失败：" + (e.message ?: e.javaClass.simpleName))
                }
            } finally {
                running.remove(id)
                release()
            }
        }.apply { name = "widget-run-$id" }.start()
    }

    /**
     * 条目是不是「纯网址」：只有 http/https 单行网址才算，deep link（taobao:// 等）不抓。
     * shell / script 条目里如果只写了一行网址，也按网址抓取（当命令跑必然失败，抓内容才有意义）。
     */
    private fun webUrlOf(entry: Entry?): String? {
        if (entry == null) return null
        val t = entry.type
        if (t != EntryType.URLSCHEME && t != EntryType.SHELL && t != EntryType.SCRIPT) return null
        val text = runCatching {
            CommandRenderer.primaryText(entry, entry.params.associate { it.key to it.default }, -1)
        }.getOrElse { entry.body }
        return WebFetch.asFetchUrl(text)
    }

    /** 抓网址：图片写成位图文件，其它类型渲染成文本写回格子 */
    private fun runUrl(ctx: Context, id: Int, url: String) {
        val fr = WebFetch.fetch(url, maxBytes = 3 * 1024 * 1024)
        if (fr.ok && fr.kind == WebFetch.Kind.IMAGE && fr.image != null) {
            if (WidgetResults.putImage(ctx, id, fr.image)) {
                update(ctx, id)
            } else {
                reportResult(ctx, id, "抓取失败：图片解码不出来")
            }
            return
        }

        // Markdown（README 之类）：用 WebView 按 GitHub 风格渲染成图再显示。
        // 小部件是 RemoteViews 放不了 WebView，只能离屏截图；渲染失败就退回纯文本，绝不留空白。
        if (fr.ok && fr.kind == WebFetch.Kind.MARKDOWN) {
            val widthPx = contentWidthPx(ctx, id)
            val bmp = runCatching { MdRender.renderMarkdown(ctx, fr.text, widthPx) }.getOrNull()
            if (bmp != null) {
                val plain = runCatching { WebFetch.markdownToText(fr.text) }.getOrDefault(fr.text)
                val ok = WidgetResults.putRendered(ctx, id, bmp, plain)
                bmp.recycle()
                if (ok) {
                    update(ctx, id)
                    return
                }
            }
        }

        val text = when {
            fr.ok && fr.text.isNotBlank() -> fr.text
            fr.ok -> "（内容为空）"
            else -> "抓取失败：" + fr.error
        }
        reportResult(ctx, id, text)
    }

    /** 执行完把结果写回本次点击的那一格并刷新 */
    fun reportResult(ctx: Context, widgetId: Int, text: String) {
        if (widgetId < 0) return
        runCatching {
            WidgetResults.put(ctx, widgetId, text)
            update(ctx, widgetId)
        }
    }

    fun build(ctx: Context, id: Int): RemoteViews {
        val views = RemoteViews(ctx.packageName, R.layout.widget_shell)
        // 小部件可能在 Store 初始化之前被系统刷新，这里兜底一次
        runCatching { Store.init(ctx) }
        val settings = Store.settings.value
        val entryId = settings.widgetEntries[id.toString()].orEmpty()
        // 用 entryById：本地自建条目只存在收藏里，不在 Store.entries 里
        val entry = if (entryId.isBlank()) null else Store.entryById(entryId)
        // 组合卡片：没有 Entry，标题与状态直接从 Combo 取
        val combo = if (entryId.isBlank()) null else Store.comboById(entryId)

        // 字号缩放（setTextViewTextSize 是官方 API，随时可用）；圆角背景与内边距放到最后设置，
        // 见 build() 末尾的说明 —— 装饰性动作绝不能挡住内容。
        val fontScale = settings.widgetFontScale.coerceIn(0.7f, 1.6f)

        // ---- 结果：网址卡片抓到图片时显示图片，否则显示文本（先取出来：字号要按行数自适应）----
        val resText = if (settings.widgetShowResult && (entry != null || combo != null))
            WidgetResults.text(ctx, id) else null
        // 有图优先显示图（Markdown 渲染图会同时带一份文本，供 App 内查看）
        val hasImage = settings.widgetShowResult && (entry != null || combo != null) &&
            WidgetResults.hasImage(ctx, id)

        // ---- 尺寸自适应：格子实际大小由 launcher 通过 options 给出，换尺寸/拉伸后都会变 ----
        val opts = runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
        }.getOrNull()
        val h = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110) ?: 110
        val w = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110) ?: 110
        val tiny = h < 56
        // 列宽（dp）→ 像素：图片按这个宽度解码，正好铺满格子宽度
        // root 左右各 10dp padding，图片宽度按「内容区」算才是真正铺满列宽
        val density = ctx.resources.displayMetrics.density
        val widthPx = ((w - 20).coerceAtLeast(1) * density).toInt().coerceIn(120, 1600)
        // 小格子放不下 ListView，才解码缩略图；大格子直接用按列宽分段的长图列表
        val resBmp = if (hasImage && h < 100) WidgetResults.bitmapFor(ctx, id) else null

        // 字号：按宽度给基准，再按行数往下压 —— 内容越长字越小，一屏能塞下更多行
        val widthSp = when {
            tiny -> 12f
            w >= 250 -> 13f
            w >= 170 -> 12f
            else -> 11f
        }
        val lineCount = if (resText != null) resText.count { it == '\n' } + 1 else 0
        val lenSp = when {
            lineCount <= 12 -> 13f
            lineCount <= 24 -> 11f
            lineCount <= 40 -> 9.5f
            lineCount <= 70 -> 8.5f
            else -> 7.5f
        }
        val bodySp = (if (tiny) widthSp else minOf(widthSp, lenSp)) * fontScale
        views.setTextViewTextSize(R.id.widget_cmd, TypedValue.COMPLEX_UNIT_SP, bodySp)
        views.setViewVisibility(R.id.widget_img, View.GONE)
        views.setViewVisibility(R.id.widget_scroll, View.GONE)
        // 2×1 只有一行高，截断；其余靠格子高度自然裁切（文本没有滚动容器）
        if (tiny) views.setInt(R.id.widget_cmd, "setMaxLines", 1)

        // ---- 内容：只显示执行结果；没执行过 / 未绑定才给提示 ----
        when {
            entry == null && combo == null -> {
                views.setTextViewText(
                    R.id.widget_cmd,
                    if (entryId.isBlank()) "点这里选择命令" else "命令已失效，点这里重新选择"
                )
                views.setTextColor(R.id.widget_cmd, COLOR_PREVIEW)
                views.setTextViewText(R.id.widget_hint, "点击设置")
                views.setViewVisibility(R.id.widget_hint, View.VISIBLE)
            }

            hasImage && h >= 100 -> {
                // 长图：按列宽切段交给 ListView，桌面可直接上下滑动看全图
                views.setViewVisibility(R.id.widget_cmd, View.GONE)
                views.setViewVisibility(R.id.widget_img, View.GONE)
                views.setViewVisibility(R.id.widget_scroll, View.VISIBLE)
                val si = Intent(ctx, WidgetImageService::class.java).apply {
                    putExtra(WidgetImageFactory.EXTRA_WIDGET_ID, id)
                    putExtra(WidgetImageFactory.EXTRA_WIDTH_PX, widthPx)
                    // 每个格子/每次尺寸变化都要不同的 Intent，否则系统会复用同一个 adapter
                    data = Uri.parse("shellstore://widget-image/$id/$widthPx")
                }
                @Suppress("DEPRECATION")
                views.setRemoteAdapter(R.id.widget_scroll, si)
                AppWidgetManager.getInstance(ctx)
                    .notifyAppWidgetViewDataChanged(id, R.id.widget_scroll)
                views.setViewVisibility(R.id.widget_hint, View.GONE)
            }

            resBmp != null -> {
                // 小尺寸降级：铺满列宽的缩略图（仍走 Binder 安全区）
                views.setViewVisibility(R.id.widget_cmd, View.GONE)
                views.setViewVisibility(R.id.widget_img, View.VISIBLE)
                views.setImageViewBitmap(R.id.widget_img, resBmp)
                views.setViewVisibility(R.id.widget_hint, View.GONE)
            }

            resText != null -> {
                // 只显示结果：标题 / 命令 / 时间 / 提示一律不显示
                views.setTextViewText(R.id.widget_cmd, resText)
                val failed = resText.startsWith("执行失败") || resText.startsWith("条目已失效")
                views.setTextColor(R.id.widget_cmd, if (failed) COLOR_FAIL else COLOR_BODY)
                views.setViewVisibility(R.id.widget_hint, View.GONE)
            }

            combo != null -> {
                // 组合还没跑过：显示标题 + 当前处于哪一格
                val state = runCatching { ComboPlan.stateText(combo, Store.comboCursor(combo.id)) }
                    .getOrDefault("")
                views.setTextViewText(R.id.widget_cmd, combo.title + "\n" + state)
                views.setTextColor(R.id.widget_cmd, COLOR_PREVIEW)
                views.setTextViewText(R.id.widget_hint, "双击刷新")
                views.setViewVisibility(R.id.widget_hint, if (tiny) View.GONE else View.VISIBLE)
            }

            else -> {
                // 还没执行过：显示命令预览，让人先看清要跑什么。
                // 注意：上面第一个分支是复合条件，Kotlin 不会在此处把 entry 智能转换成非空，必须显式判空。
                val e = entry
                if (e == null) {
                    views.setTextViewText(R.id.widget_cmd, "命令已失效，点这里重新选择")
                } else {
                    val cmd = runCatching {
                        CommandRenderer.primaryText(e, e.params.associate { it.key to it.default }, -1)
                    }.getOrElse { e.body }
                    views.setTextViewText(R.id.widget_cmd, cmd.trim())
                }
                views.setTextColor(R.id.widget_cmd, COLOR_PREVIEW)
                views.setTextViewText(R.id.widget_hint, "双击刷新")
                views.setViewVisibility(R.id.widget_hint, if (tiny) View.GONE else View.VISIBLE)
            }
        }

        // 点击区域铺满整格：root / 文字 / 图片 / 小字都挂同一个 PendingIntent，
        // 免得「只有某一块区域点得动」；长图容器用 template（ListView 不支持 onClick）。
        val click = clickIntent(ctx, id, entryId)
        views.setOnClickPendingIntent(R.id.widget_root, click)
        views.setOnClickPendingIntent(R.id.widget_bg_full, click)
        views.setOnClickPendingIntent(R.id.widget_content, click)
        views.setOnClickPendingIntent(R.id.widget_cmd, click)
        views.setOnClickPendingIntent(R.id.widget_img, click)
        views.setOnClickPendingIntent(R.id.widget_hint, click)
        views.setPendingIntentTemplate(R.id.widget_scroll, click)

        // ---- 外观放最后：这些都是「装饰」动作。Android 12+ 对 RemoteViews 的反射调用
        //      （setInt("setBackgroundResource") / setViewPadding）会直接拒绝，一旦抛异常，
        //      排在它后面的 action 全部不执行 —— 表现就是「有背景、但文字空白」。
        //      现在背景改用官方的 setImageViewResource（@RemotableViewMethod，安全），
        //      内边距改用 API 31 的 setViewLayoutMargin；即使它们失败，内容也已经设好了。
        runCatching { views.setImageViewResource(R.id.widget_bg_full, bgRes(settings.widgetCornerDp)) }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching {
                // layout 里基础内边距是 10dp，这里的档位是「总值」，超出 10 的部分用 margin 追加
                val extra = dpOf(ctx, (settings.widgetPaddingDp - 10).coerceAtLeast(0)).toFloat()
                views.setViewLayoutMargin(
                    R.id.widget_content, RemoteViews.MARGIN_LEFT, extra, TypedValue.COMPLEX_UNIT_PX
                )
                views.setViewLayoutMargin(
                    R.id.widget_content, RemoteViews.MARGIN_TOP, extra, TypedValue.COMPLEX_UNIT_PX
                )
                views.setViewLayoutMargin(
                    R.id.widget_content, RemoteViews.MARGIN_RIGHT, extra, TypedValue.COMPLEX_UNIT_PX
                )
                views.setViewLayoutMargin(
                    R.id.widget_content, RemoteViews.MARGIN_BOTTOM, extra, TypedValue.COMPLEX_UNIT_PX
                )
            }
        }
        return views
    }

    /** 圆角档位对应的背景 drawable（0/4/8/12/16/20/24dp） */
    private val BG_LIGHT = intArrayOf(
        R.drawable.widget_bg_r0, R.drawable.widget_bg_r4, R.drawable.widget_bg_r8,
        R.drawable.widget_bg_r12, R.drawable.widget_bg_r16, R.drawable.widget_bg_r20,
        R.drawable.widget_bg_r24
    )

    private fun bgRes(cornerDp: Int): Int = BG_LIGHT[
        when {
            cornerDp <= 2 -> 0
            cornerDp <= 6 -> 1
            cornerDp <= 10 -> 2
            cornerDp <= 14 -> 3
            cornerDp <= 18 -> 4
            cornerDp <= 22 -> 5
            else -> 6
        }
    ]

    /** 小部件内容区宽度（px）：格子宽 - 左右各 10dp 基础内边距 */
    private fun contentWidthPx(ctx: Context, id: Int): Int {
        val o = runCatching {
            AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
        }.getOrNull()
        val wDp = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) ?: 250
        val density = ctx.resources.displayMetrics.density
        return ((wDp - 20).coerceAtLeast(80) * density).toInt().coerceIn(200, 1200)
    }

    private fun dpOf(ctx: Context, dp: Int): Int =
        (dp * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(0)

    private val COLOR_BODY = 0xFF1B1B1F.toInt()
    private val COLOR_PREVIEW = 0xFF6B6B72.toInt()
    private val COLOR_FAIL = 0xFFC0392B.toInt()

    private fun clickIntent(ctx: Context, id: Int, entryId: String): PendingIntent {
        // 已绑定且条目还在 → 纯后台执行，不启动任何界面
        if (entryId.isNotBlank() && (Store.entryById(entryId) != null || Store.comboById(entryId) != null)) {
            val run = Intent(ctx, ShellWidgetProvider::class.java).apply {
                action = ACTION_RUN
                putExtra(EXTRA_WIDGET_ID, id)
                putExtra(EXTRA_ENTRY_ID, entryId)
            }
            return PendingIntent.getBroadcast(
                ctx, id, run,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        // 没绑定 / 绑的条目已失效：这时才需要开界面，跳到「桌面小部件」页去选
        val open = Intent(ctx, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse("shellstore://widgets")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            ctx, id, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
