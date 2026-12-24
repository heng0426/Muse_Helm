package com.musehelm.app.files

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import com.musehelm.app.MuseHelmApp

/**
 * Handles Android system Share (ACTION_SEND / ACTION_SEND_MULTIPLE) for arbitrary files,
 * opening each stream while the Activity still holds the temporary URI read grant.
 */
class FileShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition(open = true)

        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> {
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }

        if (uris.isEmpty()) {
            Toast.makeText(applicationContext, "未检测到可发送的文件", Toast.LENGTH_SHORT).show()
            finish()
            disableTransition(open = false)
            return
        }

        val sources = uris.map { uri ->
            val (name, size) = queryMeta(uri)
            val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
                ?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
            val opened = runCatching { contentResolver.openInputStream(uri) }.getOrNull()
            PreparedUploadSource(
                displayName = name,
                mimeType = mime,
                sizeBytes = size,
                openStream = { runCatching { applicationContext.contentResolver.openInputStream(uri) }.getOrNull() },
                preOpenedStream = opened,
            )
        }

        MuseHelmApp.instance.fileTransfer.uploadPreparedSources(sources)
        val label = if (sources.size == 1) sources[0].displayName else "${sources.size} 个文件"
        Toast.makeText(applicationContext, "开始发送到电脑：$label", Toast.LENGTH_SHORT).show()

        finish()
        disableTransition(open = false)
    }

    private fun queryMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    private fun disableTransition(open: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                if (open) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE,
                0,
                0,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
