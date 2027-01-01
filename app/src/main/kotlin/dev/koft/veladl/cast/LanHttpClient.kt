package dev.koft.veladl.cast

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * Minimal HTTP/1.1 client over plain [Socket] restricted strictly to private LAN IPv4 hosts
 * (plus loopback when explicitly enabled in JVM unit tests).
 *
 * This lets DLNA SSDP description fetches and UPnP SOAP calls reach TVs over cleartext HTTP
 * in release builds without relaxing `network_security_config.xml` globally.
 */
class LanHttpClient(
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 4_000,
    private val allowLoopbackForTest: Boolean = false,
) {
    data class Response(
        val code: Int,
        val reason: String,
        val headers: Map<String, String>,
        val body: String,
    ) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    fun get(url: String, maxRedirects: Int = 2): Result<Response> =
        execute(method = "GET", url = url, body = null, headers = emptyMap(), maxRedirects = maxRedirects)

    fun postSoap(
        url: String,
        soapAction: String,
        xmlBody: String,
    ): Result<Response> = execute(
        method = "POST",
        url = url,
        body = xmlBody.toByteArray(Charsets.UTF_8),
        headers = mapOf(
            "Content-Type" to "text/xml; charset=\"utf-8\"",
            "SOAPACTION" to "\"$soapAction\"",
        ),
        maxRedirects = 0,
    )

    private fun execute(
        method: String,
        url: String,
        body: ByteArray?,
        headers: Map<String, String>,
        maxRedirects: Int,
    ): Result<Response> = runCatching {
        require(LanNetworkUtils.isAllowedLanHttpUrl(url, allowLoopbackForTest)) {
            "仅允许访问局域网设备地址"
        }
        val uri = URI(url)
        val host = uri.host ?: error("无效的设备地址")
        val port = if (uri.port > 0) uri.port else 80
        val path = buildString {
            append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
            if (!uri.rawQuery.isNullOrEmpty()) {
                append('?').append(uri.rawQuery)
            }
        }
        val hostHeader = if (port == 80) host else "$host:$port"

        val socket = Socket()
        socket.use { s ->
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            s.soTimeout = readTimeoutMs

            val requestBytes = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("User-Agent: velaDL/1.0 UPnP/1.1\r\n")
                append("Connection: close\r\n")
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                if (body != null) {
                    append("Content-Length: ${body.size}\r\n")
                }
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII)

            val out = s.getOutputStream()
            out.write(requestBytes)
            if (body != null && body.isNotEmpty()) {
                out.write(body)
            }
            out.flush()

            val resp = readResponse(BufferedInputStream(s.getInputStream()))
            if (resp.code in 301..303 && maxRedirects > 0) {
                val location = resp.headers["location"]?.takeIf { it.isNotBlank() }
                if (location != null) {
                    val nextUrl = DlnaXml.resolveControlUrl(url, location)
                    return execute(method, nextUrl, body, headers, maxRedirects - 1)
                }
            }
            resp
        }
    }

    private fun readResponse(input: InputStream): Response {
        val statusLine = readAsciiLine(input) ?: error("设备响应为空")
        val statusParts = statusLine.split(' ', limit = 3)
        val code = statusParts.getOrNull(1)?.toIntOrNull() ?: error("无效的 HTTP 状态行：$statusLine")
        val reason = statusParts.getOrNull(2).orEmpty()

        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }

        val transferEncoding = headers["transfer-encoding"]?.lowercase().orEmpty()
        val contentLength = headers["content-length"]?.toIntOrNull()
        val bodyBytes = when {
            transferEncoding.contains("chunked") -> readChunkedBody(input)
            contentLength != null && contentLength >= 0 -> readFixedLength(input, minOf(contentLength, MAX_RESPONSE_BYTES))
            else -> readUntilEof(input, MAX_RESPONSE_BYTES)
        }
        return Response(
            code = code,
            reason = reason,
            headers = headers,
            body = bodyBytes.toString(Charsets.UTF_8),
        )
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
            prev = b
            if (sb.length > MAX_HEADER_LINE_LENGTH) error("响应头过长")
        }
    }

    private fun readFixedLength(input: InputStream, length: Int): ByteArray {
        val out = ByteArrayOutputStream(length)
        val buf = ByteArray(minOf(length, 4096).coerceAtLeast(1))
        var remaining = length
        while (remaining > 0) {
            val read = input.read(buf, 0, minOf(buf.size, remaining))
            if (read == -1) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (out.size() < MAX_RESPONSE_BYTES) {
            val sizeLine = readAsciiLine(input) ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            val allowed = minOf(chunkSize, MAX_RESPONSE_BYTES - out.size())
            out.write(readFixedLength(input, allowed))
            if (allowed < chunkSize) break
            readAsciiLine(input) // consume trailing CRLF
        }
        return out.toByteArray()
    }

    private fun readUntilEof(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (out.size() < limit) {
            val read = input.read(buf, 0, minOf(buf.size, limit - out.size()))
            if (read == -1) break
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_HEADER_LINE_LENGTH = 8 * 1024
        private const val MAX_RESPONSE_BYTES = 512 * 1024
    }
}
