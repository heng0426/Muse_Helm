@file:OptIn(ExperimentalMaterial3Api::class)

package com.musehelm.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musehelm.app.files.FileTransferRow
import com.musehelm.app.model.ClipboardConfig
import com.musehelm.app.model.ClipboardEntry
import com.musehelm.app.model.ClipboardPeerInfo
import com.musehelm.app.model.FileTransferConfig
import com.musehelm.app.ui.components.CapsuleTabItem
import com.musehelm.app.ui.components.CompactCircleIconButton
import com.musehelm.app.ui.components.SlidingCapsuleBar
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun ClipboardBottomSheet(
    initialTab: Int = 0, // 0 = 剪贴板, 1 = 文件
    connected: Boolean,
    serverConfig: ClipboardConfig,
    entries: List<ClipboardEntry>,
    peers: List<ClipboardPeerInfo>,
    localEnabled: Boolean,
    autoReceive: Boolean,
    autoPushForeground: Boolean,
    syncImages: Boolean,
    busy: Boolean,
    hasCredentials: Boolean = true,
    floatingActive: Boolean = false,
    floatingAutoCapture: Boolean = false,
    floatingHapticsEnabled: Boolean = true,
    floatingRippleEnabled: Boolean = true,
    floatingCapsuleEnabled: Boolean = true,
    accessibilityReady: Boolean = false,
    fileConfig: FileTransferConfig,
    fileRows: List<FileTransferRow>,
    pendingFileCount: Int,
    onToggleLocalEnabled: (Boolean) -> Unit,
    onToggleAutoReceive: (Boolean) -> Unit,
    onToggleAutoPushForeground: (Boolean) -> Unit,
    onToggleSyncImages: (Boolean) -> Unit,
    onEnterFloatingMode: () -> Unit = {},
    onExitFloatingMode: () -> Unit = {},
    onToggleFloatingAutoCapture: (Boolean) -> Unit = {},
    onToggleFloatingHaptics: (Boolean) -> Unit = {},
    onToggleFloatingRipple: (Boolean) -> Unit = {},
    onToggleFloatingCapsule: (Boolean) -> Unit = {},
    onSetPeerRoute: (peerKey: String, pushTo: Boolean?, acceptFrom: Boolean?) -> Unit,
    onEnableServerClipboard: () -> Unit,
    onPushPhoneClipboard: () -> Unit,
    onCopyToPhone: (ClipboardEntry) -> Unit,
    onPushEntryToPc: (ClipboardEntry) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onClearHistory: () -> Unit,
    onLoadImageFile: suspend (ClipboardEntry) -> File?,
    onToggleFileEnabled: (Boolean) -> Unit,
    onToggleFileAutoOffer: (Boolean) -> Unit,
    onChangeFileThresholdMb: (Int) -> Unit,
    onPickAndSendFiles: (List<android.net.Uri>) -> Unit,
    onAcceptFileItem: (String) -> Unit,
    onRejectFileItem: (String) -> Unit,
    onCancelFileItem: (String) -> Unit,
    onDeleteFileItem: (String) -> Unit,
    onClearFileHistory: () -> Unit,
    onOpenFile: (FileTransferRow) -> Unit,
    onShareFile: (FileTransferRow) -> Unit,
    onSaveFileToGallery: (FileTransferRow) -> Unit,
    onLoadFileThumbnail: suspend (String) -> ImageBitmap?,
    onOpenConnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var showClipOptions by remember { mutableStateOf(false) }
    var showFileOptions by remember { mutableStateOf(false) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var confirmClearKind by remember { mutableStateOf<Int?>(null) } // 0 = clipboard, 1 = files

    LaunchedEffect(localEnabled) {
        if (!localEnabled) showClipOptions = false
    }
    LaunchedEffect(fileConfig.enabled, connected) {
        if (!fileConfig.enabled || !connected) showFileOptions = false
    }

    val showHeaderOptionsBtn = (activeTab == 0 && localEnabled) || (activeTab == 1 && connected && fileConfig.enabled)
    val optionsExpanded = if (activeTab == 0) showClipOptions else showFileOptions

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = p.deckElevated,
        contentColor = p.inkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp),
        ) {
            // Unified Header: Fixed-width SlidingCapsuleBar on left & pinned Switch on right (0px shift when Tune toggles)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SlidingCapsuleBar(
                    items = listOf(
                        CapsuleTabItem("clip", "剪贴板", Icons.Rounded.ContentPaste),
                        CapsuleTabItem("files", "文件", Icons.Rounded.UploadFile, badgeCount = pendingFileCount),
                    ),
                    selectedId = if (activeTab == 0) "clip" else "files",
                    onSelect = { activeTab = if (it == "clip") 0 else 1 },
                    modifier = Modifier.width(196.dp),
                    height = 40.dp,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(
                        visible = showHeaderOptionsBtn,
                        enter = fadeIn(tween(160)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.84f),
                        exit = fadeOut(tween(120)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.84f),
                    ) {
                        Box(modifier = Modifier.padding(end = 6.dp)) {
                            CompactCircleIconButton(
                                icon = Icons.Rounded.Tune,
                                contentDescription = if (activeTab == 0) "剪贴板设置" else "传输设置",
                                size = 36.dp,
                                iconSize = 18.dp,
                                containerColor = if (optionsExpanded) p.accentPrimary.copy(alpha = 0.16f) else p.pillTrack,
                                contentColor = if (optionsExpanded) p.accentPrimary else p.inkSecondary,
                                border = if (optionsExpanded) BorderStroke(1.dp, p.accentPrimary.copy(alpha = 0.45f)) else null,
                                iconRotationDegrees = if (optionsExpanded) 90f else 0f,
                                onClick = {
                                    if (activeTab == 0) showClipOptions = !showClipOptions
                                    else showFileOptions = !showFileOptions
                                },
                            )
                        }
                    }

                    Switch(
                        checked = if (activeTab == 0) localEnabled else fileConfig.enabled,
                        enabled = if (activeTab == 0) true else connected,
                        onCheckedChange = { checked ->
                            if (activeTab == 0) onToggleLocalEnabled(checked)
                            else onToggleFileEnabled(checked)
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Smooth non-overshooting horizontal crossfade between tabs
            AnimatedContent(
                targetState = activeTab,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(ExpressiveMotion.layoutSmooth(200)) { (it / 12) * dir } +
                        fadeIn(tween(170)))
                        .togetherWith(
                            slideOutHorizontally(ExpressiveMotion.layoutExit(150)) { -(it / 12) * dir } +
                                fadeOut(tween(110)),
                        )
                        .using(SizeTransform(clip = false))
                },
                label = "clipFilesTabSwitch",
            ) { tab ->
                Column(modifier = Modifier.fillMaxSize()) {
                    if (tab == 1) {
                        FileTransferTabContent(
                            connected = connected,
                            config = fileConfig,
                            rows = fileRows,
                            showOptions = showFileOptions,
                            onToggleAutoOffer = onToggleFileAutoOffer,
                            onChangeThresholdMb = onChangeFileThresholdMb,
                            onPickAndSendFiles = onPickAndSendFiles,
                            onAcceptItem = onAcceptFileItem,
                            onRejectItem = onRejectFileItem,
                            onCancelItem = onCancelFileItem,
                            onDeleteItem = onDeleteFileItem,
                            onRequestClearHistory = { confirmClearKind = 1 },
                            onOpenFile = onOpenFile,
                            onShareFile = onShareFile,
                            onSaveToGallery = onSaveFileToGallery,
                            onLoadThumbnail = onLoadFileThumbnail,
                            onOpenConnect = onOpenConnect,
                        )
                    } else {
                        ClipboardTabContent(
                            connected = connected,
                            serverConfig = serverConfig,
                            entries = entries,
                            peers = peers,
                            localEnabled = localEnabled,
                            autoReceive = autoReceive,
                            autoPushForeground = autoPushForeground,
                            syncImages = syncImages,
                            busy = busy,
                            hasCredentials = hasCredentials,
                            floatingActive = floatingActive,
                            floatingAutoCapture = floatingAutoCapture,
                            floatingHapticsEnabled = floatingHapticsEnabled,
                            floatingRippleEnabled = floatingRippleEnabled,
                            floatingCapsuleEnabled = floatingCapsuleEnabled,
                            accessibilityReady = accessibilityReady,
                            showOptions = showClipOptions,
                            onToggleAutoReceive = onToggleAutoReceive,
                            onToggleAutoPushForeground = onToggleAutoPushForeground,
                            onToggleSyncImages = onToggleSyncImages,
                            onEnterFloatingMode = onEnterFloatingMode,
                            onExitFloatingMode = onExitFloatingMode,
                            onToggleFloatingAutoCapture = onToggleFloatingAutoCapture,
                            onToggleFloatingHaptics = onToggleFloatingHaptics,
                            onToggleFloatingRipple = onToggleFloatingRipple,
                            onToggleFloatingCapsule = onToggleFloatingCapsule,
                            onSetPeerRoute = onSetPeerRoute,
                            onEnableServerClipboard = onEnableServerClipboard,
                            onPushPhoneClipboard = onPushPhoneClipboard,
                            onCopyToPhone = onCopyToPhone,
                            onPushEntryToPc = onPushEntryToPc,
                            onDeleteEntry = onDeleteEntry,
                            onRequestClearHistory = { confirmClearKind = 0 },
                            onLoadImageFile = onLoadImageFile,
                            onPreviewImage = { previewBitmap = it },
                            onOpenConnect = onOpenConnect,
                        )
                    }
                }
            }
        }
    }

    // Clear Confirmation Dialog
    confirmClearKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { confirmClearKind = null },
            containerColor = p.deckElevated,
            title = {
                Text(
                    text = if (kind == 0) "清空剪贴板历史？" else "清空文件传输记录？",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Text(
                    text = if (kind == 0) {
                        "将清除当前设备可见的跨设备剪贴板历史记录。"
                    } else {
                        "仅清除传输列表记录，不会删除已保存到手机的文件。"
                    },
                    fontSize = 13.sp,
                    color = p.inkSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearKind = null
                        if (kind == 0) onClearHistory() else onClearFileHistory()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.accentDanger),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("清空", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearKind = null }) {
                    Text("取消")
                }
            },
        )
    }

    // Full-screen image lightbox
    previewBitmap?.let { bmp ->
        Dialog(
            onDismissRequest = { previewBitmap = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { previewBitmap = null },
                    )
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = bmp,
                    contentDescription = "图片预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)),
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ClipboardTabContent(
    connected: Boolean,
    serverConfig: ClipboardConfig,
    entries: List<ClipboardEntry>,
    peers: List<ClipboardPeerInfo>,
    localEnabled: Boolean,
    autoReceive: Boolean,
    autoPushForeground: Boolean,
    syncImages: Boolean,
    busy: Boolean,
    hasCredentials: Boolean,
    floatingActive: Boolean,
    floatingAutoCapture: Boolean,
    floatingHapticsEnabled: Boolean,
    floatingRippleEnabled: Boolean,
    floatingCapsuleEnabled: Boolean,
    accessibilityReady: Boolean,
    showOptions: Boolean,
    onToggleAutoReceive: (Boolean) -> Unit,
    onToggleAutoPushForeground: (Boolean) -> Unit,
    onToggleSyncImages: (Boolean) -> Unit,
    onEnterFloatingMode: () -> Unit,
    onExitFloatingMode: () -> Unit,
    onToggleFloatingAutoCapture: (Boolean) -> Unit,
    onToggleFloatingHaptics: (Boolean) -> Unit,
    onToggleFloatingRipple: (Boolean) -> Unit,
    onToggleFloatingCapsule: (Boolean) -> Unit,
    onSetPeerRoute: (peerKey: String, pushTo: Boolean?, acceptFrom: Boolean?) -> Unit,
    onEnableServerClipboard: () -> Unit,
    onPushPhoneClipboard: () -> Unit,
    onCopyToPhone: (ClipboardEntry) -> Unit,
    onPushEntryToPc: (ClipboardEntry) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    onLoadImageFile: suspend (ClipboardEntry) -> File?,
    onPreviewImage: (ImageBitmap) -> Unit,
    onOpenConnect: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val canSyncNow = connected && localEnabled && serverConfig.enabled

    // Collapsible Clipboard Settings Drawer (includes bidirectional push/receive routes; padding inside AnimatedVisibility)
    AnimatedVisibility(
        visible = localEnabled && showOptions,
        enter = expandVertically(ExpressiveMotion.layoutSmooth(220)) + fadeIn(tween(160)),
        exit = shrinkVertically(ExpressiveMotion.layoutExit(170)) + fadeOut(tween(120)),
    ) {
        val shape = RoundedCornerShape(18.dp)
        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 270.dp)
                    .clip(shape)
                    .background(p.deckSurface)
                    .border(1.dp, p.deckBorder, shape)
                    .verticalScroll(rememberScrollState()),
            ) {
                ClipboardSwitchRow(
                    title = "自动写入收到的内容",
                    checked = autoReceive,
                    onCheckedChange = onToggleAutoReceive,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.8.dp,
                    color = p.deckBorder.copy(alpha = 0.55f),
                )
                ClipboardSwitchRow(
                    title = "切回前台自动同步本机剪贴板",
                    checked = autoPushForeground,
                    onCheckedChange = onToggleAutoPushForeground,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.8.dp,
                    color = p.deckBorder.copy(alpha = 0.55f),
                )
                ClipboardSwitchRow(
                    title = "同步图片（≤${serverConfig.maxImageMb}MB）",
                    checked = syncImages,
                    onCheckedChange = onToggleSyncImages,
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.8.dp,
                    color = p.deckBorder.copy(alpha = 0.55f),
                )
                ClipboardSwitchRow(
                    title = "悬浮剪贴板模式",
                    checked = floatingActive,
                    onCheckedChange = { checked ->
                        if (checked) onEnterFloatingMode() else onExitFloatingMode()
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.8.dp,
                    color = p.deckBorder.copy(alpha = 0.55f),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true, color = p.accentPrimary),
                            onClick = {
                                if (!accessibilityReady) {
                                    onToggleFloatingAutoCapture(true)
                                } else {
                                    onToggleFloatingAutoCapture(!floatingAutoCapture)
                                }
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "无障碍自动捕获",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.inkPrimary,
                        )
                        Text(
                            text = if (accessibilityReady) {
                                "仅悬浮球运行期间监听复制事件"
                            } else {
                                "点按前往开启系统无障碍服务"
                            },
                            fontSize = 11.sp,
                            color = if (accessibilityReady) p.inkMuted else p.accentCoral,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = floatingAutoCapture && accessibilityReady,
                        onCheckedChange = { checked ->
                            if (checked && !accessibilityReady) {
                                onToggleFloatingAutoCapture(true)
                            } else {
                                onToggleFloatingAutoCapture(checked)
                            }
                        },
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.8.dp,
                    color = p.deckBorder.copy(alpha = 0.55f),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "悬浮球反馈",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.inkPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FloatingFeedbackChip(
                            label = "震动",
                            checked = floatingHapticsEnabled,
                            onClick = { onToggleFloatingHaptics(!floatingHapticsEnabled) },
                        )
                        FloatingFeedbackChip(
                            label = "涟漪",
                            checked = floatingRippleEnabled,
                            onClick = { onToggleFloatingRipple(!floatingRippleEnabled) },
                        )
                        FloatingFeedbackChip(
                            label = "弹窗",
                            checked = floatingCapsuleEnabled,
                            onClick = { onToggleFloatingCapsule(!floatingCapsuleEnabled) },
                        )
                    }
                }

                if (canSyncNow && peers.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        thickness = 0.8.dp,
                        color = p.deckBorder.copy(alpha = 0.55f),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ClipboardRouteRow(
                            label = "推给",
                            peers = peers,
                            isPushRow = true,
                            onToggle = { peer ->
                                onSetPeerRoute(peer.deviceKey, !peer.pushTo, null)
                            },
                        )
                        ClipboardRouteRow(
                            label = "接收",
                            peers = peers,
                            isPushRow = false,
                            onToggle = { peer ->
                                onSetPeerRoute(peer.deviceKey, null, !peer.acceptFrom)
                            },
                        )
                    }
                }
            }
        }
    }

    // Unified fixed-height (46dp) top slot: toggling switch crossfades cleanly in-place with ZERO vertical jump
    val topBarMode = when {
        !localEnabled -> 1
        !connected -> 2
        !serverConfig.enabled -> 3
        else -> 0
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(
            targetState = topBarMode,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            transitionSpec = {
                fadeIn(tween(170)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false)
            },
            label = "clipTopBarMode",
        ) { mode ->
            when (mode) {
                0 -> {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onPushPhoneClipboard,
                            enabled = !busy,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Upload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (busy) "正在同步..." else "推送本机剪贴板",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        AnimatedVisibility(
                            visible = entries.isNotEmpty(),
                            enter = expandHorizontally(ExpressiveMotion.layoutSmooth(190)) + fadeIn(tween(150)),
                            exit = shrinkHorizontally(ExpressiveMotion.layoutExit(150)) + fadeOut(tween(110)),
                        ) {
                            Box(modifier = Modifier.padding(start = 8.dp)) {
                                BoundedTonalSquareButton(
                                    icon = Icons.Rounded.DeleteSweep,
                                    contentDescription = "清空历史",
                                    tint = p.accentDanger,
                                    onClick = onRequestClearHistory,
                                )
                            }
                        }
                    }
                }
                1 -> SheetStatusBar(
                    icon = Icons.Rounded.PauseCircleOutline,
                    message = "本机剪贴板同步已暂停",
                    accent = p.inkSecondary,
                )
                2 -> SheetStatusBar(
                    icon = Icons.Rounded.LinkOff,
                    message = "尚未连接到电脑",
                    accent = p.accentCoral,
                    trailingHint = "去连接",
                    onClick = onOpenConnect,
                )
                else -> SheetStatusBar(
                    icon = Icons.Rounded.DesktopAccessDisabled,
                    message = "电脑端剪贴板已暂停",
                    accent = p.accentCoral,
                    actionLabel = "开启",
                    onAction = onEnableServerClipboard,
                )
            }
        }
        if (hasCredentials) {
            Spacer(Modifier.width(8.dp))
            FloatingBallModeButton(
                active = floatingActive,
                onClick = {
                    if (floatingActive) onExitFloatingMode() else onEnterFloatingMode()
                },
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // History list or empty state
    if (entries.isEmpty()) {
        SheetEmptyState(
            icon = if (!localEnabled) Icons.Rounded.ContentPasteOff else Icons.Rounded.ContentPaste,
            message = when {
                !localEnabled -> "本机剪贴板同步已暂停"
                !connected -> "连接电脑后查看跨设备剪贴板历史"
                !serverConfig.enabled -> "电脑端剪贴板同步已暂停"
                else -> "暂无历史，电脑复制或手机推送后将显示在这里"
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(entries, key = { it.id }) { entry ->
                ClipboardEntryCard(
                    entry = entry,
                    connected = connected,
                    canRepush = canSyncNow,
                    onLoadImageFile = onLoadImageFile,
                    onPreviewImage = onPreviewImage,
                    onCopyToPhone = { onCopyToPhone(entry) },
                    onPushToPc = { onPushEntryToPc(entry) },
                    onDelete = { onDeleteEntry(entry.id) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(180),
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        fadeOutSpec = tween(140),
                    ),
                )
            }
        }
    }
}

@Composable
internal fun SheetStatusBar(
    icon: ImageVector,
    message: String,
    accent: Color,
    trailingHint: String? = null,
    onClick: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(16.dp)
    val bg = accent.copy(alpha = 0.11f)
    val borderCol = accent.copy(alpha = 0.28f)
    val contentRow: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (trailingHint != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = trailingHint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else if (actionLabel != null && onAction != null) {
                FilledTonalButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(11.dp),
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = bg,
            border = BorderStroke(1.dp, borderCol),
            modifier = Modifier.fillMaxSize(),
            content = contentRow,
        )
    } else {
        Surface(
            shape = shape,
            color = bg,
            border = BorderStroke(1.dp, borderCol),
            modifier = Modifier.fillMaxSize(),
            content = contentRow,
        )
    }
}

@Composable
internal fun BoundedTonalSquareButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "tonalSquareScale",
    )
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .size(46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(p.pillTrack)
            .border(1.dp, p.deckBorder, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = tint),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun FloatingFeedbackChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "floatingFeedbackChipScale",
    )
    val bg by animateColorAsState(
        targetValue = if (checked) p.accentPrimary.copy(alpha = 0.14f) else p.pillTrack,
        animationSpec = tween(150),
        label = "floatingFeedbackChipBg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (checked) p.accentPrimary.copy(alpha = 0.55f) else p.deckBorder,
        animationSpec = tween(150),
        label = "floatingFeedbackChipBorder",
    )
    val fg by animateColorAsState(
        targetValue = if (checked) p.accentPrimary else p.inkMuted,
        animationSpec = tween(140),
        label = "floatingFeedbackChipFg",
    )
    Box(
        modifier = Modifier
            .height(28.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderCol, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = onClick,
            )
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun FloatingBallModeButton(
    active: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "floatingBallBtnScale",
    )
    val bg by animateColorAsState(
        targetValue = if (active) p.accentPrimary.copy(alpha = 0.16f) else p.pillTrack,
        animationSpec = tween(160),
        label = "floatingBallBtnBg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (active) p.accentPrimary.copy(alpha = 0.55f) else p.deckBorder,
        animationSpec = tween(160),
        label = "floatingBallBtnBorder",
    )
    val fg by animateColorAsState(
        targetValue = if (active) p.accentPrimary else p.inkPrimary,
        animationSpec = tween(140),
        label = "floatingBallBtnFg",
    )
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .height(46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PictureInPictureAlt,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = if (active) "悬浮中" else "悬浮球",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
internal fun SheetEmptyState(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(p.pillTrack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = p.inkMuted,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = message,
            fontSize = 13.sp,
            color = p.inkMuted,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun ClipboardRouteRow(
    label: String,
    peers: List<ClipboardPeerInfo>,
    isPushRow: Boolean,
    onToggle: (ClipboardPeerInfo) -> Unit,
) {
    val p = LocalExpressivePalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = p.inkMuted,
            modifier = Modifier.width(28.dp),
        )
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(peers, key = { "${if (isPushRow) "p" else "a"}-${it.deviceKey}" }) { peer ->
                ClipboardRouteChip(
                    peer = peer,
                    isPushRow = isPushRow,
                    onClick = { onToggle(peer) },
                )
            }
        }
    }
}

@Composable
private fun ClipboardRouteChip(
    peer: ClipboardPeerInfo,
    isPushRow: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "routeChipScale",
    )

    val selected = if (isPushRow) peer.pushTo else peer.acceptFrom
    val open = if (isPushRow) {
        peer.pushTo && peer.peerAcceptsMe
    } else {
        peer.acceptFrom && peer.peerPushesToMe
    }
    val waiting = selected && !open

    val targetBg = when {
        open && isPushRow -> p.accentMint.copy(alpha = 0.16f)
        open && !isPushRow -> p.accentPrimary.copy(alpha = 0.14f)
        waiting -> p.accentCoral.copy(alpha = 0.14f)
        else -> p.pillTrack
    }
    val targetBorder = when {
        open && isPushRow -> p.accentMint.copy(alpha = 0.55f)
        open && !isPushRow -> p.accentPrimary.copy(alpha = 0.50f)
        waiting -> p.accentCoral.copy(alpha = 0.55f)
        else -> p.deckBorder
    }
    val targetFg = when {
        open && isPushRow -> p.accentMint
        open && !isPushRow -> p.accentPrimary
        waiting -> p.accentCoral
        else -> p.inkSecondary
    }

    val bg by animateColorAsState(targetBg, tween(160), label = "routeBg")
    val borderCol by animateColorAsState(targetBorder, tween(160), label = "routeBorder")
    val fg by animateColorAsState(targetFg, tween(140), label = "routeFg")
    val dotCol by animateColorAsState(
        targetValue = if (peer.online) p.accentMint else p.inkMuted.copy(alpha = 0.5f),
        animationSpec = tween(160),
        label = "routeDot",
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .animateContentSize(ExpressiveMotion.layoutSmooth(180))
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderCol, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = targetFg),
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotCol),
        )
        Text(
            text = peer.name,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (waiting) {
            Text(
                text = if (isPushRow) "待接收" else "待推送",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.accentCoral,
            )
        }
    }
}

@Composable
private fun ClipboardSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalExpressivePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = p.inkPrimary,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun ClipboardEntryCard(
    entry: ClipboardEntry,
    connected: Boolean,
    canRepush: Boolean,
    onLoadImageFile: suspend (ClipboardEntry) -> File?,
    onPreviewImage: (ImageBitmap) -> Unit,
    onCopyToPhone: () -> Unit,
    onPushToPc: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    var thumbBitmap by remember(entry.id) { mutableStateOf<ImageBitmap?>(null) }
    var loadingThumb by remember(entry.id) { mutableStateOf(entry.kind == "image") }

    LaunchedEffect(entry.id) {
        if (entry.kind == "image") {
            loadingThumb = true
            val file = onLoadImageFile(entry)
            thumbBitmap = withContext(Dispatchers.IO) {
                file?.let { decodeThumbnail(it) }
            }
            loadingThumb = false
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.deckSurface,
        border = BorderStroke(1.dp, p.deckBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val isPc = entry.sourceDeviceKey == "__pc__"
                    Icon(
                        imageVector = if (isPc) Icons.Rounded.Computer else Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = if (isPc) p.accentPrimary else p.accentMint,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = entry.sourceDeviceName.ifBlank { if (isPc) "电脑" else "手机" },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "· ${formatEntrySize(entry.byteSize)} · ${formatRelativeTime(entry.createdAt)}",
                        fontSize = 11.sp,
                        color = p.inkMuted,
                        maxLines = 1,
                    )
                }

                if (connected) {
                    CompactCircleIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "删除",
                        size = 28.dp,
                        iconSize = 15.dp,
                        contentColor = p.inkMuted,
                        onClick = onDelete,
                    )
                }
            }

            if (entry.kind == "image") {
                val bmp = thumbBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = entry.preview,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = true, color = Color.White),
                                onClick = { onPreviewImage(bmp) },
                            ),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(82.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.pillTrack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (loadingThumb) "加载图片中..." else entry.preview,
                            fontSize = 12.sp,
                            color = p.inkMuted,
                        )
                    }
                }
            } else {
                Text(
                    text = entry.text ?: entry.preview,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    color = p.inkPrimary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onCopyToPhone,
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("复制到手机", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                AnimatedVisibility(
                    visible = canRepush,
                    enter = expandHorizontally(ExpressiveMotion.layoutSmooth(190)) + fadeIn(tween(150)),
                    exit = shrinkHorizontally(ExpressiveMotion.layoutExit(150)) + fadeOut(tween(110)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = onPushToPc,
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("重推同步", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun decodeThumbnail(file: File): ImageBitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    var sample = 1
    while (opts.outWidth / sample > 1080 || opts.outHeight / sample > 1080) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
}

private fun formatEntrySize(bytes: Int): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

private fun formatRelativeTime(ts: Long): String {
    val diffSec = ((System.currentTimeMillis() - ts) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3600L -> "${diffSec / 60L}分钟前"
        diffSec < 86400L -> "${diffSec / 3600L}小时前"
        else -> "${diffSec / 86400L}天前"
    }
}
