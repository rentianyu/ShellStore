import com.xbta.shellstore.core.WebDavHttp
import com.xbta.shellstore.core.WebDavPath

/**
 * WebDAV 地址拼接与手写 HTTP 客户端（MKCOL 用）的桌面单测，不依赖 android。
 * 末尾一组「在线」用例只在设置了 WEBDAV_URL / WEBDAV_USER / WEBDAV_PASS 时跑，
 * 做法是对已存在的目录发 MKCOL（服务端回 200/201/405 都算通），不会新建任何目录。
 */
private var pass = 0
private var fail = 0

private fun eq(what: String, want: Any?, got: Any?) {
    if (want == got) {
        pass++
    } else {
        fail++
        println("  ✗ $what\n      期望: $want\n      实际: $got")
    }
}

private fun ok(what: String, cond: Boolean) {
    if (cond) pass++ else { fail++; println("  ✗ $what") }
}

fun main() {
    println("== WebDavPath ==")
    eq("normalizeBase 去尾斜杠", "https://dav.jianguoyun.com/dav", WebDavPath.normalizeBase("https://dav.jianguoyun.com/dav/"))
    eq("normalizeBase 补 https", "https://dav.example.com/s", WebDavPath.normalizeBase("dav.example.com/s"))
    eq("normalizeBase 空", "", WebDavPath.normalizeBase("   "))
    eq("normalizePath 去首尾", "shellstore/b.json", WebDavPath.normalizePath("/shellstore//b.json/"))
    eq("normalizePath 丢 ..", "b.json", WebDavPath.normalizePath("../b.json"))
    eq(
        "fileUrl 拼接",
        "https://dav.jianguoyun.com/dav/shellstore/shellstore-backup.json",
        WebDavPath.fileUrl("https://dav.jianguoyun.com/dav/", "shellstore/shellstore-backup.json")
    )
    eq(
        "dirUrls 逐级",
        listOf(
            "https://dav.jianguoyun.com/dav/a",
            "https://dav.jianguoyun.com/dav/a/b"
        ),
        WebDavPath.dirUrls("https://dav.jianguoyun.com/dav/", "a/b/c.json")
    )
    eq("dirUrls 单层无目录", emptyList<String>(), WebDavPath.dirUrls("https://dav.example.com/dav", "b.json"))
    eq("explain 401", "认证失败（账号或密码不对）", WebDavPath.explain(401))

    println("== WebDavHttp 状态行/响应头 ==")
    eq("状态行 201", 201, WebDavHttp.statusOf("HTTP/1.1 201 Created"))
    eq("状态行无原因短语", 405, WebDavHttp.statusOf("HTTP/1.1 405"))
    eq("状态行乱码", 0, WebDavHttp.statusOf("garbage"))
    eq("状态行 0 换行剔除", 207, WebDavHttp.statusOf("HTTP/1.1 207 Multi-Status\r"))
    val h = WebDavHttp.parseHead("HTTP/1.1 302 Found\r\nServer: nginx\r\nLocation: https://dav.example.com/dav/x\r\n")
    eq("parseHead 状态码", 302, h.code)
    eq("parseHead Location", "https://dav.example.com/dav/x", h.location)
    eq("parseHead 大小写 location", "https://a/b", WebDavHttp.parseHead("HTTP/1.1 301 Moved\r\nlocation: https://a/b\r\n").location)

    println("== WebDavHttp 相对地址 ==")
    eq("resolve 绝对", "https://x/y", WebDavHttp.resolve("https://dav.example.com/dav/", "https://x/y"))
    eq("resolve 相对", "https://dav.example.com/dav/x", WebDavHttp.resolve("https://dav.example.com/dav/", "x"))
    eq("resolve 根相对", "https://dav.example.com/x", WebDavHttp.resolve("https://dav.example.com/dav/", "/x"))

    println("== WebDavHttp 请求头 ==")
    val head = WebDavHttp.buildHead("MKCOL", "https://dav.jianguoyun.com/dav/shellstore", "u@qq.com", "pwd", 0, null)
    ok("请求行是 MKCOL", head.startsWith("MKCOL /dav/shellstore HTTP/1.1\r\n"))
    ok("Host 不带默认端口", head.contains("Host: dav.jianguoyun.com\r\n"))
    ok("Basic 认证", head.contains("Authorization: Basic " + java.util.Base64.getEncoder().encodeToString("u@qq.com:pwd".toByteArray())))
    ok("Content-Length 0", head.contains("Content-Length: 0\r\n"))
    ok("无 Content-Type", !head.contains("Content-Type"))
    ok("Connection close", head.contains("Connection: close\r\n"))
    ok("以空行结束", head.endsWith("\r\n\r\n"))

    val head2 = WebDavHttp.buildHead("PUT", "http://h.example.com:8080/a/b%20c.json?x=1", "", "", 12, "application/json")
    ok("非默认端口进 Host", head2.contains("Host: h.example.com:8080\r\n"))
    ok("保留编码路径与查询", head2.startsWith("PUT /a/b%20c.json?x=1 HTTP/1.1\r\n"))
    ok("无用户名时不带 Authorization", !head2.contains("Authorization"))
    ok("Content-Length 12", head2.contains("Content-Length: 12\r\n"))
    ok("Content-Type 带上", head2.contains("Content-Type: application/json\r\n"))

    println("== WebDavHttp 在线（需环境变量） ==")
    val url = System.getenv("WEBDAV_URL") ?: ""
    val user = System.getenv("WEBDAV_USER") ?: ""
    val pwd = System.getenv("WEBDAV_PASS") ?: ""
    if (url.isNotBlank() && user.isNotBlank()) {
        val r = WebDavHttp.request("MKCOL", url, user, pwd)
        println("  MKCOL 已存在目录 → HTTP ${r.code}")
        ok("对已存在目录 MKCOL 返回 2xx/405（实际 ${r.code}）", r.code in 200..299 || r.code == 405)
        val bad = WebDavHttp.request("MKCOL", url, user, "definitely-wrong-password")
        println("  MKCOL 错密码 → HTTP ${bad.code}")
        ok("错密码 401（实际 ${bad.code}）", bad.code == 401)
    } else {
        println("  (跳过在线用例：未设置 WEBDAV_URL / WEBDAV_USER / WEBDAV_PASS)")
    }

    println("\n通过 $pass，失败 $fail")
    if (fail > 0) kotlin.system.exitProcess(1)
}
