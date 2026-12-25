package com.musehelm.app.ui.components

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.model.MediaState
import com.musehelm.app.model.VolumeState
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Adaptive Multi-Source Media Player Widget:
 * - `mini = true` (1-row slot): compact Now-Playing pill (Live EQ + title + Play/Pause + Next).
 * - `mini = false` (2+ rows): rich studio card with source pills, 4Hz interpolated progress scrubber,
 *   anti-snapback seek hold, and morphing Play/Pause transport deck.
 */
@Composable
fun MediaPlayerWidget(
    media: MediaState,
    mini: Boolean,
    showSourcePills: Boolean,
    spacious: Boolean,
    onSelectSource: (String) -> Unit,
    onMediaControl: (action: String, value: Double?, sourceId: String?) -> Unit,
    onTapMiniCard: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val active = media.sources.find { it.id == media.activeSourceId } ?: media.sources.firstOrNull()

    if (mini) {
        Surface(
            modifier = modifier
                .clip(RoundedCornerShape(20.dp))
                .then(if (onTapMiniCard != null) Modifier.clickable { onTapMiniCard() } else Modifier),
            shape = RoundedCornerShape(20.dp),
            color = p.deckSurface,
            border = BorderStroke(1.dp, p.deckBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active != null) p.accentPrimary else p.deckRecessed),
                    contentAlignment = Alignment.Center,
                ) {
                    if (active != null) {
                        LiveEqualizerBars(
                            playing = active.status == "playing",
                            color = Color.White,
                            modifier = Modifier.size(width = 14.dp, height = 12.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = p.inkMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = active?.title?.ifBlank { active.appName } ?: "暂无活跃媒体",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (active != null) p.inkPrimary else p.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (active != null) {
                        Text(
                            text = active.badge.ifBlank { active.appName },
                            fontSize = 10.sp,
                            color = p.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (active != null) {
                    MiniRoundControl(
                        icon = if (active.status == "playing") Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "播停",
                        tint = p.accentPrimary,
                        onClick = { onMediaControl("play_pause", null, active.id) },
                    )
                    MiniRoundControl(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = "下一集",
                        tint = p.inkPrimary,
                        onClick = { onMediaControl("next", null, active.id) },
                    )
                }
            }
        }
        return
    }

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(12.dp),
    ) {
        if (spacious || showSourcePills) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = p.accentPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "多源媒体控制",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.inkPrimary,
                    )
                }
                Text(
                    text = if (media.extensionConnected) "扩展 · ${media.sources.size} 源" else "系统 · ${media.sources.size} 源",
                    fontSize = 11.sp,
                    color = if (media.extensionConnected) p.accentMint else p.inkMuted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (showSourcePills && media.sources.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                media.sources.forEach { src ->
                    val selected = src.id == active?.id
                    val isPlaying = src.status == "playing"
                    val bg by animateColorAsState(
                        targetValue = if (selected) p.accentPrimary else p.pillTrack,
                        animationSpec = ExpressiveMotion.snappy(),
                        label = "mediaPillBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) Color.White else p.inkPrimary,
                        animationSpec = ExpressiveMotion.snappy(),
                        label = "mediaPillFg",
                    )
                    Row(
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onSelectSource(src.id)
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        LiveEqualizerBars(
                            playing = isPlaying,
                            color = if (selected) Color.White else if (isPlaying) p.accentMint else p.inkMuted,
                            modifier = Modifier.size(width = 11.dp, height = 10.dp),
                        )
                        Text(
                            text = src.badge.ifBlank { src.appName },
                            color = fg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        AnimatedContent(
            targetState = active?.id,
            transitionSpec = { (fadeIn(tween(180)) + scaleIn(initialScale = 0.97f)) togetherWith fadeOut(tween(110)) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "nowPlayingCard",
        ) { activeId ->
            val cur = if (activeId != null) media.sources.find { it.id == activeId } ?: active else null
            if (cur == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                        .background(p.deckRecessed)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = p.inkMuted.copy(alpha = 0.55f),
                            modifier = Modifier.size(26.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("电脑端暂无活跃视频或音乐", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                    }
                }
            } else {
                val isPlaying = cur.status == "playing"
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    p.keyPrimary.face.copy(alpha = if (p.isDark) 0.72f else 0.78f),
                                    p.keySecondary.face.copy(alpha = if (p.isDark) 0.60f else 0.72f),
                                ),
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (spacious) 42.dp else 36.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(p.accentPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            LiveEqualizerBars(
                                playing = isPlaying,
                                color = Color.White,
                                modifier = Modifier.size(width = 18.dp, height = 16.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cur.title.ifBlank { cur.appName },
                                fontSize = if (spacious) 14.sp else 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(
                                    cur.badge.ifBlank { cur.appName },
                                    cur.artist.ifBlank { null },
                                ).joinToString(" · "),
                                fontSize = 11.sp,
                                color = p.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // 4Hz interpolated progress scrubber with anti-snapback hold
                    val dur = (cur.durationSec ?: 0.0).toFloat().coerceAtLeast(0f)
                    val serverPos = (cur.positionSec ?: 0.0).toFloat().coerceAtLeast(0f)
                    val canSeek = cur.canSeek && dur > 1f
                    var scrubFraction by remember(cur.id) { mutableStateOf<Float?>(null) }
                    var displayPos by remember(cur.id) { mutableFloatStateOf(serverPos) }
                    var pendingSeekSec by remember(cur.id) { mutableStateOf<Float?>(null) }
                    var pendingSeekUntilMs by remember(cur.id) { mutableLongStateOf(0L) }

                    LaunchedEffect(cur.id, cur.positionSec, cur.status, dur) {
                        val now = SystemClock.elapsedRealtime()
                        val held = pendingSeekSec
                        val anchorBase = if (held != null && now < pendingSeekUntilMs) {
                            if (abs(serverPos - held) > 2.5f) {
                                held.coerceIn(0f, dur.coerceAtLeast(0f))
                            } else {
                                pendingSeekSec = null
                                pendingSeekUntilMs = 0L
                                if (dur > 1f) serverPos.coerceIn(0f, dur) else serverPos
                            }
                        } else {
                            if (held != null) {
                                pendingSeekSec = null
                                pendingSeekUntilMs = 0L
                            }
                            if (dur > 1f) serverPos.coerceIn(0f, dur) else serverPos
                        }

                        displayPos = anchorBase
                        if (isPlaying && canSeek && cur.positionSec != null) {
                            val anchorAt = SystemClock.elapsedRealtime()
                            while (true) {
                                delay(250L)
                                val elapsed = ((SystemClock.elapsedRealtime() - anchorAt) / 1000f).coerceAtLeast(0f)
                                displayPos = (anchorBase + elapsed).coerceIn(0f, dur)
                            }
                        }
                    }

                    val liveFrac = scrubFraction ?: if (dur > 1f) (displayPos / dur).coerceIn(0f, 1f) else 0f
                    val shownSec = (liveFrac * dur).toDouble()

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ChunkyCapsuleFader(
                            value = liveFrac,
                            enabled = canSeek,
                            onValueChange = { scrubFraction = it },
                            onValueChangeFinished = { frac ->
                                if (canSeek) {
                                    val targetSec = (frac * dur).coerceIn(0f, dur)
                                    pendingSeekSec = targetSec
                                    pendingSeekUntilMs = SystemClock.elapsedRealtime() + 950L
                                    displayPos = targetSec
                                    onMediaControl("seek_to", targetSec.toDouble(), cur.id)
                                }
                                scrubFraction = null
                            },
                            restHeight = if (spacious) 24.dp else 20.dp,
                            activeHeight = if (spacious) 30.dp else 26.dp,
                            accentStart = p.accentPrimary,
                            accentEnd = p.accentSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (canSeek) formatSeconds(shownSec) else "--:--",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.inkSecondary,
                            )
                            Text(
                                text = if (canSeek) formatSeconds(cur.durationSec) else "直播 / 不可拖进度",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.inkSecondary,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (spacious) {
                            TransportIconButton(
                                icon = Icons.Rounded.Replay10,
                                contentDescription = "快退10秒",
                                enabled = cur.canSeek,
                                onClick = { onMediaControl("seek_by", -10.0, cur.id) },
                            )
                        }
                        TransportIconButton(
                            icon = Icons.Rounded.SkipPrevious,
                            contentDescription = "上一集",
                            enabled = cur.canSkip,
                            onClick = { onMediaControl("prev", null, cur.id) },
                        )
                        MorphPlayPauseButton(
                            playing = isPlaying,
                            sizeDp = if (spacious) 52.dp else 46.dp,
                            onClick = { onMediaControl("play_pause", null, cur.id) },
                        )
                        TransportIconButton(
                            icon = Icons.Rounded.SkipNext,
                            contentDescription = "下一集",
                            enabled = cur.canSkip,
                            onClick = { onMediaControl("next", null, cur.id) },
                        )
                        if (spacious) {
                            TransportIconButton(
                                icon = Icons.Rounded.Forward10,
                                contentDescription = "快进10秒",
                                enabled = cur.canSeek,
                                onClick = { onMediaControl("seek_by", 10.0, cur.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Orientation-aware System Master Volume Widget:
 * - Horizontal (`vertical = false`): Mute key + chunky horizontal liquid capsule fader.
 * - Vertical (`vertical = true`): Studio mixer vertical column fader (drag up/down) + % readout + Mute key.
 */
@Composable
fun MasterVolumeWidget(
    volume: VolumeState,
    vertical: Boolean,
    onSetMasterVolume: (Float) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    var localVol by remember { mutableStateOf<Float?>(null) }
    val shownVol = localVol ?: volume.master

    if (vertical) {
        var dragging by remember { mutableStateOf(false) }
        val animatedFill by animateFloatAsState(
            targetValue = if (volume.muted) 0f else shownVol.coerceIn(0f, 1f),
            animationSpec = if (dragging) snap() else spring(stiffness = 700f),
            label = "vVolFill",
        )
        val latestOnChange by rememberUpdatedState(onSetMasterVolume)

        val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        StudioDeckPanel(
            modifier = modifier,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(0.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val slimCol = maxWidth < 74.dp
                val hPad = if (slimCol) 5.dp else 10.dp
                val vPad = if (maxHeight < 140.dp) 6.dp else 9.dp
                val muteH = if (slimCol || maxHeight < 140.dp) 34.dp else 40.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = hPad, vertical = vPad),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (slimCol) 6.dp else 8.dp),
                ) {
                    Text(
                        text = if (volume.muted) "静音" else "${(shownVol * 100).toInt()}%",
                        fontSize = if (slimCol) 10.5.sp else 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        style = tightStyle,
                        maxLines = 1,
                        softWrap = false,
                        color = if (volume.muted) p.accentDanger else p.inkPrimary,
                    )
                    val trackShape = RoundedCornerShape(if (slimCol) 12.dp else 16.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(if (slimCol) 0.86f else 0.76f)
                            .clip(trackShape)
                            .background(p.deckRecessed)
                            .border(
                                1.dp,
                                if (dragging) p.accentPrimary.copy(alpha = 0.6f) else p.deckBorder,
                                trackShape,
                            )
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    if (size.height <= 0) return@detectTapGestures
                                    val frac = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    latestOnChange(frac)
                                }
                            }
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { offset ->
                                        if (size.height <= 0) return@detectVerticalDragGestures
                                        dragging = true
                                        val frac = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        localVol = frac
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        latestOnChange(frac)
                                    },
                                    onDragEnd = {
                                        dragging = false
                                        localVol = null
                                    },
                                    onDragCancel = {
                                        dragging = false
                                        localVol = null
                                    },
                                    onVerticalDrag = { change, _ ->
                                        if (size.height <= 0) return@detectVerticalDragGestures
                                        change.consume()
                                        val frac = (1f - change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        if (abs(frac - (localVol ?: shownVol)) >= 0.008f) {
                                            localVol = frac
                                            latestOnChange(frac)
                                        }
                                    },
                                )
                            },
                    ) {
                        Spacer(
                            modifier = Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    val fillH = (size.height * animatedFill).coerceAtLeast(0f)
                                    if (fillH > 1f) {
                                        drawRoundRect(
                                            brush = Brush.verticalGradient(
                                                colors = listOf(p.accentSecondary, p.accentPrimary),
                                                startY = size.height - fillH,
                                                endY = size.height,
                                            ),
                                            topLeft = Offset(0f, size.height - fillH),
                                            size = Size(size.width, fillH),
                                            cornerRadius = CornerRadius(
                                                if (slimCol) 11.dp.toPx() else 14.dp.toPx(),
                                                if (slimCol) 11.dp.toPx() else 14.dp.toPx(),
                                            ),
                                        )
                                    }
                                },
                        )
                    }
                    MiniTactileKey(
                        label = "",
                        icon = if (volume.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = if (volume.muted) "取消主音量静音" else "主音量静音",
                        active = volume.muted,
                        accent = p.accentDanger,
                        minHeight = muteH,
                        modifier = Modifier.fillMaxWidth().height(muteH),
                        onClick = onToggleMute,
                    )
                }
            }
        }
        return
    }

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val ctrlH = (maxHeight * 0.88f).coerceIn(36.dp, 54.dp)
            val activeH = (ctrlH + 4.dp).coerceAtMost(maxHeight)
            Row(
                modifier = Modifier.fillMaxWidth().height(activeH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MiniTactileKey(
                    label = "",
                    icon = if (volume.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (volume.muted) "取消主音量静音" else "主音量静音",
                    active = volume.muted,
                    accent = p.accentDanger,
                    minHeight = ctrlH,
                    modifier = Modifier.width(42.dp).height(ctrlH),
                    onClick = onToggleMute,
                )
                ChunkyCapsuleFader(
                    value = if (volume.muted) 0f else shownVol,
                    onValueChange = {
                        localVol = it
                        onSetMasterVolume(it)
                    },
                    onValueChangeFinished = { localVol = null },
                    restHeight = ctrlH,
                    activeHeight = activeH,
                    accentStart = if (volume.muted) p.accentDanger else p.accentPrimary,
                    accentEnd = if (volume.muted) p.accentCoral else p.accentSecondary,
                    leadingContent = {
                        Text(
                            text = if (volume.muted) "已静音" else "主音量",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.inkPrimary,
                        )
                    },
                    trailingText = "${(shownVol * 100).toInt()}%",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Dedicated WASAPI Per-App Audio Mixer Widget (directly expanded & scrollable).
 */
@Composable
fun AppMixerWidget(
    volume: VolumeState,
    maxVisible: Int,
    onSetAppVolume: (pid: Int, volume: Float?, muted: Boolean?) -> Unit,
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
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = p.accentPrimary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "应用混音台",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            }
            Text(
                text = "${volume.sessions.size} 应用",
                fontSize = 10.5.sp,
                color = p.inkMuted,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (volume.sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.deckRecessed),
                contentAlignment = Alignment.Center,
            ) {
                Text("当前暂无出声应用", fontSize = 11.5.sp, color = p.inkMuted)
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                volume.sessions.take(maxVisible.coerceIn(2, 16)).forEach { sess ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniTactileKey(
                            label = "",
                            icon = if (sess.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.Rounded.Audiotrack,
                            contentDescription = if (sess.muted) "取消 ${sess.displayName} 静音" else "静音 ${sess.displayName}",
                            active = sess.muted,
                            accent = p.accentDanger,
                            minHeight = 36.dp,
                            modifier = Modifier.width(42.dp).height(36.dp),
                            onClick = { onSetAppVolume(sess.pid, null, !sess.muted) },
                        )
                        ChunkyCapsuleFader(
                            value = if (sess.muted) 0f else sess.volume,
                            onValueChange = { onSetAppVolume(sess.pid, it, false) },
                            restHeight = 36.dp,
                            activeHeight = 40.dp,
                            accentStart = p.accentSecondary,
                            accentEnd = p.accentMint,
                            leadingContent = {
                                Text(
                                    text = sess.displayName,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 128.dp),
                                )
                            },
                            trailingText = "${(sess.volume * 100).toInt()}%",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniRoundControl(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    Surface(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = p.deckElevated,
        border = BorderStroke(1.dp, p.deckBorder),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MorphPlayPauseButton(
    playing: Boolean,
    sizeDp: androidx.compose.ui.unit.Dp = 54.dp,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "playScale",
    )
    val corner by animateDpAsState(
        targetValue = if (playing) 16.dp else 28.dp,
        animationSpec = ExpressiveMotion.morph(),
        label = "playMorph",
    )
    val shape = RoundedCornerShape(corner)

    Surface(
        modifier = Modifier
            .size(sizeDp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(8.dp, shape, spotColor = p.accentPrimary.copy(alpha = 0.45f))
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = Color.White),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                },
            ),
        shape = shape,
        color = p.accentPrimary,
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = playing,
                transitionSpec = {
                    (fadeIn(tween(120)) + scaleIn(initialScale = 0.72f)) togetherWith fadeOut(tween(90))
                },
                label = "playIcon",
            ) { isPlaying ->
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

@Composable
private fun TransportIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = ExpressiveMotion.keyRebound(),
        label = "transScale",
    )
    Surface(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.36f
            }
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = ripple(bounded = true, color = p.accentPrimary),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                },
            ),
        shape = CircleShape,
        color = p.deckElevated.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, p.deckBorder),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = p.inkPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
