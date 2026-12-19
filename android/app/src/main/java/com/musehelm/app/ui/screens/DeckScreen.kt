@file:OptIn(ExperimentalFoundationApi::class)

package com.musehelm.app.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.BannerLevel
import com.musehelm.app.BannerNotice
import com.musehelm.app.ConsoleViewModel
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.CustomButton
import com.musehelm.app.model.VoiceUiState
import com.musehelm.app.ui.components.*
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.update.ApkInstaller
import com.musehelm.app.update.UpdateUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

private enum class ConsoleTab(val index: Int) { DECK(0), TRACKPAD(1), MEDIA(2) }
private enum class LandscapeRightMode(val index: Int) { TRACKPAD(0), MEDIA(1) }

@Composable
fun DeckScreen(
    vm: ConsoleViewModel,
    onEnsureMicPermission: (onGranted: () -> Unit) -> Unit,
    onRequestQrScan: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val hostContext = LocalContext.current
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
    val banner by vm.bannerNotice.collectAsState()
    val draftText by vm.draftText.collectAsState()

    val discovered by vm.discoveredHosts.collectAsState()
    val scanning by vm.scanningLan.collectAsState()
    val pairingBusy by vm.pairingBusy.collectAsState()
    val pairError by vm.pairError.collectAsState()
    val updateState by vm.updater.uiState.collectAsState()
    val availableUpdate by vm.updater.availableUpdate.collectAsState()
    val switchableWindows by vm.client.switchableWindows.collectAsState()
    val loadingWindows by vm.client.loadingWindows.collectAsState()

    var showConnect by remember { mutableStateOf(!vm.prefs.hasCredentials()) }
    var showWindowSwitcher by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var portraitTab by remember { mutableStateOf(ConsoleTab.DECK) }
    var landscapeRight by remember { mutableStateOf(LandscapeRightMode.TRACKPAD) }
    var mouseMode by remember { mutableStateOf(false) }
    var shiftLocked by remember { mutableStateOf(false) }

    LaunchedEffect(connState) {
        if (connState != ConnectionState.CONNECTED) {
            showWindowSwitcher = false
        }
        if (connState == ConnectionState.AUTH_EXPIRED) {
            vm.prefs.clearToken()
            showConnect = true
            vm.showBanner("设备授权已失效，请重新扫码配对", BannerLevel.WARNING)
        }
    }

    LaunchedEffect(voiceErr) {
        if (!voiceErr.isNullOrBlank()) {
            vm.showBanner(voiceErr!!, BannerLevel.ERROR, 3500L)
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
                    // Connection & Active Foreground Window Capsule
                    // Connected: Tap -> switch foreground window, Long-press -> host connect sheet
                    // Disconnected: Tap or Long-press -> host connect sheet
                    Surface(
                        modifier = Modifier
                            .weight(if (isLandscape) 1.15f else 1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .combinedClickable(
                                onClick = {
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    if (connState == ConnectionState.CONNECTED) {
                                        vm.client.requestSwitchableWindows()
                                        showWindowSwitcher = true
                                    } else {
                                        showConnect = true
                                    }
                                },
                                onLongClick = {
                                    vm.noteUserInteraction()
                                    vm.haptics.modeToggle()
                                    showConnect = true
                                },
                            ),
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
                                modifier = Modifier.weight(1f),
                            )
                            if (connState == ConnectionState.CONNECTED) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "切换前台窗口",
                                    tint = p.inkMuted.copy(alpha = 0.72f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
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
                            modifier = Modifier.weight(1.15f),
                        )
                    }

                    // Right Controls: Standby & Settings (Auto-Enter & Draft moved into Voice Dock)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TopCircleButton(
                            icon = Icons.Rounded.Bedtime,
                            contentDescription = "防烧屏待机",
                            onClick = {
                                vm.haptics.buttonClick()
                                vm.enterStandbyNow()
                            },
                        )
                        Box {
                            TopCircleButton(
                                icon = Icons.Rounded.Tune,
                                contentDescription = "设置",
                                onClick = {
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    showSettings = true
                                },
                            )
                            if (availableUpdate != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 3.dp, end = 3.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(p.accentCoral),
                                )
                            }
                        }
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
                            autoEnter = autoEnter,
                            draftMode = draftMode,
                            onToggleAutoEnter = { vm.setAutoEnter(!autoEnter) },
                            onToggleDraftMode = { vm.setDraftMode(!draftMode) },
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
                                onDragStart = {
                                    vm.noteUserInteraction()
                                    vm.haptics.dragPickup()
                                },
                                onDragSwap = {
                                    vm.noteUserInteraction()
                                    vm.haptics.dragSwap()
                                },
                                onReorder = { pid, orderedIds ->
                                    vm.noteUserInteraction()
                                    vm.haptics.buttonClick()
                                    vm.client.reorderProfileButtons(pid, orderedIds)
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
                                            when (act) {
                                                "down" -> vm.haptics.keyDown()
                                                "up" -> Unit
                                                else -> vm.haptics.buttonClick()
                                            }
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
                                            onDragStart = {
                                                vm.noteUserInteraction()
                                                vm.haptics.dragPickup()
                                            },
                                            onDragSwap = {
                                                vm.noteUserInteraction()
                                                vm.haptics.dragSwap()
                                            },
                                            onReorder = { pid, orderedIds ->
                                                vm.noteUserInteraction()
                                                vm.haptics.buttonClick()
                                                vm.client.reorderProfileButtons(pid, orderedIds)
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
                                        when (act) {
                                            "down" -> vm.haptics.keyDown()
                                            "up" -> Unit
                                            else -> vm.haptics.buttonClick()
                                        }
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

                    // Unified Bottom Voice Studio Dock (Engine + Enter/Draft + Hero PTT)
                    StudioVoiceDock(
                        voiceState = voiceState,
                        amplitude = amp,
                        engineLabel = engineLabel,
                        compact = true,
                        autoEnter = autoEnter,
                        draftMode = draftMode,
                        onToggleAutoEnter = { vm.setAutoEnter(!autoEnter) },
                        onToggleDraftMode = { vm.setDraftMode(!draftMode) },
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

        // Soft Pastel Floating Notice Pill (strictly for errors, UIPI warnings, and PC webhook alerts)
        var renderedBanner by remember { mutableStateOf<BannerNotice?>(null) }
        if (banner != null) renderedBanner = banner
        AnimatedVisibility(
            visible = banner != null,
            enter = slideInVertically(tween(200)) { -it / 2 } + fadeIn(tween(180)) + scaleIn(initialScale = 0.95f),
            exit = slideOutVertically(tween(150)) { -it / 2 } + fadeOut(tween(130)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 18.dp, end = 18.dp),
        ) {
            val activeNotice = renderedBanner
            if (activeNotice != null) {
                val accent = when (activeNotice.level) {
                    BannerLevel.ERROR -> p.accentDanger
                    BannerLevel.WARNING -> p.accentCoral
                    BannerLevel.INFO -> p.accentPrimary
                }
                val icon = when (activeNotice.level) {
                    BannerLevel.ERROR -> Icons.Rounded.ErrorOutline
                    BannerLevel.WARNING -> Icons.Rounded.WarningAmber
                    BannerLevel.INFO -> Icons.Rounded.NotificationsActive
                }
                Surface(
                    modifier = Modifier
                        .shadow(
                            elevation = 8.dp,
                            shape = RoundedCornerShape(18.dp),
                            ambientColor = accent.copy(alpha = 0.22f),
                            spotColor = accent.copy(alpha = 0.22f),
                        )
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { vm.dismissBanner() },
                    shape = RoundedCornerShape(18.dp),
                    color = p.deckElevated.copy(alpha = if (p.isDark) 0.96f else 0.97f),
                    border = BorderStroke(1.dp, accent.copy(alpha = if (p.isDark) 0.42f else 0.30f)),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = if (p.isDark) 0.22f else 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Text(
                            text = activeNotice.message,
                            color = p.inkPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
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

        if (showWindowSwitcher) {
            WindowSwitcherSheet(
                windows = switchableWindows,
                loading = loadingWindows,
                onRefresh = {
                    vm.noteUserInteraction()
                    vm.haptics.buttonClick()
                    vm.client.requestSwitchableWindows()
                },
                onSelect = { win ->
                    vm.noteUserInteraction()
                    vm.haptics.buttonClick()
                    vm.client.focusWindow(win.hwnd, win.processName)
                    showWindowSwitcher = false
                },
                onDismiss = { showWindowSwitcher = false },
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
                availableUpdate = availableUpdate,
                updateChecking = updateState is UpdateUiState.Checking,
                onCheckUpdate = {
                    showSettings = false
                    vm.checkAppUpdate()
                },
                onOpenUpdateDialog = { vm.updater.openAvailableDialog() },
                onDismiss = { showSettings = false },
            )
        }

        if (updateState is UpdateUiState.Available ||
            updateState is UpdateUiState.Downloading ||
            updateState is UpdateUiState.Verifying ||
            updateState is UpdateUiState.NeedsPermission ||
            updateState is UpdateUiState.Installing ||
            updateState is UpdateUiState.Failed
        ) {
            UpdateDialog(
                state = updateState,
                onStartUpdate = { manifest -> vm.startAppUpdate(hostContext, manifest) },
                onCancelDownload = { vm.updater.cancelActiveTask() },
                onSkip = { manifest -> vm.updater.skipVersion(manifest) },
                onOpenPermission = {
                    runCatching { hostContext.startActivity(ApkInstaller.permissionIntent(hostContext)) }
                },
                onExportManual = { manifest -> vm.updater.exportManualInstall(manifest) },
                onRetryCheck = { vm.checkAppUpdate() },
                onDismiss = { vm.updater.dismissDialog() },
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
                serverName = snap.serverName.ifBlank { vm.prefs.serverName.ifBlank { "Muse Helm" } },
                onWake = { vm.noteUserInteraction() },
            )
        }
    }
}

/**
 * Bento 3D Keycap Grid with Long-Press Drag-and-Drop Reordering:
 * - Top 2 priority actions get taller Featured Hero Keycaps (in Portrait) so the eye lands immediately.
 * - Long-press any keycap to lift it with 120Hz spring physics, velocity micro-tilt, glowing halo,
 *   magnetic haptic detents, spring-animated sibling displacement (`animateItem`), edge auto-scroll,
 *   and zero-flash landing synced back to the Windows hub.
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
    onDragStart: () -> Unit,
    onDragSwap: () -> Unit,
    onReorder: (profileId: String, orderedButtonIds: List<String>) -> Unit,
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
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val gridState = rememberLazyGridState()
        val gapDp = if (compact) 10.dp else 12.dp
        val halfGapPx = with(density) { (gapDp / 2f).toPx() }
        val autoScrollEdgePx = with(density) { 48.dp.toPx() }
        val maxAutoScrollSpeedPx = with(density) { 14.dp.toPx() }

        val currentOnDragStart by rememberUpdatedState(onDragStart)
        val currentOnDragSwap by rememberUpdatedState(onDragSwap)
        val currentOnReorder by rememberUpdatedState(onReorder)

        var orderedButtons by remember { mutableStateOf(buttons) }
        var draggingId by remember { mutableStateOf<String?>(null) }
        var settling by remember { mutableStateOf(false) }
        var settlingAnimReady by remember { mutableStateOf(false) }
        var dragBtn by remember { mutableStateOf<CustomButton?>(null) }
        var dragFeatured by remember { mutableStateOf(false) }

        // Zero-recomposition GPU draw-phase states during live 120Hz finger tracking
        var liveX by remember { mutableFloatStateOf(0f) }
        var liveY by remember { mutableFloatStateOf(0f) }
        var liveWidth by remember { mutableFloatStateOf(0f) }
        var liveHeight by remember { mutableFloatStateOf(0f) }
        var liveTiltTarget by remember { mutableFloatStateOf(0f) }
        var autoScrollVelocity by remember { mutableFloatStateOf(0f) }
        var lastPointerPos by remember { mutableStateOf(Offset.Zero) }
        var pickupJob by remember { mutableStateOf<Job?>(null) }

        // Physics spring animatables for pickup pop, glowing halo, and smooth drop landing
        val overlayX = remember { Animatable(0f) }
        val overlayY = remember { Animatable(0f) }
        val overlayWidth = remember { Animatable(0f) }
        val overlayHeight = remember { Animatable(0f) }
        val overlayScale = remember { Animatable(1f) }
        val overlayGlow = remember { Animatable(0f) }

        val animatedTilt by animateFloatAsState(
            targetValue = if (draggingId != null && !settling) liveTiltTarget else 0f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
            label = "dragKeyTilt",
        )

        LaunchedEffect(buttons, draggingId, settling) {
            if (draggingId == null && !settling) {
                orderedButtons = buttons
            }
        }

        fun trySwapAt(activeId: String, pointerPos: Offset) {
            val visible = gridState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return
            val fromIdx = orderedButtons.indexOfFirst { it.id == activeId }
            if (fromIdx < 0) return

            // Wait until layout reflects the latest swap before allowing another (prevents 480Hz multi-swap)
            val activeKey = "${profileId}_$activeId"
            val currentSlotInfo = visible.firstOrNull { it.key == activeKey }
            if (currentSlotInfo != null && currentSlotInfo.index != fromIdx) return

            val target = visible.firstOrNull { item ->
                val left = item.offset.x.toFloat() - halfGapPx
                val right = item.offset.x.toFloat() + item.size.width + halfGapPx
                val top = item.offset.y.toFloat() - halfGapPx
                val bottom = item.offset.y.toFloat() + item.size.height + halfGapPx
                pointerPos.x in left..right && pointerPos.y in top..bottom
            } ?: return

            val toIdx = target.index
            if (toIdx !in orderedButtons.indices || toIdx == fromIdx) return

            val next = orderedButtons.toMutableList()
            val moved = next.removeAt(fromIdx)
            next.add(toIdx, moved)
            orderedButtons = next
            currentOnDragSwap()
        }

        // Smooth edge auto-scroll & tilt decay loop while actively dragging
        LaunchedEffect(draggingId, settling) {
            val activeId = draggingId
            if (activeId == null || settling) return@LaunchedEffect
            while (isActive) {
                val vel = autoScrollVelocity
                if (abs(vel) > 0.5f) {
                    val consumed = gridState.scrollBy(vel)
                    if (abs(consumed) > 0.1f) {
                        trySwapAt(activeId, lastPointerPos)
                    }
                }
                if (abs(liveTiltTarget) > 0.08f) {
                    liveTiltTarget *= 0.80f
                } else if (liveTiltTarget != 0f) {
                    liveTiltTarget = 0f
                }
                delay(16L)
            }
        }

        Box(
            modifier = modifier
                .padding(2.dp)
                .pointerInput(profileId, compact) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        if (orderedButtons.size <= 1 || settling || draggingId != null) {
                            return@awaitEachGesture
                        }

                        val startPos = down.position
                        val initialHit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                            val left = item.offset.x.toFloat()
                            val top = item.offset.y.toFloat()
                            startPos.x in left..(left + item.size.width) &&
                                startPos.y in top..(top + item.size.height)
                        } ?: return@awaitEachGesture

                        val hitButton = orderedButtons.getOrNull(initialHit.index)
                            ?: return@awaitEachGesture
                        val touchSlop = viewConfiguration.touchSlop
                        val longPressMs = viewConfiguration.longPressTimeoutMillis.coerceIn(280L, 400L)

                        var currentPos = startPos
                        var aborted = false

                        // Wait passively for long press so normal taps and grid scrolling stay 100% native
                        val endedEarly = withTimeoutOrNull(longPressMs) {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val change = ev.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed || ev.changes.count { it.pressed } > 1) {
                                    aborted = true
                                    break
                                }
                                currentPos = change.position
                                if (hypot(currentPos.x - startPos.x, currentPos.y - startPos.y) > touchSlop) {
                                    aborted = true
                                    break
                                }
                            }
                            true
                        }
                        if (endedEarly == true || aborted) return@awaitEachGesture

                        val liveHit = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
                            it.key == "${profileId}_${hitButton.id}"
                        } ?: initialHit

                        val initialOrderIds = orderedButtons.map { it.id }
                        val grabOffset = Offset(
                            x = currentPos.x - liveHit.offset.x.toFloat(),
                            y = currentPos.y - liveHit.offset.y.toFloat(),
                        )

                        liveX = liveHit.offset.x.toFloat()
                        liveY = liveHit.offset.y.toFloat()
                        liveWidth = liveHit.size.width.toFloat()
                        liveHeight = liveHit.size.height.toFloat()
                        liveTiltTarget = 0f
                        lastPointerPos = currentPos
                        dragBtn = hitButton
                        dragFeatured = !compact && liveHit.index < 2
                        settling = false
                        settlingAnimReady = false
                        draggingId = hitButton.id

                        currentOnDragStart()
                        pickupJob?.cancel()
                        pickupJob = scope.launch {
                            overlayScale.snapTo(0.955f)
                            overlayGlow.snapTo(0f)
                            launch { overlayScale.animateTo(1.06f, ExpressiveMotion.keyRebound()) }
                            launch { overlayGlow.animateTo(1f, tween(150)) }
                        }

                        var prevX = currentPos.x
                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                                    break
                                }
                                val pos = change.position
                                val dx = pos.x - prevX
                                prevX = pos.x
                                lastPointerPos = pos

                                liveX = pos.x - grabOffset.x
                                liveY = pos.y - grabOffset.y
                                if (abs(dx) > 0.5f) {
                                    liveTiltTarget = (dx * 0.24f).coerceIn(-3.5f, 3.5f)
                                }

                                val viewportH = size.height.toFloat()
                                autoScrollVelocity = when {
                                    pos.y < autoScrollEdgePx && gridState.canScrollBackward ->
                                        -((autoScrollEdgePx - pos.y) / autoScrollEdgePx).coerceIn(0f, 1f) * maxAutoScrollSpeedPx
                                    pos.y > viewportH - autoScrollEdgePx && gridState.canScrollForward ->
                                        ((pos.y - (viewportH - autoScrollEdgePx)) / autoScrollEdgePx).coerceIn(0f, 1f) * maxAutoScrollSpeedPx
                                    else -> 0f
                                }

                                trySwapAt(hitButton.id, pos)
                            }
                        } finally {
                            autoScrollVelocity = 0f
                            liveTiltTarget = 0f
                            val activeId = hitButton.id
                            val finalIds = orderedButtons.map { it.id }
                            val orderChanged = finalIds != initialOrderIds
                            val startX = liveX
                            val startY = liveY
                            val startW = liveWidth
                            val startH = liveHeight

                            settling = true
                            settlingAnimReady = false
                            pickupJob?.cancel()

                            scope.launch {
                                overlayX.snapTo(startX)
                                overlayY.snapTo(startY)
                                overlayWidth.snapTo(startW)
                                overlayHeight.snapTo(startH)
                                settlingAnimReady = true

                                withFrameNanos { }
                                val destItem = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
                                    it.key == "${profileId}_$activeId"
                                }
                                if (destItem != null) {
                                    val landSpec = spring<Float>(dampingRatio = 0.82f, stiffness = 560f)
                                    coroutineScope {
                                        launch { overlayX.animateTo(destItem.offset.x.toFloat(), landSpec) }
                                        launch { overlayY.animateTo(destItem.offset.y.toFloat(), landSpec) }
                                        launch { overlayWidth.animateTo(destItem.size.width.toFloat(), landSpec) }
                                        launch { overlayHeight.animateTo(destItem.size.height.toFloat(), landSpec) }
                                        launch { overlayScale.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 560f)) }
                                        launch { overlayGlow.animateTo(0f, tween(170)) }
                                    }
                                } else {
                                    coroutineScope {
                                        launch { overlayScale.animateTo(1f, tween(130)) }
                                        launch { overlayGlow.animateTo(0f, tween(130)) }
                                    }
                                }

                                // Atomic handoff: commit order before clearing drag state so real keycap swaps in seamlessly
                                if (orderChanged) {
                                    currentOnReorder(profileId, finalIds)
                                }
                                draggingId = null
                                dragBtn = null
                                settling = false
                                settlingAnimReady = false
                            }
                        }
                    }
                },
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(gapDp),
                verticalArrangement = Arrangement.spacedBy(gapDp),
                contentPadding = PaddingValues(0.dp),
                userScrollEnabled = draggingId == null,
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(
                    items = orderedButtons,
                    key = { _, b -> "${profileId}_${b.id}" },
                    span = { idx, _ ->
                        // If there's an odd count > 2 and it's the sole top featured key, span 2; else clean 2-col Bento!
                        if (!compact && orderedButtons.size % 2 == 1 && idx == 0) GridItemSpan(2) else GridItemSpan(1)
                    },
                ) { idx, btn ->
                    val isFeatured = !compact && idx < 2
                    val isDraggedSlot = draggingId == btn.id
                    val cardHeight = when {
                        compact -> 72.dp
                        isFeatured -> 98.dp
                        else -> 86.dp
                    }
                    val slotCorner = when {
                        isFeatured -> 24.dp
                        compact -> 18.dp
                        else -> 21.dp
                    }

                    Box(
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = 460f,
                                    visibilityThreshold = IntOffset.VisibilityThreshold,
                                ),
                                fadeOutSpec = null,
                            )
                            .height(cardHeight),
                    ) {
                        TactileKeycap(
                            button = btn,
                            featured = isFeatured,
                            compact = compact,
                            staggerIndex = idx,
                            interactive = draggingId == null,
                            onPressDown = onPressDown,
                            onClick = { onTrigger(btn) },
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(if (isDraggedSlot) 0f else 1f),
                        )

                        // Luminous dashed landing-zone beacon while dragging over slots
                        if (isDraggedSlot && !settling) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(2.dp)
                                    .drawBehind {
                                        val r = slotCorner.toPx()
                                        drawRoundRect(
                                            color = p.accentPrimary.copy(alpha = if (p.isDark) 0.14f else 0.08f),
                                            cornerRadius = CornerRadius(r, r),
                                        )
                                        drawRoundRect(
                                            color = p.accentPrimary.copy(alpha = 0.45f),
                                            cornerRadius = CornerRadius(r, r),
                                            style = Stroke(
                                                width = 1.6.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(
                                                    floatArrayOf(7.dp.toPx(), 6.dp.toPx()),
                                                ),
                                            ),
                                        )
                                    },
                            )
                        }
                    }
                }
            }

            // Floating Lifted 3D Keycap Overlay (renders unclipped above siblings during drag & landing)
            val floatingBtn = dragBtn
            if (draggingId != null && floatingBtn != null) {
                val liveDragIdx = orderedButtons.indexOfFirst { it.id == draggingId }
                val floatingFeatured = if (liveDragIdx >= 0) !compact && liveDragIdx < 2 else dragFeatured
                val curW = if (settlingAnimReady) overlayWidth.value else liveWidth
                val curH = if (settlingAnimReady) overlayHeight.value else liveHeight
                val glow = overlayGlow.value
                val haloCorner = when {
                    floatingFeatured -> 24.dp
                    compact -> 18.dp
                    else -> 21.dp
                }
                Box(
                    modifier = Modifier
                        .size(
                            width = with(density) { curW.toDp() },
                            height = with(density) { curH.toDp() },
                        )
                        .graphicsLayer {
                            translationX = if (settlingAnimReady) overlayX.value else liveX
                            translationY = if (settlingAnimReady) overlayY.value else liveY
                            scaleX = overlayScale.value
                            scaleY = overlayScale.value
                            rotationZ = animatedTilt
                        }
                        .shadow(
                            elevation = (18f * glow).dp,
                            shape = RoundedCornerShape(haloCorner),
                            ambientColor = p.accentPrimary.copy(alpha = 0.32f * glow),
                            spotColor = p.accentPrimary.copy(alpha = 0.36f * glow),
                        ),
                ) {
                    TactileKeycap(
                        button = floatingBtn,
                        featured = floatingFeatured,
                        compact = compact,
                        animateEntrance = false,
                        interactive = false,
                        liftedHaloColor = if (glow > 0.02f) p.accentPrimary.copy(alpha = 0.58f * glow) else null,
                        onPressDown = {},
                        onClick = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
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
