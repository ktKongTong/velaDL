package com.mgp.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class SearchSourceType {
    APIBAY,
    YTS,
    NYAA_RSS,
    TORZNAB_RSS,
}

@Serializable
data class SearchSource(
    val id: String,
    val name: String,
    val type: SearchSourceType,
    val baseUrl: String,
    val apiKey: String = "",
    val enabled: Boolean = true,
)

@Serializable
data class MagnetResult(
    val id: String,
    val title: String,
    val magnetUri: String,
    val infoHash: String,
    val sizeBytes: Long,
    val seeders: Int,
    val leechers: Int,
    val sourceName: String,
    val category: String = "",
    val qualityTag: String = "",
)

@Serializable
data class TorrentFileEntry(
    val index: Int,
    val path: String,
    val sizeBytes: Long,
    val selected: Boolean = true,
)

enum class TaskStatus {
    QUEUED,
    METADATA,
    DOWNLOADING,
    SEEDING,
    PAUSED,
    COMPLETED,
    ERROR,
}

data class DownloadTask(
    val infoHash: String,
    val title: String,
    val magnetUri: String,
    val savePath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val downloadSpeedBytes: Long,
    val uploadSpeedBytes: Long,
    val peers: Int,
    val status: TaskStatus,
    val selectedFileIndices: List<Int> = emptyList(),
    val primaryMediaFile: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class AppSettings(
    val downloadSubDir: String = "Download/mgp",
    val dynamicColorEnabled: Boolean = true,
    val preferredPlayerPackage: String = "",
    val sequentialStreaming: Boolean = true,
    val searchHistory: List<String> = emptyList(),
    val sources: List<SearchSource> = defaultSources(),
) {
    companion object {
        fun defaultSources(): List<SearchSource> = listOf(
            SearchSource(
                id = "apibay",
                name = "APIBay",
                type = SearchSourceType.APIBAY,
                baseUrl = "https://apibay.org",
            ),
            SearchSource(
                id = "yts",
                name = "YTS",
                type = SearchSourceType.YTS,
                baseUrl = "https://yts.mx/api/v2",
            ),
            SearchSource(
                id = "nyaa",
                name = "Nyaa",
                type = SearchSourceType.NYAA_RSS,
                baseUrl = "https://nyaa.si/?page=rss",
            ),
        )
    }
}
