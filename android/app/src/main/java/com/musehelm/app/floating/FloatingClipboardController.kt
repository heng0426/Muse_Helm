package com.musehelm.app.floating

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import com.musehelm.app.MuseHelmApp
import com.musehelm.app.clipboard.ClipboardSyncManager
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.network.MuseHelmClient
import com.musehelm.app.service.KeepAliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class EnterFloatingResult {
    ENTERED,
    ALREADY_ACTIVE,
    NOT_PAIRED,
    NEEDS_OVERLAY_PERMISSION,
}

/**
 * Process-scoped coordinator for Floating Clipboard Mode.
 * Keeps the floating ball hidden while Muse Helm itself is in the foreground,
 * and shows it across all other apps until explicitly closed.
 */
class FloatingClipboardController(
    private val appContext: Context,
    private val appRuntime: MuseHelmApp,
    private val scope: CoroutineScope,
    private val prefs: PrefsStore,
    private val client: MuseHelmClient,
    private val clipboardSync: ClipboardSyncManager,
    private val haptics: HapticEngine,
) {
    private val _isModeActive = MutableStateFlow(false)
    val isModeActive = _isModeActive.asStateFlow()

    private val _isAutoCaptureEnabled = MutableStateFlow(prefs.floatingClipboardAutoCapture)
    val isAutoCaptureEnabled = _isAutoCaptureEnabled.asStateFlow()

    private val _isAccessibilityServiceConnected = MutableStateFlow(false)
    val isAccessibilityServiceConnected = _isAccessibilityServiceConnected.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.floatingBallHaptics)
    val hapticsEnabled = _hapticsEnabled.asStateFlow()

    private val _rippleEnabled = MutableStateFlow(prefs.floatingBallRipple)
    val rippleEnabled = _rippleEnabled.asStateFlow()

    private val _capsuleEnabled = MutableStateFlow(prefs.floatingBallCapsule)
    val capsuleEnabled = _capsuleEnabled.asStateFlow()

    private val overlay = FloatingClipboardOverlay(
        appContext = appContext,
        scope = scope,
        prefs = prefs,
        client = client,
        clipboardSync = clipboardSync,
        haptics = haptics,
        controller = this,
    )

    init {
        refreshAccessibilityConnectedState()

        scope.launch {
            clipboardSync.syncActivity.collect { activity ->
                if (_isModeActive.value && !appRuntime.isAppInForeground) {
                    overlay.showSyncFeedback(activity)
                }
            }
        }
        scope.launch {
            client.connectionState.collect {
                if (_isModeActive.value) {
                    overlay.refreshStatusAppearance()
                }
            }
        }
        scope.launch {
            client.transportMode.collect {
                if (_isModeActive.value) {
                    overlay.refreshStatusAppearance()
                }
            }
        }
        scope.launch {
            _isAutoCaptureEnabled.collect {
                if (_isModeActive.value) {
                    overlay.refreshStatusAppearance()
                }
            }
        }
        scope.launch {
            _isAccessibilityServiceConnected.collect {
                if (_isModeActive.value) {
                    overlay.refreshStatusAppearance()
                }
            }
        }
    }

    fun canDrawOverlays(): Boolean = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)

    fun enterMode(): EnterFloatingResult {
        if (!prefs.hasCredentials()) return EnterFloatingResult.NOT_PAIRED
        if (!canDrawOverlays()) return EnterFloatingResult.NEEDS_OVERLAY_PERMISSION

        // Ensure local clipboard sync & KeepAliveService are ready without altering other PC settings.
        clipboardSync.setLocalEnabled(true)
        clipboardSync.setAutoReceive(true)
        runCatching {
            KeepAliveService.start(
                appContext,
                KeepAliveService.formatStatusText(
                    connState = client.connectionState.value,
                    transport = client.transportMode.value,
                    clipboardEnabled = true,
                    floatingActive = true,
                ),
                floatingActive = true,
            )
        }
        if (client.connectionState.value != ConnectionState.CONNECTED) {
            client.reconnectNow(preferLan = false)
        }

        val wasActive = _isModeActive.value
        _isModeActive.value = true
        refreshAccessibilityConnectedState()
        appRuntime.updateKeepAliveNotificationIfRunning()
        FloatingClipboardTileService.requestRefresh(appContext)

        if (!appRuntime.isAppInForeground) {
            overlay.show()
        } else {
            // MainActivity calls moveTaskToBack(true) right after ENTERED; double-check shortly in case
            // the host was already pausing or transitioning away.
            scope.launch {
                delay(250L)
                if (_isModeActive.value && !appRuntime.isAppInForeground) {
                    overlay.show()
                }
            }
        }
        return if (wasActive) EnterFloatingResult.ALREADY_ACTIVE else EnterFloatingResult.ENTERED
    }

    fun exitMode() {
        if (!_isModeActive.value) {
            overlay.hideAll()
            return
        }
        _isModeActive.value = false
        overlay.hideAll()
        appRuntime.updateKeepAliveNotificationIfRunning()
        FloatingClipboardTileService.requestRefresh(appContext)
    }

    fun onHostForegroundChanged(inForeground: Boolean) {
        refreshAccessibilityConnectedState()
        if (!_isModeActive.value) return
        if (inForeground) {
            overlay.hideAll()
        } else {
            if (!canDrawOverlays()) {
                exitMode()
                return
            }
            overlay.show()
        }
    }

    fun setAutoCaptureEnabled(enabled: Boolean) {
        prefs.floatingClipboardAutoCapture = enabled
        _isAutoCaptureEnabled.value = enabled
        refreshAccessibilityConnectedState()
    }

    fun setHapticsEnabled(enabled: Boolean) {
        prefs.floatingBallHaptics = enabled
        _hapticsEnabled.value = enabled
    }

    fun setRippleEnabled(enabled: Boolean) {
        prefs.floatingBallRipple = enabled
        _rippleEnabled.value = enabled
    }

    fun setCapsuleEnabled(enabled: Boolean) {
        prefs.floatingBallCapsule = enabled
        _capsuleEnabled.value = enabled
    }

    fun shouldVibrateOnSync(): Boolean =
        if (_isModeActive.value && !appRuntime.isAppInForeground) _hapticsEnabled.value else true

    fun onAccessibilityServiceConnected(connected: Boolean) {
        _isAccessibilityServiceConnected.value = connected
    }

    fun refreshAccessibilityConnectedState() {
        // Live binding state is driven by ClipboardAccessibilityService callbacks.
    }

    fun isAccessibilityReady(): Boolean =
        _isAccessibilityServiceConnected.value || isAccessibilityServiceEnabledInSettings()

    fun isAccessibilityServiceEnabledInSettings(): Boolean {
        return runCatching {
            val expected = ComponentName(appContext, ClipboardAccessibilityService::class.java)
            val setting = Settings.Secure.getString(
                appContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(setting)
            while (splitter.hasNext()) {
                val component = ComponentName.unflattenFromString(splitter.next())
                if (component == expected) return true
            }
            false
        }.getOrDefault(false)
    }

    fun isAutoCaptureEffective(): Boolean =
        _isAutoCaptureEnabled.value && _isAccessibilityServiceConnected.value

    fun shouldObserveAccessibilityEvents(): Boolean =
        _isModeActive.value && _isAutoCaptureEnabled.value && !appRuntime.isAppInForeground

    fun shouldSuppressNotificationEvents(): Boolean =
        clipboardSync.isWithinApplySuppressionWindow()

    fun onAccessibilityCopyTriggered() {
        if (!shouldObserveAccessibilityEvents()) return
        overlay.captureAndPushClipboard(manual = false)
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }
    }

    fun overlayPermissionIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            android.net.Uri.parse("package:${appContext.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
