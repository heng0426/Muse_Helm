@file:OptIn(ExperimentalMaterial3Api::class)

package com.musehelm.app.ui.screens

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.musehelm.app.BuildConfig
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.model.TransportMode
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.ui.components.CapsuleTabItem
import com.musehelm.app.ui.components.ChunkyCapsuleFader
import com.musehelm.app.ui.components.SlidingCapsuleBar
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.update.AndroidUpdateManifest

@Composable
fun ConnectBottomSheet(
    initialHost: String,
    initialPort: Int,
    initialRemoteUrl: String,
    hasPairedToken: Boolean,
    connectionState: ConnectionState,
    transportMode: TransportMode,
    activeEndpointLabel: String?,
    rttMs: Long?,
    discovered: List<DiscoveredHost>,
    scanning: Boolean,
    pairingBusy: Boolean,
    errorText: String?,
    onOptimizeLink: () -> Unit,
    onScanLan: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onPair: (host: String, port: Int, code: String, remoteUrl: String) -> Unit,
    onSaveRemoteUrl: (remoteUrl: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var host by remember(initialHost) { mutableStateOf(initialHost) }
    var portStr by remember(initialPort) { mutableStateOf(initialPort.toString()) }
    var remoteUrl by remember(initialRemoteUrl) { mutableStateOf(initialRemoteUrl) }
    var code by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { onScanLan() }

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
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "连接到电脑端 Muse Helm",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )

            if (hasPairedToken) {
                val connected = connectionState == ConnectionState.CONNECTED
                val linkIcon = when (transportMode) {
                    TransportMode.USB -> Icons.Rounded.Usb
                    TransportMode.LAN -> Icons.Rounded.Wifi
                    TransportMode.TAILSCALE -> Icons.Rounded.Hub
                    TransportMode.REMOTE_WSS -> Icons.Rounded.CloudDone
                    TransportMode.DISCONNECTED -> Icons.Rounded.LinkOff
                }
                val linkColor = when {
                    !connected -> p.accentCoral
                    transportMode == TransportMode.USB -> p.accentPrimary
                    transportMode == TransportMode.LAN || transportMode == TransportMode.TAILSCALE -> p.accentMint
                    else -> p.accentCoral
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.deckSurface,
                    border = BorderStroke(1.dp, if (connected) linkColor.copy(alpha = 0.45f) else p.deckBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = linkIcon,
                                contentDescription = null,
                                tint = linkColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = if (connected) {
                                            EndpointResolver.transportDisplayName(transportMode)
                                        } else if (connectionState == ConnectionState.RECONNECTING ||
                                            connectionState == ConnectionState.CONNECTING
                                        ) {
                                            "正在重连..."
                                        } else {
                                            "当前未连接"
                                        },
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.inkPrimary,
                                    )
                                    if (connected && rttMs != null) {
                                        Text(
                                            text = "${rttMs}ms",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = linkColor,
                                        )
                                    }
                                }
                                if (connected && !activeEndpointLabel.isNullOrBlank()) {
                                    Text(
                                        text = activeEndpointLabel,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = p.inkMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        FilledTonalButton(
                            onClick = onOptimizeLink,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("优选链路", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onOpenQrScanner,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("扫码配对", fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = onScanLan,
                    enabled = !scanning,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (scanning) "搜索中..." else "扫描局域网", fontWeight = FontWeight.Bold)
                }
            }

            if (discovered.isNotEmpty()) {
                Text("附近已发现的电脑", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    discovered.forEach { item ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    host = item.host
                                    portStr = item.port.toString()
                                },
                            shape = RoundedCornerShape(18.dp),
                            color = if (item.viaUsb) p.keyTertiary.face else p.keySecondary.face,
                            border = BorderStroke(1.dp, p.deckBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                                    Text("${item.host}:${item.port}", fontSize = 11.5.sp, color = p.inkSecondary)
                                }
                                Icon(
                                    imageVector = if (item.viaUsb) Icons.Rounded.Usb else Icons.Rounded.Wifi,
                                    contentDescription = null,
                                    tint = p.accentPrimary,
                                )
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("电脑 IP / Tailscale") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                    shape = RoundedCornerShape(16.dp),
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it },
                    label = { Text("端口") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                )
            }

            OutlinedTextField(
                value = remoteUrl,
                onValueChange = { remoteUrl = it },
                label = { Text("跨网直连地址（Tailscale IP，选填）") },
                placeholder = { Text("100.116.7.63") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )

            if (hasPairedToken) {
                FilledTonalButton(
                    onClick = { onSaveRemoteUrl(remoteUrl.trim()) },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存跨网地址并重连（免重新配对）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase() },
                label = { Text("PC 端 6 位配对码") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )

            if (!errorText.isNullOrBlank()) {
                Text(errorText, fontSize = 12.sp, color = p.accentDanger, fontWeight = FontWeight.Medium)
            }

            Button(
                onClick = { onPair(host.trim(), portStr.toIntOrNull() ?: 28910, code.trim(), remoteUrl.trim()) },
                enabled = !pairingBusy && host.isNotBlank() && code.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                Text(if (pairingBusy) "正在配对..." else "配对并连接", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun SettingsBottomSheet(
    themeMode: ThemeMode,
    standbyMinutes: Int,
    trackpadStepPx: Float,
    mouseSpeed: Float,
    keepScreenOn: Boolean,
    landscapeCutoutAvoidance: Boolean,
    landscapeHideStatusBar: Boolean,
    onChangeTheme: (ThemeMode) -> Unit,
    onChangeStandby: (Int) -> Unit,
    onChangeTrackpadStep: (Float) -> Unit,
    onChangeMouseSpeed: (Float) -> Unit,
    onChangeKeepScreenOn: (Boolean) -> Unit,
    onChangeLandscapeCutoutAvoidance: (Boolean) -> Unit,
    onChangeLandscapeHideStatusBar: (Boolean) -> Unit,
    availableUpdate: AndroidUpdateManifest?,
    updateChecking: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onOpenPageSync: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("控制台设置", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("主题风格（M3 Expressive 柔彩）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                SlidingCapsuleBar(
                    items = listOf(
                        CapsuleTabItem(ThemeMode.LIGHT.name, "柔彩浅色"),
                        CapsuleTabItem(ThemeMode.DARK.name, "绒紫深色"),
                        CapsuleTabItem(ThemeMode.SYSTEM.name, "跟随系统"),
                    ),
                    selectedId = themeMode.name,
                    onSelect = { onChangeTheme(ThemeMode.valueOf(it)) },
                    height = 42.dp,
                    accentIndicator = true,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("闲置 AMOLED 防烧屏待机超时", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                SlidingCapsuleBar(
                    items = listOf(
                        CapsuleTabItem("0", "关闭"),
                        CapsuleTabItem("2", "2 分钟"),
                        CapsuleTabItem("5", "5 分钟"),
                        CapsuleTabItem("10", "10 分钟"),
                    ),
                    selectedId = standbyMinutes.toString(),
                    onSelect = { onChangeStandby(it.toIntOrNull() ?: 5) },
                    height = 42.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("鼠标滑板速度", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                val speedFrac = ((mouseSpeed - 0.6f) / (3.2f - 0.6f)).coerceIn(0f, 1f)
                ChunkyCapsuleFader(
                    value = speedFrac,
                    onValueChange = { f -> onChangeMouseSpeed(0.6f + f * (3.2f - 0.6f)) },
                    restHeight = 40.dp,
                    activeHeight = 46.dp,
                    accentStart = p.accentCoral,
                    accentEnd = p.accentPrimary,
                    leadingContent = {
                        Text(
                            "鼠标灵敏度",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (speedFrac > 0.35f) androidx.compose.ui.graphics.Color.White else p.inkPrimary,
                        )
                    },
                    trailingText = String.format("%.1fx", mouseSpeed),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("文字光标步进灵敏度（越大越精细）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                val stepFrac = ((trackpadStepPx - 18f) / (64f - 18f)).coerceIn(0f, 1f)
                ChunkyCapsuleFader(
                    value = stepFrac,
                    onValueChange = { f -> onChangeTrackpadStep(18f + f * (64f - 18f)) },
                    restHeight = 40.dp,
                    activeHeight = 46.dp,
                    leadingContent = {
                        Text(
                            "步进像素",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (stepFrac > 0.35f) androidx.compose.ui.graphics.Color.White else p.inkPrimary,
                        )
                    },
                    trailingText = "${trackpadStepPx.toInt()}px",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("插电常亮防熄屏", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary)
                    Text("配合超时纯黑极暗时钟实现安全长亮", fontSize = 11.5.sp, color = p.inkMuted)
                }
                Switch(checked = keepScreenOn, onCheckedChange = onChangeKeepScreenOn)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("横屏避让挖孔区域", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary)
                    Text("关闭后横屏画布将铺满屏幕左右边缘", fontSize = 11.5.sp, color = p.inkMuted)
                }
                Switch(checked = landscapeCutoutAvoidance, onCheckedChange = onChangeLandscapeCutoutAvoidance)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("横屏隐藏手机状态栏", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary)
                    Text("开启后横屏隐藏顶部时间与电量栏，可下滑临时查看", fontSize = 11.5.sp, color = p.inkMuted)
                }
                Switch(checked = landscapeHideStatusBar, onCheckedChange = onChangeLandscapeHideStatusBar)
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = p.keyPrimary.face,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onOpenPageSync()
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("页面布局与跨电脑同步", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = p.keyPrimary.ink)
                        Text("管理多页面、复制其他手机布局或一键同步到新电脑", fontSize = 11.sp, color = p.inkSecondary)
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.keyPrimary.ink)
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = p.keySecondary.face,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "后台稳连保活",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.keySecondary.ink,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { openBatteryPolicy(context) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("省电无限制", fontSize = 12.sp)
                        }
                        FilledTonalButton(
                            onClick = { openAutoStart(context) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("允许自启动", fontSize = 12.sp)
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = p.deckSurface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (availableUpdate != null) p.accentPrimary.copy(alpha = 0.45f) else p.deckBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Muse Helm",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(
                                shape = CircleShape,
                                color = p.pillTrack,
                            ) {
                                Text(
                                    text = "V${BuildConfig.VERSION_NAME}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (availableUpdate != null) {
                            Text(
                                text = "可升级至 V${availableUpdate.versionName} · ${formatUpdateMb(availableUpdate.sizeBytes)}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (availableUpdate != null) {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenUpdateDialog()
                            },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "立即升级",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onCheckUpdate,
                            enabled = !updateChecking,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (updateChecking) "检查中" else "检查更新",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImeDraftBottomSheet(
    initialText: String,
    onSend: (text: String, withEnter: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editValue by remember(initialText) { mutableStateOf(initialText) }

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
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "草稿确认 / 手机输入法直输",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )
            OutlinedTextField(
                value = editValue,
                onValueChange = { editValue = it },
                placeholder = { Text("可使用讯飞 / 豆包 / Gboard 语音输入或编辑草稿...") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(
                    onClick = { onSend(editValue, false) },
                    shape = RoundedCornerShape(14.dp),
                ) { Text("仅上屏") }
                Button(
                    onClick = { onSend(editValue, true) },
                    shape = RoundedCornerShape(14.dp),
                ) { Text("上屏 + 回车") }
            }
        }
    }
}

private fun formatUpdateMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}

private fun openAutoStart(context: Context) {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

private fun openBatteryPolicy(context: Context) {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        ).putExtra("package_name", context.packageName)
            .putExtra("package_label", "Muse Helm"),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}
