package com.mgp.app.data.remote

import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

interface TorrentSourceAdapter {
    val supportedType: SearchSourceType
    suspend fun search(query: String, source: SearchSource): List<MagnetResult>
}

class ApiBayAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.APIBAY

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        // Scaffold adapter for APIBay JSON endpoint (/q.php?q=...)
        return emptyList()
    }
}

class YtsAdapter(
    private val client: OkHttpClient,
    private val json: Json,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.YTS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        // Scaffold adapter for YTS list_movies.json endpoint
        return emptyList()
    }
}

class NyaaRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.NYAA_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        // Scaffold adapter for Nyaa RSS feed
        return emptyList()
    }
}

class TorznabRssAdapter(
    private val client: OkHttpClient,
) : TorrentSourceAdapter {
    override val supportedType = SearchSourceType.TORZNAB_RSS

    override suspend fun search(query: String, source: SearchSource): List<MagnetResult> {
        // Scaffold adapter for generic Torznab / RSS feeds
        return emptyList()
    }
}
