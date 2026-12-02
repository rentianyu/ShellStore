package com.xbta.shellstore.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

/**
 * 「网址卡片」抓取 + 智能渲染。
 *
 * 桌面小部件点一条纯网址卡片时，不去打开浏览器，而是把内容抓回来离线渲染：
 *   HTML     → 剥标签提正文（优先 article / main / body）
 *   Markdown → 去掉标记符号，保留标题、列表、代码块的结构
 *   JSON     → 缩进美化
 *   纯文本   → 原样
 *   图片     → 交给调用方按位图显示
 *
 * 只用标准库 + org.json，不引任何网络/解析依赖（App 体积敏感）。
 * 所有方法都是阻塞的，必须在后台线程调用。
 */
object WebFetch {

    enum class Kind { HTML, MARKDOWN, JSON, TEXT, IMAGE, UNSUPPORTED, EMPTY }

    /**
     * @param text  渲染后的文本（HTML/Markdown/JSON/TXT 用）
     * @param image 图片原始字节（Kind.IMAGE 用，调用方负责缩放解码）
     */
    data class Result(
        val ok: Boolean,
        val kind: Kind = Kind.EMPTY,
        val text: String = "",
        val image: ByteArray? = null,
        val title: String = "",
        val error: String = ""
    )

    /** 用浏览器 UA：不少站点对非浏览器 UA 直接 403，这里只做「读一页」，伪装成手机浏览器 */
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Mobile Safari/537.36"

    private const val MAX_TEXT_CHARS = 200000

    // ---------------------------------------------------------------- 判定

    /**
     * 条目的文本能不能直接当网址抓：单行 http/https、没有空格、没有未填的 {{参数}}。
     * 返回 null 表示不是「纯网址」，调用方应按原本的方式执行（打开浏览器 / 跑命令）。
     */
    fun asFetchUrl(text: String?): String? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t.length > 2048) return null
        if (t.contains('\n') || t.contains(' ') || t.contains('\t') || t.contains("{{")) return null
        if (!t.startsWith("http://", true) && !t.startsWith("https://", true)) return null
        return t
    }

    // ---------------------------------------------------------------- 抓取

    /**
     * 抓一个网址并渲染。
     *
     * @param maxBytes 最多读这么多字节；HTML 一半是导航脚本，512KB 足够取到正文
     */
    fun fetch(url: String, timeoutMs: Int = 8000, maxBytes: Int = 700 * 1024): Result {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", UA)
                setRequestProperty(
                    "Accept",
                    "text/html,application/xhtml+xml,application/json,text/plain,text/markdown,image/*,*/*;q=0.8"
                )
                setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return Result(false, Kind.EMPTY, error = "HTTP $code")
            }
            val ctype = conn.contentType
            val bytes = conn.inputStream.use { readLimited(it, maxBytes) }
            if (bytes.isEmpty()) return Result(false, Kind.EMPTY, error = "内容为空")
            return render(ctype, bytes)
        } catch (e: Throwable) {
            return Result(false, Kind.EMPTY, error = humanError(e))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 把抓回来的字节按类型渲染成文字（或原样交出图片） */
    fun render(contentType: String?, bytes: ByteArray): Result {
        val kind = sniff(contentType, bytes)
        val raw = if (kind == Kind.IMAGE) "" else decodeText(bytes, contentType)
        return when (kind) {
            Kind.IMAGE -> Result(true, Kind.IMAGE, image = bytes)

            Kind.JSON -> Result(true, Kind.JSON, text = prettyJson(raw))

            Kind.HTML -> {
                val (title, body) = htmlToText(raw)
                val text = when {
                    body.length >= 20 -> body
                    title.isNotBlank() -> "$title\n\n（页面正文为空，可能是需要 JS 渲染的动态页）"
                    else -> "（页面正文为空）"
                }
                Result(true, Kind.HTML, text = text.take(MAX_TEXT_CHARS), title = title)
            }

            Kind.MARKDOWN -> Result(true, Kind.MARKDOWN, text = markdownToText(raw).take(MAX_TEXT_CHARS))

            Kind.TEXT -> Result(true, Kind.TEXT, text = raw.trim().take(MAX_TEXT_CHARS))

            Kind.UNSUPPORTED -> Result(
                false, Kind.UNSUPPORTED,
                error = "不支持的内容类型：" + (contentType?.substringBefore(';')?.trim() ?: "未知（可能是文件下载）")
            )

            Kind.EMPTY -> Result(false, Kind.EMPTY, error = "内容为空")
        }
    }

    // ---------------------------------------------------------------- 类型嗅探

    /** 判类型：优先 Content-Type，其次看内容特征（很多站返回 text/plain 或 application/octet-stream） */
    fun sniff(contentType: String?, bytes: ByteArray): Kind {
        val ct = contentType?.lowercase().orEmpty()
        if (isImage(ct, bytes)) return Kind.IMAGE
        if (bytes.isEmpty()) return Kind.EMPTY

        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1).trimStart()

        if (ct.contains("json")) return Kind.JSON
        if (head.startsWith("<?xml")) {
            // RSS / Atom / sitemap 之类：没有 <html> 就当纯文本给出
            return if (head.contains("<html", true)) Kind.HTML else Kind.TEXT
        }
        if (head.startsWith("<!doctype", true) || head.startsWith("<html", true)) return Kind.HTML
        if (ct.contains("html") || ct.contains("xhtml")) return Kind.HTML
        if (head.startsWith("{") || head.startsWith("[")) {
            return if (looksJson(bytes)) Kind.JSON else Kind.TEXT
        }
        if (ct.contains("markdown")) return Kind.MARKDOWN
        if (looksMarkdown(head)) return Kind.MARKDOWN
        // 明确是二进制下载（pdf / zip / 视频…）就别当文本糊一屏乱码
        if (ct.isNotEmpty() &&
            !ct.contains("text") && !ct.contains("charset") && !ct.contains("octet-stream") &&
            !ct.contains("javascript") && !ct.contains("x-www-form-urlencoded")
        ) {
            return Kind.UNSUPPORTED
        }
        return Kind.TEXT
    }

    private fun isImage(ct: String, b: ByteArray): Boolean {
        if (ct.startsWith("image/")) return true
        if (b.size < 12) return false
        // PNG: 89 50 4E 47
        if (b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()) return true
        // JPEG: FF D8 FF
        if (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) return true
        // GIF: GIF8
        if (b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()) return true
        // WEBP: RIFF....WEBP
        if (b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[8] == 'W'.code.toByte() &&
            b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()
        ) return true
        // BMP: BM
        if (b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()) return true
        return false
    }

    private fun looksJson(bytes: ByteArray): Boolean = runCatching {
        val s = String(bytes, Charsets.UTF_8).trim()
        val v = org.json.JSONTokener(s).nextValue()
        v is org.json.JSONObject || v is org.json.JSONArray
    }.getOrDefault(false)

    private fun looksMarkdown(head: String): Boolean {
        if (head.contains("```")) return true
        val lines = head.lineSequence().take(40).toList()
        val heading = lines.count { it.trimStart().startsWith("# ") || it.trimStart().startsWith("## ") }
        val bullets = lines.count {
            val t = it.trimStart()
            t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ")
        }
        if (heading >= 2 || bullets >= 3) return true
        return head.contains("](http") && (heading + bullets) >= 1
    }

    // ---------------------------------------------------------------- 文本解码

    fun decodeText(bytes: ByteArray, contentType: String?): String {
        var name = REG_CHARSET.find(contentType.orEmpty())?.groupValues?.getOrNull(1)
        if (name.isNullOrBlank()) {
            val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
            name = REG_CHARSET.find(head)?.groupValues?.getOrNull(1)
        }
        val cs: Charset = runCatching {
            Charset.forName(name?.trim()?.trim('"', '\'') ?: "UTF-8")
        }.getOrDefault(Charsets.UTF_8)
        var s = String(bytes, cs)
        if (s.startsWith("\uFEFF")) s = s.substring(1)
        return s
    }

    private val REG_CHARSET = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE)

    // ---------------------------------------------------------------- HTML → 文本

    /**
     * 极简 HTML 解析：单次扫描、跳过 script/style，块级标签换行，li 加「•」。
     *
     * 不追求排版精确，只求「能读」：标题、段落、列表、表格都还能看出结构，
     * 导航/脚本/样式/注释全部丢掉。
     */
    fun htmlToText(html: String): Pair<String, String> {
        val title = REG_TITLE.find(html)?.groupValues?.getOrNull(1)?.let { decodeEntities(it).trim() }.orEmpty()
        // 先整块剥掉导航/页脚/侧栏/脚本/样式：正文提取的一大半收益来自这一步
        val cleaned = stripBlocks(html)
        val region = pickRegion(cleaned)
        val sb = StringBuilder(region.length / 2)
        var i = 0
        val n = region.length
        while (i < n) {
            val lt = region.indexOf('<', i)
            if (lt < 0) {
                appendText(sb, region, i, n)
                break
            }
            if (lt > i) appendText(sb, region, i, lt)
            if (region.startsWith("<!--", lt)) {
                val end = region.indexOf("-->", lt + 4)
                i = if (end < 0) n else end + 3
                continue
            }
            val gt = region.indexOf('>', lt)
            if (gt < 0) break
            val raw = region.substring(lt + 1, gt)
            val isClose = raw.startsWith("/")
            val name = raw.trimStart('/').trim().substringBefore(' ').substringBefore('\t').substringBefore('\n').lowercase()
            when {
                name == "script" || name == "style" || name == "noscript" || name == "svg" || name == "iframe" -> {
                    if (!isClose) {
                        val end = region.indexOf("</$name", gt)
                        i = if (end < 0) n else (region.indexOf('>', end).takeIf { it > 0 } ?: n) + 1
                        continue
                    }
                }
                name == "br" -> sb.append('\n')
                name == "hr" -> sb.append('\n').append("────────").append('\n')
                name == "li" -> sb.append('\n').append("• ")
                name == "td" || name == "th" -> if (!isClose) sb.append(" | ")
                name == "tr" -> sb.append('\n')
                name == "img" -> {
                    val alt = attr(raw, "alt")
                    if (!alt.isNullOrBlank()) sb.append("[图片 ").append(decodeEntities(alt)).append(']')
                }
                name in BLOCK -> sb.append('\n')
            }
            i = gt + 1
        }
        return title to tidy(sb.toString())
    }

    private val BLOCK = setOf(
        "p", "div", "section", "article", "header", "footer", "nav", "aside",
        "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "dl", "dt", "dd",
        "blockquote", "pre", "table", "thead", "tbody", "form", "figure", "figcaption", "main"
    )

    private val REG_TITLE = Regex("<title[^>]*>([\\s\\S]{0,300}?)</title>", RegexOption.IGNORE_CASE)

    /** 成块丢弃的区域：导航、页脚、侧栏、脚本、样式、注释 */
    private val STRIP_BLOCKS = listOf(
        Regex("<nav\\b[^>]*>[\\s\\S]{0,80000}?</nav>", RegexOption.IGNORE_CASE),
        Regex("<footer\\b[^>]*>[\\s\\S]{0,80000}?</footer>", RegexOption.IGNORE_CASE),
        Regex("<aside\\b[^>]*>[\\s\\S]{0,80000}?</aside>", RegexOption.IGNORE_CASE),
        Regex("<script\\b[^>]*>[\\s\\S]{0,300000}?</script>", RegexOption.IGNORE_CASE),
        Regex("<style\\b[^>]*>[\\s\\S]{0,300000}?</style>", RegexOption.IGNORE_CASE),
        Regex("<!--[\\s\\S]{0,30000}?-->")
    )

    private fun stripBlocks(html: String): String {
        var s = html
        STRIP_BLOCKS.forEach { r -> s = r.replace(s, "\n") }
        return s
    }

    /** 正文区优先：article > main > body > 全文 */
    private fun pickRegion(html: String): String {
        REG_ARTICLE.find(html)?.groupValues?.getOrNull(1)?.let { if (it.length > 200) return it }
        REG_MAIN.find(html)?.groupValues?.getOrNull(1)?.let { if (it.length > 200) return it }
        REG_BODY.find(html)?.groupValues?.getOrNull(1)?.let { if (it.length > 200) return it }
        return html
    }

    private val REG_ARTICLE = Regex("<article\\b[^>]*>([\\s\\S]{200,200000}?)</article>", RegexOption.IGNORE_CASE)
    private val REG_MAIN = Regex("<main\\b[^>]*>([\\s\\S]{200,200000}?)</main>", RegexOption.IGNORE_CASE)
    private val REG_BODY = Regex("<body\\b[^>]*>([\\s\\S]{200,200000}?)</body>", RegexOption.IGNORE_CASE)

    /** 追加一段文本节点：实体解码 + 压缩空白（HTML 里的换行只是空白，真正的换行靠块级标签） */
    private fun appendText(sb: StringBuilder, src: String, from: Int, to: Int) {
        if (to <= from) return
        val raw = src.substring(from, to)
        if (raw.isBlank()) return
        val s = decodeEntities(raw).replace(REG_SPACES, " ")
        sb.append(s)
    }

    private val REG_SPACES = Regex("[ \\t\\r\\n\\u000B\\u00A0]+")

    private fun attr(tag: String, name: String): String? {
        val m = Regex("(?i)\\b$name\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").find(tag) ?: return null
        return m.groupValues[2].ifBlank { m.groupValues[3] }
    }

    /** 行级整理：去行尾空格、连续空行压成一个 */
    private fun tidy(text: String): String {
        val out = StringBuilder(text.length)
        var blank = 0
        text.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty()) {
                blank++
                if (blank == 1) out.append('\n')
            } else {
                blank = 0
                if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                out.append(t).append('\n')
            }
        }
        return out.toString().trim()
    }

    fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        var out = s
        out = out.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&#39;", "'").replace("&hellip;", "…").replace("&mdash;", "—")
            .replace("&ndash;", "–").replace("&ldquo;", "“").replace("&rdquo;", "”")
            .replace("&middot;", "·").replace("&times;", "×")
        // 数字实体 &#123; / &#x1F600;
        if (out.contains("&#")) {
            out = REG_NUM_ENTITY.replace(out) { m ->
                val g = m.groupValues
                val cp = runCatching {
                    if (g[1].isNotEmpty()) g[1].toInt() else g[2].toInt(16)
                }.getOrNull() ?: return@replace m.value
                runCatching { String(Character.toChars(cp)) }.getOrDefault(m.value)
            }
        }
        return out
    }

    private val REG_NUM_ENTITY = Regex("&#(\\d{1,7});|&#[xX]([0-9a-fA-F]{1,6});")

    // ---------------------------------------------------------------- Markdown → 文本

    /**
     * Markdown 去标记，保留结构：
     * 标题加「▍」、列表转「•」、代码块去掉围栏、链接只留文字。
     * 小部件里没法渲染富文本（RemoteViews 只吃纯文本），所以目标是「读起来顺」。
     */
    fun markdownToText(md: String): String {
        val out = StringBuilder(md.length)
        var inCode = false
        md.lineSequence().forEach { line ->
            val t = line.trimEnd()
            if (t.trimStart().startsWith("```") || t.trimStart().startsWith("~~~")) {
                inCode = !inCode
                out.append('\n')
                return@forEach
            }
            if (inCode) {
                out.append(t).append('\n')
                return@forEach
            }
            out.append(mdLine(t)).append('\n')
        }
        return tidy(out.toString()).take(MAX_TEXT_CHARS)
    }

    private fun mdLine(line: String): String {
        var s = line
        // 标题
        val head = Regex("^(#{1,6})\\s+(.*)$").find(s)
        if (head != null) {
            val level = head.groupValues[1].length
            val text = inline(head.groupValues[2])
            val mark = when (level) { 1 -> "▍"; 2 -> "▎"; else -> "·" }
            return "$mark $text"
        }
        // 分割线
        if (Regex("^\\s*([-*_])\\s*(\\1\\s*){2,}$").matches(s)) return "────────"
        // 表格分隔行 |---|:--:|
        if (Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$").matches(s)) return ""
        // 表格行：去掉首尾竖线，竖线变空格
        if (s.trimStart().startsWith("|")) {
            val cells = s.trim().trim('|').split('|').map { inline(it.trim()) }
            return cells.joinToString("  ").trim()
        }
        // 列表
        val bullet = Regex("^\\s*([-*+])\\s+(.*)$").find(s)
        if (bullet != null) {
            val indent = line.length - line.trimStart().length
            val pad = " ".repeat(minOf(indent, 8))
            return "$pad• " + inline(bullet.groupValues[2])
        }
        // 引用
        if (s.trimStart().startsWith(">")) {
            s = s.trimStart().removePrefix(">").trimStart()
        }
        return inline(s)
    }

    /** 行内标记：**粗体**、*斜体*、`代码`、[文字](链接)、![图](url)、~~删除~~ */
    private fun inline(s: String): String {
        var t = s
        t = REG_IMG_MD.replace(t) { m ->
            val alt = m.groupValues[1].trim()
            if (alt.isEmpty()) "[图片]" else "[图片 $alt]"
        }
        t = REG_LINK_MD.replace(t) { m ->
            val label = m.groupValues[1].trim()
            val url = m.groupValues[2].trim()
            if (label.isEmpty()) url else label
        }
        // 注意是 $2：group1 是标记符号本身，group2 才是里面的文字
        t = t.replace(REG_BOLD, "$2")
        t = t.replace(REG_ITALIC, "$2")
        t = t.replace(REG_CODE, "$1")
        t = t.replace("~~", "")
        t = t.replace("\\", "")
        return t.trim()
    }

    private val REG_IMG_MD = Regex("!\\[([^\\]]*)\\]\\(([^)]*)\\)")
    private val REG_LINK_MD = Regex("\\[([^\\]]*)\\]\\(([^)]*)\\)")
    private val REG_BOLD = Regex("(\\*\\*|__)(.+?)\\1")
    private val REG_ITALIC = Regex("(?<![*_\\w])(\\*|_)([^*_\\n]+?)\\1(?![*_\\w])")
    private val REG_CODE = Regex("`([^`\\n]+)`")

    // ---------------------------------------------------------------- JSON

    fun prettyJson(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return runCatching {
            when (val v = org.json.JSONTokener(t).nextValue()) {
                is org.json.JSONObject -> v.toString(2)
                is org.json.JSONArray -> v.toString(2)
                else -> t
            }
        }.getOrDefault(t).take(MAX_TEXT_CHARS)
    }

    // ---------------------------------------------------------------- 工具

    private fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(max, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun humanError(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "域名解析失败（检查网址或网络）"
        is java.net.SocketTimeoutException -> "连接超时"
        is javax.net.ssl.SSLException -> "证书错误：${e.message ?: "SSL 失败"}"
        is java.net.MalformedURLException -> "网址格式不对"
        is java.io.IOException -> e.message?.take(120) ?: "网络错误"
        else -> e.message?.take(120) ?: e.javaClass.simpleName
    }
}
