package com.mgp.app.data.prefs

import android.content.Context
import com.mgp.app.domain.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class TrackerSubscription(
    val id: String,
    val url: String,
    val label: String = "",
    val trackers: List<String> = emptyList(),
    val lastSyncedAtMs: Long = 0L,
)

/**
 * Stores multiple Tracker list subscriptions independently of [AppSettings] to avoid schema churn.
 * Seeds a single default subscription preset when empty.
 */
object TrackerSubscriptionStore {
    private const val PREFS_NAME = "mgp_tracker_subs"
    private const val KEY_LIST = "subscriptions_json"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _subscriptions = MutableStateFlow<List<TrackerSubscription>>(emptyList())
    val subscriptions: StateFlow<List<TrackerSubscription>> = _subscriptions.asStateFlow()

    @Volatile
    private var initialized = false

    fun ensureLoaded(
        context: Context,
        legacyUrl: String = AppSettings.DEFAULT_TRACKER_LIST_URL,
        legacySyncedTrackers: List<String> = emptyList(),
        legacyUpdatedAtMs: Long = 0L,
    ) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_LIST, null)
            val loaded = raw?.let {
                runCatching { json.decodeFromString<List<TrackerSubscription>>(it) }.getOrNull()
            }
            val initial = if (loaded != null) {
                loaded
            } else {
                val seedUrl = legacyUrl.trim().ifBlank { AppSettings.DEFAULT_TRACKER_LIST_URL }
                listOf(
                    TrackerSubscription(
                        id = "default_best",
                        url = seedUrl,
                        label = if (seedUrl == AppSettings.DEFAULT_TRACKER_LIST_URL) "TrackersList Best" else "",
                        trackers = legacySyncedTrackers,
                        lastSyncedAtMs = legacyUpdatedAtMs,
                    ),
                )
            }
            // Self-heal: an earlier race seeded a default URL with empty trackers before DataStore emitted.
            val healed = if (loaded != null) {
                loaded.map { sub ->
                    val looksLikeStaleSeed = legacySyncedTrackers.isNotEmpty() && sub.trackers.isEmpty() &&
                        (sub.url == AppSettings.DEFAULT_TRACKER_LIST_URL || sub.id == "default_best")
                    if (looksLikeStaleSeed) {
                        val migratedUrl = legacyUrl.trim().ifBlank { sub.url }
                        val migratedLabel = when (migratedUrl) {
                            AppSettings.DEFAULT_TRACKER_LIST_URL -> sub.label.ifBlank { "TrackersList Best" }
                            "https://cf.trackerslist.com/all.txt" -> "TrackersList All"
                            else -> if (sub.label == "TrackersList Best") "" else sub.label
                        }
                        sub.copy(
                            url = migratedUrl,
                            label = migratedLabel,
                            trackers = legacySyncedTrackers,
                            lastSyncedAtMs = legacyUpdatedAtMs,
                        )
                    } else if (sub.label == "TrackersList Best" && sub.url == "https://cf.trackerslist.com/all.txt") {
                        sub.copy(label = "TrackersList All")
                    } else {
                        sub
                    }
                }
            } else {
                initial
            }
            _subscriptions.value = healed
            if (raw == null || healed != loaded) {
                persist(context, healed)
            }
            initialized = true
        }
    }

    fun add(context: Context, url: String, label: String = ""): TrackerSubscription? {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) return null
        ensureLoaded(context)
        val existing = _subscriptions.value.firstOrNull { it.url.equals(cleaned, ignoreCase = true) }
        if (existing != null) return existing
        val created = TrackerSubscription(
            id = "sub_${UUID.randomUUID().toString().take(8)}",
            url = cleaned,
            label = label.trim(),
        )
        val next = _subscriptions.value + created
        _subscriptions.value = next
        persist(context, next)
        return created
    }

    fun remove(context: Context, id: String) {
        ensureLoaded(context)
        val next = _subscriptions.value.filterNot { it.id == id }
        _subscriptions.value = next
        persist(context, next)
    }

    fun updateSynced(context: Context, id: String, trackers: List<String>, syncedAtMs: Long) {
        ensureLoaded(context)
        val next = _subscriptions.value.map { sub ->
            if (sub.id == id) sub.copy(trackers = trackers, lastSyncedAtMs = syncedAtMs) else sub
        }
        _subscriptions.value = next
        persist(context, next)
    }

    fun allSyncedTrackers(): List<String> =
        _subscriptions.value
            .asSequence()
            .flatMap { it.trackers.asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    private fun persist(context: Context, list: List<TrackerSubscription>) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, json.encodeToString(list))
            .apply()
    }
}
