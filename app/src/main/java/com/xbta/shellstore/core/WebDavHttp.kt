package com.xbta.shellstore.core

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 极简 HTTP/1.1 客户端，只为发 HttpURLConnection 不让发的方法（WebDAV 的 MKCOL）。
 *
 * 为什么需要它：Android 的 HttpURLConnection 底层是 OkHttp，setRequestMethod 只接受
 * OPTIONS / GET / HEAD / POST / PUT / DELETE / TRACE / PATCH 八个，设成 MKCOL 会直接抛
 * IllegalArgumentException("Expected one of [...] but was MKCOL")。
 * 坚果云、Nextcloud 这类 WebDAV 服务建目录必须用 MKCOL，所以只能自己拼请求。
 *
 * 只做到「能发一个请求、读回状态行」：
 * - http / https（https 时用系统 SSLSocketFactory，并开启主机名校验 HTTPS）；
 * - Basic 认证、固定长度 body、Connection: close；
 * - 跟随 3xx 重定向（最多 3 次），只解析状态码与 Location。
 * 只依赖 java.* / javax.net.ssl.*，不碰 Android API，可在桌面直接编译自测。
 */
object WebDavHttp {

    data class Resp(val code: Int, val location: String? = null)

    private const val MAX_REDIRECTS = 3
    private const val MAX_HEAD_BYTES = 16 * 1024

    fun request(
        method: String,
        url: String,
        user: String = "",
        pass: String = "",
        body: ByteArray? = null,
        contentType: String? = null,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000
    ): Resp {
        var cur = url
        var hops = 0
        while (true) {
            val r = once(method, cur, user, pass, body, contentType, connectTimeoutMs, readTimeoutMs)
            val loc = r.location
            if (r.code in 300..399 && r.code != 304 && !loc.isNullOrBlank() && hops < MAX_REDIRECTS) {
                cur = resolve(cur, loc)
                hops++
                continue
            }
            return r
        }
    }

    /** 相对 Location 补成绝对地址 */
    internal fun resolve(base: String, location: String): String {
        val loc = location.trim()
        if (loc.startsWith("http://", true) || loc.startsWith("https://", true)) return loc
        return try {
            URI(base).resolve(loc).toString()
        } catch (e: Exception) {
            loc
        }
    }

    /** 状态行里的状态码："HTTP/1.1 201 Created" → 201；解析不出返回 0 */
    internal fun statusOf(line: String): Int =
        line.trim().split(' ').getOrNull(1)?.toIntOrNull() ?: 0

    /** 解析响应头（只要状态码与 Location） */
    internal fun parseHead(head: String): Resp {
        val lines = head.split("\r\n")
        val code = statusOf(lines.firstOrNull() ?: "")
        var loc: String? = null
        for (l in lines.drop(1)) {
            val i = l.indexOf(':')
            if (i > 0 && l.substring(0, i).trim().equals("Location", true)) {
                loc = l.substring(i + 1).trim()
            }
        }
        return Resp(code, loc)
    }

    /** 拼请求头（单独拆出来是为了能在桌面单测断言） */
    internal fun buildHead(
        method: String,
        url: String,
        user: String,
        pass: String,
        bodySize: Int,
        contentType: String?
    ): String {
        val u = URI(url)
        val https = u.scheme.equals("https", true)
        val host = u.host ?: throw IllegalArgumentException("地址不对：$url")
        val port = if (u.port > 0) u.port else if (https) 443 else 80
        val defaultPort = (https && port == 443) || (!https && port == 80)
        val hostHeader = if (defaultPort) host else "$host:$port"
        val path = (u.rawPath?.takeIf { it.isNotEmpty() } ?: "/") +
            (u.rawQuery?.let { "?$it" } ?: "")

        val sb = StringBuilder()
        sb.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(hostHeader).append("\r\n")
        sb.append("User-Agent: ShellStore-WebDav/1.0\r\n")
        if (user.isNotBlank()) {
            val token = Base64.getEncoder().encodeToString("$user:$pass".toByteArray(Charsets.UTF_8))
            sb.append("Authorization: Basic ").append(token).append("\r\n")
        }
        if (contentType != null) sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(bodySize).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        return sb.toString()
    }

    private fun once(
        method: String, url: String, user: String, pass: String,
        body: ByteArray?, contentType: String?, connectTimeoutMs: Int, readTimeoutMs: Int
    ): Resp {
        val u = URI(url)
        val https = u.scheme.equals("https", true)
        val host = u.host ?: throw IllegalArgumentException("地址不对：$url")
        val port = if (u.port > 0) u.port else if (https) 443 else 80
        val head = buildHead(method, url, user, pass, body?.size ?: 0, contentType)
            .toByteArray(Charsets.UTF_8)

        val raw = Socket()
        var sock: Socket = raw
        try {
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.soTimeout = readTimeoutMs
            if (https) {
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(raw, host, port, true) as SSLSocket
                ssl.soTimeout = readTimeoutMs
                val params = ssl.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                ssl.sslParameters = params
                ssl.startHandshake()
                sock = ssl
            }
            val out = sock.getOutputStream()
            out.write(head)
            if (body != null && body.isNotEmpty()) out.write(body)
            out.flush()

            val inp = sock.getInputStream()
            val buf = ByteArrayOutputStream()
            val tmp = ByteArray(1024)
            while (buf.size() < MAX_HEAD_BYTES) {
                val n = inp.read(tmp)
                if (n < 0) break
                buf.write(tmp, 0, n)
                if (String(buf.toByteArray(), Charsets.ISO_8859_1).contains("\r\n\r\n")) break
            }
            val text = String(buf.toByteArray(), Charsets.ISO_8859_1)
            return parseHead(text.substringBefore("\r\n\r\n", text))
        } finally {
            runCatching { sock.close() }
            if (sock !== raw) runCatching { raw.close() }
        }
    }
}
