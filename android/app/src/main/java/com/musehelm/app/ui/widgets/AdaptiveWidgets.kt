package com.musehelm.app.ui.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.KeyboardTab
import androidx.compose.material.icons.automirrored.rounded.LastPage
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.BannerLevel
import com.musehelm.app.ConsoleViewModel
import com.musehelm.app.model.*
import com.musehelm.app.ui.components.*
import com.musehelm.app.ui.theme.LocalExpressivePalette

data class WidgetHostContext(
    val vm: ConsoleViewModel,
    val snap: ConsoleSnapshot,
    val pageId: String,
    val isLandscape: Boolean,
    val connected: Boolean,
    val rttMs: Long?,
    val voiceState: VoiceUiState,
    val amplitude: Float,
    val engineLabel: String,
    val autoEnter: Boolean,
    val draftMode: Boolean,
    val stepPx: Float,
    val mouseSpeed: Float,
    val voiceHistory: List<VoiceHistoryEntry>,
    val switchableWindows: List<SwitchableWindow>,
    val loadingWindows: Boolean,
    val onEnsureMicPermission: (onGranted: () -> Unit) -> Unit,
    val onOpenConnect: () -> Unit,
)

@Composable
fun AdaptiveWidgetView(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier = Modifier,
) {
    when (widget.type) {
        WidgetType.MACRO_GRID -> MacroGridWidget(widget, ctx, modifier)
        WidgetType.SINGLE_MACRO -> SingleMacroWidget(widget, ctx, modifier)
        WidgetType.VOICE_PAD -> VoicePadWidget(widget, ctx, modifier)
        WidgetType.TRACKPAD -> TrackpadWidget(widget, ctx, modifier)
        WidgetType.CURSOR_BAR -> CursorBarWidget(widget, ctx, modifier)
        WidgetType.MEDIA_PLAYER -> MediaPlayerWidgetHost(widget, ctx, modifier)
        WidgetType.MASTER_VOLUME -> MasterVolumeWidgetHost(widget, ctx, modifier)
        WidgetType.APP_MIXER -> AppMixerWidget(
            volume = ctx.snap.volume,
            maxVisible = widget.cfgIntOrNull("maxVisible") ?: 8,
            onSetAppVolume = { pid, vol, muted ->
                ctx.vm.noteUserInteraction()
                ctx.vm.client.setAppVolume(pid, vol, muted)
            },
            modifier = modifier,
        )
        WidgetType.WINDOW_SWITCHER -> WindowSwitcherWidget(widget, ctx, modifier)
        WidgetType.SYSTEM_HUD -> SystemHudWidget(widget, ctx, modifier)
        WidgetType.PAGE_JUMP -> PageJumpWidget(widget, ctx, modifier)
    }
}

@Composable
private fun MacroGridWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val p = LocalExpressivePalette.current
    val groupId = widget.cfgString("groupId")
    val group = ctx.snap.macroGroups.find { it.id == groupId } ?: ctx.snap.macroGroups.firstOrNull()
    val buttons = group?.buttons.orEmpty()
    val explicitCols = widget.cfgIntOrNull("columns")
    val cols = (explicitCols ?: if (!ctx.isLandscape && widget.w <= 2) 1 else 2).coerceIn(1, 4)
    val showHeader = widget.cfgBool("showHeader", false)
    val compact = ctx.isLandscape || widget.h <= 2 || cols >= 3

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(if (compact) 8.dp else 10.dp),
    ) {
        if (showHeader && group != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp, start = 2.dp, end = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.name,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                    maxLines = 1,
                )
                Text("${buttons.size}", fontSize = 10.sp, color = p.inkMuted)
            }
        }

        if (buttons.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (ctx.connected) "按键组暂无按钮" else "连接电脑后同步按键",
                    fontSize = 12.sp,
                    color = p.inkMuted,
                    modifier = Modifier.clickable(enabled = !ctx.connected) { ctx.onOpenConnect() },
                )
            }
        } else {
            val gap = if (compact) 7.dp else 9.dp
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val rowCount = ((buttons.size + cols - 1) / cols).coerceAtLeast(1)
                val idealRowH = (maxHeight - gap * (rowCount - 1)) / rowCount
                val minComfortableRowH = if (ctx.isLandscape) 44.dp else 52.dp

                if (idealRowH >= minComfortableRowH) {
                    // Fill exact available height evenly: zero dead bottom void, symmetric top/bottom padding!
                    val chunked = buttons.chunked(cols)
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        chunked.forEachIndexed { rIdx, rowButtons ->
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                rowButtons.forEachIndexed { cIdx, btn ->
                                    TactileKeycap(
                                        button = btn,
                                        featured = false,
                                        compact = compact || idealRowH < 72.dp,
                                        staggerIndex = rIdx * cols + cIdx,
                                        suppressPulse = !ctx.connected,
                                        onPressDown = { ctx.vm.haptics.keyDown() },
                                        onClick = {
                                            ctx.vm.noteUserInteraction()
                                            if (!ctx.connected) {
                                                ctx.vm.showBanner(
                                                    "未连接电脑，无法执行操作",
                                                    BannerLevel.WARNING,
                                                    2400L,
                                                    actionLabel = "去连接",
                                                    onAction = ctx.onOpenConnect,
                                                )
                                            } else {
                                                ctx.vm.haptics.buttonClick()
                                                if (group != null) ctx.vm.client.runMacro(group.id, btn.id)
                                            }
                                        },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                                repeat((cols - rowButtons.size).coerceAtLeast(0)) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    val cardHeight = if (ctx.isLandscape) 52.dp else 64.dp
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(
                            items = buttons,
                            key = { _, b -> "${group?.id}_${b.id}" },
                        ) { idx, btn ->
                            TactileKeycap(
                                button = btn,
                                featured = false,
                                compact = true,
                                staggerIndex = idx,
                                suppressPulse = !ctx.connected,
                                onPressDown = { ctx.vm.haptics.keyDown() },
                                onClick = {
                                    ctx.vm.noteUserInteraction()
                                    if (!ctx.connected) {
                                        ctx.vm.showBanner(
                                            "未连接电脑，无法执行操作",
                                            BannerLevel.WARNING,
                                            2400L,
                                            actionLabel = "去连接",
                                            onAction = ctx.onOpenConnect,
                                        )
                                    } else {
                                        ctx.vm.haptics.buttonClick()
                                        if (group != null) ctx.vm.client.runMacro(group.id, btn.id)
                                    }
                                },
                                modifier = Modifier.height(cardHeight),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleMacroWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val cfg = widget.configObj()
    val source = cfg.optString("source", "ref")
    val button = remember(widget.configJson, ctx.snap.macroGroups) {
        if (source == "inline" && cfg.has("button")) {
            cfg.optJSONObject("button")?.let { ProtocolParsers.parseButton(it) }
        } else {
            val gid = cfg.optString("groupId")
            val bid = cfg.optString("buttonId")
            val grp = ctx.snap.macroGroups.find { it.id == gid } ?: ctx.snap.macroGroups.firstOrNull()
            grp?.buttons?.find { it.id == bid } ?: grp?.buttons?.firstOrNull()
        }
    } ?: CustomButton(
        id = widget.id,
        label = "未绑定按键",
        subtitle = "编辑态设置",
        icon = "zap",
        color = "neutral",
    )

    TactileKeycap(
        button = button,
        featured = widget.w >= 2 && widget.h >= 2,
        compact = widget.w <= 1 || widget.h <= 1,
        animateEntrance = false,
        suppressPulse = !ctx.connected,
        onPressDown = { ctx.vm.haptics.keyDown() },
        onClick = {
            ctx.vm.noteUserInteraction()
            if (!ctx.connected) {
                ctx.vm.showBanner(
                    "未连接电脑，无法执行操作",
                    BannerLevel.WARNING,
                    2400L,
                    actionLabel = "去连接",
                    onAction = ctx.onOpenConnect,
                )
            } else {
                ctx.vm.haptics.buttonClick()
                ctx.vm.client.runSingleMacroWidget(ctx.pageId, ctx.isLandscape, widget.id)
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun VoicePadWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val p = LocalExpressivePalette.current
    val showHistory = widget.cfgBool("showHistory", false) ||
        (!ctx.isLandscape && widget.h >= 5) ||
        (ctx.isLandscape && widget.w >= 6 && widget.h >= 4)
    val showControls = widget.cfgBool("showControls", true)

    if (!showHistory) {
        val compact = (!ctx.isLandscape && widget.h <= 3) || (ctx.isLandscape && widget.h <= 2)
        StudioVoiceDock(
            voiceState = ctx.voiceState,
            amplitude = ctx.amplitude,
            engineLabel = ctx.engineLabel,
            compact = compact,
            autoEnter = ctx.autoEnter,
            draftMode = ctx.draftMode,
            onToggleAutoEnter = { ctx.vm.setAutoEnter(!ctx.autoEnter) },
            onToggleDraftMode = { ctx.vm.setDraftMode(!ctx.draftMode) },
            onPttDown = { ctx.onEnsureMicPermission { ctx.vm.startVoice(locked = false) } },
            onPttUp = { ctx.vm.stopVoice() },
            onToggleLockRecord = { ctx.onEnsureMicPermission { ctx.vm.toggleLockVoice() } },
            onCancel = { ctx.vm.cancelVoice() },
            onOpenIme = { ctx.vm.openImeDraft("") },
            showControls = showControls,
            modifier = modifier,
        )
        return
    }

    // Expanded Dedicated Big-Screen Voice Studio: Giant Voice Pillar + Recent 15-Item History
    val sideBySide = ctx.isLandscape && widget.w >= 6
    if (sideBySide) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioVoiceDock(
                voiceState = ctx.voiceState,
                amplitude = ctx.amplitude,
                engineLabel = ctx.engineLabel,
                compact = false,
                autoEnter = ctx.autoEnter,
                draftMode = ctx.draftMode,
                onToggleAutoEnter = { ctx.vm.setAutoEnter(!ctx.autoEnter) },
                onToggleDraftMode = { ctx.vm.setDraftMode(!ctx.draftMode) },
                onPttDown = { ctx.onEnsureMicPermission { ctx.vm.startVoice(locked = false) } },
                onPttUp = { ctx.vm.stopVoice() },
                onToggleLockRecord = { ctx.onEnsureMicPermission { ctx.vm.toggleLockVoice() } },
                onCancel = { ctx.vm.cancelVoice() },
                onOpenIme = { ctx.vm.openImeDraft("") },
                showControls = showControls,
                modifier = Modifier.weight(0.54f).fillMaxHeight(),
            )
            VoiceHistoryPanel(
                history = ctx.voiceHistory,
                onReinject = { ctx.vm.reinjectHistoryItem(it) },
                onEditDraft = { ctx.vm.openImeDraft(it) },
                onClear = { ctx.vm.clearVoiceHistory() },
                modifier = Modifier.weight(0.46f).fillMaxHeight(),
            )
        }
    } else {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VoiceHistoryPanel(
                history = ctx.voiceHistory,
                onReinject = { ctx.vm.reinjectHistoryItem(it) },
                onEditDraft = { ctx.vm.openImeDraft(it) },
                onClear = { ctx.vm.clearVoiceHistory() },
                modifier = Modifier.weight(0.42f).fillMaxWidth(),
            )
            StudioVoiceDock(
                voiceState = ctx.voiceState,
                amplitude = ctx.amplitude,
                engineLabel = ctx.engineLabel,
                compact = false,
                autoEnter = ctx.autoEnter,
                draftMode = ctx.draftMode,
                onToggleAutoEnter = { ctx.vm.setAutoEnter(!ctx.autoEnter) },
                onToggleDraftMode = { ctx.vm.setDraftMode(!ctx.draftMode) },
                onPttDown = { ctx.onEnsureMicPermission { ctx.vm.startVoice(locked = false) } },
                onPttUp = { ctx.vm.stopVoice() },
                onToggleLockRecord = { ctx.onEnsureMicPermission { ctx.vm.toggleLockVoice() } },
                onCancel = { ctx.vm.cancelVoice() },
                onOpenIme = { ctx.vm.openImeDraft("") },
                showControls = showControls,
                modifier = Modifier.weight(0.58f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun VoiceHistoryPanel(
    history: List<VoiceHistoryEntry>,
    onReinject: (String) -> Unit,
    onEditDraft: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(12.dp),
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
                Icon(Icons.Rounded.History, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(16.dp))
                Text(
                    text = "最近识别 (${history.size})",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            }
            if (history.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .clickable { onClear() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "清空",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.accentDanger,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.deckRecessed)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无识别记录",
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    color = p.inkMuted,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(history, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = p.deckRecessed,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            // Decoupled hit zone: left text taps to reinject; right 44dp button edits draft without accidental reinject
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onReinject(item.text) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = item.text,
                                    fontSize = 12.5.sp,
                                    color = p.inkPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(p.accentSecondary.copy(alpha = 0.12f))
                                    .clickable { onEditDraft(item.text) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "编辑草稿",
                                    tint = p.accentSecondary,
                                    modifier = Modifier.size(18.dp),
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
private fun TrackpadWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val defaultMouse = widget.cfgString("defaultMode", "cursor") == "mouse"
    var mouseMode by remember(widget.id, defaultMouse) { mutableStateOf(defaultMouse) }
    var shiftLocked by remember(widget.id) { mutableStateOf(false) }
    val showBottomKeys = widget.cfgBool("showBottomKeys", true)
    val showExtended = showBottomKeys && ((!ctx.isLandscape && widget.h >= 6) || (ctx.isLandscape && widget.h >= 6))

    MagneticTrackpad(
        stepPx = ctx.stepPx,
        mouseSpeed = ctx.mouseSpeed,
        mouseMode = mouseMode,
        shiftLocked = shiftLocked,
        onToggleMouse = { next ->
            ctx.vm.haptics.modeToggle()
            mouseMode = next
        },
        onToggleShift = {
            ctx.vm.haptics.modeToggle()
            shiftLocked = !shiftLocked
        },
        onCursorStep = { dir, word, sel ->
            ctx.vm.haptics.cursorTick()
            ctx.vm.client.cursorStep(dir, 1, word, sel)
        },
        onCursorKey = { key ->
            ctx.vm.haptics.buttonClick()
            ctx.vm.client.cursorKey(key)
        },
        onMouseMove = { dx, dy -> ctx.vm.client.mouseMove(dx, dy) },
        onMouseClick = { b, act ->
            when (act) {
                "down" -> ctx.vm.haptics.keyDown()
                "up" -> Unit
                else -> ctx.vm.haptics.buttonClick()
            }
            ctx.vm.client.mouseClick(b, act)
        },
        onMouseScroll = { dy -> ctx.vm.client.mouseScroll(dy) },
        onMouseScrollSmooth = { delta -> ctx.vm.client.mouseScrollSmooth(delta) },
        onInteraction = { ctx.vm.noteUserInteraction() },
        showBottomKeys = showBottomKeys,
        showExtendedKeys = showExtended,
        modifier = modifier,
    )
}

@Composable
private fun CursorBarWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val keys = widget.cfgStringList("keys").ifEmpty {
        listOf("backspace", "delete_word", "enter", "undo", "select_all")
    }
    val twoRows = widget.h >= 2 && keys.size > 3
    val rows: List<List<String>> = if (twoRows) {
        val mid = (keys.size + 1) / 2
        listOf(keys.take(mid), keys.drop(mid))
    } else {
        listOf(keys)
    }

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            rows.forEach { rowKeys ->
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowKeys.forEach { k ->
                        val (label, icon) = cursorKeyMeta(k)
                        MiniTactileKey(
                            label = label,
                            icon = if (rowKeys.size <= 4) icon else null,
                            minHeight = 38.dp,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                ctx.vm.noteUserInteraction()
                                if (!ctx.connected) {
                                    ctx.vm.showBanner(
                                        "未连接电脑，无法执行操作",
                                        BannerLevel.WARNING,
                                        2400L,
                                        actionLabel = "去连接",
                                        onAction = ctx.onOpenConnect,
                                    )
                                } else {
                                    ctx.vm.haptics.buttonClick()
                                    ctx.vm.client.cursorKey(k)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun cursorKeyMeta(key: String): Pair<String, ImageVector?> = when (key) {
    "backspace" -> "退格" to Icons.AutoMirrored.Rounded.Backspace
    "delete_word" -> "删词" to Icons.Rounded.DeleteSweep
    "enter" -> "回车" to Icons.AutoMirrored.Rounded.KeyboardReturn
    "undo" -> "撤销" to Icons.AutoMirrored.Rounded.Undo
    "redo" -> "重做" to Icons.AutoMirrored.Rounded.Redo
    "select_all" -> "全选" to Icons.Rounded.SelectAll
    "copy" -> "复制" to Icons.Rounded.ContentCopy
    "paste" -> "粘贴" to Icons.Rounded.ContentPaste
    "home" -> "行首" to Icons.Rounded.FirstPage
    "end" -> "行尾" to Icons.AutoMirrored.Rounded.LastPage
    "tab" -> "Tab" to Icons.AutoMirrored.Rounded.KeyboardTab
    "escape" -> "Esc" to Icons.Rounded.Close
    else -> key to null
}

@Composable
private fun MediaPlayerWidgetHost(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val mini = widget.h <= 1
    val showSourcePills = widget.cfgBool("showSourcePills", !mini)
    val spacious = widget.h >= 4
    val mediaPage = ctx.snap.pages.firstOrNull { it.id == "media-studio" }

    MediaPlayerWidget(
        media = ctx.snap.media,
        mini = mini,
        showSourcePills = showSourcePills,
        spacious = spacious,
        onSelectSource = {
            ctx.vm.noteUserInteraction()
            ctx.vm.haptics.buttonClick()
            ctx.vm.client.selectMedia(it)
        },
        onMediaControl = { act, value, sid ->
            ctx.vm.noteUserInteraction()
            ctx.vm.haptics.buttonClick()
            ctx.vm.client.mediaControl(act, value, sid)
        },
        onTapMiniCard = if (mini && mediaPage != null && mediaPage.id != ctx.pageId) {
            { ctx.vm.selectPage(mediaPage.id) }
        } else {
            null
        },
        modifier = modifier,
    )
}

@Composable
private fun MasterVolumeWidgetHost(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val orient = widget.cfgString("orientation", "auto")
    val vertical = orient == "vertical" || (orient == "auto" && widget.h > widget.w)
    MasterVolumeWidget(
        volume = ctx.snap.volume,
        vertical = vertical,
        onSetMasterVolume = {
            ctx.vm.noteUserInteraction()
            ctx.vm.client.setMasterVolume(it)
        },
        onToggleMute = {
            ctx.vm.noteUserInteraction()
            ctx.vm.haptics.modeToggle()
            ctx.vm.client.toggleMasterMute()
        },
        modifier = modifier,
    )
}

@Composable
private fun WindowSwitcherWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val p = LocalExpressivePalette.current
    val showRefresh = widget.cfgBool("showRefresh", true)

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Rounded.DesktopWindows, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(15.dp))
                Text(
                    text = "桌面窗口 (${ctx.switchableWindows.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            }
            if (showRefresh && ctx.connected) {
                CompactCircleIconButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = "刷新窗口",
                    size = 38.dp,
                    iconSize = 18.dp,
                    contentColor = p.accentPrimary,
                    containerColor = p.pillTrack,
                    onClick = {
                        ctx.vm.noteUserInteraction()
                        ctx.vm.haptics.buttonClick()
                        ctx.vm.client.requestSwitchableWindows()
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        if (ctx.switchableWindows.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.deckRecessed)
                    .clickable(enabled = ctx.connected) { ctx.vm.client.requestSwitchableWindows() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (ctx.connected) "轻点拉取电脑窗口列表" else "连接电脑后可快速切窗",
                    fontSize = 11.sp,
                    color = p.inkMuted,
                )
            }
        } else {
            val listState = rememberLazyListState()
            val showBottomFade by remember { derivedStateOf { listState.canScrollForward } }
            val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val compactRows = maxHeight < 126.dp
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(if (compactRows) 4.dp else 5.dp),
                ) {
                    items(ctx.switchableWindows, key = { it.hwnd }) { win ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(if (compactRows) 10.dp else 12.dp))
                                .clickable {
                                    ctx.vm.noteUserInteraction()
                                    ctx.vm.haptics.buttonClick()
                                    ctx.vm.client.focusWindow(win.hwnd, win.processName)
                                },
                            shape = RoundedCornerShape(if (compactRows) 10.dp else 12.dp),
                            color = if (win.isForeground) p.accentPrimary.copy(alpha = 0.16f) else p.deckRecessed,
                            border = if (win.isForeground) BorderStroke(1.dp, p.accentPrimary.copy(alpha = 0.5f)) else null,
                        ) {
                            if (compactRows) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.5.dp)
                                            .clip(CircleShape)
                                            .background(if (win.isForeground) p.accentMint else p.inkMuted.copy(alpha = 0.45f)),
                                    )
                                    Text(
                                        text = win.windowTitle.ifBlank { win.processName },
                                        fontSize = 11.5.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = tightStyle,
                                        color = p.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = win.processName.removeSuffix(".exe"),
                                        fontSize = 11.sp,
                                        lineHeight = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        style = tightStyle,
                                        color = p.inkMuted,
                                        maxLines = 1,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (win.isForeground) p.accentMint else p.inkMuted.copy(alpha = 0.45f)),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = win.windowTitle.ifBlank { win.processName },
                                            fontSize = 11.5.sp,
                                            lineHeight = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = tightStyle,
                                            color = p.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = win.processName,
                                            fontSize = 11.sp,
                                            lineHeight = 13.sp,
                                            style = tightStyle,
                                            color = p.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (showBottomFade) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(16.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, p.deckSurface.copy(alpha = 0.92f)),
                                ),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemHudWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val p = LocalExpressivePalette.current
    val showCpuRam = widget.cfgBool("showCpuRam", true)
    val showRtt = widget.cfgBool("showRtt", true)
    val hud = ctx.snap.hud
    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    val cpuFrac = (hud.cpuPercent / 100f).coerceIn(0f, 1f)
    val memFrac = (hud.memoryPercent / 100f).coerceIn(0f, 1f)
    val cpuTint = when {
        hud.cpuPercent >= 85f -> p.accentDanger
        hud.cpuPercent >= 60f -> p.accentCoral
        else -> p.accentPrimary
    }
    val memTint = when {
        hud.memoryPercent >= 85f -> p.accentDanger
        hud.memoryPercent >= 65f -> p.accentCoral
        else -> p.accentMint
    }

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val spacious = maxHeight >= 68.dp
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(if (spacious) 7.dp else 5.dp, Alignment.CenterVertically),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.5.dp)
                                .clip(CircleShape)
                                .background(if (ctx.connected) p.accentMint else p.accentDanger),
                        )
                        Text(
                            text = ctx.snap.serverName.ifBlank { hud.foregroundApp.ifBlank { "未连接" } },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            style = tightStyle,
                            color = p.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (hud.elevatedWarning) {
                            Text(
                                text = "管理员",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                style = tightStyle,
                                color = p.accentCoral,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(p.accentCoral.copy(alpha = 0.16f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (showRtt && ctx.rttMs != null) {
                        Text(
                            text = "${ctx.rttMs}ms",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            style = tightStyle,
                            color = p.accentPrimary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(p.pillTrack)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                if (showCpuRam) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HudGaugePill(
                            label = "CPU",
                            percent = hud.cpuPercent.toInt(),
                            fraction = cpuFrac,
                            tint = cpuTint,
                            tall = spacious,
                            modifier = Modifier.weight(1f),
                        )
                        HudGaugePill(
                            label = "RAM",
                            percent = hud.memoryPercent.toInt(),
                            fraction = memFrac,
                            tint = memTint,
                            tall = spacious,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HudGaugePill(
    label: String,
    percent: Int,
    fraction: Float,
    tint: Color,
    tall: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(p.deckRecessed)
            .padding(horizontal = 8.dp, vertical = if (tall) 6.dp else 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                style = tightStyle,
                color = p.inkMuted,
            )
            Text(
                text = "${percent}%",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = tightStyle,
                color = p.inkPrimary,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (tall) 5.dp else 4.dp)
                .clip(CircleShape)
                .background(
                    if (p.isDark) Color.White.copy(alpha = 0.13f)
                    else Color(0xFF0F172A).copy(alpha = 0.10f),
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceAtLeast(0.03f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(tint),
            )
        }
    }
}

@Composable
private fun PageJumpWidget(
    widget: WidgetInstance,
    ctx: WidgetHostContext,
    modifier: Modifier,
) {
    val targetPageId = widget.cfgString("targetPageId")
    val targetPage = ctx.snap.pages.find { it.id == targetPageId }
    val label = widget.cfgString("label").ifBlank { targetPage?.name ?: "页面跳转" }
    val icon = widget.cfgString("icon", targetPage?.icon ?: "layers")
    val color = widget.cfgString("color", "secondary")

    TactileKeycap(
        button = CustomButton(
            id = widget.id,
            label = label,
            subtitle = if (targetPage != null) "切页" else "",
            icon = icon,
            color = color,
        ),
        compact = widget.h <= 1,
        featured = widget.w >= 2 && widget.h >= 2,
        animateEntrance = false,
        onPressDown = { ctx.vm.haptics.keyDown() },
        onClick = {
            if (targetPage != null) {
                ctx.vm.selectPage(targetPage.id)
            }
        },
        modifier = modifier,
    )
}
