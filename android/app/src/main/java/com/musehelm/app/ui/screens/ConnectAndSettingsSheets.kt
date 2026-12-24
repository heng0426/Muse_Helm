@file:OptIn(ExperimentalMaterial3Api::class)

package com.musehelm.app.ui.screens

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musehelm.app.BuildConfig
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.DiscoveredHost
import com.musehelm.app.model.PendingPairConfirmation
import com.musehelm.app.model.SavedServerProfile
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.model.TransportMode
import com.musehelm.app.network.EndpointResolver
import kotlinx.coroutines.delay
import com.musehelm.app.ui.components.CapsuleTabItem
import com.musehelm.app.ui.components.ChunkyCapsuleFader
import com.musehelm.app.ui.components.SlidingCapsuleBar
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.update.AndroidUpdateManifest
import com.musehelm.app.update.UpdateSource
import java.util.Locale

@Composable
fun ConnectBottomSheet(
    savedServers: List<SavedServerProfile>,
    activeServerId: String,
    connectionState: ConnectionState,
    transportMode: TransportMode,
    activeEndpointLabel: String?,
    rttMs: Long?,
    discovered: List<DiscoveredHost>,
    scanning: Boolean,
    pairingBusy: Boolean,
    pendingTapPair: PendingPairConfirmation?,
    manualExpandRequest: Pair<String, Int>?,
    errorText: String?,
    onConsumeManualExpand: () -> Unit,
    onOptimizeLink: () -> Unit,
    onScanLan: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onSwitchServer: (serverId: String) -> Unit,
    onRemoveServer: (serverId: String) -> Unit,
    onSaveServerRemoteUrl: (serverId: String, remoteUrl: String) -> Unit,
    onTapDiscoveredHost: (DiscoveredHost) -> Unit,
    onCancelTapPair: () -> Unit,
    onPairManual: (host: String, port: Int, code: String, remoteUrl: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var showManual by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    var portStr by remember { mutableStateOf("28910") }
    var manualRemoteUrl by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var expandedServerId by remember { mutableStateOf<String?>(null) }

    val discoveredByServerId = remember(discovered) {
        discovered.filter { it.serverId.isNotBlank() }.associateBy { it.serverId }
    }
    val savedIdSet = remember(savedServers) {
        savedServers.map { it.serverId }.toSet()
    }
    val discoveredNewHosts = remember(discovered, savedIdSet) {
        discovered.filter { it.serverId.isBlank() || it.serverId !in savedIdSet }
    }

    LaunchedEffect(Unit) { onScanLan() }

    LaunchedEffect(manualExpandRequest) {
        if (manualExpandRequest != null) {
            host = manualExpandRequest.first
            portStr = manualExpandRequest.second.toString()
            showManual = true
            onConsumeManualExpand()
        }
    }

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
        ) {
            Text(
                text = "电脑连接",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )

            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onOpenQrScanner,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("扫码配对", fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = onScanLan,
                    enabled = !scanning,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (scanning) "搜索中..." else "扫描附近", fontWeight = FontWeight.Bold)
                }
            }

            // Active PC-side popup confirmation waiting card (padding INSIDE AnimatedVisibility)
            AnimatedVisibility(
                visible = pendingTapPair != null,
                enter = expandVertically(ExpressiveMotion.layoutSmooth()) + fadeIn(tween(180)),
                exit = shrinkVertically(ExpressiveMotion.layoutExit()) + fadeOut(tween(140)),
            ) {
                pendingTapPair?.let { pending ->
                    var remainingSec by remember(pending.requestId) {
                        mutableIntStateOf(
                            ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0),
                        )
                    }
                    LaunchedEffect(pending.requestId) {
                        while (true) {
                            val sec = ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
                            remainingSec = sec
                            if (sec <= 0) break
                            delay(500L)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = p.deckSurface,
                        border = BorderStroke(1.5.dp, p.accentPrimary.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.2.dp,
                                        color = p.accentPrimary,
                                    )
                                    Text(
                                        text = "请在「${pending.serverName}」点击允许",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "${remainingSec}s",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkMuted,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(p.pillTrack)
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "核对码",
                                        fontSize = 11.sp,
                                        color = p.inkMuted,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = pending.verifyCode.toCharArray().joinToString(" "),
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 4.sp,
                                        color = p.accentPrimary,
                                    )
                                }
                            }

                            FilledTonalButton(
                                onClick = onCancelTapPair,
                                modifier = Modifier.fillMaxWidth().height(40.dp),
                                shape = RoundedCornerShape(13.dp),
                            ) {
                                Text("取消请求", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.accentDanger.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Text(
                        text = errorText,
                        fontSize = 12.sp,
                        color = p.accentDanger,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            // Section 1: Saved PCs (one-tap switch, isolated per serverId)
            if (savedServers.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "已保存的电脑",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.inkMuted,
                    modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    savedServers.forEach { server ->
                        val isActive = server.serverId == activeServerId
                        val isConnected = isActive && connectionState == ConnectionState.CONNECTED
                        val isConnecting = isActive && (connectionState == ConnectionState.CONNECTING ||
                            connectionState == ConnectionState.RECONNECTING)
                        val nearby = discoveredByServerId[server.serverId]
                        val expanded = expandedServerId == server.serverId

                        val statusColor = when {
                            server.authExpired -> p.accentCoral
                            isConnected && transportMode == TransportMode.USB -> p.accentPrimary
                            isConnected && (transportMode == TransportMode.LAN || transportMode == TransportMode.TAILSCALE) -> p.accentMint
                            isConnected -> p.accentCoral
                            nearby != null -> p.accentMint
                            else -> p.inkMuted
                        }
                        val leadingIcon = when {
                            server.authExpired -> Icons.Rounded.GppMaybe
                            isConnected && transportMode == TransportMode.USB -> Icons.Rounded.Usb
                            isConnected && transportMode == TransportMode.LAN -> Icons.Rounded.Wifi
                            isConnected && transportMode == TransportMode.TAILSCALE -> Icons.Rounded.Hub
                            isConnected && transportMode == TransportMode.REMOTE_WSS -> Icons.Rounded.CloudDone
                            nearby?.viaUsb == true -> Icons.Rounded.Usb
                            nearby != null -> Icons.Rounded.Wifi
                            else -> Icons.Rounded.Computer
                        }
                        val statusBadge = when {
                            server.authExpired -> "需重新授权"
                            isConnected -> buildString {
                                append(EndpointResolver.transportDisplayName(transportMode))
                                if (rttMs != null) append(" ${rttMs}ms")
                            }
                            isConnecting -> "连接中..."
                            nearby?.viaUsb == true -> "USB 就绪"
                            nearby != null -> "局域网在线"
                            isActive -> "未连接"
                            else -> "点此切换"
                        }
                        val addressSummary = when {
                            isConnected && !activeEndpointLabel.isNullOrBlank() -> activeEndpointLabel
                            nearby != null -> if (nearby.viaUsb) "USB 隧道" else "${nearby.host}:${nearby.port}"
                            server.primaryLanHost.isNotBlank() && server.remoteUrl.isNotBlank() ->
                                "${server.primaryLanHost} · 已配跨网"
                            server.primaryLanHost.isNotBlank() -> "${server.primaryLanHost}:${server.port}"
                            server.remoteUrl.isNotBlank() -> server.remoteUrl.removePrefix("http://").removePrefix("https://")
                            server.tailscaleIp.isNotBlank() -> "Tailscale ${server.tailscaleIp}"
                            else -> "端口 ${server.port}"
                        }

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (isActive) p.deckSurface else p.keySecondary.face,
                            border = BorderStroke(
                                width = if (isActive) 1.3.dp else 1.dp,
                                color = if (isConnected) statusColor.copy(alpha = 0.5f)
                                else if (isActive) p.accentPrimary.copy(alpha = 0.35f)
                                else p.deckBorder,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable(
                                            enabled = !pairingBusy,
                                            onClick = {
                                                if (isConnected) {
                                                    onOptimizeLink()
                                                } else {
                                                    onSwitchServer(server.serverId)
                                                }
                                            },
                                        )
                                        .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(statusColor.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = leadingIcon,
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = server.serverName,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = p.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(statusColor.copy(alpha = 0.14f))
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = statusBadge,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = statusColor,
                                                )
                                            }
                                        }
                                        Text(
                                            text = addressSummary,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = p.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    if (isConnected) {
                                        FilledTonalButton(
                                            onClick = onOptimizeLink,
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            modifier = Modifier.height(32.dp),
                                        ) {
                                            Text("优选", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                expandedServerId = if (expanded) null else server.serverId
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                                            contentDescription = "配置该电脑",
                                            tint = p.inkSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = expanded,
                                    enter = expandVertically(ExpressiveMotion.layoutSmooth()) + fadeIn(tween(160)),
                                    exit = shrinkVertically(ExpressiveMotion.layoutExit()) + fadeOut(tween(130)),
                                ) {
                                    var remoteDraft by remember(server.serverId, server.remoteUrl) {
                                        mutableStateOf(server.remoteUrl)
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        HorizontalDivider(color = p.deckBorder.copy(alpha = 0.6f))
                                        OutlinedTextField(
                                            value = remoteDraft,
                                            onValueChange = { remoteDraft = it },
                                            label = { Text("跨网地址（Tailscale IP，选填）") },
                                            placeholder = { Text("100.116.7.63") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            FilledTonalButton(
                                                onClick = {
                                                    onSaveServerRemoteUrl(server.serverId, remoteDraft.trim())
                                                    expandedServerId = null
                                                },
                                                modifier = Modifier.weight(1f).height(40.dp),
                                                shape = RoundedCornerShape(13.dp),
                                            ) {
                                                Text("保存地址", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    expandedServerId = null
                                                    onRemoveServer(server.serverId)
                                                },
                                                border = BorderStroke(1.dp, p.accentDanger.copy(alpha = 0.45f)),
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = p.accentDanger,
                                                ),
                                                modifier = Modifier.height(40.dp),
                                                shape = RoundedCornerShape(13.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text("移除", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: Nearby newly discovered PCs (tap -> PC popup confirmation, zero code typing)
            if (discoveredNewHosts.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = if (savedServers.isEmpty()) "附近发现的电脑" else "附近新电脑",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.inkMuted,
                    modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    discoveredNewHosts.forEach { item ->
                        Surface(
                            onClick = { onTapDiscoveredHost(item) },
                            enabled = !pairingBusy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = if (item.viaUsb) p.keyTertiary.face else p.keySecondary.face,
                            border = BorderStroke(1.dp, p.deckBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(p.accentPrimary.copy(alpha = 0.13f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (item.viaUsb) Icons.Rounded.Usb else Icons.Rounded.Wifi,
                                            contentDescription = null,
                                            tint = p.accentPrimary,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = p.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (item.viaUsb) "USB 极速隧道" else "${item.host}:${item.port}",
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = p.inkSecondary,
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(p.accentPrimary.copy(alpha = 0.14f))
                                        .padding(horizontal = 11.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = "点击连接",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.accentPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (savedServers.isEmpty() && !scanning) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.deckSurface,
                    border = BorderStroke(1.dp, p.deckBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                ) {
                    Text(
                        text = "暂未发现附近电脑，请确认同处局域网并打开 PC 端，或点击上方扫码配对",
                        fontSize = 12.sp,
                        color = p.inkMuted,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }

            // Section 3: Collapsible Manual IP / Pairing Code Fallback
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.deckSurface,
                border = BorderStroke(1.dp, p.deckBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { showManual = !showManual }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Dialpad,
                                contentDescription = null,
                                tint = p.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "手动输入地址 / 配对码",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.inkSecondary,
                            )
                        }
                        Icon(
                            imageVector = if (showManual) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = p.inkMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    AnimatedVisibility(
                        visible = showManual,
                        enter = expandVertically(ExpressiveMotion.layoutSmooth()) + fadeIn(tween(160)),
                        exit = shrinkVertically(ExpressiveMotion.layoutExit()) + fadeOut(tween(130)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = host,
                                    onValueChange = { host = it },
                                    label = { Text("电脑 IP / Tailscale") },
                                    singleLine = true,
                                    modifier = Modifier.weight(2f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                OutlinedTextField(
                                    value = portStr,
                                    onValueChange = { portStr = it },
                                    label = { Text("端口") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                            }
                            OutlinedTextField(
                                value = manualRemoteUrl,
                                onValueChange = { manualRemoteUrl = it },
                                label = { Text("跨网直连地址（Tailscale IP，选填）") },
                                placeholder = { Text("100.116.7.63") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                            )
                            OutlinedTextField(
                                value = code,
                                onValueChange = { code = it.uppercase() },
                                label = { Text("PC 端 6 位配对码") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                            )
                            Button(
                                onClick = {
                                    onPairManual(
                                        host.trim(),
                                        portStr.toIntOrNull() ?: 28910,
                                        code.trim(),
                                        manualRemoteUrl.trim(),
                                    )
                                },
                                enabled = !pairingBusy && host.isNotBlank() && code.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text(
                                    if (pairingBusy) "正在配对..." else "配对并连接",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsBottomSheet(
    connectionState: ConnectionState,
    transportMode: TransportMode,
    serverName: String,
    rttMs: Long?,
    pageCount: Int,
    autoSwitchPages: Boolean,
    editMode: Boolean,
    themeMode: ThemeMode,
    standbyMinutes: Int,
    trackpadStepPx: Float,
    mouseSpeed: Float,
    keepScreenOn: Boolean,
    landscapeCutoutAvoidance: Boolean,
    landscapeHideStatusBar: Boolean,
    keepAliveAutoStartConfirmed: Boolean,
    keepAliveGuideDismissed: Boolean,
    onToggleAutoSwitchPages: () -> Unit,
    onToggleEditMode: () -> Unit,
    onEnterStandbyNow: () -> Unit,
    onOpenConnect: () -> Unit,
    onChangeTheme: (ThemeMode) -> Unit,
    onChangeStandby: (Int) -> Unit,
    onChangeTrackpadStep: (Float) -> Unit,
    onChangeMouseSpeed: (Float) -> Unit,
    onChangeKeepScreenOn: (Boolean) -> Unit,
    onChangeLandscapeCutoutAvoidance: (Boolean) -> Unit,
    onChangeLandscapeHideStatusBar: (Boolean) -> Unit,
    onConfirmKeepAliveAutoStart: () -> Unit,
    onSetKeepAliveGuideDismissed: (Boolean) -> Unit,
    availableUpdate: AndroidUpdateManifest?,
    updateChecking: Boolean,
    autoCheckCloudUpdate: Boolean,
    onChangeAutoCheckCloudUpdate: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onOpenPageSync: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Real-time battery optimization check, refreshed immediately when returning from system settings
    var batteryUnrestricted by remember { mutableStateOf(isBatteryOptimizationIgnored(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted = isBatteryOptimizationIgnored(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val keepAliveComplete = keepAliveGuideDismissed || (batteryUnrestricted && keepAliveAutoStartConfirmed)
    var expandKeepAliveDetails by remember { mutableStateOf(false) }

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
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "设置",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(p.pillTrack)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "V${BuildConfig.VERSION_NAME}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = p.inkSecondary,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Quick Actions Bar (relocated from top HUD for a clean main screen & 2-tap reachability)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsQuickActionTile(
                    icon = Icons.Rounded.DashboardCustomize,
                    label = if (editMode) "退出编辑" else "编辑布局",
                    active = editMode,
                    accent = p.accentPrimary,
                    onClick = {
                        onDismiss()
                        onToggleEditMode()
                    },
                    modifier = Modifier.weight(1f),
                )
                SettingsQuickActionTile(
                    icon = if (autoSwitchPages) Icons.Rounded.AutoAwesome else Icons.Rounded.Lock,
                    label = "自动切页",
                    active = autoSwitchPages,
                    accent = p.accentPrimary,
                    onClick = onToggleAutoSwitchPages,
                    modifier = Modifier.weight(1f),
                )
                SettingsQuickActionTile(
                    icon = Icons.Rounded.Bedtime,
                    label = "立即待机",
                    active = false,
                    accent = p.accentSecondary,
                    onClick = {
                        onDismiss()
                        onEnterStandbyNow()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Conditional Keep-Alive Setup Card: padding INSIDE AnimatedVisibility so closing never snaps 14dp!
            AnimatedVisibility(
                visible = !keepAliveComplete,
                enter = expandVertically(ExpressiveMotion.layoutSmooth()) + fadeIn(tween(180)),
                exit = shrinkVertically(ExpressiveMotion.layoutExit()) + fadeOut(tween(140)),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = p.deckSurface,
                    border = BorderStroke(1.dp, p.accentSecondary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SettingsLeadingIcon(
                                    icon = Icons.Rounded.VerifiedUser,
                                    tint = p.accentSecondary,
                                )
                                Column {
                                    Text(
                                        text = "后台稳连保活",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.inkPrimary,
                                    )
                                    Text(
                                        text = if (batteryUnrestricted) "省电已放行，确认自启动后自动收起" else "防止切后台后断开同步",
                                        fontSize = 11.sp,
                                        color = p.inkMuted,
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(p.pillTrack)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(bounded = true, color = p.accentPrimary),
                                        onClick = { onSetKeepAliveGuideDismissed(true) },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = "已完成",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.accentPrimary,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KeepAliveActionPill(
                                label = if (batteryUnrestricted) "省电已放行" else "省电无限制",
                                ready = batteryUnrestricted,
                                onClick = { openBatteryPolicy(context) },
                                modifier = Modifier.weight(1f),
                            )
                            KeepAliveActionPill(
                                label = if (keepAliveAutoStartConfirmed) "已配自启动" else "允许自启动",
                                ready = keepAliveAutoStartConfirmed,
                                onClick = {
                                    if (openAutoStart(context)) {
                                        onConfirmKeepAliveAutoStart()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Group 1: 连接与布局
            SettingsSectionGroup(title = "连接与布局") {
                val connected = connectionState == ConnectionState.CONNECTED
                val linkTint = when {
                    !connected -> p.accentCoral
                    transportMode == TransportMode.USB -> p.accentPrimary
                    transportMode == TransportMode.LAN || transportMode == TransportMode.TAILSCALE -> p.accentMint
                    else -> p.accentCoral
                }
                val linkIcon = when {
                    !connected -> Icons.Rounded.LinkOff
                    transportMode == TransportMode.USB -> Icons.Rounded.Usb
                    transportMode == TransportMode.LAN -> Icons.Rounded.Wifi
                    transportMode == TransportMode.TAILSCALE -> Icons.Rounded.Hub
                    else -> Icons.Rounded.CloudDone
                }
                val connSummary = when {
                    connected -> buildString {
                        append(serverName.ifBlank { "已连接" })
                        append(" · ")
                        append(EndpointResolver.transportDisplayName(transportMode))
                        if (rttMs != null) append(" ${rttMs}ms")
                    }
                    connectionState == ConnectionState.CONNECTING || connectionState == ConnectionState.RECONNECTING -> "正在重连..."
                    else -> "未连接 · 点击配对"
                }

                SettingsNavRow(
                    icon = linkIcon,
                    iconTint = linkTint,
                    title = "电脑连接",
                    subtitle = connSummary,
                    onClick = {
                        onDismiss()
                        onOpenConnect()
                    },
                )
                SettingsDivider()
                SettingsNavRow(
                    icon = Icons.Rounded.Layers,
                    iconTint = p.accentPrimary,
                    title = "页面与多设备同步",
                    subtitle = "$pageCount 个页面",
                    onClick = {
                        onDismiss()
                        onOpenPageSync()
                    },
                )
            }

            Spacer(Modifier.height(14.dp))

            // Group 2: 外观与显示
            SettingsSectionGroup(title = "外观与显示") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "主题",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkPrimary,
                    )
                    SlidingCapsuleBar(
                        items = listOf(
                            CapsuleTabItem(ThemeMode.LIGHT.name, "浅色"),
                            CapsuleTabItem(ThemeMode.DARK.name, "深色"),
                            CapsuleTabItem(ThemeMode.SYSTEM.name, "跟随系统"),
                        ),
                        selectedId = themeMode.name,
                        onSelect = { onChangeTheme(ThemeMode.valueOf(it)) },
                        height = 38.dp,
                        accentIndicator = true,
                    )
                }
                SettingsDivider(insetStart = false)
                SettingsSwitchRow(
                    icon = Icons.Rounded.CropFree,
                    iconTint = p.accentSecondary,
                    title = "横屏避让挖孔",
                    checked = landscapeCutoutAvoidance,
                    onCheckedChange = onChangeLandscapeCutoutAvoidance,
                )
                SettingsDivider()
                SettingsSwitchRow(
                    icon = Icons.Rounded.Fullscreen,
                    iconTint = p.accentPrimary,
                    title = "横屏隐藏状态栏",
                    checked = landscapeHideStatusBar,
                    onCheckedChange = onChangeLandscapeHideStatusBar,
                )
            }

            Spacer(Modifier.height(14.dp))

            // Group 3: 触控与手感
            SettingsSectionGroup(title = "触控与手感") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
                                text = "鼠标速度",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (speedFrac > 0.35f) Color.White else p.inkPrimary,
                            )
                        },
                        trailingText = String.format(Locale.US, "%.1fx", mouseSpeed),
                    )
                    val stepFrac = ((trackpadStepPx - 18f) / (64f - 18f)).coerceIn(0f, 1f)
                    ChunkyCapsuleFader(
                        value = stepFrac,
                        onValueChange = { f -> onChangeTrackpadStep(18f + f * (64f - 18f)) },
                        restHeight = 40.dp,
                        activeHeight = 46.dp,
                        leadingContent = {
                            Text(
                                text = "光标步进",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (stepFrac > 0.35f) Color.White else p.inkPrimary,
                            )
                        },
                        trailingText = "${trackpadStepPx.toInt()}px",
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Group 4: 屏幕与防烧屏
            SettingsSectionGroup(title = "屏幕与防烧屏") {
                SettingsSwitchRow(
                    icon = Icons.Rounded.BrightnessHigh,
                    iconTint = p.accentCoral,
                    title = "插电常亮",
                    checked = keepScreenOn,
                    onCheckedChange = onChangeKeepScreenOn,
                )
                SettingsDivider(insetStart = false)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "闲置自动待机",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkPrimary,
                    )
                    SlidingCapsuleBar(
                        items = listOf(
                            CapsuleTabItem("0", "关闭"),
                            CapsuleTabItem("2", "2分"),
                            CapsuleTabItem("5", "5分"),
                            CapsuleTabItem("10", "10分"),
                        ),
                        selectedId = standbyMinutes.toString(),
                        onSelect = { onChangeStandby(it.toIntOrNull() ?: 5) },
                        height = 38.dp,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Group 5: 系统与更新
            SettingsSectionGroup(title = "系统与更新") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsLeadingIcon(
                        icon = if (availableUpdate != null) Icons.Rounded.SystemUpdate else Icons.Rounded.CheckCircleOutline,
                        tint = if (availableUpdate != null) p.accentPrimary else p.accentMint,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "应用更新",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.inkPrimary,
                        )
                        Text(
                            text = if (availableUpdate != null) {
                                val srcLabel = if (availableUpdate.source == UpdateSource.PC_LAN) "局域网" else "在线"
                                "可升级至 V${availableUpdate.versionName} · $srcLabel · ${formatUpdateMb(availableUpdate.sizeBytes)}"
                            } else {
                                "当前 V${BuildConfig.VERSION_NAME}"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = if (availableUpdate != null) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (availableUpdate != null) p.accentPrimary else p.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (availableUpdate != null) {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenUpdateDialog()
                            },
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("立即升级", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onCheckUpdate,
                            enabled = !updateChecking,
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(if (updateChecking) "检查中" else "检查更新", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                SettingsDivider()
                SettingsSwitchRow(
                    icon = Icons.Rounded.CloudDownload,
                    iconTint = p.accentPrimary,
                    title = "每日自动检查云端更新",
                    checked = autoCheckCloudUpdate,
                    onCheckedChange = onChangeAutoCheckCloudUpdate,
                )

                // Quiet expandable entry once the top Keep-Alive setup card is dismissed/completed
                AnimatedVisibility(
                    visible = keepAliveComplete,
                    enter = expandVertically(ExpressiveMotion.layoutSmooth()) + fadeIn(tween(180)),
                    exit = shrinkVertically(ExpressiveMotion.layoutExit()) + fadeOut(tween(140)),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        val chevronRot by animateFloatAsState(
                            targetValue = if (expandKeepAliveDetails) 180f else 0f,
                            animationSpec = ExpressiveMotion.layoutSmooth(200),
                            label = "keepAliveChevron",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = true, color = p.accentPrimary),
                                    onClick = { expandKeepAliveDetails = !expandKeepAliveDetails },
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SettingsLeadingIcon(
                                icon = Icons.Rounded.VerifiedUser,
                                tint = p.accentMint,
                            )
                            Text(
                                text = "后台保活权限",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "已配置",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.accentMint,
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = p.inkMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = chevronRot },
                            )
                        }
                        AnimatedVisibility(
                            visible = expandKeepAliveDetails,
                            enter = expandVertically(ExpressiveMotion.layoutSmooth(190)) + fadeIn(tween(150)),
                            exit = shrinkVertically(ExpressiveMotion.layoutExit(150)) + fadeOut(tween(120)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                KeepAliveActionPill(
                                    label = if (batteryUnrestricted) "省电已放行" else "省电无限制",
                                    ready = batteryUnrestricted,
                                    onClick = { openBatteryPolicy(context) },
                                    modifier = Modifier.weight(1f),
                                )
                                KeepAliveActionPill(
                                    label = "自启动设置",
                                    ready = keepAliveAutoStartConfirmed,
                                    onClick = { openAutoStart(context) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsQuickActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "quickTileScale",
    )
    val bg by animateColorAsState(
        targetValue = if (active) accent else p.deckSurface,
        animationSpec = tween(160),
        label = "quickTileBg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (active) accent else p.deckBorder,
        animationSpec = tween(160),
        label = "quickTileBorder",
    )
    val fg by animateColorAsState(
        targetValue = if (active) Color.White else p.inkPrimary,
        animationSpec = tween(140),
        label = "quickTileFg",
    )
    val iconTint by animateColorAsState(
        targetValue = if (active) Color.White else accent,
        animationSpec = tween(140),
        label = "quickTileIcon",
    )
    val shape = RoundedCornerShape(18.dp)

    Column(
        modifier = modifier
            .height(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = if (active) Color.White else accent),
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KeepAliveActionPill(
    label: String,
    ready: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(13.dp)
    val bg by animateColorAsState(
        targetValue = if (ready) p.accentMint.copy(alpha = 0.14f) else p.pillTrack,
        animationSpec = tween(160),
        label = "kaBg",
    )
    val fg by animateColorAsState(
        targetValue = if (ready) p.accentMint else p.inkPrimary,
        animationSpec = tween(140),
        label = "kaFg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (ready) p.accentMint.copy(alpha = 0.42f) else p.deckBorder,
        animationSpec = tween(160),
        label = "kaBorder",
    )
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = if (ready) p.accentMint else p.accentPrimary),
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsSectionGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = p.inkMuted,
            modifier = Modifier.padding(start = 6.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(p.deckSurface)
                .border(1.dp, p.deckBorder, shape),
            content = content,
        )
    }
}

@Composable
private fun SettingsLeadingIcon(
    icon: ImageVector,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsLeadingIcon(icon = icon, tint = iconTint)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = p.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = p.inkMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    iconTint: Color,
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
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsLeadingIcon(icon = icon, tint = iconTint)
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = p.inkPrimary,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsDivider(insetStart: Boolean = true) {
    val p = LocalExpressivePalette.current
    HorizontalDivider(
        modifier = Modifier.padding(start = if (insetStart) 54.dp else 14.dp, end = 14.dp),
        thickness = 0.8.dp,
        color = p.deckBorder.copy(alpha = 0.55f),
    )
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

private fun isBatteryOptimizationIgnored(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
}

private fun openAutoStart(context: Context): Boolean {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}

private fun openBatteryPolicy(context: Context): Boolean {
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
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}
