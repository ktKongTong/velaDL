package dev.koft.veladl.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

class TrackerListClient(
    private val httpClient: HttpClient,
) {
    suspend fun fetchTrackerListText(url: String): String {
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, "velaDL/1.0")
        }
        if (!response.status.isSuccess()) {
            error("HTTP ${response.status.value}")
        }
        return response.bodyAsText()
    }
}
