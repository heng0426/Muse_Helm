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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.musehelm.app.files.FileTransferNotifier
import com.musehelm.app.floating.EnterFloatingResult
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.service.KeepAliveService
import com.musehelm.app.ui.screens.DeckScreen
import com.musehelm.app.ui.screens.QrScannerOverlay
import com.musehelm.app.ui.theme.MuseHelmTheme

class MainActivity : ComponentActivity() {
    private val vm: ConsoleViewModel by viewModels()
    private var pendingMicAction: (() -> Unit)? = null
    private var showQrScannerState by mutableStateOf(false)
    private var showOverlayPermDialog by mutableStateOf(false)
    private var pendingEnterFloatingAfterOverlayPerm = false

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
        if (intent?.getBooleanExtra(EXTRA_ENTER_FLOATING_CLIPBOARD, false) == true) {
            intent.removeExtra(EXTRA_ENTER_FLOATING_CLIPBOARD)
            window.decorView.post { requestEnterFloatingClipboard() }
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
                    onRequestEnterFloatingClipboard = { requestEnterFloatingClipboard() },
                    onExitFloatingClipboard = { vm.floatingClipboard.exitMode() },
                    onOpenAccessibilitySettings = { vm.floatingClipboard.openAccessibilitySettings() },
                )

                if (showOverlayPermDialog) {
                    AlertDialog(
                        onDismissRequest = { showOverlayPermDialog = false },
                        title = { Text("需要悬浮窗权限") },
                        text = {
                            Text("开启悬浮窗权限后，Muse Helm 可在切到后台时显示悬浮剪贴板球，点击即可即时同步手机剪贴板至电脑。")
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showOverlayPermDialog = false
                                    pendingEnterFloatingAfterOverlayPerm = true
                                    runCatching { startActivity(vm.floatingClipboard.overlayPermissionIntent()) }
                                },
                            ) {
                                Text("去授权")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showOverlayPermDialog = false }) {
                                Text("取消")
                            }
                        },
                    )
                }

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
        if (intent.getBooleanExtra(EXTRA_ENTER_FLOATING_CLIPBOARD, false)) {
            intent.removeExtra(EXTRA_ENTER_FLOATING_CLIPBOARD)
            window.decorView.post { requestEnterFloatingClipboard() }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.noteUserInteraction()
        vm.client.reconnectNow(preferLan = false)
        vm.onHostResumed(this)
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyLandscapeStatusBarVisibility(isLand && vm.landscapeHideStatusBar.value)
        if (pendingEnterFloatingAfterOverlayPerm) {
            pendingEnterFloatingAfterOverlayPerm = false
            if (vm.floatingClipboard.canDrawOverlays()) {
                window.decorView.post { requestEnterFloatingClipboard() }
            } else {
                vm.showBanner("未授予悬浮窗权限，已取消进入悬浮模式", BannerLevel.WARNING, 2600L)
            }
        }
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
        val keepForSync = vm.prefs.clipboardSyncEnabled ||
            vm.client.snapshot.value.fileTransfer.config.enabled ||
            vm.floatingClipboard.isModeActive.value
        if (isFinishing && (!vm.prefs.hasCredentials() || !keepForSync)) {
            runCatching { KeepAliveService.stop(this) }
        }
        super.onDestroy()
    }

    private fun requestEnterFloatingClipboard() {
        when (vm.floatingClipboard.enterMode()) {
            EnterFloatingResult.NOT_PAIRED -> {
                vm.showBanner("请先配对电脑后再开启悬浮剪贴板", BannerLevel.WARNING, 2600L)
            }
            EnterFloatingResult.NEEDS_OVERLAY_PERMISSION -> {
                showOverlayPermDialog = true
            }
            EnterFloatingResult.ENTERED,
            EnterFloatingResult.ALREADY_ACTIVE,
            -> {
                moveTaskToBack(true)
            }
        }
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

    companion object {
        const val EXTRA_ENTER_FLOATING_CLIPBOARD = "enter_floating_clipboard"
    }
}
