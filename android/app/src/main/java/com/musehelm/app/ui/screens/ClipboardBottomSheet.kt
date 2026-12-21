@file:OptIn(ExperimentalMaterial3Api::class)

package com.musehelm.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
    fileConfig: FileTransferConfig,
    fileRows: List<FileTransferRow>,
    pendingFileCount: Int,
    onToggleLocalEnabled: (Boolean) -> Unit,
    onToggleAutoReceive: (Boolean) -> Unit,
    onToggleAutoPushForeground: (Boolean) -> Unit,
    onToggleSyncImages: (Boolean) -> Unit,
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
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showAdvanced by remember { mutableStateOf(false) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header row: dual sub-tab switcher + clipboard quick controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.pillTrack)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val clipSelected = activeTab == 0
                    val fileSelected = activeTab == 1
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (clipSelected) p.deckSurface else Color.Transparent,
                        modifier = Modifier.clickable { activeTab = 0 },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = null,
                                tint = if (clipSelected) p.accentPrimary else p.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "剪贴板",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (clipSelected) p.inkPrimary else p.inkSecondary,
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (fileSelected) p.deckSurface else Color.Transparent,
                        modifier = Modifier.clickable { activeTab = 1 },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = null,
                                tint = if (fileSelected) p.accentPrimary else p.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (pendingFileCount > 0) "文件 ($pendingFileCount)" else "文件",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (fileSelected) p.inkPrimary else p.inkSecondary,
                            )
                        }
                    }
                }
                if (activeTab == 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(onClick = { showAdvanced = !showAdvanced }) {
                            Icon(
                                imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                                contentDescription = "同步选项",
                                tint = if (showAdvanced) p.accentPrimary else p.inkSecondary,
                            )
                        }
                        Switch(
                            checked = localEnabled,
                            onCheckedChange = onToggleLocalEnabled,
                        )
                    }
                }
            }

            if (activeTab == 1) {
                FileTransferTabContent(
                    connected = connected,
                    config = fileConfig,
                    rows = fileRows,
                    onToggleEnabled = onToggleFileEnabled,
                    onToggleAutoOffer = onToggleFileAutoOffer,
                    onChangeThresholdMb = onChangeFileThresholdMb,
                    onPickAndSendFiles = onPickAndSendFiles,
                    onAcceptItem = onAcceptFileItem,
                    onRejectItem = onRejectFileItem,
                    onCancelItem = onCancelFileItem,
                    onDeleteItem = onDeleteFileItem,
                    onClearHistory = onClearFileHistory,
                    onOpenFile = onOpenFile,
                    onShareFile = onShareFile,
                    onSaveToGallery = onSaveFileToGallery,
                    onLoadThumbnail = onLoadFileThumbnail,
                )
            } else {

            if (connected && !serverConfig.enabled) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.accentCoral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, p.accentCoral.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "电脑端剪贴板总开关已暂停",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.inkPrimary,
                        )
                        FilledTonalButton(
                            onClick = onEnableServerClipboard,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("立即开启", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Primary action bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onPushPhoneClipboard,
                    enabled = !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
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
                    )
                }
                if (entries.isNotEmpty() && connected) {
                    FilledTonalIconButton(
                        onClick = onClearHistory,
                        modifier = Modifier.size(46.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "清空历史",
                            tint = p.accentDanger,
                        )
                    }
                }
            }

            if (connected && peers.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.deckSurface,
                    border = BorderStroke(1.dp, p.deckBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        ClipboardRouteRow(
                            label = "推给",
                            peers = peers,
                            enabled = localEnabled && serverConfig.enabled,
                            isPushRow = true,
                            onToggle = { peer ->
                                if (peer.pushTo) onSetPeerRoute(peer.deviceKey, false, null)
                                else onSetPeerRoute(peer.deviceKey, true, null)
                            },
                        )
                        ClipboardRouteRow(
                            label = "接收",
                            peers = peers,
                            enabled = localEnabled && serverConfig.enabled,
                            isPushRow = false,
                            onToggle = { peer ->
                                if (peer.acceptFrom) onSetPeerRoute(peer.deviceKey, null, false)
                                else onSetPeerRoute(peer.deviceKey, null, true)
                            },
                        )
                    }
                }
            }

            // Optional granular switches
            if (showAdvanced) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.deckSurface,
                    border = BorderStroke(1.dp, p.deckBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ClipboardSwitchRow(
                            title = "自动写入收到的内容",
                            checked = autoReceive,
                            enabled = localEnabled,
                            onCheckedChange = onToggleAutoReceive,
                        )
                        ClipboardSwitchRow(
                            title = "切回前台自动同步本机剪贴板",
                            checked = autoPushForeground,
                            enabled = localEnabled,
                            onCheckedChange = onToggleAutoPushForeground,
                        )
                        ClipboardSwitchRow(
                            title = "同步图片（≤${serverConfig.maxImageMb}MB）",
                            checked = syncImages,
                            enabled = localEnabled,
                            onCheckedChange = onToggleSyncImages,
                        )
                    }
                }
            }

            // History list
            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (connected) "暂无历史，电脑复制或手机推送后将显示在这里" else "连接电脑后查看跨设备剪贴板历史",
                        fontSize = 13.sp,
                        color = p.inkMuted,
                    )
                }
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
                            onLoadImageFile = onLoadImageFile,
                            onPreviewImage = { previewBitmap = it },
                            onCopyToPhone = { onCopyToPhone(entry) },
                            onPushToPc = { onPushEntryToPc(entry) },
                            onDelete = { onDeleteEntry(entry.id) },
                        )
                    }
                }
            }
            }
        }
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
                    .clickable { previewBitmap = null }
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
private fun ClipboardRouteRow(
    label: String,
    peers: List<ClipboardPeerInfo>,
    enabled: Boolean,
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
                val selected = if (isPushRow) peer.pushTo else peer.acceptFrom
                val open = if (isPushRow) {
                    peer.pushTo && peer.peerAcceptsMe
                } else {
                    peer.acceptFrom && peer.peerPushesToMe
                }
                val waiting = selected && !open
                val bg = when {
                    open && isPushRow -> p.accentMint.copy(alpha = 0.16f)
                    open && !isPushRow -> p.accentPrimary.copy(alpha = 0.14f)
                    waiting -> p.accentCoral.copy(alpha = 0.14f)
                    else -> p.pillTrack
                }
                val border = when {
                    open && isPushRow -> p.accentMint.copy(alpha = 0.55f)
                    open && !isPushRow -> p.accentPrimary.copy(alpha = 0.5f)
                    waiting -> p.accentCoral.copy(alpha = 0.55f)
                    else -> p.deckBorder
                }
                val fg = when {
                    open && isPushRow -> p.accentMint
                    open && !isPushRow -> p.accentPrimary
                    waiting -> p.accentCoral
                    else -> p.inkSecondary
                }
                Surface(
                    shape = CircleShape,
                    color = bg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = enabled) { onToggle(peer) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (peer.online) p.accentMint else p.inkMuted.copy(alpha = 0.5f)),
                        )
                        Text(
                            text = peer.name,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (enabled) fg else p.inkMuted,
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
            }
        }
    }
}

@Composable
private fun ClipboardSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalExpressivePalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) p.inkPrimary else p.inkMuted,
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun ClipboardEntryCard(
    entry: ClipboardEntry,
    connected: Boolean,
    onLoadImageFile: suspend (ClipboardEntry) -> File?,
    onPreviewImage: (ImageBitmap) -> Unit,
    onCopyToPhone: () -> Unit,
    onPushToPc: () -> Unit,
    onDelete: () -> Unit,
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
        modifier = Modifier.fillMaxWidth(),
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
                    )
                }

                if (connected) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(26.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "删除",
                            tint = p.inkMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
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
                            .clickable { onPreviewImage(bmp) },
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onCopyToPhone,
                    modifier = Modifier.weight(1f).height(36.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("复制到手机", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (connected) {
                    OutlinedButton(
                        onClick = onPushToPc,
                        modifier = Modifier.weight(1f).height(36.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("重推同步", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
        bytes < 1024 -> "${bytes} B"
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
