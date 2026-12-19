@file:OptIn(ExperimentalMaterial3Api::class)

package com.musehelm.app.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.model.SwitchableWindow
import com.musehelm.app.ui.theme.LocalExpressivePalette

@Composable
fun WindowSwitcherSheet(
    windows: List<SwitchableWindow>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onSelect: (SwitchableWindow) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.deckElevated,
        contentColor = p.inkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "前台窗口",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
                FilledTonalIconButton(
                    onClick = onRefresh,
                    enabled = !loading,
                    modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = p.pillTrack,
                        contentColor = p.accentPrimary,
                    ),
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = p.accentPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            when {
                loading && windows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                            color = p.accentPrimary,
                        )
                    }
                }
                windows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无可切换的桌面窗口",
                            fontSize = 13.sp,
                            color = p.inkMuted,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = if (isLandscape) 230.dp else 440.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(windows, key = { it.hwnd }) { win ->
                            WindowItemCard(
                                window = win,
                                onClick = { onSelect(win) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowItemCard(
    window: SwitchableWindow,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(16.dp)
    val bg = if (window.isForeground) p.accentMint.copy(alpha = 0.13f) else p.deckSurface
    val borderColor = if (window.isForeground) p.accentMint.copy(alpha = 0.55f) else p.deckBorder

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Status dot: solid mint for foreground, outlined muted for minimized, muted dot otherwise
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .then(
                        when {
                            window.isForeground -> Modifier.background(p.accentMint)
                            window.isMinimized -> Modifier.border(1.5.dp, p.inkMuted.copy(alpha = 0.65f), CircleShape)
                            else -> Modifier.background(p.inkMuted.copy(alpha = 0.45f))
                        },
                    ),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = window.windowTitle.ifBlank { window.processName },
                    fontSize = 14.sp,
                    fontWeight = if (window.isForeground) FontWeight.Bold else FontWeight.SemiBold,
                    color = p.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = window.processName,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = p.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (window.isMinimized) {
                        Text(
                            text = "最小化",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.inkMuted,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(p.pillTrack)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }

            if (window.isForeground) {
                Text(
                    text = "当前",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(p.accentMint)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.NorthEast,
                    contentDescription = null,
                    tint = p.inkMuted.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
