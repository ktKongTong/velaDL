package com.mgp.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.mgp.app.R
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.torrent.TorrentEngineManager
import org.koin.android.ext.android.inject

class TorrentForegroundService : LifecycleService() {

    private val torrentEngineManager: TorrentEngineManager by inject()
    private val localStreamServer: LocalStreamServer by inject()

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        torrentEngineManager.start()
        localStreamServer.start()
        return START_STICKY
    }

    override fun onDestroy() {
        localStreamServer.stop()
        torrentEngineManager.stop()
        super.onDestroy()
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

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("磁力引擎与本地流媒体服务运行中")
            .setOngoing(true)
            .build()

    companion object {
        const val CHANNEL_ID = "mgp_torrent_service"
        const val NOTIFICATION_ID = 1001
    }
}
