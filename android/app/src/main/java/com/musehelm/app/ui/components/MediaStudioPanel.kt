package com.musehelm.app.ui.components

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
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
 * Multi-Source Media Studio + Tactile Chunky WASAPI Volume Mixer:
 * - Animated live EQ bars on active source pills (Douyin Web / Bilibili / YouTube / Desktop players)
 * - Morphing Play/Pause hero button (Circle <-> Expressive Squircle)
 * - Thick Apple/M3 Expressive capsule scrubber & volume faders that expand on touch
 */
@Composable
fun MediaStudioPanel(
    media: MediaState,
    volume: VolumeState,
    onSelectSource: (String) -> Unit,
    onMediaControl: (action: String, value: Double?, sourceId: String?) -> Unit,
    onSetMasterVolume: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onSetAppVolume: (pid: Int, volume: Float?, muted: Boolean?) -> Unit,
    showPerAppMixer: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val active = media.sources.find { it.id == media.activeSourceId } ?: media.sources.firstOrNull()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---- CARD 1: MULTI-SOURCE NOW PLAYING STUDIO ----
        StudioDeckPanel(cornerRadius = 26.dp, contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = p.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "多源媒体控制",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.inkPrimary,
                    )
                }
                Text(
                    text = if (media.extensionConnected) "浏览器扩展已连 · ${media.sources.size} 源" else "SMTC 模式 · ${media.sources.size} 源",
                    fontSize = 10.5.sp,
                    color = if (media.extensionConnected) p.accentMint else p.inkMuted,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (media.sources.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                                .heightIn(min = 38.dp)
                                .clip(CircleShape)
                                .background(bg)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelectSource(src.id)
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            LiveEqualizerBars(
                                playing = isPlaying,
                                color = if (selected) Color.White else if (isPlaying) p.accentMint else p.inkMuted,
                                modifier = Modifier.size(width = 13.dp, height = 11.dp),
                            )
                            Text(
                                text = src.badge.ifBlank { src.appName },
                                color = fg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Key strictly on source ID so 1s timeline ticks never re-trigger card crossfade flicker!
            AnimatedContent(
                targetState = active?.id,
                transitionSpec = { (fadeIn(tween(180)) + scaleIn(initialScale = 0.97f)) togetherWith fadeOut(tween(110)) },
                label = "nowPlayingCard",
            ) { activeId ->
                val cur = if (activeId != null) media.sources.find { it.id == activeId } ?: active else null
                if (cur == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(p.deckRecessed)
                            .padding(vertical = 22.dp, horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = p.inkMuted.copy(alpha = 0.55f),
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("电脑端暂无活跃视频或音乐", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
                        }
                    }
                } else {
                    val isPlaying = cur.status == "playing"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        p.keyPrimary.face.copy(alpha = if (p.isDark) 0.72f else 0.78f),
                                        p.keySecondary.face.copy(alpha = if (p.isDark) 0.60f else 0.72f),
                                    ),
                                ),
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Title + Source Tag + Live EQ
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(p.accentPrimary),
                                contentAlignment = Alignment.Center,
                            ) {
                                LiveEqualizerBars(
                                    playing = isPlaying,
                                    color = Color.White,
                                    modifier = Modifier.size(width = 20.dp, height = 18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cur.title.ifBlank { cur.appName },
                                    fontSize = 14.5.sp,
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
                                    fontSize = 11.5.sp,
                                    color = p.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Thick Capsule Seek Scrubber with smooth 4Hz local interpolation & anti-snapback hold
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

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                restHeight = 26.dp,
                                activeHeight = 34.dp,
                                accentStart = p.accentPrimary,
                                accentEnd = p.accentSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (canSeek) formatSeconds(shownSec) else "--:--",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkSecondary,
                                )
                                Text(
                                    text = if (canSeek) formatSeconds(cur.durationSec) else "直播 / 不可拖进度",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.inkSecondary,
                                )
                            }
                        }

                        // Tactile Transport Deck with Morphing Play/Pause Hero Button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TransportIconButton(
                                icon = Icons.Rounded.Replay10,
                                contentDescription = "快退10秒",
                                enabled = cur.canSeek,
                                onClick = { onMediaControl("seek_by", -10.0, cur.id) },
                            )
                            TransportIconButton(
                                icon = Icons.Rounded.SkipPrevious,
                                contentDescription = "上一集",
                                enabled = cur.canSkip,
                                onClick = { onMediaControl("prev", null, cur.id) },
                            )
                            MorphPlayPauseButton(
                                playing = isPlaying,
                                onClick = { onMediaControl("play_pause", null, cur.id) },
                            )
                            TransportIconButton(
                                icon = Icons.Rounded.SkipNext,
                                contentDescription = "下一集",
                                enabled = cur.canSkip,
                                onClick = { onMediaControl("next", null, cur.id) },
                            )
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

        // ---- CARD 2: CHUNKY STUDIO VOLUME & PER-APP MIXER ----
        StudioDeckPanel(cornerRadius = 26.dp, contentPadding = PaddingValues(14.dp)) {
            Text(
                text = "电脑系统音量与混音",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MiniTactileKey(
                    label = "",
                    icon = if (volume.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    active = volume.muted,
                    accent = p.accentDanger,
                    minHeight = 48.dp,
                    modifier = Modifier.width(52.dp).height(48.dp),
                    onClick = onToggleMute,
                )

                var masterLocal by remember { mutableStateOf<Float?>(null) }
                val shownVol = masterLocal ?: volume.master
                ChunkyCapsuleFader(
                    value = if (volume.muted) 0f else shownVol,
                    onValueChange = {
                        masterLocal = it
                        onSetMasterVolume(it)
                    },
                    onValueChangeFinished = { masterLocal = null },
                    restHeight = 46.dp,
                    activeHeight = 52.dp,
                    accentStart = if (volume.muted) p.accentDanger else p.accentPrimary,
                    accentEnd = if (volume.muted) p.accentCoral else p.accentSecondary,
                    leadingContent = {
                        Text(
                            text = if (volume.muted) "已静音" else "主音量",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (shownVol > 0.25f && !volume.muted) Color.White else p.inkPrimary,
                        )
                    },
                    trailingText = "${(shownVol * 100).toInt()}%",
                    modifier = Modifier.weight(1f),
                )
            }

            if (showPerAppMixer && volume.sessions.isNotEmpty()) {
                var mixerExpanded by rememberSaveable { mutableStateOf(false) }
                val chevronRot by animateFloatAsState(
                    targetValue = if (mixerExpanded) 180f else 0f,
                    animationSpec = ExpressiveMotion.snappy(),
                    label = "mixerChevron",
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.deckRecessed)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            mixerExpanded = !mixerExpanded
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = "应用独立音量 (${volume.sessions.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.inkPrimary,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = if (mixerExpanded) "收起" else "展开",
                        tint = p.inkSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = chevronRot },
                    )
                }

                AnimatedVisibility(
                    visible = mixerExpanded,
                    enter = expandVertically(ExpressiveMotion.morph()) + fadeIn(tween(160)),
                    exit = shrinkVertically(ExpressiveMotion.morph()) + fadeOut(tween(110)),
                ) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        volume.sessions.take(8).forEach { sess ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MiniTactileKey(
                                    label = "",
                                    icon = if (sess.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.Rounded.Audiotrack,
                                    active = sess.muted,
                                    accent = p.accentDanger,
                                    minHeight = 38.dp,
                                    modifier = Modifier.width(40.dp).height(38.dp),
                                    onClick = { onSetAppVolume(sess.pid, null, !sess.muted) },
                                )
                                ChunkyCapsuleFader(
                                    value = if (sess.muted) 0f else sess.volume,
                                    onValueChange = { onSetAppVolume(sess.pid, it, false) },
                                    restHeight = 36.dp,
                                    activeHeight = 42.dp,
                                    accentStart = p.accentSecondary,
                                    accentEnd = p.accentMint,
                                    leadingContent = {
                                        Text(
                                            text = sess.displayName,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (sess.volume > 0.35f && !sess.muted) Color.White else p.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 140.dp),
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
    }
}

@Composable
private fun MorphPlayPauseButton(
    playing: Boolean,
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
    // M3 Expressive Signature Shape Morph: Circle when paused <-> Rounded Squircle when playing!
    val corner by animateDpAsState(
        targetValue = if (playing) 18.dp else 30.dp,
        animationSpec = ExpressiveMotion.morph(),
        label = "playMorph",
    )
    val shape = RoundedCornerShape(corner)

    Surface(
        modifier = Modifier
            .size(58.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(10.dp, shape, spotColor = p.accentPrimary.copy(alpha = 0.45f))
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
                    modifier = Modifier.size(30.dp),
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
            .size(46.dp)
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
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
