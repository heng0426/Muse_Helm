package com.musehelm.app.clipboard

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.musehelm.app.MuseHelmApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Zero-privilege translucent one-shot activity triggered from the persistent notification action
 * or Quick Settings Tile. Acquires window focus briefly so Android 10+ grants clipboard read access,
 * pushes the current clipboard to PC, shows a brief Toast, and finishes immediately.
 */
class ClipboardRelayActivity : Activity() {
    private var dispatched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition(open = true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || dispatched) return
        dispatched = true

        val app = MuseHelmApp.instance
        app.appScope.launch {
            // Brief yield so MIUI/Android clipboard service registers window focus cleanly
            delay(40)
            val result = app.clipboardSync.pushCurrentSystemClipboard(manual = true)
            withContext(Dispatchers.Main) {
                val text = result.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: "推送剪贴板失败" },
                )
                Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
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
