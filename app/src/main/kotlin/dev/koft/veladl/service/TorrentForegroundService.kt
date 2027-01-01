package dev.koft.veladl.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.koft.veladl.MainActivity
import dev.koft.veladl.R
import dev.koft.veladl.data.remote.TrackerListClient
import dev.koft.veladl.domain.model.DownloadTask
import dev.koft.veladl.domain.model.TaskStatus
import dev.koft.veladl.domain.model.formatSpeed
import dev.koft.veladl.domain.model.parseTrackerLines
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.download.DownloadTaskManager
import dev.koft.veladl.engine.EngineNetworkConfig
import dev.koft.veladl.engine.fromSettings
import dev.koft.veladl.engine.EngineRegistry
import dev.koft.veladl.engine.ProtocolFamily
import dev.koft.veladl.cast.CastSessionManager
import dev.koft.veladl.server.LocalStreamServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.inject

class TorrentForegroundService : LifecycleService() {

    private val engineRegistry: EngineRegistry by inject()
    private val downloadTaskManager: DownloadTaskManager by inject()
    private val localStreamServer: LocalStreamServer by inject()
    private val castSessionManager: CastSessionManager by inject()
    private val taskRepository: TaskRepository by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val trackerListClient: TrackerListClient by inject()

    private var syncJob: Job? = null
    private var lastNotificationText: String? = null
    private var lastNotificationNotifyMs: Long = 0L
    private var lastActiveCount: Int = -1
    private var idleTicks = 0

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        startForeground(
            NOTIFICATION_ID,
            buildNotification("下载服务运行中"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )

        idleTicks = 0

        if (syncJob == null) {
            syncJob = lifecycleScope.launch {
                val currentSettings = settingsRepository.settings.first()
                engineRegistry.setDefaultEngine(ProtocolFamily.TORRENT, currentSettings.torrentEngineId)
                engineRegistry.startDefaultTorrentEngine()
                localStreamServer.ensureStarted()
                downloadTaskManager.updateStorageMode(currentSettings.storageMode)
                engineRegistry.updateStorageModeAll(currentSettings.storageMode)
                downloadTaskManager.updateMaxConcurrentDownloads(currentSettings.maxConcurrentDownloads)
                engineRegistry.applyConfigAll(EngineNetworkConfig.fromSettings(currentSettings))
                val firstSub = currentSettings.trackerSubscriptions.firstOrNull()
                if (firstSub != null &&
                    firstSub.trackers.isEmpty() &&
                    firstSub.lastSyncedAtMs == 0L &&
                    firstSub.url.isNotBlank()
                ) {
                    launch { autoSyncInitialTrackerList(firstSub.id, firstSub.url) }
                }
                // Restore saved tasks concurrently so a slow metadata fetch never delays progress sync.
                launch {
                    runCatching {
                        downloadTaskManager.restoreSavedTasks(currentSettings.sequentialStreaming)
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                    }
                }
                while (isActive) {
                    downloadTaskManager.syncTasksToDatabase()
                    val isIdle = updateNotificationFromState()
                    if (isIdle) {
                        idleTicks += 1
                        if (idleTicks >= IDLE_STOP_TICKS) {
                            stopSelf()
                            break
                        }
                    } else {
                        idleTicks = 0
                    }
                    delay(SYNC_INTERVAL_MS)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun autoSyncInitialTrackerList(subId: String, url: String) {
        val parsed = withTimeoutOrNull(8_000L) {
            runCatching {
                parseTrackerLines(trackerListClient.fetchTrackerListText(url.trim()))
            }.getOrDefault(emptyList())
        }.orEmpty()
        if (parsed.isNotEmpty()) {
            settingsRepository.updateTrackerSubscription(subId, parsed, System.currentTimeMillis())
            val latest = settingsRepository.settings.first()
            engineRegistry.applyConfigAll(EngineNetworkConfig.fromSettings(latest))
        }
    }

    override fun onDestroy() {
        syncJob?.cancel()
        syncJob = null
        castSessionManager.stopAll()
        localStreamServer.stop()
        engineRegistry.stopAll()
        super.onDestroy()
    }

    private suspend fun updateNotificationFromState(): Boolean {
        val tasks = taskRepository.getAllTasks()
        val activeCount = tasks.count(::isActiveNotificationTask)
        val stream = localStreamServer.status.value
        val isCasting = castSessionManager.isActiveForService
        val text = formatNotificationText(
            tasks = tasks,
            isStreaming = stream.activeStreamUrl != null,
            isCasting = isCasting,
        )
        val now = System.currentTimeMillis()
        val countChanged = activeCount != lastActiveCount
        if (text != lastNotificationText && (countChanged || now - lastNotificationNotifyMs >= NOTIFY_THROTTLE_MS)) {
            lastNotificationText = text
            lastNotificationNotifyMs = now
            lastActiveCount = activeCount
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        }
        return activeCount == 0 && stream.activeStreamUrl == null && !isCasting
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.torrent_service_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.torrent_service_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "vela_torrent_service"
        const val NOTIFICATION_ID = 1001
        private const val SYNC_INTERVAL_MS = 500L
        private const val NOTIFY_THROTTLE_MS = 1_000L
        private const val IDLE_STOP_TICKS = 60 // 30s grace period before stopping idle FGS

        internal fun isActiveNotificationTask(task: DownloadTask): Boolean =
            task.status == TaskStatus.DOWNLOADING ||
                task.status == TaskStatus.PLAYABLE ||
                task.status == TaskStatus.PARSING ||
                task.status == TaskStatus.WAITING ||
                task.status == TaskStatus.STREAMING

        internal fun formatNotificationText(
            tasks: List<DownloadTask>,
            isStreaming: Boolean,
            isCasting: Boolean = false,
        ): String {
            val activeTasks = tasks.filter(::isActiveNotificationTask)
            val activeCount = activeTasks.size
            val downloadSpeed = activeTasks.sumOf { it.downloadSpeedBytes.coerceAtLeast(0L) }
            val uploadSpeed = tasks
                .filter { it.status != TaskStatus.PAUSED && it.status != TaskStatus.ERROR }
                .sumOf { it.uploadSpeedBytes.coerceAtLeast(0L) }

            val parts = buildList {
                if (activeCount > 0) {
                    add("$activeCount 个任务下载中")
                }
                if (downloadSpeed > 0L) {
                    add("↓ ${formatSpeed(downloadSpeed)}")
                }
                if (uploadSpeed > 0L) {
                    add("↑ ${formatSpeed(uploadSpeed)}")
                }
            }
            return when {
                parts.isNotEmpty() -> parts.joinToString(" · ")
                isCasting -> "正在投屏"
                isStreaming -> "正在播放"
                else -> "下载服务运行中"
            }
        }

        fun ensureRunning(context: Context) {
            val intent = Intent(context, TorrentForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
