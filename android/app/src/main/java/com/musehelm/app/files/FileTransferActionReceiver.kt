package com.musehelm.app.files

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.musehelm.app.MuseHelmApp

class FileTransferActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ft = runCatching { MuseHelmApp.instance.fileTransfer }.getOrNull() ?: return
        val batchId = intent.getStringExtra(FileTransferNotifier.EXTRA_BATCH_ID).orEmpty()
        val itemId = intent.getStringExtra(FileTransferNotifier.EXTRA_ITEM_ID).orEmpty()
        when (intent.action) {
            FileTransferNotifier.ACTION_ACCEPT_BATCH -> {
                if (batchId.isNotBlank()) ft.acceptBatch(batchId)
            }
            FileTransferNotifier.ACTION_REJECT_BATCH -> {
                if (batchId.isNotBlank()) ft.rejectBatch(batchId)
            }
            FileTransferNotifier.ACTION_CANCEL_ITEM -> {
                if (itemId.isNotBlank()) ft.cancelTransfer(itemId)
            }
        }
    }
}
