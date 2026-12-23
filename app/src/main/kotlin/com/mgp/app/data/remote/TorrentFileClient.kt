package com.mgp.app.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

class TorrentFileClient(
    private val httpClient: HttpClient,
) {
    suspend fun downloadTorrentBytes(url: String): ByteArray {
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, "mgp/0.1 (Android)")
        }
        if (!response.status.isSuccess()) {
            error("下载种子失败：HTTP ${response.status.value}")
        }
        val bytes = response.bodyAsBytes()
        if (bytes.isEmpty()) error("种子文件为空")
        return bytes
    }
}
