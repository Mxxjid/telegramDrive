package com.mxxjid.telegramdrive.core.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mxxjid.telegramdrive.MainActivity
import com.mxxjid.telegramdrive.TelegramDriveApp
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Data-sync Foreground Service keeping active Telegram transfers alive with low-frequency
 * throttled notifications (max 1 update / 500ms) and zero idle battery drain.
 */
class TransferForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotifyTimeMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val coordinator = (application as TelegramDriveApp).container.transferCoordinator

        if (intent?.action == ACTION_PAUSE_ALL) {
            serviceScope.launch {
                coordinator.pauseAllActive()
            }
            return START_NOT_STICKY
        }

        startInForeground(
            buildNotification(
                activeCount = coordinator.activeTransfersCount(),
                title = "Telegram Drive transfers",
                text = "Preparing background sync…",
                progressPercent = null,
            ),
        )

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                coordinator.transfers.collectLatest { list ->
                    val active = list.filter { it.status == TransferState.Running }
                    val queued = list.filter {
                        it.status == TransferState.Queued || it.status == TransferState.RateLimited
                    }
                    if (active.isEmpty() && queued.isEmpty()) {
                        stopForegroundAndSelf()
                        return@collectLatest
                    }

                    val now = android.os.SystemClock.elapsedRealtime()
                    val isStateBoundary = lastNotifyTimeMs == 0L
                    if (!isStateBoundary && now - lastNotifyTimeMs < NOTIFY_THROTTLE_MS) {
                        return@collectLatest
                    }
                    lastNotifyTimeMs = now

                    val lead = active.firstOrNull() ?: queued.first()
                    val totalActive = active.size + queued.size
                    val pct = if (lead.totalBytes > 0L) {
                        ((lead.transferredBytes * 100L) / lead.totalBytes).toInt().coerceIn(0, 100)
                    } else {
                        null
                    }
                    val speedText = if (lead.speedBytesPerSec > 0L) {
                        " · ${Formatters.formatSpeed(lead.speedBytesPerSec)}"
                    } else {
                        ""
                    }
                    val statusLine = when (lead.status) {
                        TransferState.RateLimited -> "Waiting for Telegram rate limit…"
                        TransferState.Queued -> "Queued ($totalActive pending)"
                        else -> "${lead.fileName}${speedText}"
                    }

                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(
                        NOTIFICATION_ID,
                        buildNotification(
                            activeCount = totalActive,
                            title = if (totalActive == 1) "1 active transfer" else "$totalActive active transfers",
                            text = statusLine,
                            progressPercent = pct,
                        ),
                    )
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "File Transfers",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Background uploads and downloads for Telegram Drive"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        activeCount: Int,
        title: String,
        text: String,
        progressPercent: Int?,
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val pauseIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Pause All", pausePending)

        if (progressPercent != null) {
            builder.setProgress(100, progressPercent, false)
        } else if (activeCount > 0) {
            builder.setProgress(0, 0, true)
        }

        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "telegram_drive_transfers"
        private const val NOTIFICATION_ID = 4102
        private const val NOTIFY_THROTTLE_MS = 500L
        const val ACTION_PAUSE_ALL = "com.mxxjid.telegramdrive.action.PAUSE_ALL"

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, TransferForegroundService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }
    }
}
