package dev.koft.veladl.data.remote

import android.util.Log
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.domain.model.parseTrackerLines
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.EngineRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Silent tracker subscription auto-syncer modeled after FlClash's profile auto-update loop:
 * - Evaluates all subscriptions immediately on startup (syncing any never-synced `lastSyncedAtMs == 0L`
 *   default subscription right away).
 * - Re-evaluates on a steady baseline cadence ([checkCadenceMs], default 20 min) and refreshes any
 *   subscription older than [syncIntervalMs] (default 24h).
 * - Never overwrites existing cached trackers or timestamps on failure.
 */
class TrackerAutoSyncer(
    private val settingsRepository: SettingsRepository,
    private val fetchTrackerListText: suspend (String) -> String,
    private val applyTrackers: suspend (AppSettings) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
    private val syncIntervalMs: Long = DEFAULT_SYNC_INTERVAL_MS,
    private val checkCadenceMs: Long = DEFAULT_CHECK_CADENCE_MS,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            while (isActive) {
                try {
                    syncDueSubscriptions()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    runCatching { Log.w(TAG, "Silent tracker auto-sync failed: ${t.message}") }
                }
                sleepMs(checkCadenceMs)
            }
        }
    }

    /**
     * Syncs every subscription that has never been synced (`lastSyncedAtMs <= 0L`) or whose
     * age is at least [syncIntervalMs]. Returns the number of subscriptions successfully updated.
     */
    suspend fun syncDueSubscriptions(): Int {
        val currentSettings = settingsRepository.settings.first()
        if (!currentSettings.trackerAutoSyncEnabled) return 0
        val subs = currentSettings.trackerSubscriptions
        if (subs.isEmpty()) return 0

        val effectiveIntervalMs = if (syncIntervalMs == DEFAULT_SYNC_INTERVAL_MS) {
            currentSettings.trackerAutoSyncIntervalHours
                .coerceIn(
                    AppSettings.MIN_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
                    AppSettings.MAX_TRACKER_AUTO_SYNC_INTERVAL_HOURS,
                ) * 60L * 60L * 1000L
        } else {
            syncIntervalMs
        }

        val now = nowMs()
        val due = subs.filter { sub ->
            val url = sub.url.trim()
            val validUrl = url.startsWith("http://", ignoreCase = true) ||
                url.startsWith("https://", ignoreCase = true)
            validUrl && (sub.lastSyncedAtMs <= 0L || (now - sub.lastSyncedAtMs) >= effectiveIntervalMs)
        }
        if (due.isEmpty()) return 0

        var updatedCount = 0
        for (sub in due) {
            val parsed = try {
                parseTrackerLines(fetchTrackerListText(sub.url.trim()))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "Failed to sync tracker subscription ${sub.id}: ${t.message}") }
                emptyList()
            }
            if (parsed.isNotEmpty()) {
                settingsRepository.updateTrackerSubscription(
                    id = sub.id,
                    trackers = parsed,
                    syncedAtMs = nowMs(),
                )
                updatedCount += 1
            }
        }

        if (updatedCount > 0) {
            val latest = settingsRepository.settings.first()
            applyTrackers(latest)
        }
        return updatedCount
    }

    companion object {
        private const val TAG = "TrackerAutoSyncer"
        /** FlClash default profile auto-update interval (24 hours). */
        const val DEFAULT_SYNC_INTERVAL_MS = 24L * 60L * 60L * 1000L
        /** FlClash baseline periodic check cadence (20 minutes). */
        const val DEFAULT_CHECK_CADENCE_MS = 20L * 60L * 1000L

        fun fromEngineRegistry(
            settingsRepository: SettingsRepository,
            trackerListClient: TrackerListClient,
            engineRegistry: EngineRegistry,
        ): TrackerAutoSyncer = TrackerAutoSyncer(
            settingsRepository = settingsRepository,
            fetchTrackerListText = trackerListClient::fetchTrackerListText,
            applyTrackers = { latest ->
                engineRegistry.applyConfigAll(
                    EngineNetworkConfig(
                        dhtEnabled = latest.dhtEnabled,
                        dhtBootstrapNodes = latest.dhtBootstrapNodes,
                        extraTrackers = latest.effectiveTrackers,
                        maxConnections = latest.maxConnections,
                        downloadLimitKbps = latest.downloadLimitKbps,
                        uploadLimitKbps = latest.uploadLimitKbps,
                        preferTcpSpeed = latest.preferTcpSpeed,
                        enableUtp = latest.enableUtp,
                        forceEncryption = latest.forceEncryption,
                        ipv6Mode = latest.ipv6Mode,
                        webSeedEnabled = latest.webSeedEnabled,
                        cloudSeedBaseUrl = latest.cloudSeedBaseUrl,
                    ),
                )
            },
        )
    }
}
