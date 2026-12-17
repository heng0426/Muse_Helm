package com.musehelm.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.model.*
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun ExpressiveAuroraBackground(
    isRecording: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    val inf = rememberInfiniteTransition(label = "aurora")
    val drift by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing)),
        label = "drift",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(p.bgTop, p.bgMid, p.bgBottom))),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val glow1 = if (isRecording) p.voiceRecStart else p.accentPrimary
            val glow2 = if (isRecording) p.voiceRecEnd else p.accentSecondary
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow1.copy(alpha = if (p.isDark) 0.20f else 0.14f), Color.Transparent),
                    center = Offset(w * (0.18f + 0.05f * sin(drift)), h * 0.14f),
                    radius = maxOf(w, h) * 0.55f,
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow2.copy(alpha = if (p.isDark) 0.18f else 0.13f), Color.Transparent),
                    center = Offset(w * (0.85f - 0.04f * sin(drift * 0.8f)), h * 0.82f),
                    radius = maxOf(w, h) * 0.50f,
                ),
            )
        }
        content()
    }
}

@Composable
fun ExpressiveCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier.shadow(
            elevation = if (p.isDark) 10.dp else 8.dp,
            shape = shape,
            ambientColor = p.accentPrimary.copy(alpha = 0.12f),
            spotColor = p.accentPrimary.copy(alpha = 0.10f),
        ),
        shape = shape,
        color = p.cardSurface,
        border = BorderStroke(1.2.dp, p.cardBorder),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

fun semanticIcon(name: String): ImageVector = when (name.lowercase()) {
    "play" -> Icons.Rounded.PlayArrow
    "square", "stop" -> Icons.Rounded.StopCircle
    "terminal", "code" -> Icons.Rounded.Terminal
    "sparkles" -> Icons.Rounded.AutoAwesome
    "git" -> Icons.Rounded.AccountTree
    "plus" -> Icons.Rounded.AddCircleOutline
    "save" -> Icons.Rounded.Save
    "maximize" -> Icons.Rounded.Fullscreen
    "message" -> Icons.Rounded.ChatBubbleOutline
    "heart" -> Icons.Rounded.Favorite
    "chevron_down" -> Icons.Rounded.KeyboardArrowDown
    "chevron_up" -> Icons.Rounded.KeyboardArrowUp
    "volume_x" -> Icons.AutoMirrored.Rounded.VolumeOff
    "globe" -> Icons.Rounded.Public
    "scissors" -> Icons.Rounded.ContentCut
    "layers" -> Icons.Rounded.Layers
    "monitor" -> Icons.Rounded.DesktopWindows
    "undo" -> Icons.AutoMirrored.Rounded.Undo
    "lock" -> Icons.Rounded.Lock
    "film" -> Icons.Rounded.Movie
    else -> Icons.Rounded.Bolt
}

@Composable
fun SpringMacroTile(
    button: CustomButton,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = ExpressiveMotion.bouncy(),
        label = "tileScale",
    )

    val (bg, ink) = when (button.color) {
        "primary" -> p.tilePrimaryBg to p.tilePrimaryInk
        "secondary" -> p.tileSecondaryBg to p.tileSecondaryInk
        "tertiary" -> p.tileTertiaryBg to p.tileTertiaryInk
        "danger" -> p.tileDangerBg to p.tileDangerInk
        else -> p.tileNeutralBg to p.tileNeutralInk
    }

    val shape = RoundedCornerShape(if (compact) 16.dp else 20.dp)
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, ink.copy(alpha = if (p.isDark) 0.18f else 0.10f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 11.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = semanticIcon(button.icon),
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(if (compact) 16.dp else 18.dp),
                )
                Text(
                    text = button.label,
                    color = ink,
                    fontSize = if (compact) 12.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (button.subtitle.isNotBlank()) {
                Text(
                    text = button.subtitle,
                    color = ink.copy(alpha = 0.68f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ExpressivePillTabs(
    items: List<Pair<String, String>>, // (id, label)
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(p.pillTrack)
            .padding(3.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (id, label) ->
            val active = id == selectedId
            val bg by animateColorAsState(
                targetValue = if (active) p.pillActiveBg else Color.Transparent,
                animationSpec = ExpressiveMotion.snappy(),
                label = "pillBg",
            )
            val fg by animateColorAsState(
                targetValue = if (active) p.pillActiveText else p.inkMuted,
                animationSpec = ExpressiveMotion.snappy(),
                label = "pillFg",
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Dual-trigger Expressive Voice Core:
 * - Press & Hold -> Push-to-Talk (release to immediately transcribe & inject)
 * - Quick Tap Lock Pill -> Continuous hands-free recording (tap again to finish)
 * - 120Hz silky smooth audio waveform Canvas driven by real AudioRecord RMS amplitude
 */
@Composable
fun LiveVoiceCoreButton(
    voiceState: VoiceUiState,
    amplitude: Float,
    engineLabel: String,
    compact: Boolean,
    onPttDown: () -> Unit,
    onPttUp: () -> Unit,
    onToggleLockRecord: () -> Unit,
    onCancel: () -> Unit,
    onOpenIme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val isListening = voiceState == VoiceUiState.LISTENING_PTT || voiceState == VoiceUiState.LISTENING_LOCKED
    val isRecognizing = voiceState == VoiceUiState.RECOGNIZING

    val scale by animateFloatAsState(
        targetValue = if (isListening) 0.96f else 1f,
        animationSpec = ExpressiveMotion.bouncy(),
        label = "voiceScale",
    )

    val inf = rememberInfiniteTransition(label = "waveAnim")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing)),
        label = "wavePhase",
    )

    val gradColors = when {
        isListening -> listOf(p.voiceRecStart, p.voiceRecEnd)
        isRecognizing -> listOf(p.accentPrimary, p.accentMint)
        else -> listOf(p.voiceGradStart, p.voiceGradEnd)
    }

    val shape = RoundedCornerShape(if (compact) 22.dp else 28.dp)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .weight(1f, fill = !compact)
                .fillMaxWidth()
                .then(if (compact) Modifier.height(64.dp) else Modifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(
                    elevation = if (isListening) 16.dp else 10.dp,
                    shape = shape,
                    spotColor = gradColors.first().copy(alpha = 0.45f),
                )
                .clip(shape)
                .background(Brush.linearGradient(gradColors))
                .pointerInput(voiceState) {
                    detectTapGestures(
                        onPress = {
                            if (voiceState == VoiceUiState.LISTENING_LOCKED) {
                                tryAwaitRelease()
                                onToggleLockRecord()
                                return@detectTapGestures
                            }
                            if (voiceState == VoiceUiState.RECOGNIZING) return@detectTapGestures
                            onPttDown()
                            val released = tryAwaitRelease()
                            if (released) onPttUp() else onCancel()
                        },
                    )
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (compact) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                text = when (voiceState) {
                                    VoiceUiState.LISTENING_PTT -> "松手立即识别上屏"
                                    VoiceUiState.LISTENING_LOCKED -> "长录中 · 点击结束"
                                    VoiceUiState.RECOGNIZING -> "正在高速识别..."
                                    else -> "按住说话"
                                },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = engineLabel,
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = 11.sp,
                            )
                        }
                    }
                    LiveWaveformCanvas(
                        active = isListening || isRecognizing,
                        amplitude = if (isRecognizing) 0.35f else amplitude,
                        phase = phase,
                        barCount = 9,
                        modifier = Modifier
                            .width(72.dp)
                            .height(28.dp),
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when (voiceState) {
                            VoiceUiState.LISTENING_PTT -> "正在聆听..."
                            VoiceUiState.LISTENING_LOCKED -> "连续录音中"
                            VoiceUiState.RECOGNIZING -> "识别上屏中..."
                            else -> "按住说话"
                        },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(10.dp))
                    LiveWaveformCanvas(
                        active = isListening || isRecognizing,
                        amplitude = if (isRecognizing) 0.35f else amplitude,
                        phase = phase,
                        barCount = 13,
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(38.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when (voiceState) {
                            VoiceUiState.LISTENING_PTT -> "松手自动注入光标"
                            VoiceUiState.LISTENING_LOCKED -> "轻点结束并上屏"
                            else -> engineLabel
                        },
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                    )
                }
            }
        }

        // Secondary action row: Lock long-record + Phone IME fallback
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onToggleLockRecord() },
                shape = RoundedCornerShape(14.dp),
                color = if (voiceState == VoiceUiState.LISTENING_LOCKED) p.tileDangerBg else p.cardSurface,
                border = BorderStroke(1.dp, p.cardBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (voiceState == VoiceUiState.LISTENING_LOCKED) Icons.Rounded.Stop else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = if (voiceState == VoiceUiState.LISTENING_LOCKED) p.tileDangerInk else p.accentPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (voiceState == VoiceUiState.LISTENING_LOCKED) "结束长录" else "锁定长录",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (voiceState == VoiceUiState.LISTENING_LOCKED) p.tileDangerInk else p.inkPrimary,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpenIme() },
                shape = RoundedCornerShape(14.dp),
                color = p.cardSurface,
                border = BorderStroke(1.dp, p.cardBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Keyboard,
                        contentDescription = null,
                        tint = p.accentSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "输入法直输",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun LiveWaveformCanvas(
    active: Boolean,
    amplitude: Float,
    phase: Float,
    barCount: Int,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val gap = size.width / (barCount * 2f)
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        val midY = size.height / 2f
        val baseAmp = if (active) (0.22f + amplitude * 0.78f).coerceIn(0.22f, 1f) else 0.14f

        for (i in 0 until barCount) {
            val normPos = (i.toFloat() / (barCount - 1).coerceAtLeast(1)) * 2f - 1f
            val bell = 1f - normPos * normPos * 0.55f
            val wave = if (active) {
                (0.55f + 0.45f * sin(phase * 1.4f + i * 0.78f)).coerceIn(0.18f, 1f)
            } else {
                0.35f + 0.15f * sin(phase * 0.4f + i * 0.5f)
            }
            val barH = (size.height * baseAmp * bell * wave).coerceIn(barWidth, size.height)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = Color.White.copy(alpha = if (active) 0.94f else 0.55f),
                topLeft = Offset(x, midY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/**
 * Precision Cursor Trackpad + Instant Temporary Mouse Mode with finger-tracking pastel glow
 * and Xiaomi 11 linear motor haptic tick per caret step.
 */
@Composable
fun PrecisionCursorPad(
    stepPx: Float,
    mouseMode: Boolean,
    shiftLocked: Boolean,
    onToggleMouse: () -> Unit,
    onToggleShift: () -> Unit,
    onCursorStep: (dir: String, word: Boolean, select: Boolean) -> Unit,
    onCursorKey: (key: String) -> Unit,
    onMouseMove: (dx: Int, dy: Int) -> Unit,
    onMouseClick: (button: String) -> Unit,
    onMouseScroll: (dy: Int) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
    showExtendedKeys: Boolean = true,
) {
    val p = LocalExpressivePalette.current
    var touchPos by remember { mutableStateOf<Offset?>(null) }
    var accX by remember { mutableFloatStateOf(0f) }
    var accY by remember { mutableFloatStateOf(0f) }

    ExpressiveCard(
        modifier = modifier,
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(10.dp),
    ) {
        // Header toggles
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
                    imageVector = if (mouseMode) Icons.Rounded.Mouse else Icons.Rounded.TextFields,
                    contentDescription = null,
                    tint = if (mouseMode) p.accentCoral else p.accentPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (mouseMode) "临时鼠标模式" else "文字光标滑板",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!mouseMode) {
                    SmallToggleChip(
                        label = "Shift 选区",
                        active = shiftLocked,
                        onClick = onToggleShift,
                    )
                }
                SmallToggleChip(
                    label = if (mouseMode) "切回光标" else "鼠标",
                    active = mouseMode,
                    onClick = onToggleMouse,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Interactive Dot-Grid Pad
        val padShape = RoundedCornerShape(18.dp)
        val padBorderColor by animateColorAsState(
            targetValue = if (mouseMode) p.accentCoral.copy(alpha = 0.55f) else p.accentPrimary.copy(alpha = 0.35f),
            animationSpec = ExpressiveMotion.snappy(),
            label = "padBorder",
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(padShape)
                .background(if (p.isDark) Color(0xFF1F1C36) else Color(0xFFF6F7FF))
                .border(1.5.dp, padBorderColor, padShape)
                .pointerInput(mouseMode, shiftLocked, stepPx) {
                    detectTapGestures(
                        onTap = {
                            onInteraction()
                            if (mouseMode) onMouseClick("left")
                        },
                        onLongPress = {
                            onInteraction()
                            if (mouseMode) onMouseClick("right")
                        },
                    )
                }
                .pointerInput(mouseMode, shiftLocked, stepPx) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            onInteraction()
                            touchPos = offset
                            accX = 0f
                            accY = 0f
                        },
                        onDragEnd = { touchPos = null },
                        onDragCancel = { touchPos = null },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onInteraction()
                            touchPos = change.position
                            if (mouseMode) {
                                onMouseMove((dragAmount.x * 1.45f).toInt(), (dragAmount.y * 1.45f).toInt())
                            } else {
                                accX += dragAmount.x
                                accY += dragAmount.y
                                val fastWord = abs(dragAmount.x) > stepPx * 1.7f
                                while (abs(accX) >= stepPx) {
                                    val dir = if (accX > 0f) "right" else "left"
                                    onCursorStep(dir, fastWord, shiftLocked)
                                    accX -= if (accX > 0f) stepPx else -stepPx
                                }
                                val rowStep = stepPx * 1.35f
                                while (abs(accY) >= rowStep) {
                                    val dir = if (accY > 0f) "down" else "up"
                                    onCursorStep(dir, false, shiftLocked)
                                    accY -= if (accY > 0f) rowStep else -rowStep
                                }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val spacing = 16.dp.toPx()
                val dotColor = p.accentPrimary.copy(alpha = if (p.isDark) 0.24f else 0.16f)
                var x = spacing
                while (x < size.width) {
                    var y = spacing
                    while (y < size.height) {
                        drawCircle(dotColor, radius = 1.6.dp.toPx(), center = Offset(x, y))
                        y += spacing
                    }
                    x += spacing
                }
                touchPos?.let { pos ->
                    val glowCol = if (mouseMode) p.accentCoral else p.accentPrimary
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glowCol.copy(alpha = 0.36f), Color.Transparent),
                            center = pos,
                            radius = 54.dp.toPx(),
                        ),
                        radius = 54.dp.toPx(),
                        center = pos,
                    )
                }
            }
            Text(
                text = if (mouseMode) "拖动移动鼠标 · 轻点左键 · 长按右键" else "滑动逐字移光标 · 快滑按词跳转",
                fontSize = 11.sp,
                color = p.inkMuted.copy(alpha = 0.72f),
            )
        }

        Spacer(Modifier.height(8.dp))

        // Quick edit keys bar
        if (mouseMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickPadKey("左键", Modifier.weight(1f)) { onMouseClick("left") }
                QuickPadKey("右键", Modifier.weight(1f)) { onMouseClick("right") }
                QuickPadKey("上滚", Modifier.weight(1f)) { onMouseScroll(2) }
                QuickPadKey("下滚", Modifier.weight(1f)) { onMouseScroll(-2) }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickPadKey("←", Modifier.weight(1f)) { onCursorStep("left", false, shiftLocked) }
                QuickPadKey("→", Modifier.weight(1f)) { onCursorStep("right", false, shiftLocked) }
                QuickPadKey("退格", Modifier.weight(1.1f)) { onCursorKey("backspace") }
                QuickPadKey("删词", Modifier.weight(1.1f)) { onCursorKey("delete_word") }
                QuickPadKey("回车", Modifier.weight(1.1f)) { onCursorKey("enter") }
            }
            if (showExtendedKeys) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QuickPadKey("Home", Modifier.weight(1f)) { onCursorKey("home") }
                    QuickPadKey("End", Modifier.weight(1f)) { onCursorKey("end") }
                    QuickPadKey("全选", Modifier.weight(1f)) { onCursorKey("select_all") }
                    QuickPadKey("撤销", Modifier.weight(1f)) { onCursorKey("undo") }
                    QuickPadKey("重做", Modifier.weight(1f)) { onCursorKey("redo") }
                }
            }
        }
    }
}

@Composable
fun SmallToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val bg by animateColorAsState(
        targetValue = if (active) p.pillActiveBg else p.pillTrack,
        animationSpec = ExpressiveMotion.snappy(),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (active) p.pillActiveText else p.inkMuted,
        animationSpec = ExpressiveMotion.snappy(),
        label = "chipFg",
    )
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text = label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun QuickPadKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1f,
        animationSpec = ExpressiveMotion.bouncy(),
        label = "padKeyScale",
    )
    Surface(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = p.tileNeutralBg,
        border = BorderStroke(1.dp, p.cardBorder),
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.tileNeutralInk,
            )
        }
    }
}

fun formatSeconds(sec: Double?): String {
    if (sec == null || !sec.isFinite()) return "--:--"
    val total = sec.toInt().coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "%02d:%02d".format(m, s)
}

/**
 * Multi-Source Media Switcher (Douyin Web/Desktop + Bilibili + YouTube + Music Apps)
 * + Master Volume & WASAPI Per-App Mixer.
 */
@Composable
fun MultiSourceMediaPanel(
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
    val active = media.sources.find { it.id == media.activeSourceId } ?: media.sources.firstOrNull()

    ExpressiveCard(modifier = modifier, cornerRadius = 24.dp, contentPadding = PaddingValues(12.dp)) {
        // Source Switcher Pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "受控媒体源 (${media.sources.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )
            if (!media.extensionConnected) {
                Text(
                    text = "SMTC 模式",
                    fontSize = 10.sp,
                    color = p.inkMuted,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        if (media.sources.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                media.sources.forEach { src ->
                    val selected = src.id == active?.id
                    val bg by animateColorAsState(
                        targetValue = if (selected) p.pillActiveBg else p.pillTrack,
                        animationSpec = ExpressiveMotion.snappy(),
                        label = "srcBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) p.pillActiveText else p.inkPrimary,
                        animationSpec = ExpressiveMotion.snappy(),
                        label = "srcFg",
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bg)
                            .clickable { onSelectSource(src.id) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (src.status == "playing") p.accentMint else p.inkMuted.copy(alpha = 0.5f),
                                ),
                        )
                        Text(
                            text = src.badge.ifBlank { src.appName },
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Active Source Transport Card
        AnimatedContent(
            targetState = active,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "mediaCard",
        ) { cur ->
            if (cur == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.pillTrack)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("暂无播放中的视频或音乐", fontSize = 12.sp, color = p.inkMuted)
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(p.tileSecondaryBg.copy(alpha = if (p.isDark) 0.55f else 0.7f))
                        .padding(10.dp),
                ) {
                    Text(
                        text = cur.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = cur.appName,
                        fontSize = 11.sp,
                        color = p.inkMuted,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(6.dp))
                    // Transport buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onMediaControl("seek_by", -10.0, cur.id) }, enabled = cur.canSeek) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "快退10秒", tint = p.inkPrimary)
                        }
                        IconButton(onClick = { onMediaControl("prev", null, cur.id) }, enabled = cur.canSkip) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一集", tint = p.inkPrimary)
                        }
                        FilledIconButton(
                            onClick = { onMediaControl("play_pause", null, cur.id) },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = p.accentPrimary,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = if (cur.status == "playing") Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "播放暂停",
                            )
                        }
                        IconButton(onClick = { onMediaControl("next", null, cur.id) }, enabled = cur.canSkip) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "下一集", tint = p.inkPrimary)
                        }
                        IconButton(onClick = { onMediaControl("seek_by", 10.0, cur.id) }, enabled = cur.canSeek) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "快进10秒", tint = p.inkPrimary)
                        }
                    }

                    // Progress Seekbar
                    val dur = (cur.durationSec ?: 0.0).toFloat()
                    val pos = (cur.positionSec ?: 0.0).toFloat()
                    var draggingPos by remember(cur.id) { mutableStateOf<Float?>(null) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            formatSeconds((draggingPos ?: pos).toDouble()),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.inkMuted,
                        )
                        Slider(
                            value = (draggingPos ?: pos).coerceIn(0f, dur.coerceAtLeast(1f)),
                            onValueChange = { draggingPos = it },
                            onValueChangeFinished = {
                                draggingPos?.let { target ->
                                    onMediaControl("seek_to", target.toDouble(), cur.id)
                                }
                                draggingPos = null
                            },
                            valueRange = 0f..dur.coerceAtLeast(1f),
                            enabled = cur.canSeek && dur > 1f,
                            modifier = Modifier.weight(1f).height(24.dp),
                        )
                        Text(
                            formatSeconds(cur.durationSec),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.inkMuted,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Master Volume Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onToggleMute, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (volume.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "静音",
                    tint = if (volume.muted) p.accentDanger else p.accentPrimary,
                )
            }
            var masterDrag by remember { mutableStateOf<Float?>(null) }
            Slider(
                value = masterDrag ?: volume.master,
                onValueChange = {
                    masterDrag = it
                    onSetMasterVolume(it)
                },
                onValueChangeFinished = { masterDrag = null },
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f).height(26.dp),
            )
            Text(
                text = "${((masterDrag ?: volume.master) * 100).toInt()}%",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = p.inkPrimary,
                modifier = Modifier.width(34.dp),
            )
        }

        // Per-App WASAPI Mixer
        if (showPerAppMixer && volume.sessions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("应用独立音量", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.inkMuted)
            Spacer(Modifier.height(4.dp))
            volume.sessions.take(5).forEach { sess ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = { onSetAppVolume(sess.pid, null, !sess.muted) },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = if (sess.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = if (sess.muted) p.accentDanger else p.inkMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = sess.displayName,
                        fontSize = 11.sp,
                        color = p.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(74.dp),
                    )
                    Slider(
                        value = sess.volume,
                        onValueChange = { onSetAppVolume(sess.pid, it, false) },
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f).height(22.dp),
                    )
                }
            }
        }
    }
}

/**
 * AMOLED Pure-Black Burn-In Protection Standby Overlay (ONLY shown after idle timeout or manual trigger).
 * Shifts pixels gently every minute to protect Xiaomi 11 OLED subpixels.
 */
@Composable
fun OledStandbyOverlay(
    connected: Boolean,
    serverName: String,
    onWake: () -> Unit,
) {
    var timeText by remember { mutableStateOf("") }
    var shiftX by remember { mutableFloatStateOf(0f) }
    var shiftY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        var step = 0
        while (true) {
            timeText = fmt.format(Date())
            val angle = step * 0.9f
            shiftX = (sin(angle) * 28f)
            shiftY = (sin(angle * 0.7f) * 22f)
            step++
            delay(30_000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onWake,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                translationX = shiftX
                translationY = shiftY
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = timeText,
                color = Color(0xFF475569),
                fontSize = 64.sp,
                fontWeight = FontWeight.Light,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (connected) Color(0xFF15803D) else Color(0xFF991B1B)),
                )
                Text(
                    text = if (connected) "$serverName · 轻触屏幕瞬醒" else "等待重新连接...",
                    color = Color(0xFF334155),
                    fontSize = 12.sp,
                )
            }
        }
    }
}
