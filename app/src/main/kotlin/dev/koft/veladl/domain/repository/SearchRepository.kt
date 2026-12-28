package dev.koft.veladl.domain.repository

import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.SearchSource
import kotlinx.serialization.json.JsonElement

data class SearchOutcome(
    val results: List<MagnetResult>,
    val errors: List<String> = emptyList(),
    val nextCursors: Map<String, String> = emptyMap(),
) {
    val hasMore: Boolean
        get() = nextCursors.isNotEmpty()
}

interface SearchRepository {
    suspend fun searchPage(
        query: String,
        sources: List<SearchSource>,
        cursors: Map<String, String>,
        filters: Map<String, JsonElement> = emptyMap(),
        sortId: String = "default",
    ): Result<SearchOutcome>
}
