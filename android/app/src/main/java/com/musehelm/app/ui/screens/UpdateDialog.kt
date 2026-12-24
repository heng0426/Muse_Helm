package com.musehelm.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.UpdateSource
import com.musehelm.app.update.UpdateUiState
import java.util.Locale

@Composable
fun UpdateDialog(
    state: UpdateUiState,
    onStartUpdate: (AndroidUpdateManifest) -> Unit,
    onCancelDownload: () -> Unit,
    onSkip: (AndroidUpdateManifest) -> Unit,
    onOpenPermission: () -> Unit,
    onExportManual: (AndroidUpdateManifest) -> Unit,
    onRetryCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(24.dp)

    when (state) {
        is UpdateUiState.Available -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "发现新版本 V${state.manifest.versionName}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = buildString {
                            append(
                                if (state.manifest.source == UpdateSource.PC_LAN) {
                                    "局域网 / USB 直推"
                                } else {
                                    "GitHub 在线下载"
                                },
                            )
                            append(" · ${formatBytes(state.manifest.sizeBytes)}")
                            if (state.cachedReady) append(" · 已缓存")
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.inkMuted,
                    )
                    ChangelogList(state.manifest.changelog)
                    if (state.cachedReady) {
                        TextButton(
                            onClick = { onExportManual(state.manifest) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "保存到下载目录手动安装",
                                fontSize = 12.sp,
                                color = p.inkSecondary,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onStartUpdate(state.manifest) }) {
                    Text("立即升级", color = p.accentPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { onSkip(state.manifest) }) {
                        Text("跳过此版", color = p.inkMuted)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("稍后", color = p.inkSecondary)
                    }
                }
            },
        )

        is UpdateUiState.Downloading -> AlertDialog(
            onDismissRequest = onCancelDownload,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "正在下载 V${state.manifest.versionName}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(
                        progress = { state.percent.coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = p.accentPrimary,
                        trackColor = p.deckBorder,
                    )
                    Text(
                        text = buildString {
                            append(
                                if (state.activeSource == UpdateSource.PC_LAN) {
                                    "局域网直推 · "
                                } else {
                                    "在线下载 · "
                                },
                            )
                            append("${formatBytes(state.downloadedBytes)} / ${formatBytes(state.totalBytes)}")
                            if (state.speedBps > 0L) {
                                append(" · ${formatSpeed(state.speedBps)}")
                            }
                            append(" · ${state.percent}%")
                        },
                        fontSize = 12.5.sp,
                        color = p.inkSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCancelDownload) {
                    Text("取消", color = p.inkSecondary)
                }
            },
        )

        is UpdateUiState.Verifying -> AlertDialog(
            onDismissRequest = onCancelDownload,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "正在校验安装包",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = p.accentPrimary,
                        trackColor = p.deckBorder,
                    )
                    Text(
                        text = "正在核对 SHA-256 与应用签名…",
                        fontSize = 12.5.sp,
                        color = p.inkSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCancelDownload) {
                    Text("取消", color = p.inkSecondary)
                }
            },
        )

        is UpdateUiState.NeedsPermission -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "需要「安装未知应用」权限",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "安装包已校验通过。请允许 Muse Helm 安装应用，开启后返回即自动继续安装。",
                    fontSize = 13.sp,
                    color = p.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = onOpenPermission) {
                    Text("去授权", color = p.accentPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = p.inkMuted)
                }
            },
        )

        is UpdateUiState.Installing -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "正在拉起系统安装器",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "请在系统确认页完成覆盖安装。若系统未弹出安装页，可保存安装包到下载目录后手动打开。",
                    fontSize = 13.sp,
                    color = p.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { onExportManual(state.manifest) }) {
                    Text("保存安装包", color = p.accentPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = p.inkMuted)
                }
            },
        )

        is UpdateUiState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = p.deckElevated,
            shape = shape,
            title = {
                Text(
                    text = "更新未完成",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = state.message,
                        fontSize = 13.sp,
                        color = p.inkSecondary,
                    )
                    if (state.canManualExport && state.manifest != null) {
                        TextButton(
                            onClick = { onExportManual(state.manifest) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "保存到下载目录手动安装",
                                fontSize = 12.5.sp,
                                color = p.accentPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val m = state.manifest
                        if (m != null) onStartUpdate(m) else onRetryCheck()
                    },
                ) {
                    Text(
                        text = if (state.manifest != null) "重试" else "重新检查",
                        color = p.accentPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = p.inkMuted)
                }
            },
        )

        else -> Unit
    }
}

@Composable
private fun ChangelogList(items: List<String>) {
    if (items.isEmpty()) return
    val p = LocalExpressivePalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 180.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        items.forEach { line ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = "•",
                    fontSize = 13.sp,
                    color = p.inkMuted,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(
                    text = line,
                    fontSize = 13.sp,
                    color = p.inkPrimary,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / 1024.0 / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun formatSpeed(bps: Long): String {
    if (bps < 1024L) return "$bps B/s"
    val kb = bps / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB/s", kb)
    return String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
}
