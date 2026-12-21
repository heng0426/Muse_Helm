package com.musehelm.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import com.musehelm.app.ui.components.CapsuleTabItem
import com.musehelm.app.ui.components.CompactCircleIconButton
import com.musehelm.app.ui.components.SlidingCapsuleBar
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette

@Composable
fun ColumnScope.FileTransferTabContent(
    connected: Boolean,
    config: FileTransferConfig,
    rows: List<FileTransferRow>,
    showOptions: Boolean,
    onToggleAutoOffer: (Boolean) -> Unit,
    onChangeThresholdMb: (Int) -> Unit,
    onPickAndSendFiles: (List<android.net.Uri>) -> Unit,
    onAcceptItem: (String) -> Unit,
    onRejectItem: (String) -> Unit,
    onCancelItem: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    onOpenFile: (FileTransferRow) -> Unit,
    onShareFile: (FileTransferRow) -> Unit,
    onSaveToGallery: (FileTransferRow) -> Unit,
    onLoadThumbnail: suspend (String) -> ImageBitmap?,
    onOpenConnect: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val canTransferNow = connected && config.enabled

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) onPickAndSendFiles(uris)
    }

    // Collapsible File Transfer Settings Drawer (padding inside AnimatedVisibility so zero trailing gap snap)
    AnimatedVisibility(
        visible = canTransferNow && showOptions,
        enter = expandVertically(ExpressiveMotion.layoutSmooth(220)) + fadeIn(tween(160)),
        exit = shrinkVertically(ExpressiveMotion.layoutExit(170)) + fadeOut(tween(120)),
    ) {
        val shape = RoundedCornerShape(18.dp)
        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(p.deckSurface)
                    .border(1.dp, p.deckBorder, shape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true, color = p.accentPrimary),
                            onClick = { onToggleAutoOffer(!config.autoOfferClipboardFiles) },
                        )
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "电脑复制文件推送待收",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.inkPrimary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = config.autoOfferClipboardFiles,
                        onCheckedChange = onToggleAutoOffer,
                    )
                }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "自动接收阈值（LAN / USB）",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.inkSecondary,
                        )
                        Text(
                            text = "${config.autoReceiveMaxMb} MB",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = p.accentPrimary,
                        )
                    }
                    val presetValues = listOf(50, 100, 250, 500)
                    val selectedMb = presetValues.minByOrNull { kotlin.math.abs(it - config.autoReceiveMaxMb) } ?: 100
                    SlidingCapsuleBar(
                        items = presetValues.map { mb -> CapsuleTabItem(mb.toString(), "${mb}MB") },
                        selectedId = selectedMb.toString(),
                        onSelect = { id -> onChangeThresholdMb(id.toIntOrNull() ?: 100) },
                        height = 36.dp,
                        accentIndicator = true,
                    )
                }
            }
        }
    }

    // Unified fixed-height (46dp) top slot: smooth in-place crossfade without jumping the list below
    val topBarMode = when {
        !connected -> 1
        !config.enabled -> 2
        else -> 0
    }
    AnimatedContent(
        targetState = topBarMode,
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
        transitionSpec = {
            fadeIn(tween(170)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false)
        },
        label = "fileTopBarMode",
    ) { mode ->
        when (mode) {
            0 -> {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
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
                    AnimatedVisibility(
                        visible = rows.isNotEmpty(),
                        enter = expandHorizontally(ExpressiveMotion.layoutSmooth(190)) + fadeIn(tween(150)),
                        exit = shrinkHorizontally(ExpressiveMotion.layoutExit(150)) + fadeOut(tween(110)),
                    ) {
                        Box(modifier = Modifier.padding(start = 8.dp)) {
                            BoundedTonalSquareButton(
                                icon = Icons.Rounded.DeleteSweep,
                                contentDescription = "清空记录",
                                tint = p.accentDanger,
                                onClick = onRequestClearHistory,
                            )
                        }
                    }
                }
            }
            1 -> SheetStatusBar(
                icon = Icons.Rounded.LinkOff,
                message = "尚未连接到电脑",
                accent = p.accentCoral,
                trailingHint = "去连接",
                onClick = onOpenConnect,
            )
            else -> SheetStatusBar(
                icon = Icons.Rounded.PauseCircleOutline,
                message = "文件传输已暂停",
                accent = p.inkSecondary,
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    if (rows.isEmpty()) {
        SheetEmptyState(
            icon = Icons.Rounded.UploadFile,
            message = when {
                !connected -> "连接电脑后即可互传文件"
                !config.enabled -> "文件传输已暂停"
                else -> "电脑复制或拖入文件后显示在这里，也可点上方按钮发给电脑"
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
            items(rows, key = { it.id }) { row ->
                FileTransferCard(
                    row = row,
                    canTransferNow = canTransferNow,
                    onAccept = { onAcceptItem(row.id) },
                    onReject = { onRejectItem(row.id) },
                    onCancel = { onCancelItem(row.id) },
                    onDelete = { onDeleteItem(row.id) },
                    onOpen = { onOpenFile(row) },
                    onShare = { onShareFile(row) },
                    onSaveToGallery = { onSaveToGallery(row) },
                    onLoadThumbnail = onLoadThumbnail,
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
private fun FileTransferCard(
    row: FileTransferRow,
    canTransferNow: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSaveToGallery: () -> Unit,
    onLoadThumbnail: suspend (String) -> ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    var thumb by remember(row.id) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(row.id, row.hasThumbnail, row.status) {
        if (row.hasThumbnail && row.direction == "pc_to_phone" && row.status != "expired") {
            thumb = onLoadThumbnail(row.id)
        }
    }

    val isIncoming = row.direction == "pc_to_phone"
    val isActiveTransfer = row.status == "downloading" || row.status == "uploading"
    val isMedia = row.mimeType.startsWith("image/") || row.mimeType.startsWith("video/")
    val (statusText, statusTint) = when (row.status) {
        "pending" -> (if (row.mode == "copy_offer") "待接收" else "待确认") to p.accentPrimary
        "queued" -> "待重连" to p.accentCoral
        "downloading" -> "接收中" to p.accentSecondary
        "uploading" -> "发送中" to p.accentPrimary
        "completed" -> (if (isIncoming) "已保存" else "已到电脑") to p.accentMint
        "rejected" -> "已忽略" to p.inkMuted
        "expired" -> "已失效" to p.inkMuted
        "failed" -> "已暂停" to p.accentCoral
        else -> row.status to p.inkMuted
    }
    val modeLabel = when (row.mode) {
        "copy_offer" -> "复制待收"
        "drag_push" -> "拖拽发送"
        else -> "手机发来"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.deckSurface,
        border = BorderStroke(1.dp, if (isActiveTransfer) statusTint.copy(alpha = 0.45f) else p.deckBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .animateContentSize(ExpressiveMotion.layoutSmooth(200)),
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
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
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

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = row.fileName,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(statusTint.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = statusText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusTint,
                            )
                        }
                        Text(
                            text = "$modeLabel · ${FileTransferManager.formatBytes(row.sizeBytes)}",
                            fontSize = 11.sp,
                            color = p.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (!isActiveTransfer) {
                    CompactCircleIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "删除记录",
                        size = 28.dp,
                        iconSize = 15.dp,
                        contentColor = p.inkMuted,
                        onClick = onDelete,
                    )
                }
            }

            if (isActiveTransfer) {
                val targetFrac = if (row.sizeBytes > 0L) {
                    (row.bytesTransferred.toFloat() / row.sizeBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val smoothFrac by animateFloatAsState(
                    targetValue = targetFrac,
                    animationSpec = tween(160),
                    label = "fileTransferProgress",
                )
                if (row.sizeBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { smoothFrac },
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
                        Text("取消", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.accentDanger)
                    }
                }
            }

            row.error?.takeIf { it.isNotBlank() && !isActiveTransfer }?.let { err ->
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AnimatedVisibility(
                            visible = canTransferNow,
                            enter = expandHorizontally(ExpressiveMotion.layoutSmooth(190)) + fadeIn(tween(150)),
                            exit = shrinkHorizontally(ExpressiveMotion.layoutExit(150)) + fadeOut(tween(110)),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = onAccept,
                                    modifier = Modifier.height(36.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("接收", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = onReject,
                            modifier = Modifier.weight(1f).height(36.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text("忽略", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
                isIncoming && row.status == "failed" && canTransferNow -> {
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
