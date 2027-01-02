package dev.koft.veladl.data.remote

import dev.koft.veladl.domain.resolver.RemoteTorrentFetcher
import dev.koft.veladl.domain.resolver.ResolverContext
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

class TorrentFileClient(
    private val httpClient: HttpClient,
) : RemoteTorrentFetcher {
    suspend fun downloadTorrentBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = ResolverContext.DEFAULT_MAX_TORRENT_BYTES,
    ): ByteArray {
        val response = httpClient.get(url) {
            if (headers.keys.none { it.equals(HttpHeaders.UserAgent, ignoreCase = true) }) {
                header(HttpHeaders.UserAgent, "velaDL/0.1 (Android)")
            }
            for ((name, value) in headers) {
                if (name.isNotBlank()) {
                    header(name, value)
                }
            }
        }
        if (!response.status.isSuccess()) {
            error("下载种子失败：HTTP ${response.status.value}")
        }
        val bytes = try {
            response.readBytesBounded(maxBytes)
        } catch (_: ResponseTooLargeException) {
            error("远程 .torrent 文件过大（上限 ${maxBytes / (1024 * 1024)} MB）")
        }
        if (bytes.isEmpty()) error("种子文件为空")
        return bytes
    }

    override suspend fun fetchTorrentBytes(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
    ): Result<ByteArray> = runCatching {
        downloadTorrentBytes(url = url, headers = headers, maxBytes = maxBytes)
    }
}
