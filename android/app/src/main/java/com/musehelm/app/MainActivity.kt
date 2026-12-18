package com.musehelm.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import android.graphics.Color as AndroidColor
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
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

        setContent {
            val themeMode by vm.themeMode.collectAsState()
            val keepOn by vm.keepScreenOn.collectAsState()
            val inStandby by vm.inStandby.collectAsState()
            val wakePulse by vm.wakePulse.collectAsState()
            val sysDark = isSystemInDarkTheme()
            val isDarkUi = inStandby || when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> sysDark
            }

            // Keep status/nav bar icons high-contrast for both Light Pastel and Dark Indigo Studio themes
            SideEffect {
                val style = if (isDarkUi) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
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

    override fun onResume() {
        super.onResume()
        vm.noteUserInteraction()
        vm.client.reconnectNow()
        vm.onHostResumed(this)
    }

    override fun onDestroy() {
        if (isFinishing) {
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
