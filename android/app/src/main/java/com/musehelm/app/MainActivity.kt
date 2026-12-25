package com.musehelm.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import android.graphics.Color as AndroidColor
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.musehelm.app.files.FileTransferNotifier
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.service.KeepAliveService
import com.musehelm.app.ui.screens.DeckScreen
import com.musehelm.app.ui.screens.QrScannerOverlay
import com.musehelm.app.ui.theme.MuseHelmTheme

class MainActivity : ComponentActivity() {
    private val vm: ConsoleViewModel by viewModels()
    private var pendingMicAction: (() -> Unit)? = null
    private var showQrScannerState by mutableStateOf(false)

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            pendingMicAction?.invoke()
        } else {
            vm.showBanner("需要麦克风权限才能使用按住说话", BannerLevel.WARNING)
        }
        pendingMicAction = null
    }

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showQrScannerState = true
        } else {
            vm.showBanner("需要相机权限才能扫码配对，也可手动输入配对码", BannerLevel.WARNING)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        // Start Foreground Keep-Alive service for uninterrupted LAN connection on MIUI / Android 11
        runCatching { KeepAliveService.start(this) }
        if (intent?.getBooleanExtra(FileTransferNotifier.EXTRA_OPEN_FILES_TAB, false) == true) {
            vm.requestOpenFilesSheet()
        }

        setContent {
            val themeMode by vm.themeMode.collectAsState()
            val keepOn by vm.keepScreenOn.collectAsState()
            val hideLandscapeStatusBar by vm.landscapeHideStatusBar.collectAsState()
            val inStandby by vm.inStandby.collectAsState()
            val wakePulse by vm.wakePulse.collectAsState()
            val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val sysDark = isSystemInDarkTheme()
            val isDarkUi = inStandby || when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> sysDark
            }

            // Keep status/nav bar icons high-contrast and honor landscape status-bar hiding toggle
            LaunchedEffect(isDarkUi, isLandscape, hideLandscapeStatusBar) {
                val style = if (isDarkUi) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                applyLandscapeStatusBarVisibility(isLandscape && hideLandscapeStatusBar)
            }

            // Dynamic Keep-Screen-On & AMOLED Standby ultra-low brightness management
            LaunchedEffect(keepOn, inStandby, wakePulse) {
                if (keepOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                val lp = window.attributes
                lp.screenBrightness = if (inStandby) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }

            MuseHelmTheme(themeMode = themeMode) {
                DeckScreen(
                    vm = vm,
                    onEnsureMicPermission = { action -> ensureMic(action) },
                    onRequestQrScan = { requestQrScan() },
                )

                if (showQrScannerState) {
                    BackHandler { showQrScannerState = false }
                    QrScannerOverlay(
                        onScanned = { raw ->
                            showQrScannerState = false
                            vm.pairFromQr(raw) {}
                        },
                        onClose = { showQrScannerState = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(FileTransferNotifier.EXTRA_OPEN_FILES_TAB, false)) {
            vm.requestOpenFilesSheet()
        }
    }

    override fun onResume() {
        super.onResume()
        vm.noteUserInteraction()
        vm.client.reconnectNow(preferLan = false)
        vm.onHostResumed(this)
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyLandscapeStatusBarVisibility(isLand && vm.landscapeHideStatusBar.value)
    }

    override fun onPause() {
        vm.onHostPaused()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            applyLandscapeStatusBarVisibility(isLand && vm.landscapeHideStatusBar.value)
            vm.onHostWindowFocused()
        }
    }

    private fun applyLandscapeStatusBarVisibility(hideStatusBar: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideStatusBar) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    override fun onDestroy() {
        // Keep foreground KeepAliveService alive when paired + clipboard or file transfer is enabled so PC pushes still arrive in background.
        val keepForSync = vm.prefs.clipboardSyncEnabled || vm.client.snapshot.value.fileTransfer.config.enabled
        if (isFinishing && (!vm.prefs.hasCredentials() || !keepForSync)) {
            runCatching { KeepAliveService.stop(this) }
        }
        super.onDestroy()
    }

    private fun ensureMic(onGranted: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onGranted()
        } else {
            pendingMicAction = onGranted
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestQrScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showQrScannerState = true
        } else {
            camPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}
