package com.musehelm.app.floating

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.musehelm.app.MuseHelmApp

/**
 * Optional, privacy-bounded accessibility helper that ONLY observes copy/cut triggers
 * while Floating Clipboard Mode is active and Muse Helm is in the background.
 */
class ClipboardAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTriggerAtMs: Long = 0L
    private var pendingCaptureRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        runCatching { MuseHelmApp.instance.floatingClipboard.onAccessibilityServiceConnected(true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val controller = runCatching { MuseHelmApp.instance.floatingClipboard }.getOrNull() ?: return
        if (!controller.shouldObserveAccessibilityEvents()) return

        val nowMs = SystemClock.elapsedRealtime()
        val texts = event.text.mapNotNull { it?.toString() }
        val triggered = AccessibilityCopyHeuristics.shouldTriggerClipboardCapture(
            eventType = event.eventType,
            packageName = event.packageName?.toString(),
            ownPackageName = packageName,
            isPassword = event.isPassword,
            texts = texts,
            contentDescription = event.contentDescription?.toString(),
            lastTriggerAtMs = lastTriggerAtMs,
            nowMs = nowMs,
            suppressNotificationEvents = controller.shouldSuppressNotificationEvents(),
        )
        if (!triggered) return

        lastTriggerAtMs = nowMs
        pendingCaptureRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingCaptureRunnable = null
            if (controller.shouldObserveAccessibilityEvents()) {
                controller.onAccessibilityCopyTriggered()
            }
        }
        pendingCaptureRunnable = runnable
        // Give the source app a short beat to commit the copied content to ClipboardManager.
        mainHandler.postDelayed(runnable, COPY_COMMIT_DELAY_MS)
    }

    override fun onInterrupt() {
        cancelPendingCapture()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cancelPendingCapture()
        runCatching { MuseHelmApp.instance.floatingClipboard.onAccessibilityServiceConnected(false) }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cancelPendingCapture()
        runCatching { MuseHelmApp.instance.floatingClipboard.onAccessibilityServiceConnected(false) }
        super.onDestroy()
    }

    private fun cancelPendingCapture() {
        pendingCaptureRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCaptureRunnable = null
    }

    companion object {
        private const val COPY_COMMIT_DELAY_MS = 140L
    }
}
