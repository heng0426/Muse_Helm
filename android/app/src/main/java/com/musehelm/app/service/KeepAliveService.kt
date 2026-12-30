package com.musehelm.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.musehelm.app.MainActivity
import com.musehelm.app.MuseHelmApp
import com.musehelm.app.clipboard.ClipboardRelayActivity
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.TransportMode

/**
 * Foreground Keep-Alive Service ensuring MIUI / Android 11 does not throttle or drop
 * the wireless WebSocket link while Xiaomi 11 stays docked on the desk.
 */
class KeepAliveService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createChannel()
        val ok = runCatching {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                buildNotification("已保持无线连接 · 剪贴板待命"),
                type,
            )
        }.isSuccess
        if (!ok) {
            isRunning = false
            stopSelf()
            return
        }
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            runCatching { MuseHelmApp.instance.floatingClipboard.exitMode() }
            runCatching { MuseHelmApp.instance.client.disconnect() }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_FLOATING_CLIPBOARD) {
            runCatching { MuseHelmApp.instance.floatingClipboard.exitMode() }
            return START_STICKY
        }
        val floatingActive = intent?.getBooleanExtra(EXTRA_FLOATING_ACTIVE, false)
            ?: runCatching { MuseHelmApp.instance.floatingClipboard.isModeActive.value }.getOrDefault(false)
        val status = intent?.getStringExtra(EXTRA_STATUS) ?: "已保持无线连接 · 剪贴板待命"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(status, floatingActive = floatingActive))
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        releaseLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MuseHelm::WirelessWakeLock")
            ?.apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm?.createWifiLock(mode, "MuseHelm::LowLatencyWifiLock")
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Muse Helm 无线保活",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持手机与电脑的低延迟无线控制台连接"
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String, floatingActive: Boolean = false): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pushClipIntent = Intent(this, ClipboardRelayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        val pushClipPi = PendingIntent.getActivity(
            this,
            1,
            pushClipIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP_SERVICE)
        val stopPi = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Muse Helm 控制台")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_upload, "推送剪贴板", pushClipPi)
        if (floatingActive) {
            val stopFloatingIntent = Intent(this, KeepAliveService::class.java)
                .setAction(ACTION_STOP_FLOATING_CLIPBOARD)
            val stopFloatingPi = PendingIntent.getService(
                this,
                3,
                stopFloatingIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭悬浮球", stopFloatingPi)
        }
        return builder
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "断开", stopPi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "muse_helm_keepalive"
        private const val NOTIF_ID = 28910
        private const val EXTRA_STATUS = "status"
        private const val EXTRA_FLOATING_ACTIVE = "floating_active"
        private const val ACTION_STOP_SERVICE = "com.musehelm.app.action.STOP_KEEPALIVE"
        private const val ACTION_STOP_FLOATING_CLIPBOARD = "com.musehelm.app.action.STOP_FLOATING_CLIPBOARD"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun formatStatusText(
            connState: ConnectionState,
            transport: TransportMode,
            clipboardEnabled: Boolean,
            floatingActive: Boolean = false,
        ): String {
            val link = when {
                connState == ConnectionState.CONNECTED && transport == TransportMode.TAILSCALE -> "Tailscale 直连"
                connState == ConnectionState.CONNECTED && transport == TransportMode.REMOTE_WSS -> "远程加密已连"
                connState == ConnectionState.CONNECTED && transport == TransportMode.USB -> "USB 极速已连"
                connState == ConnectionState.CONNECTED -> "局域网已连"
                connState == ConnectionState.RECONNECTING || connState == ConnectionState.CONNECTING -> "正在重连电脑..."
                else -> "待连接电脑"
            }
            val clip = when {
                floatingActive -> "悬浮剪贴板运行中"
                clipboardEnabled -> "剪贴板同步开"
                else -> "剪贴板已暂停"
            }
            return "$link · $clip"
        }

        fun start(
            context: Context,
            status: String = "已保持无线连接 · 剪贴板待命",
            floatingActive: Boolean = false,
        ) {
            val intent = Intent(context, KeepAliveService::class.java)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_FLOATING_ACTIVE, floatingActive)
            context.startForegroundService(intent)
        }

        fun updateStatus(
            context: Context,
            status: String,
            floatingActive: Boolean = false,
        ) {
            if (!isRunning) return
            val intent = Intent(context, KeepAliveService::class.java)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_FLOATING_ACTIVE, floatingActive)
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
    }
}
