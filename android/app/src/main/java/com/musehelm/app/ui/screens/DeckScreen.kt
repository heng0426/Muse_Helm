package com.musehelm.app.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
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
import com.musehelm.app.ConsoleViewModel
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.CustomButton
import com.musehelm.app.model.VoiceUiState
import com.musehelm.app.ui.components.*
import com.musehelm.app.ui.theme.LocalExpressivePalette

private enum class ConsoleTab(val index: Int) { DECK(0), TRACKPAD(1), MEDIA(2) }
private enum class LandscapeRightMode(val index: Int) { TRACKPAD(0), MEDIA(1) }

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
    val mouseSpeed by vm.mouseSpeed.collectAsState()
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
    var portraitTab by remember { mutableStateOf(ConsoleTab.DECK) }
    var landscapeRight by remember { mutableStateOf(LandscapeRightMode.TRACKPAD) }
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
        StudioAuroraBackdrop(isRecording = isRecording) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = if (isLandscape) 14.dp else 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ---------------- CLEAN MINIMAL STUDIO TOP HUD ----------------
                Row(
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    // Connection & Active Host Capsule
                    Surface(
                        modifier = Modifier
                            .weight(if (isLandscape) 0.9f else 1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable {
                                vm.noteUserInteraction()
                                vm.haptics.buttonClick()
                                showConnect = true
                            },
                        shape = CircleShape,
                        color = p.deckSurface,
                        border = BorderStroke(1.dp, p.deckBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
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
                                    ConnectionState.RECONNECTING -> "重连中..."
                                    ConnectionState.CONNECTING -> "连接中..."
                                    else -> "连接电脑"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (connState == ConnectionState.CONNECTED && rttMs != null) {
                                Text(
                                    text = "${rttMs}ms",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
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
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkMuted,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Landscape Center: Scene Profile Sliding Switcher
                    if (isLandscape && snap.profiles.isNotEmpty()) {
                        SlidingCapsuleBar(
                            items = snap.profiles.map { CapsuleTabItem(it.id, it.name) },
                            selectedId = activeProfile?.id.orEmpty(),
                            onSelect = { id ->
                                vm.noteUserInteraction()
                                vm.haptics.buttonClick()
                                vm.client.selectProfile(id, lockAutoSwitch = true)
                            },
                            height = 42.dp,
                            modifier = Modifier.weight(1.25f),
                        )
                    }

                    // Right Controls: Auto-Enter, Draft, Standby, Settings
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TactileToggleChip(
                            label = "回车",
                            icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                            active = autoEnter,
                            onClick = { vm.setAutoEnter(!autoEnter) },
                        )
                        TactileToggleChip(
                            label = "草稿",
                            icon = Icons.Rounded.EditNote,
                            active = draftMode,
                            activeColor = p.accentSecondary,
                            onClick = { vm.setDraftMode(!draftMode) },
                        )
                        TopCircleButton(
                            icon = Icons.Rounded.Bedtime,
                            contentDescription = "防烧屏待机",
                            onClick = {
                                vm.haptics.buttonClick()
                                vm.enterStandbyNow()
                            },
                        )
                        TopCircleButton(
                            icon = Icons.Rounded.Tune,
                            contentDescription = "设置",
                            onClick = {
                                vm.noteUserInteraction()
                                vm.haptics.buttonClick()
                                showSettings = true
                            },
                        )
                    }
                }

                // ---------------- MAIN ADAPTIVE STAGE ----------------
                if (isLandscape) {
                    // LANDSCAPE DESKTOP DECK (3-column studio workstation)
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Left Column: Tall Studio Voice Pillar
                        StudioVoiceDock(
                            voiceState = voiceState,
                            amplitude = amp,
                            engineLabel = engineLabel,
                            compact = false,
                            onPttDown = { onEnsureMicPermission { vm.startVoice(locked = false) } },
                            onPttUp = { vm.stopVoice() },
                            onToggleLockRecord = { onEnsureMicPermission { vm.toggleLockVoice() } },
                            onCancel = { vm.cancelVoice() },
                            onOpenIme = { vm.openImeDraft("") },
                            modifier = Modifier.weight(0.24f).fillMaxHeight(),
                        )

                        // Center Column: Bento 3D Tactile Keycap Deck
                        StudioDeckPanel(
                            modifier = Modifier.weight(0.41f).fillMaxHeight(),
                            cornerRadius = 26.dp,
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            BentoMacroGrid(
                                profileId = activeProfile?.id.orEmpty(),
                                buttons = activeProfile?.buttons.orEmpty(),
                                compact = true,
                                connected = connState == ConnectionState.CONNECTED,
                                onOpenConnect = { showConnect = true },
                                onPressDown = { vm.haptics.keyDown() },
                                onTrigger = { btn ->
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    if (activeProfile != null) {
                                        vm.client.runMacro(activeProfile.id, btn.id)
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        // Right Column: Sliding Switcher (Trackpad <-> Media Studio)
                        Column(
                            modifier = Modifier.weight(0.35f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SlidingCapsuleBar(
                                items = listOf(
                                    CapsuleTabItem(LandscapeRightMode.TRACKPAD.name, "触控板", Icons.Rounded.TouchApp),
                                    CapsuleTabItem(
                                        LandscapeRightMode.MEDIA.name,
                                        "影音",
                                        Icons.Rounded.GraphicEq,
                                        badgeCount = snap.media.sources.size,
                                    ),
                                ),
                                selectedId = landscapeRight.name,
                                onSelect = {
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    landscapeRight = LandscapeRightMode.valueOf(it)
                                },
                                height = 42.dp,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            AnimatedContent(
                                targetState = landscapeRight,
                                transitionSpec = {
                                    val dir = if (targetState.index >= initialState.index) 1 else -1
                                    (slideInHorizontally(tween(220)) { dir * it / 5 } + fadeIn(tween(180))) togetherWith
                                        (slideOutHorizontally(tween(160)) { -dir * it / 6 } + fadeOut(tween(120)))
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                label = "landscapeRightPane",
                            ) { mode ->
                                if (mode == LandscapeRightMode.TRACKPAD) {
                                    MagneticTrackpad(
                                        stepPx = stepPx,
                                        mouseSpeed = mouseSpeed,
                                        mouseMode = mouseMode,
                                        shiftLocked = shiftLocked,
                                        onToggleMouse = { next ->
                                            vm.haptics.modeToggle()
                                            mouseMode = next
                                        },
                                        onToggleShift = {
                                            vm.haptics.modeToggle()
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
                                        onMouseClick = { b, act ->
                                            vm.haptics.buttonClick()
                                            vm.client.mouseClick(b, act)
                                        },
                                        onMouseScroll = { dy -> vm.client.mouseScroll(dy) },
                                        onMouseScrollSmooth = { delta -> vm.client.mouseScrollSmooth(delta) },
                                        onInteraction = { vm.noteUserInteraction() },
                                        showExtendedKeys = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    MediaStudioPanel(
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
                                            vm.haptics.modeToggle()
                                            vm.client.toggleMasterMute()
                                        },
                                        onSetAppVolume = { pid, vol, muted ->
                                            vm.client.setAppVolume(pid, vol, muted)
                                        },
                                        showPerAppMixer = true,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(bottom = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // PORTRAIT HANDHELD / STAND LAYOUT
                    val activeMedia = snap.media.sources.find { it.id == snap.media.activeSourceId }
                        ?: snap.media.sources.firstOrNull()

                    // Compact Now-Playing Capsule (only shown when media exists & user is on Deck)
                    AnimatedVisibility(
                        visible = portraitTab == ConsoleTab.DECK && activeMedia != null,
                        enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
                        exit = fadeOut(tween(120)),
                    ) {
                        if (activeMedia != null) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable {
                                        vm.haptics.buttonClick()
                                        portraitTab = ConsoleTab.MEDIA
                                    },
                                shape = RoundedCornerShape(20.dp),
                                color = p.deckSurface,
                                border = BorderStroke(1.dp, p.deckBorder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(p.accentPrimary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LiveEqualizerBars(
                                            playing = activeMedia.status == "playing",
                                            color = Color.White,
                                            modifier = Modifier.size(width = 14.dp, height = 12.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = activeMedia.title.ifBlank { activeMedia.appName },
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = p.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = activeMedia.badge.ifBlank { activeMedia.appName },
                                            fontSize = 10.5.sp,
                                            color = p.inkMuted,
                                            maxLines = 1,
                                        )
                                    }
                                    TopCircleButton(
                                        icon = if (activeMedia.status == "playing") Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "播停",
                                        tint = p.accentPrimary,
                                        onClick = {
                                            vm.haptics.buttonClick()
                                            vm.client.mediaControl("play_pause", null, activeMedia.id)
                                        },
                                    )
                                    TopCircleButton(
                                        icon = Icons.Rounded.SkipNext,
                                        contentDescription = "下一集",
                                        onClick = {
                                            vm.haptics.buttonClick()
                                            vm.client.mediaControl("next", null, activeMedia.id)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Middle Stage with Directional Spring Slide
                    AnimatedContent(
                        targetState = portraitTab,
                        transitionSpec = {
                            val dir = if (targetState.index >= initialState.index) 1 else -1
                            (slideInHorizontally(tween(240)) { dir * it / 5 } + fadeIn(tween(180)) + scaleIn(initialScale = 0.97f)) togetherWith
                                (slideOutHorizontally(tween(160)) { -dir * it / 6 } + fadeOut(tween(120)))
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        label = "portraitStage",
                    ) { tab ->
                        when (tab) {
                            ConsoleTab.DECK -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (snap.profiles.isNotEmpty()) {
                                        SlidingCapsuleBar(
                                            items = snap.profiles.map { CapsuleTabItem(it.id, it.name) },
                                            selectedId = activeProfile?.id.orEmpty(),
                                            onSelect = { id ->
                                                vm.noteUserInteraction()
                                                vm.haptics.buttonClick()
                                                vm.client.selectProfile(id, lockAutoSwitch = true)
                                            },
                                            height = 42.dp,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    StudioDeckPanel(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        cornerRadius = 26.dp,
                                        contentPadding = PaddingValues(12.dp),
                                    ) {
                                        BentoMacroGrid(
                                            profileId = activeProfile?.id.orEmpty(),
                                            buttons = activeProfile?.buttons.orEmpty(),
                                            compact = false,
                                            connected = connState == ConnectionState.CONNECTED,
                                            onOpenConnect = { showConnect = true },
                                            onPressDown = { vm.haptics.keyDown() },
                                            onTrigger = { btn ->
                                                vm.noteUserInteraction()
                                                vm.haptics.buttonClick()
                                                if (activeProfile != null) {
                                                    vm.client.runMacro(activeProfile.id, btn.id)
                                                }
                                            },
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }

                            ConsoleTab.TRACKPAD -> {
                                MagneticTrackpad(
                                    stepPx = stepPx,
                                    mouseSpeed = mouseSpeed,
                                    mouseMode = mouseMode,
                                    shiftLocked = shiftLocked,
                                    onToggleMouse = { next ->
                                        vm.haptics.modeToggle()
                                        mouseMode = next
                                    },
                                    onToggleShift = {
                                        vm.haptics.modeToggle()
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
                                    onMouseClick = { b, act ->
                                        vm.haptics.buttonClick()
                                        vm.client.mouseClick(b, act)
                                    },
                                    onMouseScroll = { dy -> vm.client.mouseScroll(dy) },
                                    onMouseScrollSmooth = { delta -> vm.client.mouseScrollSmooth(delta) },
                                    onInteraction = { vm.noteUserInteraction() },
                                    showExtendedKeys = true,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            ConsoleTab.MEDIA -> {
                                MediaStudioPanel(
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
                                        vm.haptics.modeToggle()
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

                    // Sleek Single-Row Bottom Voice Studio Bar
                    StudioVoiceDock(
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

                    // Floating Physics-Spring Bottom Dock
                    SlidingCapsuleBar(
                        items = listOf(
                            CapsuleTabItem(ConsoleTab.DECK.name, "控制台", Icons.Rounded.GridView),
                            CapsuleTabItem(ConsoleTab.TRACKPAD.name, "触控板", Icons.Rounded.TouchApp),
                            CapsuleTabItem(
                                ConsoleTab.MEDIA.name,
                                "影音",
                                Icons.Rounded.GraphicEq,
                                badgeCount = snap.media.sources.size,
                            ),
                        ),
                        selectedId = portraitTab.name,
                        onSelect = {
                            vm.noteUserInteraction()
                            vm.haptics.buttonClick()
                            portraitTab = ConsoleTab.valueOf(it)
                        },
                        height = 50.dp,
                        accentIndicator = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Top Floating Feedback / Webhook / UIPI Pill
        AnimatedVisibility(
            visible = !banner.isNullOrBlank(),
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 58.dp, start = 20.dp, end = 20.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = p.inkPrimary,
                shadowElevation = 12.dp,
            ) {
                Text(
                    text = banner.orEmpty(),
                    color = if (p.isDark) Color(0xFF0F172A) else Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }

        // Voice Draft / Phone IME Direct Input Sheet
        if (draftText != null) {
            ImeDraftBottomSheet(
                initialText = draftText.orEmpty(),
                onSend = { text, withEnter -> vm.sendDraftText(text, withEnter) },
                onDismiss = { vm.closeDraft() },
            )
        }

        if (showConnect) {
            ConnectBottomSheet(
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
            SettingsBottomSheet(
                themeMode = themeMode,
                standbyMinutes = standbyMins,
                trackpadStepPx = stepPx,
                mouseSpeed = mouseSpeed,
                keepScreenOn = keepOn,
                onChangeTheme = { vm.setThemeMode(it) },
                onChangeStandby = { vm.setStandbyMinutes(it) },
                onChangeTrackpadStep = { vm.setTrackpadStepPx(it) },
                onChangeMouseSpeed = { vm.setMouseSpeed(it) },
                onChangeKeepScreenOn = { vm.setKeepScreenOn(it) },
                onOpenConnect = { showConnect = true },
                onDismiss = { showSettings = false },
            )
        }

        // Pure-Black AMOLED Burn-In Standby Overlay
        AnimatedVisibility(
            visible = inStandby,
            enter = fadeIn(tween(420)),
            exit = fadeOut(tween(200)),
        ) {
            OledStandbyOverlay(
                connected = connState == ConnectionState.CONNECTED,
                serverName = snap.serverName.ifBlank { vm.prefs.serverName.ifBlank { "Muse_Helm" } },
                onWake = { vm.noteUserInteraction() },
            )
        }
    }
}

/**
 * Bento 3D Keycap Grid:
 * - Top 2 priority actions get taller Featured Hero Keycaps (in Portrait) so the eye lands immediately.
 * - Clean uniform 10-12dp gutters, zero text overlap, staggered spring switch animation per profile.
 */
@Composable
private fun BentoMacroGrid(
    profileId: String,
    buttons: List<CustomButton>,
    compact: Boolean,
    connected: Boolean,
    onOpenConnect: () -> Unit,
    onPressDown: () -> Unit,
    onTrigger: (CustomButton) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    if (buttons.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (connected) Icons.Rounded.GridView else Icons.Rounded.PhonelinkSetup,
                    contentDescription = null,
                    tint = p.accentPrimary.copy(alpha = 0.7f),
                    modifier = Modifier.size(38.dp),
                )
                Text(
                    text = if (connected) "当前场景暂无按键，请在 PC 端添加" else "配对电脑后将自动同步按键面板",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.inkSecondary,
                )
                if (!connected) {
                    Button(
                        onClick = onOpenConnect,
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即配对电脑")
                    }
                }
            }
        }
        return
    }

    key(profileId) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
            contentPadding = PaddingValues(2.dp),
            modifier = modifier,
        ) {
            itemsIndexed(
                items = buttons,
                key = { _, b -> "${profileId}_${b.id}" },
                span = { idx, _ ->
                    // If there's an odd count > 2 and it's the sole top featured key, span 2; else clean 2-col Bento!
                    if (!compact && buttons.size % 2 == 1 && idx == 0) GridItemSpan(2) else GridItemSpan(1)
                },
            ) { idx, btn ->
                val isFeatured = !compact && idx < 2
                TactileKeycap(
                    button = btn,
                    featured = isFeatured,
                    compact = compact,
                    staggerIndex = idx,
                    onPressDown = onPressDown,
                    onClick = { onTrigger(btn) },
                    modifier = Modifier.height(
                        when {
                            compact -> 72.dp
                            isFeatured -> 98.dp
                            else -> 86.dp
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun TopCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color? = null,
) {
    val p = LocalExpressivePalette.current
    Surface(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = onClick,
            ),
        shape = CircleShape,
        color = p.deckSurface,
        border = BorderStroke(1.dp, p.deckBorder),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint ?: p.inkPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
