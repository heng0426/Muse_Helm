package com.musehelm.app.files

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.musehelm.app.MainActivity

class FileTransferNotifier(private val context: Context) {
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        val offerChannel = NotificationChannel(
            CHANNEL_OFFER,
            "电脑复制文件待收提醒",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "电脑复制文件时的低打扰静默待接收提醒"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        val transferChannel = NotificationChannel(
            CHANNEL_TRANSFER,
            "文件传输进度与完成",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "主动拖拽发送的文件确认、传输进度与接收完成提醒"
            setShowBadge(true)
        }
        nm.createNotificationChannel(offerChannel)
        nm.createNotificationChannel(transferChannel)
    }

    private fun openAppIntent(openFilesTab: Boolean = true): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (openFilesTab) putExtra(EXTRA_OPEN_FILES_TAB, true)
        }
        return PendingIntent.getActivity(
            context,
            28920,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun actionBroadcast(action: String, batchId: String = "", itemId: String = "", reqCode: Int): PendingIntent {
        val intent = Intent(context, FileTransferActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_BATCH_ID, batchId)
            putExtra(EXTRA_ITEM_ID, itemId)
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Low-priority, silent, single replaceable notification for PC copy-file offers. */
    fun showCopyOffer(batchId: String, title: String, body: String) {
        val notif = NotificationCompat.Builder(context, CHANNEL_OFFER)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent(true))
            .addAction(
                android.R.drawable.stat_sys_download,
                "接收",
                actionBroadcast(ACTION_ACCEPT_BATCH, batchId = batchId, reqCode = 28931),
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "忽略",
                actionBroadcast(ACTION_REJECT_BATCH, batchId = batchId, reqCode = 28932),
            )
            .build()
        runCatching { nm.notify(NOTIF_ID_OFFER, notif) }
    }

    /** Normal notification when a drag-push requires manual confirmation (Tailscale/Remote or > threshold). */
    fun showPushConfirm(batchId: String, title: String, body: String) {
        val notif = NotificationCompat.Builder(context, CHANNEL_TRANSFER)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(true))
            .addAction(
                android.R.drawable.stat_sys_download,
                "接收",
                actionBroadcast(ACTION_ACCEPT_BATCH, batchId = batchId, reqCode = 28933),
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "忽略",
                actionBroadcast(ACTION_REJECT_BATCH, batchId = batchId, reqCode = 28934),
            )
            .build()
        runCatching { nm.notify(NOTIF_ID_OFFER, notif) }
    }

    fun dismissOffer() {
        runCatching { nm.cancel(NOTIF_ID_OFFER) }
    }

    fun showProgress(itemId: String, title: String, text: String, percent: Int, isUpload: Boolean) {
        val notif = NotificationCompat.Builder(context, CHANNEL_TRANSFER)
            .setSmallIcon(
                if (isUpload) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_download,
            )
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setContentIntent(openAppIntent(true))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "取消",
                actionBroadcast(ACTION_CANCEL_ITEM, itemId = itemId, reqCode = 28935),
            )
            .build()
        runCatching { nm.notify(NOTIF_ID_PROGRESS, notif) }
    }

    fun dismissProgress() {
        runCatching { nm.cancel(NOTIF_ID_PROGRESS) }
    }

    fun showCompleted(
        itemId: String,
        title: String,
        body: String,
        contentUri: Uri? = null,
        mimeType: String? = null,
    ) {
        val tapIntent = if (contentUri != null && !mimeType.isNullOrBlank()) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                context,
                (itemId.hashCode() and 0x7FFF) + 30000,
                Intent.createChooser(viewIntent, "打开文件"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            openAppIntent(true)
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_TRANSFER)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(tapIntent)
            .build()
        val id = NOTIF_ID_DONE_BASE + (itemId.hashCode() and 0x3FF)
        runCatching { nm.notify(id, notif) }
    }

    companion object {
        const val CHANNEL_OFFER = "muse_helm_file_offer"
        const val CHANNEL_TRANSFER = "muse_helm_file_transfer"
        const val NOTIF_ID_OFFER = 28920
        const val NOTIF_ID_PROGRESS = 28921
        const val NOTIF_ID_DONE_BASE = 29000

        const val EXTRA_OPEN_FILES_TAB = "open_files_tab"
        const val EXTRA_BATCH_ID = "batch_id"
        const val EXTRA_ITEM_ID = "item_id"

        const val ACTION_ACCEPT_BATCH = "com.musehelm.app.files.ACCEPT_BATCH"
        const val ACTION_REJECT_BATCH = "com.musehelm.app.files.REJECT_BATCH"
        const val ACTION_CANCEL_ITEM = "com.musehelm.app.files.CANCEL_ITEM"
    }
}
