package com.mgp.app.service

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
import com.mgp.app.MainActivity
import com.mgp.app.R
import com.mgp.app.domain.model.TaskStatus
import com.mgp.app.domain.model.parseTrackerLines
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.domain.repository.TaskRepository
import com.mgp.app.download.DownloadTaskManager
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.torrent.TorrentEngineRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.android.ext.android.inject

class TorrentForegroundService : LifecycleService() {

    private val torrentEngineManager: TorrentEngineRouter by inject()
    private val downloadTaskManager: DownloadTaskManager by inject()
    private val localStreamServer: LocalStreamServer by inject()
    private val taskRepository: TaskRepository by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val okHttpClient: OkHttpClient by inject()

    private var syncJob: Job? = null
    private var lastNotificationText: String? = null
    private var idleTicks = 0

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(
            NOTIFICATION_ID,
            buildNotification("磁力引擎与本地流服务运行中"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )

        torrentEngineManager.start()
        localStreamServer.ensureStarted()
        idleTicks = 0

        if (syncJob == null) {
            syncJob = lifecycleScope.launch {
                val currentSettings = settingsRepository.settings.first()
                torrentEngineManager.switchEngine(currentSettings.torrentEngine)
                downloadTaskManager.updateStorageMode(currentSettings.storageMode)
                torrentEngineManager.updateStorageMode(currentSettings.storageMode)
                downloadTaskManager.updateMaxConcurrentDownloads(currentSettings.maxConcurrentDownloads)
                torrentEngineManager.updateNetworkConfig(
                    dhtEnabled = currentSettings.dhtEnabled,
                    dhtBootstrapNodes = currentSettings.dhtBootstrapNodes,
                    extraTrackers = currentSettings.effectiveTrackers,
                    maxConnections = currentSettings.maxConnections,
                    downloadLimitKbps = currentSettings.downloadLimitKbps,
                    uploadLimitKbps = currentSettings.uploadLimitKbps,
                    preferTcpSpeed = currentSettings.preferTcpSpeed,
                    enableUtp = currentSettings.enableUtp,
                    forceEncryption = currentSettings.forceEncryption,
                    ipv6Mode = currentSettings.ipv6Mode,
                    streamingStrategy = currentSettings.streamingStrategy,
                    webSeedEnabled = currentSettings.webSeedEnabled,
                    cloudSeedBaseUrl = currentSettings.cloudSeedBaseUrl,
                )
                if (currentSettings.syncedTrackers.isEmpty() &&
                    currentSettings.trackerListUpdatedAtMs == 0L &&
                    currentSettings.trackerListUrl.isNotBlank()
                ) {
                    launch { autoSyncInitialTrackerList(currentSettings.trackerListUrl) }
                }
                downloadTaskManager.restoreSavedTasks(currentSettings.sequentialStreaming)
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

    private suspend fun autoSyncInitialTrackerList(url: String) {
        val parsed = withTimeoutOrNull(8_000L) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(url.trim())
                        .header("User-Agent", "mgp/1.0")
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) emptyList() else parseTrackerLines(resp.body.string())
                    }
                }.getOrDefault(emptyList())
            }
        }.orEmpty()
        if (parsed.isNotEmpty()) {
            settingsRepository.saveTrackerList(url.trim(), parsed, System.currentTimeMillis())
            val latest = settingsRepository.settings.first()
            torrentEngineManager.updateNetworkConfig(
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
                streamingStrategy = latest.streamingStrategy,
                webSeedEnabled = latest.webSeedEnabled,
                cloudSeedBaseUrl = latest.cloudSeedBaseUrl,
            )
        }
    }

    override fun onDestroy() {
        syncJob?.cancel()
        syncJob = null
        localStreamServer.stop()
        torrentEngineManager.stop()
        super.onDestroy()
    }

    private suspend fun updateNotificationFromState(): Boolean {
        val tasks = taskRepository.getAllTasks()
        val activeCount = tasks.count {
            it.status == TaskStatus.DOWNLOADING ||
                it.status == TaskStatus.PLAYABLE ||
                it.status == TaskStatus.PARSING ||
                it.status == TaskStatus.WAITING ||
                it.status == TaskStatus.STREAMING
        }
        val stream = localStreamServer.status.value
        val text = buildString {
            if (stream.activeStreamUrl != null) {
                append("流服务运行中 · 127.0.0.1:${stream.port}")
            } else {
                append("本地流服务就绪 · 127.0.0.1:${stream.port}")
            }
            if (activeCount > 0) {
                append(" · $activeCount 个活跃任务")
            }
        }
        if (text != lastNotificationText) {
            lastNotificationText = text
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        }
        return activeCount == 0 && stream.activeStreamUrl == null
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
        const val CHANNEL_ID = "mgp_torrent_service"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_SERVICE = "com.mgp.app.STOP_SERVICE"
        private const val SYNC_INTERVAL_MS = 500L
        private const val IDLE_STOP_TICKS = 60 // 30s grace period before stopping idle FGS

        fun ensureRunning(context: Context) {
            val intent = Intent(context, TorrentForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
