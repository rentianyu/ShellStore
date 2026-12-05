package com.xbta.shellstore.core

/**
 * Markdown → GitHub 风格 HTML。
 *
 * 为什么需要它：桌面小部件是 RemoteViews，只能放 TextView/ImageView/ListView 这类白名单 View，
 * **放不了 WebView**，也就不可能在小部件里直接渲染 Markdown 富文本。
 * 所以这条链路是：Markdown →（这里转成 HTML）→ App 里 WebView 离屏渲染 → 截图 → 小部件显示图片。
 *
 * 覆盖 README 常见语法：标题/段落/粗斜体/删除线/行内代码/代码块/列表/引用/表格/分割线/链接/图片，
 * 以及 README 里大量出现的**原始 HTML 片段**（`<div align="center">`、`<img>`、`<a><img></a>` 等）——
 * 这些原样透传，交给 WebView 按 HTML 渲染。
 */
object MarkdownHtml {

    /**
     * 完整 HTML 文档（浅色 GitHub 风格）。
     *
     * @param scale 字号与间距的缩放倍数——传屏幕 density。小部件是按物理像素显示的，
     *              如果 CSS 里写死 15px，在 2.6x 屏上就相当于 5.7dp，字小到看不清；
     *              按 density 放大后，15 变成 39px，正好是 15dp 的观感。
     */
    fun document(md: String, widthPx: Int, scale: Float = 1f): String {
        val w = widthPx.coerceIn(200, 1600)
        val s = scale.coerceIn(0.75f, 4f)
        fun px(v: Float): Int = Math.max(1, Math.round(v * s))
        return """<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=$w, initial-scale=1, maximum-scale=1">
<style>
*{box-sizing:border-box}
html,body{margin:0;padding:0;background:#ffffff}
body{padding:${px(12f)}px ${px(14f)}px;color:#1f2328;word-break:break-word;
 font:${px(15f)}px/${1.62f} -apple-system,BlinkMacSystemFont,"PingFang SC","Noto Sans CJK SC","Microsoft YaHei",sans-serif}
h1,h2,h3,h4,h5,h6{margin:${px(18f)}px 0 ${px(8f)}px;font-weight:600;line-height:1.3}
h1{font-size:1.6em;border-bottom:${px(1f)}px solid #d1d9e0;padding-bottom:.25em}
h2{font-size:1.35em;border-bottom:${px(1f)}px solid #d1d9e0;padding-bottom:.25em}
h3{font-size:1.15em}h4{font-size:1em}h5,h6{font-size:.95em}
p{margin:${px(8f)}px 0}
a{color:#0969da;text-decoration:none}
code{background:#eff1f3;border-radius:${px(4f)}px;padding:.15em .35em;
 font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:.88em}
pre{background:#f6f8fa;border-radius:${px(6f)}px;padding:${px(10f)}px ${px(12f)}px;margin:${px(10f)}px 0;overflow:hidden}
pre code{background:none;padding:0;font-size:.86em;white-space:pre-wrap}
blockquote{margin:${px(10f)}px 0;padding:0 ${px(12f)}px;color:#59636e;border-left:${px(3f)}px solid #d1d9e0}
ul,ol{margin:${px(8f)}px 0;padding-left:${px(22f)}px}
li{margin:${px(3f)}px 0}
table{border-collapse:collapse;margin:${px(10f)}px 0;font-size:.92em;display:block;overflow:hidden}
th,td{border:${px(1f)}px solid #d1d9e0;padding:${px(5f)}px ${px(9f)}px}
th{background:#f6f8fa;font-weight:600}
img{max-width:100%;height:auto}
hr{border:0;border-top:${px(1f)}px solid #d1d9e0;margin:${px(16f)}px 0}
</style></head>
<body>${toHtml(md)}</body></html>"""
    }

    // ---------------------------------------------------------------- 块级解析

    fun toHtml(md: String): String {
        val out = StringBuilder(md.length)
        val lines = md.replace("\r\n", "\n").replace('\r', '\n').lines()

        var i = 0
        var inFence = false
        var fenceLang = ""
        val fence = StringBuilder()
        var listType = ""
        val para = StringBuilder()

        fun flushPara() {
            if (para.isNotEmpty()) {
                out.append("<p>").append(inline(para.toString().trim())).append("</p>\n")
                para.setLength(0)
            }
        }
        fun closeList() {
            if (listType.isNotEmpty()) {
                out.append("</").append(listType).append(">\n")
                listType = ""
            }
        }

        while (i < lines.size) {
            val line = lines[i].trimEnd()
            val t = line.trimStart()

            // 代码块围栏
            if (t.startsWith("```") || t.startsWith("~~~")) {
                if (!inFence) {
                    flushPara(); closeList()
                    inFence = true
                    fenceLang = t.trim('`', '~').trim()
                    fence.setLength(0)
                } else {
                    inFence = false
                    out.append("<pre><code class=\"lang-").append(escAttr(fenceLang)).append("\">")
                        .append(esc(fence.toString())).append("</code></pre>\n")
                }
                i++
                continue
            }
            if (inFence) {
                fence.append(line).append('\n')
                i++
                continue
            }

            if (t.isBlank()) {
                flushPara(); closeList()
                i++
                continue
            }

            // 标题
            val h = REG_HEADING.find(t)
            if (h != null) {
                flushPara(); closeList()
                val n = h.groupValues[1].length
                val text = h.groupValues[2].trimEnd().trimEnd('#').trimEnd()
                out.append("<h").append(n).append('>').append(inline(text)).append("</h").append(n).append(">\n")
                i++
                continue
            }

            // 分割线
            if (REG_HR.matches(t)) {
                flushPara(); closeList()
                out.append("<hr>\n")
                i++
                continue
            }

            // 表格：本行以 | 开头且下一行是分隔行
            if (t.startsWith("|") && i + 1 < lines.size && isTableSep(lines[i + 1].trim())) {
                flushPara(); closeList()
                out.append("<table><thead><tr>")
                splitRow(t).forEach { out.append("<th>").append(inline(it)).append("</th>") }
                out.append("</tr></thead><tbody>\n")
                i += 2
                while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                    out.append("<tr>")
                    splitRow(lines[i].trim()).forEach { out.append("<td>").append(inline(it)).append("</td>") }
                    out.append("</tr>\n")
                    i++
                }
                out.append("</tbody></table>\n")
                continue
            }

            // 引用
            if (t.startsWith(">")) {
                flushPara(); closeList()
                var body = t
                while (body.startsWith(">")) body = body.substring(1).trimStart()
                out.append("<blockquote>").append(inline(body)).append("</blockquote>\n")
                i++
                continue
            }

            // 列表
            val ul = REG_UL.find(t)
            if (ul != null) {
                flushPara()
                if (listType != "ul") { closeList(); out.append("<ul>\n"); listType = "ul" }
                out.append("<li>").append(inline(ul.groupValues[1])).append("</li>\n")
                i++
                continue
            }
            val ol = REG_OL.find(t)
            if (ol != null) {
                flushPara()
                if (listType != "ol") { closeList(); out.append("<ol>\n"); listType = "ol" }
                out.append("<li>").append(inline(ol.groupValues[1])).append("</li>\n")
                i++
                continue
            }

            // 原始 HTML 块：README 里成段出现的 <div>、<p>、<img>、<a><img></a> 等原样透传
            if (t.startsWith("<") && REG_HTML_TAG.containsMatchIn(t)) {
                flushPara(); closeList()
                while (i < lines.size && lines[i].isNotBlank()) {
                    out.append(lines[i]).append('\n')
                    i++
                }
                continue
            }

            // 普通段落（连续行合并）
            if (para.isNotEmpty()) para.append(' ')
            para.append(t)
            i++
        }
        flushPara(); closeList()
        return out.toString()
    }

    private val REG_HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val REG_HR = Regex("^([-*_])\\s*(\\1\\s*){2,}$")
    private val REG_UL = Regex("^[-*+]\\s+(.*)$")
    private val REG_OL = Regex("^\\d+[.)]\\s+(.*)$")
    private val REG_HTML_TAG = Regex("^</?[a-zA-Z][a-zA-Z0-9]*(\\s|>|/)")
    private val REG_TABLE_SEP = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$")

    private fun isTableSep(s: String): Boolean = s.startsWith("|") && REG_TABLE_SEP.matches(s)

    private fun splitRow(row: String): List<String> =
        row.trim().trim('|').split('|').map { it.trim() }

    // ---------------------------------------------------------------- 行内

    fun inline(raw: String): String {
        // 行内代码先抽出来，避免里面的 * _ [ ] 被当成 markdown
        val codes = ArrayList<String>(2)
        var s = Regex("`([^`\\n]+)`").replace(raw) { m ->
            codes.add(m.groupValues[1])
            "\u0000${codes.size - 1}\u0000"
        }
        s = esc(s)
        s = REG_IMG.replace(s) { m ->
            "<img src=\"" + escAttr(m.groupValues[2].trim()) + "\" alt=\"" + escAttr(m.groupValues[1]) + "\">"
        }
        s = REG_LINK.replace(s) { m ->
            "<a href=\"" + escAttr(m.groupValues[2].trim()) + "\">" + m.groupValues[1] + "</a>"
        }
        s = REG_BOLD.replace(s, "<strong>$2</strong>")
        s = REG_ITALIC.replace(s, "<em>$2</em>")
        s = REG_DEL.replace(s, "<del>$1</del>")
        // 还原行内代码
        codes.forEachIndexed { idx, c ->
            s = s.replace("\u0000$idx\u0000", "<code>" + esc(c) + "</code>")
        }
        return s
    }

    private val REG_IMG = Regex("!\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    private val REG_LINK = Regex("\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    private val REG_BOLD = Regex("(\\*\\*|__)(.+?)\\1")
    private val REG_ITALIC = Regex("(?<![*_\\w])(\\*|_)([^*_\\n]+?)\\1(?![*_\\w])")
    private val REG_DEL = Regex("~~(.+?)~~")

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escAttr(s: String): String = esc(s).replace("\"", "&quot;")
}
