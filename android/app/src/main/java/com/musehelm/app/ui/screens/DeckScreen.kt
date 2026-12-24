@file:OptIn(ExperimentalFoundationApi::class)

package com.musehelm.app.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.BannerLevel
import com.musehelm.app.BannerNotice
import com.musehelm.app.ConsoleViewModel
import com.musehelm.app.model.*
import com.musehelm.app.ui.canvas.GridMath
import com.musehelm.app.ui.canvas.PageGridCanvas
import com.musehelm.app.ui.components.*
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.ui.widgets.WidgetHostContext
import com.musehelm.app.update.ApkInstaller
import com.musehelm.app.update.UpdateUiState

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
    val transportMode by vm.client.transportMode.collectAsState()
    val activeEndpoint by vm.client.activeEndpoint.collectAsState()
    val rttMs by vm.client.rttMs.collectAsState()
    val snap by vm.client.snapshot.collectAsState()
    val clipLocalEnabled by vm.clipboardSync.localEnabled.collectAsState()
    val clipAutoReceive by vm.clipboardSync.autoReceive.collectAsState()
    val clipAutoPushFg by vm.clipboardSync.autoPushForeground.collectAsState()
    val clipSyncImages by vm.clipboardSync.syncImages.collectAsState()
    val clipBusy by vm.clipboardSync.busy.collectAsState()
    val fileRows by vm.fileTransfer.rows.collectAsState()
    val pendingFileCount by vm.fileTransfer.pendingCount.collectAsState()
    val pendingConfirmBatch by vm.fileTransfer.pendingConfirmBatch.collectAsState()
    val openFilesSignal by vm.openFilesSheetSignal.collectAsState()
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
    val avoidCutout by vm.landscapeCutoutAvoidance.collectAsState()
    val hideStatusBar by vm.landscapeHideStatusBar.collectAsState()
    val keepAliveAutoStartConfirmed by vm.keepAliveAutoStartConfirmed.collectAsState()
    val keepAliveGuideDismissed by vm.keepAliveGuideDismissed.collectAsState()
    val autoCheckCloudUpdate by vm.autoCheckCloudUpdate.collectAsState()
    val inStandby by vm.inStandby.collectAsState()
    val editMode by vm.editMode.collectAsState()
    val voiceHistory by vm.voiceHistory.collectAsState()
    val pendingNewPcSync by vm.pendingNewPcSync.collectAsState()
    val banner by vm.bannerNotice.collectAsState()
    val draftText by vm.draftText.collectAsState()

    val discovered by vm.discoveredHosts.collectAsState()
    val savedServers by vm.savedServers.collectAsState()
    val activeServerId by vm.activeServerId.collectAsState()
    val pendingTapPair by vm.pendingTapPair.collectAsState()
    val manualExpandRequest by vm.manualExpandRequest.collectAsState()
    val scanning by vm.scanningLan.collectAsState()
    val pairingBusy by vm.pairingBusy.collectAsState()
    val pairError by vm.pairError.collectAsState()
    val updateState by vm.updater.uiState.collectAsState()
    val availableUpdate by vm.updater.availableUpdate.collectAsState()
    val switchableWindows by vm.client.switchableWindows.collectAsState()
    val loadingWindows by vm.client.loadingWindows.collectAsState()

    var showConnect by remember { mutableStateOf(!vm.prefs.hasCredentials()) }
    var showClipboard by remember { mutableStateOf(false) }
    var clipboardInitialTab by remember { mutableStateOf(0) }
    var showWindowSwitcher by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showWidgetPicker by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    var configuringWidget by remember { mutableStateOf<WidgetInstance?>(null) }
    var selectedWidgetId by remember { mutableStateOf<String?>(null) }
    var immersiveChromeRevealed by remember { mutableStateOf(false) }

    // Report real screen ratio so Windows Live Preview mirrors this exact phone 1:1
    LaunchedEffect(config.screenWidthDp, config.screenHeightDp, isLandscape) {
        vm.updateScreenMetrics(
            widthDp = config.screenWidthDp.toFloat(),
            heightDp = config.screenHeightDp.toFloat(),
            isLandscape = isLandscape,
        )
    }

    LaunchedEffect(connState) {
        if (connState != ConnectionState.CONNECTED) {
            showWindowSwitcher = false
        }
        if (connState == ConnectionState.AUTH_EXPIRED) {
            showConnect = true
            val name = vm.prefs.serverName.ifBlank { "当前电脑" }
            vm.showBanner("「$name」授权已失效，点击电脑卡片即可重新确认配对", BannerLevel.WARNING)
        }
    }

    LaunchedEffect(voiceErr) {
        if (!voiceErr.isNullOrBlank()) {
            vm.showBanner(voiceErr!!, BannerLevel.ERROR, 3500L)
            vm.client.clearVoiceError()
        }
    }

    LaunchedEffect(editMode) {
        if (!editMode) {
            selectedWidgetId = null
            showWidgetPicker = false
            configuringWidget = null
        }
    }

    LaunchedEffect(openFilesSignal) {
        if (openFilesSignal > 0L) {
            clipboardInitialTab = 1
            showClipboard = true
        }
    }

    val pages = snap.pages.ifEmpty { GridMath.builtinDefaultPages() }
    val activePage = pages.find { it.id == snap.activePageId } ?: pages.first()
    val activeCanvas = activePage.canvasFor(isLandscape)

    // Auto-fetch window list when active page contains an on-canvas WINDOW_SWITCHER widget
    LaunchedEffect(activePage.id, isLandscape, connState) {
        immersiveChromeRevealed = false
        if (connState == ConnectionState.CONNECTED &&
            activeCanvas.widgets.any { it.type == WidgetType.WINDOW_SWITCHER }
        ) {
            vm.client.requestSwitchableWindows()
        }
    }

    val engineLabel = if (snap.voice.engine == "sensevoice_local") {
        if (snap.voice.localModelReady) "SenseVoice 本地" else "本地模型未就绪"
    } else {
        if (snap.voice.cloudConfigured) "云端 ASR API" else "云端未配置"
    }
    val isRecording = voiceState == VoiceUiState.LISTENING_PTT || voiceState == VoiceUiState.LISTENING_LOCKED
    val hideChrome = activePage.immersive && !editMode && !immersiveChromeRevealed

    val widgetHostContext = WidgetHostContext(
        vm = vm,
        snap = snap.copy(pages = pages, activePageId = activePage.id),
        pageId = activePage.id,
        isLandscape = isLandscape,
        connected = connState == ConnectionState.CONNECTED,
        rttMs = rttMs,
        voiceState = voiceState,
        amplitude = amp,
        engineLabel = engineLabel,
        autoEnter = autoEnter,
        draftMode = draftMode,
        stepPx = stepPx,
        mouseSpeed = mouseSpeed,
        voiceHistory = voiceHistory,
        switchableWindows = switchableWindows,
        loadingWindows = loadingWindows,
        onEnsureMicPermission = onEnsureMicPermission,
        onOpenConnect = { showConnect = true },
    )

    Box(modifier = Modifier.fillMaxSize()) {
        StudioAuroraBackdrop(isRecording = isRecording) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isLandscape && hideStatusBar) Modifier else Modifier.statusBarsPadding())
                    .navigationBarsPadding()
                    .then(
                        if (isLandscape && avoidCutout) {
                            Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        } else {
                            Modifier
                        },
                    )
                    .padding(
                        start = if (isLandscape) 14.dp else 12.dp,
                        end = if (isLandscape) 14.dp else 12.dp,
                        top = if (isLandscape && hideStatusBar) 8.dp else if (isLandscape) 4.dp else 6.dp,
                        bottom = 10.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isLandscape) 7.dp else 8.dp),
            ) {
                // ---------------- SLIM STUDIO TOP HUD (or Immersive Reveal Handle) ----------------
                if (hideChrome) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { immersiveChromeRevealed = true },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(p.accentPrimary.copy(alpha = 0.45f)),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Connection & Foreground Window Capsule (bounded ripple on top of background)
                        Box(
                            modifier = Modifier
                                .then(
                                    if (isLandscape) {
                                        Modifier.widthIn(min = 126.dp, max = 188.dp)
                                    } else {
                                        Modifier.weight(1f)
                                    },
                                )
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(p.deckSurface)
                                .border(1.dp, p.deckBorder, CircleShape)
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = true, color = p.accentPrimary),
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
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.5.dp)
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
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                    color = p.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = !isLandscape),
                                )
                                if (connState == ConnectionState.CONNECTED && transportMode != TransportMode.DISCONNECTED) {
                                    val (linkIcon, linkDesc, linkTint) = when (transportMode) {
                                        TransportMode.USB -> Triple(Icons.Rounded.Usb, "USB 直连", p.accentPrimary)
                                        TransportMode.LAN -> Triple(Icons.Rounded.Wifi, "局域网 Wi-Fi", p.accentMint)
                                        TransportMode.TAILSCALE -> Triple(Icons.Rounded.Hub, "Tailscale 直连", p.accentMint)
                                        TransportMode.REMOTE_WSS -> Triple(Icons.Rounded.CloudDone, "远程加密连接", p.accentCoral)
                                        TransportMode.DISCONNECTED -> Triple(Icons.Rounded.WifiOff, "未连接", p.inkMuted)
                                    }
                                    Icon(
                                        imageVector = linkIcon,
                                        contentDescription = linkDesc,
                                        tint = linkTint,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                                if (connState == ConnectionState.CONNECTED && rttMs != null) {
                                    Text(
                                        text = "${rttMs}ms",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = p.accentPrimary,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(p.pillTrack)
                                            .padding(horizontal = 5.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }

                        // Landscape Center: Full-width Scrollable Page Switcher, or clear Editing Page Indicator in Edit Mode!
                        if (isLandscape) {
                            if (editMode) {
                                Surface(
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    shape = CircleShape,
                                    color = p.accentPrimary.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, p.accentPrimary.copy(alpha = 0.35f)),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DashboardCustomize,
                                            contentDescription = null,
                                            tint = p.accentPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "编辑「${activePage.name}」· 拖动移动 · 拖右下角缩放",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = p.accentPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            } else {
                                ScrollablePageBar(
                                    pages = pages,
                                    activePageId = activePage.id,
                                    onSelectPage = { vm.selectPage(it) },
                                    onLongPressBar = { showPageManager = true },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }

                        // Right Action Buttons: Slimmed down to Clipboard & Settings (+ Immersive collapse when revealed).
                        // Layout edit, auto-switch pages, and manual standby now live in Settings Quick Actions.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box {
                                TopCircleButton(
                                    icon = Icons.Rounded.ContentPaste,
                                    contentDescription = "剪贴板与文件",
                                    active = (clipLocalEnabled && snap.clipboard.config.enabled) || pendingFileCount > 0,
                                    onClick = {
                                        vm.noteUserInteraction()
                                        vm.haptics.buttonClick()
                                        clipboardInitialTab = if (pendingFileCount > 0) 1 else 0
                                        showClipboard = true
                                    },
                                )
                                if (pendingFileCount > 0) {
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
                            if (activePage.immersive && immersiveChromeRevealed && !editMode) {
                                TopCircleButton(
                                    icon = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = "收起导航",
                                    onClick = { immersiveChromeRevealed = false },
                                )
                            }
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
                }

                // ---------------- MAIN MODULAR ELASTIC GRID STAGE ----------------
                PageGridCanvas(
                    canvas = activeCanvas,
                    isLandscape = isLandscape,
                    editMode = editMode,
                    selectedWidgetId = selectedWidgetId,
                    hostContext = widgetHostContext,
                    onSelectWidget = { selectedWidgetId = it },
                    onCommitWidgets = { nextWidgets ->
                        vm.commitCanvasEdit(activePage.id, isLandscape, nextWidgets)
                    },
                    onRequestConfigWidget = { configuringWidget = it },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )

                // ---------------- BOTTOM BAR: EDIT TOOLBAR OR PORTRAIT PAGE BAR ----------------
                if (editMode) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = CircleShape,
                        color = p.deckElevated,
                        border = BorderStroke(1.dp, p.deckBorder),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            EditBarAction(
                                icon = Icons.Rounded.AddCircleOutline,
                                label = "添加组件",
                                tint = p.accentPrimary,
                                onClick = { showWidgetPicker = true },
                            )
                            EditBarAction(
                                icon = Icons.Rounded.Layers,
                                label = "页面/同步",
                                tint = p.inkPrimary,
                                onClick = { showPageManager = true },
                            )
                            EditBarAction(
                                icon = Icons.Rounded.RestartAlt,
                                label = "重置本页",
                                tint = p.inkSecondary,
                                onClick = { vm.resetCurrentPageToFactory(activePage.id) },
                            )
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(p.accentPrimary)
                                    .clickable { vm.toggleEditMode(false) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = "完成", tint = Color.White, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "完成",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                    color = Color.White,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                } else if (!hideChrome && !isLandscape) {
                    ScrollablePageBar(
                        pages = pages,
                        activePageId = activePage.id,
                        onSelectPage = { vm.selectPage(it) },
                        onLongPressBar = { showPageManager = true },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    )
                }
            }
        }

        // Soft Pastel Floating Notice Pill
        var renderedBanner by remember { mutableStateOf<BannerNotice?>(null) }
        if (banner != null) renderedBanner = banner
        AnimatedVisibility(
            visible = banner != null,
            enter = slideInVertically(tween(200)) { -it / 2 } + fadeIn(tween(180)) + scaleIn(initialScale = 0.95f),
            exit = slideOutVertically(tween(150)) { -it / 2 } + fadeOut(tween(130)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(if (isLandscape && hideStatusBar) Modifier else Modifier.statusBarsPadding())
                .padding(top = 52.dp, start = 18.dp, end = 18.dp),
        ) {
            val activeNotice = renderedBanner
            if (activeNotice != null) {
                val accent = when (activeNotice.level) {
                    BannerLevel.ERROR -> p.accentDanger
                    BannerLevel.WARNING -> p.accentCoral
                    BannerLevel.INFO -> p.accentPrimary
                }
                Surface(
                    shape = CircleShape,
                    color = p.deckElevated,
                    border = BorderStroke(1.2.dp, accent.copy(alpha = 0.45f)),
                    shadowElevation = 10.dp,
                    modifier = Modifier.clickable { vm.dismissBanner() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = when (activeNotice.level) {
                                BannerLevel.ERROR -> Icons.Rounded.ErrorOutline
                                BannerLevel.WARNING -> Icons.Rounded.WarningAmber
                                BannerLevel.INFO -> Icons.Rounded.Info
                            },
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp),
                        )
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

        // Draft / Phone IME Input Sheet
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

        if (showClipboard) {
            ClipboardBottomSheet(
                initialTab = clipboardInitialTab,
                connected = connState == ConnectionState.CONNECTED,
                serverConfig = snap.clipboard.config,
                entries = snap.clipboard.entries,
                peers = snap.clipboard.peers,
                localEnabled = clipLocalEnabled,
                autoReceive = clipAutoReceive,
                autoPushForeground = clipAutoPushFg,
                syncImages = clipSyncImages,
                busy = clipBusy,
                fileConfig = snap.fileTransfer.config,
                fileRows = fileRows,
                pendingFileCount = pendingFileCount,
                onToggleLocalEnabled = { vm.setClipboardLocalEnabled(it) },
                onToggleAutoReceive = { vm.clipboardSync.setAutoReceive(it) },
                onToggleAutoPushForeground = { vm.clipboardSync.setAutoPushForeground(it) },
                onToggleSyncImages = { vm.clipboardSync.setSyncImages(it) },
                onSetPeerRoute = { peerKey, pushTo, acceptFrom ->
                    vm.setClipboardRoute(peerKey, pushTo, acceptFrom)
                },
                onEnableServerClipboard = { vm.enableServerClipboard() },
                onPushPhoneClipboard = { vm.pushPhoneClipboardNow() },
                onCopyToPhone = { vm.copyClipboardEntryToPhone(it) },
                onPushEntryToPc = { vm.applyClipboardEntryToPc(it) },
                onDeleteEntry = { vm.deleteClipboardEntry(it) },
                onClearHistory = { vm.clearClipboardHistory() },
                onLoadImageFile = { vm.clipboardSync.ensureImageFile(it) },
                onToggleFileEnabled = { vm.client.setFileTransferConfig(enabled = it) },
                onToggleFileAutoOffer = { vm.client.setFileTransferConfig(autoOfferClipboardFiles = it) },
                onChangeFileThresholdMb = { vm.client.setFileTransferConfig(autoReceiveMaxMb = it) },
                onPickAndSendFiles = { uris -> vm.fileTransfer.uploadUris(uris) },
                onAcceptFileItem = { id -> vm.fileTransfer.startDownload(id) },
                onRejectFileItem = { id -> vm.fileTransfer.rejectItem(id) },
                onCancelFileItem = { id -> vm.fileTransfer.cancelTransfer(id) },
                onDeleteFileItem = { id -> vm.fileTransfer.deleteLocalRecord(id) },
                onClearFileHistory = { vm.fileTransfer.clearAllRecords() },
                onOpenFile = { row -> vm.fileTransfer.openFile(row) },
                onShareFile = { row -> vm.fileTransfer.shareFile(row) },
                onSaveFileToGallery = { row -> vm.fileTransfer.saveToGallery(row) },
                onLoadFileThumbnail = { id -> vm.fileTransfer.fetchThumbnailBitmap(id) },
                onOpenConnect = {
                    showClipboard = false
                    showConnect = true
                },
                onDismiss = { showClipboard = false },
            )
        }

        pendingConfirmBatch?.let { batch ->
            val summaryName = if (batch.items.size == 1) batch.items[0].fileName else "${batch.items.size} 个文件"
            AlertDialog(
                onDismissRequest = { vm.fileTransfer.dismissConfirmBatch() },
                title = { Text("确认接收来自电脑的文件？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(summaryName, fontWeight = FontWeight.SemiBold)
                        Text(batch.reason, fontSize = 13.sp, color = p.inkSecondary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            vm.fileTransfer.acceptBatch(batch.batchId)
                            clipboardInitialTab = 1
                            showClipboard = true
                        },
                    ) {
                        Text("接收")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.fileTransfer.rejectBatch(batch.batchId) }) {
                        Text("忽略")
                    }
                },
            )
        }

        if (showConnect) {
            ConnectBottomSheet(
                savedServers = savedServers,
                activeServerId = activeServerId,
                connectionState = connState,
                transportMode = transportMode,
                activeEndpointLabel = activeEndpoint?.label,
                rttMs = rttMs,
                discovered = discovered,
                scanning = scanning,
                pairingBusy = pairingBusy,
                pendingTapPair = pendingTapPair,
                manualExpandRequest = manualExpandRequest,
                errorText = pairError,
                onConsumeManualExpand = { vm.consumeManualExpandRequest() },
                onOptimizeLink = { vm.optimizeConnectionLink() },
                onScanLan = { vm.scanLanHosts() },
                onOpenQrScanner = {
                    vm.cancelTapPairing()
                    showConnect = false
                    onRequestQrScan()
                },
                onSwitchServer = { sid ->
                    vm.switchToSavedServer(sid) { showConnect = false }
                },
                onRemoveServer = { sid -> vm.removeSavedServer(sid) },
                onSaveServerRemoteUrl = { sid, rUrl ->
                    vm.saveRemoteUrlForServer(sid, rUrl)
                },
                onTapDiscoveredHost = { item ->
                    vm.connectOrPairDiscoveredHost(item) { showConnect = false }
                },
                onCancelTapPair = { vm.cancelTapPairing() },
                onPairManual = { h, port, c, rUrl ->
                    vm.pairAndConnect(h, port, c, rUrl) { showConnect = false }
                },
                onDismiss = {
                    vm.cancelTapPairing()
                    showConnect = false
                },
            )
        }

        if (showSettings) {
            SettingsBottomSheet(
                connectionState = connState,
                transportMode = transportMode,
                serverName = snap.serverName.ifBlank { vm.prefs.serverName },
                rttMs = rttMs,
                pageCount = pages.size,
                autoSwitchPages = snap.autoSwitchPages,
                editMode = editMode,
                themeMode = themeMode,
                standbyMinutes = standbyMins,
                trackpadStepPx = stepPx,
                mouseSpeed = mouseSpeed,
                keepScreenOn = keepOn,
                landscapeCutoutAvoidance = avoidCutout,
                landscapeHideStatusBar = hideStatusBar,
                keepAliveAutoStartConfirmed = keepAliveAutoStartConfirmed,
                keepAliveGuideDismissed = keepAliveGuideDismissed,
                onToggleAutoSwitchPages = { vm.setAutoSwitchPages(!snap.autoSwitchPages) },
                onToggleEditMode = { vm.toggleEditMode(!editMode) },
                onEnterStandbyNow = {
                    vm.haptics.buttonClick()
                    vm.enterStandbyNow()
                },
                onOpenConnect = { showConnect = true },
                onChangeTheme = { vm.setThemeMode(it) },
                onChangeStandby = { vm.setStandbyMinutes(it) },
                onChangeTrackpadStep = { vm.setTrackpadStepPx(it) },
                onChangeMouseSpeed = { vm.setMouseSpeed(it) },
                onChangeKeepScreenOn = { vm.setKeepScreenOn(it) },
                onChangeLandscapeCutoutAvoidance = { vm.setLandscapeCutoutAvoidance(it) },
                onChangeLandscapeHideStatusBar = { vm.setLandscapeHideStatusBar(it) },
                onConfirmKeepAliveAutoStart = { vm.markKeepAliveAutoStartConfirmed(true) },
                onSetKeepAliveGuideDismissed = { vm.setKeepAliveGuideDismissed(it) },
                availableUpdate = availableUpdate,
                updateChecking = updateState is UpdateUiState.Checking,
                autoCheckCloudUpdate = autoCheckCloudUpdate,
                onChangeAutoCheckCloudUpdate = { vm.setAutoCheckCloudUpdate(it) },
                onCheckUpdate = {
                    showSettings = false
                    vm.checkAppUpdate()
                },
                onOpenUpdateDialog = { vm.updater.openAvailableDialog() },
                onOpenPageSync = { showPageManager = true },
                onDismiss = { showSettings = false },
            )
        }

        if (showWidgetPicker) {
            WidgetPickerSheet(
                canvas = activeCanvas,
                isLandscape = isLandscape,
                onPick = { type ->
                    val slot = GridMath.findFirstOpenSlot(activeCanvas, type, isLandscape)
                    if (slot == null) {
                        vm.showBanner("当前画布已满，请先缩小或删除其他组件", BannerLevel.WARNING)
                    } else {
                        val firstGroup = snap.macroGroups.firstOrNull()
                        val otherPage = pages.firstOrNull { it.id != activePage.id } ?: activePage
                        val created = WidgetInstance(
                            id = "${type.wireName}-${System.currentTimeMillis().toString(36)}",
                            type = type,
                            x = slot.x,
                            y = slot.y,
                            w = slot.w,
                            h = slot.h,
                            configJson = GridMath.defaultConfig(
                                type = type,
                                firstGroupId = firstGroup?.id.orEmpty(),
                                firstButtonId = firstGroup?.buttons?.firstOrNull()?.id.orEmpty(),
                                targetPageId = otherPage.id,
                            ),
                        )
                        vm.commitCanvasEdit(activePage.id, isLandscape, activeCanvas.widgets + created)
                        selectedWidgetId = created.id
                        showWidgetPicker = false
                    }
                },
                onDismiss = { showWidgetPicker = false },
            )
        }

        val cfgTarget = configuringWidget
        if (cfgTarget != null) {
            WidgetConfigSheet(
                widget = cfgTarget,
                macroGroups = snap.macroGroups,
                pages = pages,
                onApply = { updated ->
                    vm.commitCanvasEdit(
                        activePage.id,
                        isLandscape,
                        activeCanvas.widgets.map { if (it.id == updated.id) updated else it },
                    )
                    configuringWidget = null
                },
                onDismiss = { configuringWidget = null },
            )
        }

        if (showPageManager) {
            PageManagerAndSyncSheet(
                snap = snap.copy(pages = pages, activePageId = activePage.id),
                connected = connState == ConnectionState.CONNECTED,
                onSelectPage = { vm.selectPage(it) },
                onCommitPages = { nextPages, activeId -> vm.commitPagesEdit(nextPages, activeId) },
                onPushBundleToPc = { asDefault -> vm.pushLocalBundleToCurrentPc(asDefault) },
                onPullFromPc = { vm.pullLayoutFromCurrentPc() },
                onCloneFromDevice = { srcKey -> vm.cloneLayoutFromOtherDevice(srcKey) },
                onDismiss = { showPageManager = false },
            )
        }

        val pendingSync = pendingNewPcSync
        if (pendingSync != null) {
            SyncNewPcDialog(
                pending = pendingSync,
                onPushToNewPc = { asDefault -> vm.confirmPushLocalBundleToPc(asDefault) },
                onUsePcDefault = { vm.acceptServerDefaultOnNewPc() },
                onDismiss = { vm.dismissNewPcSyncPrompt() },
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
 * Auto-Scrolling Page Pill Switcher:
 * - Always keeps the active tab scrolled fully into view (never clipped in half!).
 * - Renders soft edge fade masks whenever more tabs exist off-screen.
 * - Long-pressing opens Page Manager & Multi-Device Sync directly.
 */
@Composable
private fun ScrollablePageBar(
    pages: List<WorkspacePage>,
    activePageId: String,
    onSelectPage: (String) -> Unit,
    onLongPressBar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val activeIdx = pages.indexOfFirst { it.id == activePageId }
    val showLeftFade by remember { derivedStateOf { listState.canScrollBackward } }
    val showRightFade by remember { derivedStateOf { listState.canScrollForward } }
    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

    LaunchedEffect(activeIdx, pages.size) {
        if (activeIdx >= 0) {
            val info = listState.layoutInfo
            val target = info.visibleItemsInfo.firstOrNull { it.index == activeIdx }
            val edgeClearPx = with(density) { 26.dp.roundToPx() }
            val fullyClear = target != null &&
                target.offset >= edgeClearPx &&
                (target.offset + target.size) <= (info.viewportEndOffset - edgeClearPx)
            if (!fullyClear) {
                val viewport = info.viewportEndOffset - info.viewportStartOffset
                val itemW = target?.size ?: with(density) { 88.dp.roundToPx() }
                val centerOffset = if (viewport > 0) -((viewport - itemW) / 2).coerceAtLeast(0) else 0
                listState.animateScrollToItem(activeIdx, centerOffset)
            }
        }
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(p.deckSurface.copy(alpha = 0.92f))
            .border(1.dp, p.deckBorder.copy(alpha = 0.55f), CircleShape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
                onLongClick = onLongPressBar,
            ),
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(pages, key = { it.id }) { page ->
                val active = page.id == activePageId
                val bg by animateColorAsState(
                    targetValue = if (active) p.accentPrimary else Color.Transparent,
                    animationSpec = ExpressiveMotion.snappy(),
                    label = "pageTabBg",
                )
                val fg by animateColorAsState(
                    targetValue = if (active) Color.White else p.pillIdleInk,
                    animationSpec = tween(140),
                    label = "pageTabFg",
                )
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(bg)
                        .combinedClickable(
                            onClick = { onSelectPage(page.id) },
                            onLongClick = onLongPressBar,
                        )
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = semanticIcon(page.icon),
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = page.name,
                        color = fg,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        style = tightStyle,
                        maxLines = 1,
                    )
                }
            }
        }

        if (showLeftFade) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(22.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(p.deckSurface.copy(alpha = 0.96f), Color.Transparent),
                        ),
                    ),
            )
        }
        if (showRightFade) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(22.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, p.deckSurface.copy(alpha = 0.96f)),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun EditBarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(17.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
    }
}

@Composable
private fun TopCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    tint: Color? = null,
) {
    val p = LocalExpressivePalette.current
    val bg by animateColorAsState(
        targetValue = if (active) p.accentPrimary else p.deckSurface,
        animationSpec = ExpressiveMotion.snappy(),
        label = "topBtnBg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (active) p.accentPrimary else p.deckBorder,
        animationSpec = ExpressiveMotion.snappy(),
        label = "topBtnBorder",
    )
    val iconTint by animateColorAsState(
        targetValue = tint ?: if (active) Color.White else p.inkPrimary,
        animationSpec = tween(140),
        label = "topBtnTint",
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderCol, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = if (active) Color.White else p.accentPrimary),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
    }
}
