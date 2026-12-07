package com.youfeng.pabox

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Keeps the active Steam installation running while PABox is in the background. */
class DownloadKeepAliveService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.steam_background_install))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "rd_download"
        private const val NOTIFICATION_ID = 4242
        private var nextSession = 0L
        private var activeSession = 0L

        @JvmStatic
        @Synchronized
        fun start(context: Context): Long {
            val session = ++nextSession
            val application = context.applicationContext
            ContextCompat.startForegroundService(
                application, Intent(application, DownloadKeepAliveService::class.java)
            )
            activeSession = session
            return session
        }

        @JvmStatic
        @Synchronized
        fun stop(context: Context, session: Long) {
            if (session == 0L || activeSession != session) return
            activeSession = 0L
            val application = context.applicationContext
            application.stopService(Intent(application, DownloadKeepAliveService::class.java))
        }
    }
}
