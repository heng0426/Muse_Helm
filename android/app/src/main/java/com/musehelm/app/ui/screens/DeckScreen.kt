package com.musehelm.app.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musehelm.app.ConsoleViewModel
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.VoiceUiState
import com.musehelm.app.ui.components.*
import com.musehelm.app.ui.theme.LocalExpressivePalette

private enum class ConsoleTab { MACROS, CURSOR, MEDIA }
private enum class LandscapeRightMode { CURSOR, MEDIA }

@Composable
fun DeckScreen(
    vm: ConsoleViewModel,
    onEnsureMicPermission: (onGranted: () -> Unit) -> Unit,
    onRequestQrScan: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE

    val connState by vm.client.connectionState.collectAsState()
    val rttMs by vm.client.rttMs.collectAsState()
    val snap by vm.client.snapshot.collectAsState()
    val voiceState by vm.client.voiceUiState.collectAsState()
    val voiceErr by vm.client.voiceError.collectAsState()
    val amp by vm.recorder.amplitude.collectAsState()

    val autoEnter by vm.autoEnter.collectAsState()
    val draftMode by vm.draftMode.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val standbyMins by vm.standbyMinutes.collectAsState()
    val stepPx by vm.trackpadStepPx.collectAsState()
    val keepOn by vm.keepScreenOn.collectAsState()
    val inStandby by vm.inStandby.collectAsState()
    val banner by vm.bannerMessage.collectAsState()
    val draftText by vm.draftText.collectAsState()

    val discovered by vm.discoveredHosts.collectAsState()
    val scanning by vm.scanningLan.collectAsState()
    val pairingBusy by vm.pairingBusy.collectAsState()
    val pairError by vm.pairError.collectAsState()

    var showConnect by remember { mutableStateOf(!vm.prefs.hasCredentials()) }
    var showSettings by remember { mutableStateOf(false) }
    var portraitTab by remember { mutableStateOf(ConsoleTab.MACROS) }
    var landscapeRight by remember { mutableStateOf(LandscapeRightMode.CURSOR) }
    var mouseMode by remember { mutableStateOf(false) }
    var shiftLocked by remember { mutableStateOf(false) }

    LaunchedEffect(connState) {
        if (connState == ConnectionState.AUTH_EXPIRED) {
            vm.prefs.clearToken()
            showConnect = true
            vm.showBanner("设备授权已失效，请重新扫码配对")
        }
    }

    LaunchedEffect(voiceErr) {
        if (!voiceErr.isNullOrBlank()) {
            vm.showBanner(voiceErr!!, 3500L)
            vm.client.clearVoiceError()
        }
    }

    val activeProfile = snap.profiles.find { it.id == snap.activeProfileId } ?: snap.profiles.firstOrNull()
    val engineLabel = if (snap.voice.engine == "sensevoice_local") {
        if (snap.voice.localModelReady) "SenseVoice 本地" else "本地模型未就绪"
    } else {
        if (snap.voice.cloudConfigured) "云端 ASR API" else "云端未配置"
    }

    val isRecording = voiceState == VoiceUiState.LISTENING_PTT || voiceState == VoiceUiState.LISTENING_LOCKED

    Box(modifier = Modifier.fillMaxSize()) {
        ExpressiveAuroraBackground(isRecording = isRecording) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = if (isLandscape) 12.dp else 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // ---------------- TOP HUD STRIP ----------------
                ExpressiveCard(
                    cornerRadius = 999.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Left: Connection dot + host / fg app + RTT
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    vm.noteUserInteraction()
                                    showConnect = true
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (connState) {
                                            ConnectionState.CONNECTED -> p.accentMint
                                            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> p.accentCoral
                                            else -> p.accentDanger
                                        },
                                    ),
                            )
                            Text(
                                text = when (connState) {
                                    ConnectionState.CONNECTED ->
                                        snap.hud.foregroundApp.ifBlank { snap.serverName.ifBlank { "已连接" } }
                                    ConnectionState.RECONNECTING -> "自动重连中..."
                                    ConnectionState.CONNECTING -> "连接中..."
                                    else -> "点此连接电脑"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (connState == ConnectionState.CONNECTED && rttMs != null) {
                                Text(
                                    text = "${rttMs}ms",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.accentPrimary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(p.pillTrack)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                            if (isLandscape && connState == ConnectionState.CONNECTED) {
                                Text(
                                    text = "CPU ${snap.hud.cpuPercent.toInt()}% · RAM ${snap.hud.memoryPercent.toInt()}%",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkMuted,
                                )
                            }
                        }

                        // Center (Landscape only): Scene profile sliding pills
                        if (isLandscape && snap.profiles.isNotEmpty()) {
                            ExpressivePillTabs(
                                items = snap.profiles.map { it.id to it.name },
                                selectedId = activeProfile?.id.orEmpty(),
                                onSelect = { id ->
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    vm.client.selectProfile(id, lockAutoSwitch = true)
                                },
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }

                        // Right: Quick toggles (Auto-Enter, Draft, Standby, Settings)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            SmallToggleChip(
                                label = "回车",
                                active = autoEnter,
                                onClick = { vm.setAutoEnter(!autoEnter) },
                            )
                            SmallToggleChip(
                                label = "草稿",
                                active = draftMode,
                                onClick = { vm.setDraftMode(!draftMode) },
                            )
                            IconButton(
                                onClick = { vm.enterStandbyNow() },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Bedtime,
                                    contentDescription = "进入防烧屏待机",
                                    tint = p.inkMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    vm.noteUserInteraction()
                                    showSettings = true
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Tune,
                                    contentDescription = "设置",
                                    tint = p.inkPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                // ---------------- MAIN ADAPTIVE DECK ----------------
                if (isLandscape) {
                    // LANDSCAPE DESKTOP DECK: 3-column golden layout
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Left: Voice Core
                        LiveVoiceCoreButton(
                            voiceState = voiceState,
                            amplitude = amp,
                            engineLabel = engineLabel,
                            compact = false,
                            onPttDown = { onEnsureMicPermission { vm.startVoice(locked = false) } },
                            onPttUp = { vm.stopVoice() },
                            onToggleLockRecord = { onEnsureMicPermission { vm.toggleLockVoice() } },
                            onCancel = { vm.cancelVoice() },
                            onOpenIme = { vm.openImeDraft("") },
                            modifier = Modifier.weight(0.25f).fillMaxHeight(),
                        )

                        // Center: Custom Macro Buttons Grid
                        ExpressiveCard(
                            modifier = Modifier.weight(0.41f).fillMaxHeight(),
                            cornerRadius = 24.dp,
                            contentPadding = PaddingValues(10.dp),
                        ) {
                            if (activeProfile == null || activeProfile.buttons.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("连接 PC 后将自动同步自定义场景按键", fontSize = 12.sp, color = p.inkMuted)
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(activeProfile.buttons, key = { it.id }) { btn ->
                                        SpringMacroTile(
                                            button = btn,
                                            compact = true,
                                            modifier = Modifier.height(62.dp),
                                            onClick = {
                                                vm.noteUserInteraction()
                                                vm.haptics.buttonClick()
                                                vm.client.runMacro(activeProfile.id, btn.id)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        // Right: Switchable Precision Cursor Pad / Multi-Source Media & Volume
                        Column(
                            modifier = Modifier.weight(0.34f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ExpressivePillTabs(
                                items = listOf(
                                    LandscapeRightMode.CURSOR.name to "光标滑板",
                                    LandscapeRightMode.MEDIA.name to "影音 / 混音 (${snap.media.sources.size})",
                                ),
                                selectedId = landscapeRight.name,
                                onSelect = {
                                    vm.noteUserInteraction()
                                    landscapeRight = LandscapeRightMode.valueOf(it)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            AnimatedContent(
                                targetState = landscapeRight,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                label = "landscapeRightSwitch",
                            ) { mode ->
                                if (mode == LandscapeRightMode.CURSOR) {
                                    PrecisionCursorPad(
                                        stepPx = stepPx,
                                        mouseMode = mouseMode,
                                        shiftLocked = shiftLocked,
                                        onToggleMouse = {
                                            vm.haptics.buttonClick()
                                            mouseMode = !mouseMode
                                        },
                                        onToggleShift = {
                                            vm.haptics.buttonClick()
                                            shiftLocked = !shiftLocked
                                        },
                                        onCursorStep = { dir, word, sel ->
                                            vm.haptics.cursorTick()
                                            vm.client.cursorStep(dir, 1, word, sel)
                                        },
                                        onCursorKey = { key ->
                                            vm.haptics.buttonClick()
                                            vm.client.cursorKey(key)
                                        },
                                        onMouseMove = { dx, dy -> vm.client.mouseMove(dx, dy) },
                                        onMouseClick = { b ->
                                            vm.haptics.buttonClick()
                                            vm.client.mouseClick(b)
                                        },
                                        onMouseScroll = { dy -> vm.client.mouseScroll(dy) },
                                        onInteraction = { vm.noteUserInteraction() },
                                        showExtendedKeys = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    MultiSourceMediaPanel(
                                        media = snap.media,
                                        volume = snap.volume,
                                        onSelectSource = {
                                            vm.haptics.buttonClick()
                                            vm.client.selectMedia(it)
                                        },
                                        onMediaControl = { act, value, sid ->
                                            vm.haptics.buttonClick()
                                            vm.client.mediaControl(act, value, sid)
                                        },
                                        onSetMasterVolume = { vm.client.setMasterVolume(it) },
                                        onToggleMute = {
                                            vm.haptics.buttonClick()
                                            vm.client.toggleMasterMute()
                                        },
                                        onSetAppVolume = { pid, vol, muted ->
                                            vm.client.setAppVolume(pid, vol, muted)
                                        },
                                        showPerAppMixer = true,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState()),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // PORTRAIT HANDHELD / STAND LAYOUT
                    // Compact active media capsule at top when not already on Media tab
                    val activeMedia = snap.media.sources.find { it.id == snap.media.activeSourceId }
                        ?: snap.media.sources.firstOrNull()
                    if (portraitTab != ConsoleTab.MEDIA && activeMedia != null) {
                        ExpressiveCard(
                            cornerRadius = 20.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = activeMedia.badge.ifBlank { activeMedia.appName },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.pillActiveText,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(p.accentPrimary)
                                        .clickable { portraitTab = ConsoleTab.MEDIA }
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                                Text(
                                    text = activeMedia.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).clickable { portraitTab = ConsoleTab.MEDIA },
                                )
                                IconButton(
                                    onClick = {
                                        vm.haptics.buttonClick()
                                        vm.client.mediaControl("play_pause", null, activeMedia.id)
                                    },
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        imageVector = if (activeMedia.status == "playing") Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "播停",
                                        tint = p.accentPrimary,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        vm.haptics.buttonClick()
                                        vm.client.mediaControl("next", null, activeMedia.id)
                                    },
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一集", tint = p.inkPrimary)
                                }
                            }
                        }
                    }

                    // Middle Workspace
                    AnimatedContent(
                        targetState = portraitTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        label = "portraitWorkspace",
                    ) { tab ->
                        when (tab) {
                            ConsoleTab.MACROS -> {
                                ExpressiveCard(
                                    modifier = Modifier.fillMaxSize(),
                                    cornerRadius = 24.dp,
                                    contentPadding = PaddingValues(12.dp),
                                ) {
                                    if (snap.profiles.isNotEmpty()) {
                                        ExpressivePillTabs(
                                            items = snap.profiles.map { it.id to it.name },
                                            selectedId = activeProfile?.id.orEmpty(),
                                            onSelect = { id ->
                                                vm.noteUserInteraction()
                                                vm.haptics.buttonClick()
                                                vm.client.selectProfile(id, lockAutoSwitch = true)
                                            },
                                        )
                                        Spacer(Modifier.height(10.dp))
                                    }
                                    if (activeProfile == null || activeProfile.buttons.isEmpty()) {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Text("连接 PC 后将自动加载场景按键", fontSize = 13.sp, color = p.inkMuted)
                                        }
                                    } else {
                                        LazyVerticalGrid(
                                            columns = GridCells.Fixed(2),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            items(activeProfile.buttons, key = { it.id }) { btn ->
                                                SpringMacroTile(
                                                    button = btn,
                                                    modifier = Modifier.height(78.dp),
                                                    onClick = {
                                                        vm.noteUserInteraction()
                                                        vm.haptics.buttonClick()
                                                        vm.client.runMacro(activeProfile.id, btn.id)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            ConsoleTab.CURSOR -> {
                                PrecisionCursorPad(
                                    stepPx = stepPx,
                                    mouseMode = mouseMode,
                                    shiftLocked = shiftLocked,
                                    onToggleMouse = {
                                        vm.haptics.buttonClick()
                                        mouseMode = !mouseMode
                                    },
                                    onToggleShift = {
                                        vm.haptics.buttonClick()
                                        shiftLocked = !shiftLocked
                                    },
                                    onCursorStep = { dir, word, sel ->
                                        vm.haptics.cursorTick()
                                        vm.client.cursorStep(dir, 1, word, sel)
                                    },
                                    onCursorKey = { key ->
                                        vm.haptics.buttonClick()
                                        vm.client.cursorKey(key)
                                    },
                                    onMouseMove = { dx, dy -> vm.client.mouseMove(dx, dy) },
                                    onMouseClick = { b ->
                                        vm.haptics.buttonClick()
                                        vm.client.mouseClick(b)
                                    },
                                    onMouseScroll = { dy -> vm.client.mouseScroll(dy) },
                                    onInteraction = { vm.noteUserInteraction() },
                                    showExtendedKeys = true,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            ConsoleTab.MEDIA -> {
                                MultiSourceMediaPanel(
                                    media = snap.media,
                                    volume = snap.volume,
                                    onSelectSource = {
                                        vm.haptics.buttonClick()
                                        vm.client.selectMedia(it)
                                    },
                                    onMediaControl = { act, value, sid ->
                                        vm.haptics.buttonClick()
                                        vm.client.mediaControl(act, value, sid)
                                    },
                                    onSetMasterVolume = { vm.client.setMasterVolume(it) },
                                    onToggleMute = {
                                        vm.haptics.buttonClick()
                                        vm.client.toggleMasterMute()
                                    },
                                    onSetAppVolume = { pid, vol, muted ->
                                        vm.client.setAppVolume(pid, vol, muted)
                                    },
                                    showPerAppMixer = true,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }

                    // Bottom Thumb Zone: Voice Bar + Floating M3 Expressive Nav
                    LiveVoiceCoreButton(
                        voiceState = voiceState,
                        amplitude = amp,
                        engineLabel = engineLabel,
                        compact = true,
                        onPttDown = { onEnsureMicPermission { vm.startVoice(locked = false) } },
                        onPttUp = { vm.stopVoice() },
                        onToggleLockRecord = { onEnsureMicPermission { vm.toggleLockVoice() } },
                        onCancel = { vm.cancelVoice() },
                        onOpenIme = { vm.openImeDraft("") },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    ExpressivePillTabs(
                        items = listOf(
                            ConsoleTab.MACROS.name to "场景按键",
                            ConsoleTab.CURSOR.name to "光标滑板",
                            ConsoleTab.MEDIA.name to "影音与混音 (${snap.media.sources.size})",
                        ),
                        selectedId = portraitTab.name,
                        onSelect = {
                            vm.noteUserInteraction()
                            vm.haptics.buttonClick()
                            portraitTab = ConsoleTab.valueOf(it)
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        }

        // Top Floating Feedback / Webhook / UIPI Toast
        AnimatedVisibility(
            visible = !banner.isNullOrBlank(),
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 20.dp, end = 20.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = p.inkPrimary,
                shadowElevation = 10.dp,
            ) {
                Text(
                    text = banner.orEmpty(),
                    color = if (p.isDark) Color(0xFF0F172A) else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }

        // Voice Draft / Phone IME Direct Input Dialog
        if (draftText != null) {
            var editValue by remember(draftText) { mutableStateOf(draftText.orEmpty()) }
            Dialog(
                onDismissRequest = { vm.closeDraft() },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 500.dp),
                    shape = RoundedCornerShape(26.dp),
                    color = p.cardSurface,
                    border = BorderStroke(1.2.dp, p.cardBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "草稿确认 / 手机输入法直输",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.inkPrimary,
                        )
                        OutlinedTextField(
                            value = editValue,
                            onValueChange = { editValue = it },
                            placeholder = { Text("可用讯飞/豆包/Gboard 语音输入或修改草稿...") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(onClick = { vm.closeDraft() }) { Text("取消") }
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(
                                onClick = { vm.sendDraftText(editValue, withEnter = false) },
                                shape = RoundedCornerShape(14.dp),
                            ) { Text("仅上屏") }
                            Button(
                                onClick = { vm.sendDraftText(editValue, withEnter = true) },
                                shape = RoundedCornerShape(14.dp),
                            ) { Text("上屏 + 回车") }
                        }
                    }
                }
            }
        }

        if (showConnect) {
            ConnectDialog(
                initialHost = vm.prefs.host,
                initialPort = vm.prefs.port,
                discovered = discovered,
                scanning = scanning,
                pairingBusy = pairingBusy,
                errorText = pairError,
                onScanLan = { vm.scanLanHosts() },
                onOpenQrScanner = {
                    showConnect = false
                    onRequestQrScan()
                },
                onPair = { h, port, c ->
                    vm.pairAndConnect(h, port, c) { showConnect = false }
                },
                onDismiss = { showConnect = false },
            )
        }

        if (showSettings) {
            SettingsDialog(
                themeMode = themeMode,
                standbyMinutes = standbyMins,
                trackpadStepPx = stepPx,
                keepScreenOn = keepOn,
                onChangeTheme = { vm.setThemeMode(it) },
                onChangeStandby = { vm.setStandbyMinutes(it) },
                onChangeTrackpadStep = { vm.setTrackpadStepPx(it) },
                onChangeKeepScreenOn = { vm.setKeepScreenOn(it) },
                onOpenConnect = { showConnect = true },
                onDismiss = { showSettings = false },
            )
        }

        // Pure-Black AMOLED Burn-In Standby Overlay
        AnimatedVisibility(
            visible = inStandby,
            enter = fadeIn(tween(450)),
            exit = fadeOut(tween(220)),
        ) {
            OledStandbyOverlay(
                connected = connState == ConnectionState.CONNECTED,
                serverName = snap.serverName.ifBlank { vm.prefs.serverName.ifBlank { "Muse_Helm" } },
                onWake = { vm.noteUserInteraction() },
            )
        }
    }
}
