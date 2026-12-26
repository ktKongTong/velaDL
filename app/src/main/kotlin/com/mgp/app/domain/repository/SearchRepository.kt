package com.mgp.app.domain.repository

import com.mgp.app.domain.model.MagnetResult
import com.mgp.app.domain.model.SearchSource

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
    ): Result<SearchOutcome>
}
