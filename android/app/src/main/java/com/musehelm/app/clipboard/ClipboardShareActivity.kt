package com.musehelm.app.clipboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.musehelm.app.MuseHelmApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles Android system Share (ACTION_SEND) for plain text and images so users can share
 * directly from WeChat, Gallery, or Browser to the PC clipboard with zero special permissions.
 */
class ClipboardShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition(open = true)

        val app = MuseHelmApp.instance
        val action = intent?.action
        val type = intent?.type.orEmpty()

        if (action != Intent.ACTION_SEND) {
            finish()
            return
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

        app.appScope.launch {
            val result = when {
                type.startsWith("image/") && sharedUri != null -> {
                    app.clipboardSync.pushImageUri(sharedUri, manual = true)
                }
                !sharedText.isNullOrBlank() -> {
                    app.clipboardSync.pushText(sharedText, manual = true)
                }
                sharedUri != null -> {
                    app.clipboardSync.pushImageUri(sharedUri, manual = true)
                }
                else -> Result.failure(IllegalArgumentException("不支持的分享内容"))
            }

            withContext(Dispatchers.Main) {
                val msg = result.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: "发送到电脑剪贴板失败" },
                )
                Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            }
            finish()
            disableTransition(open = false)
        }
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
