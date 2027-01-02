package dev.koft.veladl.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class TrackerSubscription(
    val id: String,
    val url: String,
    val label: String = "",
    val trackers: List<String> = emptyList(),
    val lastSyncedAtMs: Long = 0L,
) {
    companion object {
        const val DEFAULT_ID = "default_best"
        const val DEFAULT_LABEL = "TrackersList Best"

        fun defaultList(): List<TrackerSubscription> = listOf(
            TrackerSubscription(
                id = DEFAULT_ID,
                url = AppSettings.DEFAULT_TRACKER_LIST_URL,
                label = DEFAULT_LABEL,
            ),
        )
    }
}
