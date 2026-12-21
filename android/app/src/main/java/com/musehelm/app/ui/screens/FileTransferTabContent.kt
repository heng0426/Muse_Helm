package com.musehelm.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.files.FileTransferManager
import com.musehelm.app.files.FileTransferRow
import com.musehelm.app.model.FileTransferConfig
import com.musehelm.app.ui.theme.LocalExpressivePalette

@Composable
fun ColumnScope.FileTransferTabContent(
    connected: Boolean,
    config: FileTransferConfig,
    rows: List<FileTransferRow>,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAutoOffer: (Boolean) -> Unit,
    onChangeThresholdMb: (Int) -> Unit,
    onPickAndSendFiles: (List<android.net.Uri>) -> Unit,
    onAcceptItem: (String) -> Unit,
    onRejectItem: (String) -> Unit,
    onCancelItem: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenFile: (FileTransferRow) -> Unit,
    onShareFile: (FileTransferRow) -> Unit,
    onSaveToGallery: (FileTransferRow) -> Unit,
    onLoadThumbnail: suspend (String) -> ImageBitmap?,
) {
    val p = LocalExpressivePalette.current
    var showSettings by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) onPickAndSendFiles(uris)
    }

    if (connected && !config.enabled) {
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
                    text = "电脑端文件传输总开关已暂停",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.inkPrimary,
                )
                FilledTonalButton(
                    onClick = { onToggleEnabled(true) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("立即开启", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Action bar
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { picker.launch(arrayOf("*/*")) },
            enabled = config.enabled,
            modifier = Modifier
                .weight(1f)
                .height(46.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "选择文件发送到电脑",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        FilledTonalIconButton(
            onClick = { showSettings = !showSettings },
            modifier = Modifier.size(46.dp),
        ) {
            Icon(
                imageVector = if (showSettings) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                contentDescription = "传输选项",
                tint = if (showSettings) p.accentPrimary else p.inkSecondary,
            )
        }
        if (rows.isNotEmpty()) {
            FilledTonalIconButton(
                onClick = onClearHistory,
                modifier = Modifier.size(46.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = "清空记录",
                    tint = p.accentDanger,
                )
            }
        }
    }

    if (showSettings) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.deckSurface,
            border = BorderStroke(1.dp, p.deckBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("总开关", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.inkPrimary)
                    Switch(checked = config.enabled, onCheckedChange = onToggleEnabled)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "电脑复制文件推送待收",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (config.enabled) p.inkPrimary else p.inkMuted,
                    )
                    Switch(
                        checked = config.autoOfferClipboardFiles,
                        enabled = config.enabled,
                        onCheckedChange = onToggleAutoOffer,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "拖拽自动接收阈值（LAN/USB）：${config.autoReceiveMaxMb} MB",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.inkSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(50, 100, 250, 500).forEach { mb ->
                            val selected = config.autoReceiveMaxMb == mb
                            FilterChip(
                                selected = selected,
                                onClick = { onChangeThresholdMb(mb) },
                                label = { Text("${mb}MB", fontSize = 11.5.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }

    if (rows.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "电脑复制或拖入文件后显示在这里，也可点上方按钮发给电脑",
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
            items(rows, key = { it.id }) { row ->
                FileTransferCard(
                    row = row,
                    onAccept = { onAcceptItem(row.id) },
                    onReject = { onRejectItem(row.id) },
                    onCancel = { onCancelItem(row.id) },
                    onDelete = { onDeleteItem(row.id) },
                    onOpen = { onOpenFile(row) },
                    onShare = { onShareFile(row) },
                    onSaveToGallery = { onSaveToGallery(row) },
                    onLoadThumbnail = onLoadThumbnail,
                )
            }
        }
    }
}

@Composable
private fun FileTransferCard(
    row: FileTransferRow,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSaveToGallery: () -> Unit,
    onLoadThumbnail: suspend (String) -> ImageBitmap?,
) {
    val p = LocalExpressivePalette.current
    var thumb by remember(row.id) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(row.id, row.hasThumbnail, row.status) {
        if (row.hasThumbnail && row.direction == "pc_to_phone" && row.status != "expired") {
            thumb = onLoadThumbnail(row.id)
        }
    }

    val isIncoming = row.direction == "pc_to_phone"
    val isMedia = row.mimeType.startsWith("image/") || row.mimeType.startsWith("video/")
    val statusText = when (row.status) {
        "pending" -> if (row.mode == "copy_offer") "待接收" else "待确认"
        "queued" -> "待重连"
        "downloading" -> "接收中"
        "uploading" -> "发送中"
        "completed" -> if (isIncoming) "已保存" else "已到电脑"
        "rejected" -> "已忽略"
        "expired" -> "已失效"
        "failed" -> "失败/暂停"
        else -> row.status
    }
    val modeLabel = when (row.mode) {
        "copy_offer" -> "复制待收"
        "drag_push" -> "拖拽发送"
        else -> "手机发来"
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = row.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isIncoming) p.accentPrimary.copy(alpha = 0.12f) else p.accentMint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when {
                                row.mimeType.startsWith("image/") -> Icons.Rounded.Image
                                row.mimeType.startsWith("video/") -> Icons.Rounded.Movie
                                isIncoming -> Icons.AutoMirrored.Rounded.InsertDriveFile
                                else -> Icons.Rounded.UploadFile
                            },
                            contentDescription = null,
                            tint = if (isIncoming) p.accentPrimary else p.accentMint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = row.fileName,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$modeLabel · $statusText · ${FileTransferManager.formatBytes(row.sizeBytes)}",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.SansSerif,
                        color = p.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "删除记录",
                        tint = p.inkMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (row.status == "downloading" || row.status == "uploading") {
                val frac = if (row.sizeBytes > 0L) (row.bytesTransferred.toFloat() / row.sizeBytes.toFloat()).coerceIn(0f, 1f) else 0f
                if (row.sizeBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val speed = if (row.speedBps > 0L) " · ${FileTransferManager.formatBytes(row.speedBps)}/s" else ""
                    Text(
                        text = "${FileTransferManager.formatBytes(row.bytesTransferred)} / ${FileTransferManager.formatBytes(row.sizeBytes)}$speed",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = p.inkSecondary,
                    )
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("取消", fontSize = 12.sp, color = p.accentDanger)
                    }
                }
            }

            row.error?.takeIf { it.isNotBlank() && row.status != "downloading" && row.status != "uploading" }?.let { err ->
                Text(
                    text = err,
                    fontSize = 11.5.sp,
                    color = p.accentCoral,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when {
                isIncoming && row.status == "pending" -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onAccept,
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("接收", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onReject,
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text("忽略", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                isIncoming && row.status == "failed" -> {
                    val resumePct = if (row.sizeBytes > 0L && row.bytesTransferred > 0L) {
                        " (${((row.bytesTransferred * 100L) / row.sizeBytes).toInt()}%)"
                    } else {
                        ""
                    }
                    FilledTonalButton(
                        onClick = onAccept,
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (resumePct.isNotEmpty()) "继续接收$resumePct" else "重试接收",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                row.isOnPhone -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onOpen,
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("打开", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onShare,
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("分享", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (isMedia) {
                            OutlinedButton(
                                onClick = onSaveToGallery,
                                modifier = Modifier.weight(1f).height(36.dp),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("存相册", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
