package dev.koft.veladl.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import okhttp3.OkHttpClient

internal const val DEFAULT_CONNECT_TIMEOUT_MS = 12_000L
internal const val DEFAULT_SOCKET_TIMEOUT_MS = 20_000L

fun createAppHttpClient(okHttpClient: OkHttpClient): HttpClient =
    HttpClient(OkHttp) {
        engine { preconfigured = okHttpClient }
        followRedirects = true
        install(HttpTimeout) {
            connectTimeoutMillis = DEFAULT_CONNECT_TIMEOUT_MS
            socketTimeoutMillis = DEFAULT_SOCKET_TIMEOUT_MS
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        }
    }

class ResponseTooLargeException(maxBytes: Int) : IllegalStateException("Response body exceeds $maxBytes bytes")

suspend fun HttpResponse.readBytesBounded(maxBytes: Int): ByteArray {
    val contentLength = contentLength()
    if (contentLength != null && contentLength > maxBytes) {
        throw ResponseTooLargeException(maxBytes)
    }
    return bodyAsChannel().readBytesBounded(maxBytes)
}

suspend fun ByteReadChannel.readBytesBounded(maxBytes: Int): ByteArray {
    val out = Buffer()
    val buffer = ByteArray(8 * 1024)
    try {
        while (true) {
            val read = readAvailable(buffer, 0, buffer.size)
            if (read == -1) break
            if (read == 0) continue
            if (out.size + read > maxBytes) {
                throw ResponseTooLargeException(maxBytes)
            }
            out.write(buffer, 0, read)
        }
    } catch (t: Throwable) {
        cancel(t)
        throw t
    }
    return out.readByteArray()
}
