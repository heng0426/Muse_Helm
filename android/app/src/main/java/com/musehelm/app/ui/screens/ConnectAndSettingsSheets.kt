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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.ui.components.ExpressivePillTabs
import com.musehelm.app.ui.theme.LocalExpressivePalette

@Composable
fun ConnectDialog(
    initialHost: String,
    initialPort: Int,
    discovered: List<DiscoveredHost>,
    scanning: Boolean,
    pairingBusy: Boolean,
    errorText: String?,
    onScanLan: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onPair: (host: String, port: Int, code: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    var host by remember(initialHost) { mutableStateOf(initialHost) }
    var portStr by remember(initialPort) { mutableStateOf(initialPort.toString()) }
    var code by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { onScanLan() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(28.dp),
            color = p.cardSurface,
            border = BorderStroke(1.2.dp, p.cardBorder),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("连接到电脑端 Muse_Helm", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = p.inkMuted)
                    }
                }

                // Quick actions: QR Scan + LAN Auto Discover
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onOpenQrScanner,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("扫码一键配对")
                    }
                    OutlinedButton(
                        onClick = onScanLan,
                        enabled = !scanning,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (scanning) "搜索中..." else "局域网扫描")
                    }
                }

                // Discovered hosts
                if (discovered.isNotEmpty()) {
                    Text("已发现的电脑", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        discovered.forEach { item ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        host = item.host
                                        portStr = item.port.toString()
                                    },
                                shape = RoundedCornerShape(16.dp),
                                color = if (item.viaUsb) p.tileTertiaryBg else p.tileSecondaryBg,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column {
                                        Text(item.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                                        Text("${item.host}:${item.port}", fontSize = 11.sp, color = p.inkMuted)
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

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    value = code,
                    onValueChange = { code = it.uppercase() },
                    label = { Text("PC 端 6 位配对码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )

                if (!errorText.isNullOrBlank()) {
                    Text(errorText, fontSize = 12.sp, color = p.accentDanger)
                }

                Button(
                    onClick = { onPair(host.trim(), portStr.toIntOrNull() ?: 28910, code.trim()) },
                    enabled = !pairingBusy && host.isNotBlank() && code.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(if (pairingBusy) "正在配对..." else "配对并连接")
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    themeMode: ThemeMode,
    standbyMinutes: Int,
    trackpadStepPx: Float,
    keepScreenOn: Boolean,
    onChangeTheme: (ThemeMode) -> Unit,
    onChangeStandby: (Int) -> Unit,
    onChangeTrackpadStep: (Float) -> Unit,
    onChangeKeepScreenOn: (Boolean) -> Unit,
    onOpenConnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(28.dp),
            color = p.cardSurface,
            border = BorderStroke(1.2.dp, p.cardBorder),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("控制台设置", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = p.inkMuted)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("主题风格（M3 Expressive 柔彩）", fontSize = 12.sp, color = p.inkMuted)
                    ExpressivePillTabs(
                        items = listOf(
                            ThemeMode.LIGHT.name to "柔彩浅色",
                            ThemeMode.DARK.name to "绒紫深色",
                            ThemeMode.SYSTEM.name to "跟随系统",
                        ),
                        selectedId = themeMode.name,
                        onSelect = { onChangeTheme(ThemeMode.valueOf(it)) },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("闲置 AMOLED 防烧屏待机超时", fontSize = 12.sp, color = p.inkMuted)
                    ExpressivePillTabs(
                        items = listOf("0" to "关闭", "2" to "2 分钟", "5" to "5 分钟", "10" to "10 分钟"),
                        selectedId = standbyMinutes.toString(),
                        onSelect = { onChangeStandby(it.toIntOrNull() ?: 5) },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("光标滑板步进灵敏度（越小越灵敏）", fontSize = 12.sp, color = p.inkMuted)
                    Slider(
                        value = trackpadStepPx,
                        onValueChange = onChangeTrackpadStep,
                        valueRange = 18f..64f,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("插电常亮防熄屏", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.inkPrimary)
                        Text("配合超时极暗时钟实现安全长亮", fontSize = 11.sp, color = p.inkMuted)
                    }
                    Switch(checked = keepScreenOn, onCheckedChange = onChangeKeepScreenOn)
                }

                // Xiaomi / MIUI background keep-alive helper
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.tileSecondaryBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "小米 MIUI 稳连保活快捷入口",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.tileSecondaryInk,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { openMiuiBatteryPolicy(context) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("省电无限制", fontSize = 12.sp)
                            }
                            FilledTonalButton(
                                onClick = { openMiuiAutoStart(context) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("MIUI 自启动", fontSize = 12.sp)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Muse_Helm Android V1.0.0", fontSize = 12.sp, color = p.inkMuted)
                    TextButton(onClick = {
                        onDismiss()
                        onOpenConnect()
                    }) {
                        Text("切换主机 / 重新配对")
                    }
                }
            }
        }
    }
}

private fun openMiuiAutoStart(context: Context) {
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

private fun openMiuiBatteryPolicy(context: Context) {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        ).putExtra("package_name", context.packageName)
            .putExtra("package_label", "Muse_Helm"),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}
