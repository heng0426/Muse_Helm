package com.musehelm.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.model.CustomButton
import com.musehelm.app.model.VoiceUiState
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.KeycapTone
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.ui.theme.LocalReducedMotion
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Isolated draw-phase aurora backdrop: the infinite drift animation ONLY invalidates
 * the leaf Canvas draw scope — zero recompositions of DeckScreen or any interactive child!
 */
@Composable
fun StudioAuroraBackdrop(
    isRecording: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.bgTop, p.bgMid, p.bgBottom))),
    ) {
        AuroraCanvasLayer(isRecording = isRecording)
        content()
    }
}

@Composable
private fun AuroraCanvasLayer(isRecording: Boolean) {
    val p = LocalExpressivePalette.current
    val reducedMotion = LocalReducedMotion.current
    val glow1State = animateColorAsState(
        targetValue = if (isRecording) p.voiceRecStart else p.auroraA,
        animationSpec = if (reducedMotion) snap() else ExpressiveMotion.gentle(),
        label = "auroraGlow1",
    )
    val glow2State = animateColorAsState(
        targetValue = if (isRecording) p.voiceRecEnd else p.auroraB,
        animationSpec = if (reducedMotion) snap() else ExpressiveMotion.gentle(),
        label = "auroraGlow2",
    )
    val alphaFactor = if (p.isDark) 0.20f else 0.14f

    // Idle-static backdrop: 0 GPU animation frames while idle or when Remove Animations is enabled;
    // gently drifts only while actively recording voice.
    if (!isRecording || reducedMotion) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val r1 = maxOf(w, h) * 0.58f
                    val r2 = maxOf(w, h) * 0.52f
                    val c1 = Offset(w * 0.16f, h * 0.12f)
                    val c2 = Offset(w * 0.86f, h * 0.78f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glow1State.value.copy(alpha = alphaFactor), Color.Transparent),
                            center = c1,
                            radius = r1,
                        ),
                        radius = r1,
                        center = c1,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glow2State.value.copy(alpha = alphaFactor * 0.9f), Color.Transparent),
                            center = c2,
                            radius = r2,
                        ),
                        radius = r2,
                        center = c2,
                    )
                },
        )
        return
    }

    val inf = rememberInfiniteTransition(label = "studioAurora")
    val phaseState = inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing)),
        label = "auroraDrift",
    )

    Spacer(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val ph = phaseState.value
                val w = size.width
                val h = size.height
                val r1 = maxOf(w, h) * 0.58f
                val r2 = maxOf(w, h) * 0.52f
                val c1 = Offset(w * (0.16f + 0.06f * sin(ph)), h * (0.12f + 0.03f * cos(ph)))
                val c2 = Offset(w * (0.86f - 0.05f * cos(ph * 0.8f)), h * (0.78f + 0.04f * sin(ph * 0.7f)))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow1State.value.copy(alpha = alphaFactor), Color.Transparent),
                        center = c1,
                        radius = r1,
                    ),
                    radius = r1,
                    center = c1,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow2State.value.copy(alpha = alphaFactor * 0.9f), Color.Transparent),
                        center = c2,
                        radius = r2,
                    ),
                    radius = r2,
                    center = c2,
                )
            },
    )
}

@Composable
fun StudioDeckPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalExpressivePalette.current
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier,
        shape = shape,
        color = p.deckSurface,
        tonalElevation = if (p.isDark) 2.dp else 1.dp,
        border = BorderStroke(1.dp, p.deckBorder),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(contentPadding), content = content)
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
    "layout" -> Icons.Rounded.GridView
    "mic" -> Icons.Rounded.Mic
    "touch" -> Icons.Rounded.TouchApp
    "folder" -> Icons.Rounded.FolderOpen
    "search" -> Icons.Rounded.Search
    "refresh" -> Icons.Rounded.Refresh
    "copy" -> Icons.Rounded.ContentCopy
    else -> Icons.Rounded.Bolt
}

/**
 * Physical 3D Tactile Keycap — the signature interaction of Muse_Helm:
 * - Renders a real 3D keycap underside depth lip that compresses as your finger presses down.
 * - Instant mechanical sink (`translationY`), scale bounce, and M3 Expressive corner-radius morph.
 * - Real Material ripple + specular highlight + icon micro-bounce + 420ms confirmation pulse ring on release.
 * - Staggered spring entrance animation when switching scene profiles.
 */
@Composable
fun TactileKeycap(
    button: CustomButton,
    onPressDown: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    featured: Boolean = false,
    compact: Boolean = false,
    staggerIndex: Int = 0,
    animateEntrance: Boolean = true,
    interactive: Boolean = true,
    suppressPulse: Boolean = false,
    liftedHaloColor: Color? = null,
) {
    val p = LocalExpressivePalette.current
    val reducedMotion = LocalReducedMotion.current
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // Staggered spring entrance on profile change (skipped on floating drag overlay or reduced motion)
    val shouldAnimateEnter = animateEntrance && !reducedMotion
    var entered by remember(button.id, shouldAnimateEnter) { mutableStateOf(!shouldAnimateEnter) }
    LaunchedEffect(button.id, shouldAnimateEnter) {
        if (shouldAnimateEnter && !entered) {
            delay((staggerIndex.coerceAtMost(8) * 26L))
            entered = true
        }
    }
    val enterScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.86f,
        animationSpec = ExpressiveMotion.keyRebound(),
        label = "keyEnterScale",
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(180),
        label = "keyEnterAlpha",
    )

    // Instant haptic on finger down
    LaunchedEffect(pressed, interactive) {
        if (pressed && interactive) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onPressDown()
        }
    }

    // Execution confirmation pulse ring & icon pop
    var triggerCount by remember { mutableIntStateOf(0) }
    val pulseProgress = remember { Animatable(1f) }
    val iconBounce = remember { Animatable(1f) }
    LaunchedEffect(triggerCount) {
        if (triggerCount > 0) {
            pulseProgress.snapTo(0f)
            iconBounce.snapTo(1.24f)
            pulseProgress.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        }
    }
    LaunchedEffect(triggerCount) {
        if (triggerCount > 0) {
            iconBounce.animateTo(1f, ExpressiveMotion.keyRebound())
        }
    }

    val tone: KeycapTone = when (button.color) {
        "primary" -> p.keyPrimary
        "secondary" -> p.keySecondary
        "tertiary" -> p.keyTertiary
        "danger" -> p.keyDanger
        else -> p.keyNeutral
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "keyScale",
    )
    val faceColor by animateColorAsState(
        targetValue = if (pressed) tone.facePressed else tone.face,
        animationSpec = tween(90),
        label = "keyFaceColor",
    )

    val density = LocalDensity.current
    val rippleColor = tone.iconBg
    val tightTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer {
                scaleX = enterScale * pressScale
                scaleY = enterScale * pressScale
                alpha = enterAlpha
            },
    ) {
        val availW = maxWidth
        val availH = maxHeight
        // Adapt layout cleanly to actual measured height so labels NEVER clip vertically
        val singleRowMode = availH < 56.dp
        val denseTwoRow = !singleRowMode && availH < 78.dp
        val spaciousCard = !singleRowMode && availH >= 116.dp && availW >= 110.dp

        val lipDepthDp = when {
            singleRowMode -> 2.5.dp
            denseTwoRow -> 3.dp
            compact -> 3.5.dp
            else -> 4.dp
        }
        val pressSinkDp by animateDpAsState(
            targetValue = if (pressed) (lipDepthDp - 0.5.dp).coerceAtLeast(1.dp) else 0.dp,
            animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
            label = "keySink",
        )
        val cornerRadius by animateDpAsState(
            targetValue = when {
                pressed -> if (singleRowMode || denseTwoRow) 11.dp else 14.dp
                featured || spaciousCard -> 22.dp
                singleRowMode -> 15.dp
                denseTwoRow || compact -> 16.dp
                else -> 19.dp
            },
            animationSpec = ExpressiveMotion.morph(),
            label = "keyCorner",
        )
        val shape = RoundedCornerShape(cornerRadius)
        val sinkPx = with(density) { pressSinkDp.toPx() }

        // 3D Keycap Underside Base / Depth Lip
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = lipDepthDp)
                .clip(shape)
                .background(tone.lip),
        )

        // Elevated Keycap Face that physically depresses into the base
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = lipDepthDp)
                .graphicsLayer {
                    translationY = sinkPx
                }
                .clip(shape)
                .clickable(
                    enabled = interactive,
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = rippleColor),
                    onClick = {
                        if (!suppressPulse && !reducedMotion) triggerCount++
                        onClick()
                    },
                )
                .drawBehind {
                    // Expanding confirmation ring after tap
                    val prog = pulseProgress.value
                    if (prog < 0.99f) {
                        val ringAlpha = (1f - prog) * 0.65f
                        drawRoundRect(
                            color = tone.iconBg.copy(alpha = ringAlpha),
                            cornerRadius = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx()),
                            style = Stroke(width = (3.5.dp.toPx() * (1f - prog * 0.5f))),
                        )
                    }
                },
            shape = shape,
            color = faceColor,
            border = BorderStroke(
                width = if (liftedHaloColor != null) 2.dp else 1.dp,
                color = liftedHaloColor ?: tone.rim,
            ),
        ) {
            if (singleRowMode) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                scaleX = iconBounce.value
                                scaleY = iconBounce.value
                            }
                            .clip(RoundedCornerShape(7.dp))
                            .background(tone.iconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = semanticIcon(button.icon),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = button.label,
                        color = tone.ink,
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Bold,
                        style = tightTextStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                val hPad = when {
                    spaciousCard -> 14.dp
                    denseTwoRow -> 9.dp
                    else -> 12.dp
                }
                val vPad = when {
                    spaciousCard -> 13.dp
                    denseTwoRow -> 6.dp
                    else -> 9.dp
                }
                val iconBoxSize = when {
                    spaciousCard -> 42.dp
                    denseTwoRow -> 24.dp
                    compact -> 28.dp
                    else -> 32.dp
                }
                val iconSize = when {
                    spaciousCard -> 22.dp
                    denseTwoRow -> 14.dp
                    compact -> 16.dp
                    else -> 18.dp
                }
                val labelFontSize = when {
                    spaciousCard -> 16.sp
                    denseTwoRow -> 12.sp
                    compact -> 13.sp
                    else -> 14.sp
                }
                val badgeFontSize = when {
                    spaciousCard -> 11.sp
                    denseTwoRow -> 9.sp
                    else -> 10.sp
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = hPad,
                            end = hPad,
                            top = if (spaciousCard) (vPad + 3.dp) else vPad,
                            bottom = vPad,
                        ),
                    verticalArrangement = if (spaciousCard) {
                        Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                    } else {
                        Arrangement.SpaceBetween
                    },
                ) {
                    // Top row: Tactile Icon Medallion + Dynamic-width Shortcut/Action Pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(iconBoxSize)
                                .graphicsLayer {
                                    scaleX = iconBounce.value
                                    scaleY = iconBounce.value
                                }
                                .clip(RoundedCornerShape(if (spaciousCard) 13.dp else if (denseTwoRow) 8.dp else 10.dp))
                                .background(tone.iconBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = semanticIcon(button.icon),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(iconSize),
                            )
                        }

                        if (button.subtitle.isNotBlank() && availW >= 82.dp) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Text(
                                    text = button.subtitle,
                                    color = tone.ink.copy(alpha = 0.80f),
                                    fontSize = badgeFontSize,
                                    lineHeight = (badgeFontSize.value + 2f).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightTextStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(tone.badgeBg)
                                        .padding(
                                            horizontal = if (denseTwoRow) 5.dp else 6.dp,
                                            vertical = if (denseTwoRow) 2.dp else 3.dp,
                                        ),
                                )
                            }
                        }
                    }

                    // Bottom: Bold Clear Action Title (guaranteed unclipped)
                    Text(
                        text = button.label,
                        color = tone.ink,
                        fontSize = labelFontSize,
                        lineHeight = (labelFontSize.value + 2.5f).sp,
                        fontWeight = FontWeight.Bold,
                        style = tightTextStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Tactile 3D Mini-Keycap for Trackpad editing & Mouse button rows (>=48dp touch target!).
 */
@Composable
fun MiniTactileKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    active: Boolean = false,
    accent: Color? = null,
    minHeight: Dp = 48.dp,
    onHoldChange: ((Boolean) -> Unit)? = null,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val clickPressed by interaction.collectIsPressedAsState()
    var holdPressed by remember { mutableStateOf(false) }
    val latestOnHoldChange by rememberUpdatedState(onHoldChange)
    val pressed = if (onHoldChange != null) holdPressed else clickPressed

    LaunchedEffect(pressed) {
        if (pressed) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    if (onHoldChange != null) {
        DisposableEffect(Unit) {
            onDispose {
                if (holdPressed) {
                    holdPressed = false
                    latestOnHoldChange?.invoke(false)
                }
            }
        }
    }

    val lipDp = if (minHeight <= 36.dp) 2.dp else 2.5.dp
    val sinkDp by animateDpAsState(
        targetValue = if (pressed) (lipDp - 0.5.dp).coerceAtLeast(1.dp) else 0.dp,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "miniSink",
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "miniScale",
    )
    val corner by animateDpAsState(
        targetValue = if (pressed) 10.dp else 14.dp,
        animationSpec = ExpressiveMotion.morph(),
        label = "miniCorner",
    )
    val activeAccent = accent ?: p.accentPrimary
    val bg by animateColorAsState(
        targetValue = when {
            active -> activeAccent
            pressed -> p.keyNeutral.facePressed
            else -> p.keyNeutral.face
        },
        animationSpec = tween(100),
        label = "miniBg",
    )
    val lipColor by animateColorAsState(
        targetValue = if (active) activeAccent.copy(alpha = 0.65f) else p.keyNeutral.lip,
        animationSpec = tween(100),
        label = "miniLip",
    )
    val fg by animateColorAsState(
        targetValue = if (active) Color.White else p.keyNeutral.ink,
        animationSpec = tween(100),
        label = "miniFg",
    )

    val shape = RoundedCornerShape(corner)
    val sinkPx = with(LocalDensity.current) { sinkDp.toPx() }
    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    val resolvedContentDesc = contentDescription?.takeIf { it.isNotBlank() } ?: label.trim().ifBlank { null }

    BoxWithConstraints(
        modifier = modifier
            .heightIn(min = minHeight)
            .semantics {
                role = Role.Button
                if (resolvedContentDesc != null) this.contentDescription = resolvedContentDesc
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        val availW = maxWidth
        val availH = maxHeight
        // Width-aware label/icon arbitration so narrow buttons NEVER degenerate into "[icon ..]"
        val trimmedLabel = label.trim()
        val estLabelDp = trimmedLabel.sumOf { ch -> if (ch.code > 127) 12 else 7 }.dp
        val hPad = if (availW < 68.dp) 4.dp else 8.dp
        val showIconAndLabel = icon != null && trimmedLabel.isNotEmpty() &&
            (availW >= estLabelDp + 15.dp + 3.dp + hPad * 2 + 4.dp)
        val showLabelOnly = trimmedLabel.isNotEmpty() && !showIconAndLabel &&
            (icon == null || availW >= estLabelDp + hPad * 2)
        val showIconOnly = icon != null && !showIconAndLabel && !showLabelOnly

        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(top = lipDp)
                .clip(shape)
                .background(lipColor),
        )
        val surfaceGestureModifier = if (onHoldChange != null) {
            Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    holdPressed = true
                    latestOnHoldChange?.invoke(true)
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val target = event.changes.firstOrNull { it.id == down.id }
                            if (target == null || !target.pressed) break
                            target.consume()
                        }
                    } finally {
                        if (holdPressed) {
                            holdPressed = false
                            latestOnHoldChange?.invoke(false)
                        }
                    }
                }
            }
        } else {
            Modifier.clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = activeAccent),
                onClick = onClick,
            )
        }
        Surface(
            modifier = Modifier
                .matchParentSize()
                .padding(bottom = lipDp)
                .graphicsLayer { translationY = sinkPx }
                .clip(shape)
                .then(surfaceGestureModifier),
            shape = shape,
            color = bg,
            border = BorderStroke(1.dp, if (active) Color.White.copy(alpha = 0.25f) else p.keyNeutral.rim),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = hPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (showIconAndLabel || showIconOnly) {
                    Icon(
                        imageVector = icon!!,
                        contentDescription = if (showIconOnly) resolvedContentDesc else null,
                        tint = fg,
                        modifier = Modifier.size(if (availH < 34.dp) 14.dp else 16.dp),
                    )
                    if (showIconAndLabel) Spacer(Modifier.width(3.dp))
                }
                if (showIconAndLabel || showLabelOnly) {
                    val fSize = when {
                        availW < 52.dp || availH < 34.dp -> 10.5.sp
                        availW < 68.dp -> 11.5.sp
                        else -> 12.sp
                    }
                    Text(
                        text = trimmedLabel,
                        color = fg,
                        fontSize = fSize,
                        lineHeight = (fSize.value + 2f).sp,
                        fontWeight = FontWeight.Bold,
                        style = tightStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Immutable
data class CapsuleTabItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val badgeCount: Int = 0,
)

/**
 * True Physics-Spring Sliding Capsule Bar:
 * A single luminous floating indicator pill smoothly glides between tabs using
 * Material 3 Expressive spring physics instead of dull per-tab color fades.
 */
@Composable
fun SlidingCapsuleBar(
    items: List<CapsuleTabItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    accentIndicator: Boolean = false,
    indicatorColor: Color? = null,
    enabled: Boolean = true,
) {
    if (items.isEmpty()) return
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val selectedIdx = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val resolvedIndicatorBg by animateColorAsState(
        targetValue = (indicatorColor ?: if (accentIndicator) p.accentPrimary else p.pillIndicator)
            .let { if (enabled) it else it.copy(alpha = 0.5f) },
        animationSpec = tween(160),
        label = "capsuleIndicatorColor",
    )

    val trackBorderCol = indicatorColor?.copy(alpha = 0.30f) ?: p.deckBorder.copy(alpha = 0.65f)
    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(p.pillTrack)
            .border(1.dp, trackBorderCol, CircleShape)
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / items.size
        val compactTab = slotWidth < 94.dp || height <= 34.dp
        val indicatorOffset by animateDpAsState(
            targetValue = slotWidth * selectedIdx,
            animationSpec = ExpressiveMotion.pillSlide(),
            label = "capsuleSlide",
        )

        // Sliding Elevated Indicator Pill
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(slotWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = if (accentIndicator) 5.dp else 3.dp,
                    shape = CircleShape,
                    spotColor = resolvedIndicatorBg.copy(alpha = 0.30f),
                )
                .clip(CircleShape)
                .background(resolvedIndicatorBg),
        )

        // Foreground Tab Labels & Icons
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val active = idx == selectedIdx
                val iconScale by animateFloatAsState(
                    targetValue = if (active) 1.06f else 0.94f,
                    animationSpec = ExpressiveMotion.keyRebound(),
                    label = "tabIconScale",
                )
                val ink by animateColorAsState(
                    targetValue = when {
                        !enabled -> p.inkMuted
                        active && accentIndicator -> Color.White
                        active -> p.pillActiveInk
                        else -> p.pillIdleInk
                    },
                    animationSpec = tween(140),
                    label = "tabInk",
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = active
                        }
                        .clip(CircleShape)
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (!active) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelect(item.id)
                                }
                            },
                        )
                        .padding(horizontal = if (compactTab) 4.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (item.icon != null && slotWidth >= 72.dp) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier
                                .size(if (compactTab) 14.dp else 16.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                        )
                        Spacer(Modifier.width(if (compactTab) 3.dp else 5.dp))
                    }
                    Text(
                        text = item.label,
                        color = ink,
                        fontSize = if (compactTab) 11.5.sp else 12.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.badgeCount > 0) {
                        Spacer(Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active && accentIndicator) Color.White.copy(alpha = 0.25f) else p.accentPrimary.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = item.badgeCount.toString(),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active && accentIndicator) Color.White else p.accentPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact circular icon button with strictly bounded circular ripple and gentle spring press feedback.
 * Avoids Material 3 IconButton's oversized unbounded ripple clipping awkwardly inside compact cards.
 */
@Composable
fun CompactCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 32.dp,
    iconSize: Dp = 17.dp,
    containerColor: Color = Color.Transparent,
    contentColor: Color = LocalExpressivePalette.current.inkSecondary,
    border: BorderStroke? = null,
    iconRotationDegrees: Float = 0f,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.90f else 1f,
        animationSpec = if (pressed) ExpressiveMotion.keyPress() else ExpressiveMotion.keyRebound(),
        label = "compactIconScale",
    )
    val resolvedBg by animateColorAsState(
        targetValue = containerColor,
        animationSpec = tween(140),
        label = "compactIconBg",
    )
    val resolvedTint by animateColorAsState(
        targetValue = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
        animationSpec = tween(140),
        label = "compactIconTint",
    )
    val animatedRotation by animateFloatAsState(
        targetValue = iconRotationDegrees,
        animationSpec = ExpressiveMotion.layoutSmooth(200),
        label = "compactIconRot",
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(resolvedBg)
            .then(if (border != null) Modifier.border(border, CircleShape) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = ripple(bounded = true, color = contentColor),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer { rotationZ = animatedRotation },
        )
    }
}

/**
 * Tactile Small Icon/Label Pill Toggle with spring scale and color transition.
 */
@Composable
fun TactileToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    activeColor: Color? = null,
    minHeight: Dp = 38.dp,
    horizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 6.dp,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = ExpressiveMotion.keyRebound(),
        label = "chipScale",
    )
    val accent = activeColor ?: p.accentPrimary
    val bg by animateColorAsState(
        targetValue = if (active) accent else p.pillTrack,
        animationSpec = ExpressiveMotion.snappy(),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (active) Color.White else p.inkSecondary,
        animationSpec = ExpressiveMotion.snappy(),
        label = "chipFg",
    )

    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(active)
            }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accent),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onClick()
                },
            )
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Thick M3 Expressive / Apple Control Center style Capsule Fader.
 * Smooth horizontal scrubbing anywhere on the bar with spring height expansion while grabbing.
 */
@Composable
fun ChunkyCapsuleFader(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: ((Float) -> Unit)? = null,
    enabled: Boolean = true,
    accentStart: Color? = null,
    accentEnd: Color? = null,
    restHeight: Dp = 44.dp,
    activeHeight: Dp = 50.dp,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingText: String? = null,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val startCol = accentStart ?: p.accentPrimary
    val endCol = accentEnd ?: p.accentSecondary

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinish by rememberUpdatedState(onValueChangeFinished)
    val latestEnabled by rememberUpdatedState(enabled)

    val displayed = if (dragging) dragFraction else value.coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(
        targetValue = displayed,
        animationSpec = if (dragging) snap() else spring(stiffness = 700f),
        label = "faderFill",
    )
    val barHeight by animateDpAsState(
        targetValue = if (dragging) activeHeight else restHeight,
        animationSpec = ExpressiveMotion.morph(),
        label = "faderHeight",
    )

    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(displayed, 0f..1f)
                if (trailingText != null) contentDescription = trailingText
            }
            .clip(shape)
            .background(p.deckRecessed)
            .border(1.dp, if (dragging) startCol.copy(alpha = 0.55f) else p.deckBorder, shape)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (!latestEnabled || size.width <= 0) return@detectTapGestures
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    latestOnChange(frac)
                    latestOnFinish?.invoke(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!latestEnabled || size.width <= 0) return@detectHorizontalDragGestures
                        dragging = true
                        val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        dragFraction = frac
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        latestOnChange(frac)
                    },
                    onDragEnd = {
                        if (dragging) {
                            dragging = false
                            latestOnFinish?.invoke(dragFraction)
                        }
                    },
                    onDragCancel = {
                        dragging = false
                    },
                    onHorizontalDrag = { change, _ ->
                        if (!latestEnabled || size.width <= 0) return@detectHorizontalDragGestures
                        change.consume()
                        val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        if (abs(frac - dragFraction) >= 0.004f) {
                            if ((frac == 0f && dragFraction > 0f) || (frac == 1f && dragFraction < 1f)) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            }
                            dragFraction = frac
                            latestOnChange(frac)
                        }
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Liquid gradient fill drawn strictly in draw phase
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val fillW = (size.width * animatedFill).coerceAtLeast(0f)
                    if (fillW > 1f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    startCol.copy(alpha = if (enabled) 0.90f else 0.35f),
                                    endCol.copy(alpha = if (enabled) 0.90f else 0.35f),
                                ),
                                endX = maxOf(fillW, size.width * 0.3f),
                            ),
                            size = Size(fillW, size.height),
                            cornerRadius = CornerRadius(15.dp.toPx(), 15.dp.toPx()),
                        )
                        // Subtle bright thumb pill inside right edge of fill — strictly cleared away from leading & trailing text!
                        val safeLeftClearPx = if (leadingContent != null) 88.dp.toPx() else 18.dp.toPx()
                        val safeRightClearPx = if (trailingText != null) (size.width - 54.dp.toPx()) else size.width
                        if (fillW > safeLeftClearPx && fillW < safeRightClearPx) {
                            val pillW = 3.dp.toPx()
                            val pillH = size.height * 0.42f
                            drawRoundRect(
                                color = Color.White.copy(alpha = if (dragging) 0.95f else 0.65f),
                                topLeft = Offset(fillW - 9.dp.toPx(), (size.height - pillH) / 2f),
                                size = Size(pillW, pillH),
                                cornerRadius = CornerRadius(pillW / 2f, pillW / 2f),
                            )
                        }
                    }
                },
        )

        // Seamless dual-layer foreground labels (no inner boxes):
        // Base layer renders in inkPrimary over the recessed track; clipped top layer renders pure White strictly over the gradient fill.
        FaderLabelsLayer(
            contentColor = p.inkPrimary,
            leadingContent = leadingContent,
            trailingText = trailingText,
        )
        if (animatedFill > 0.005f) {
            FaderLabelsLayer(
                contentColor = Color.White,
                leadingContent = leadingContent,
                trailingText = trailingText,
                modifier = Modifier.drawWithContent {
                    val fillW = (size.width * animatedFill).coerceIn(0f, size.width)
                    if (fillW > 0.5f) {
                        clipRect(left = 0f, top = 0f, right = fillW, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun FaderLabelsLayer(
    contentColor: Color,
    leadingContent: (@Composable RowScope.() -> Unit)?,
    trailingText: String?,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = { leadingContent?.invoke(this) },
            )
            if (trailingText != null) {
                Text(
                    text = trailingText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = contentColor,
                )
            }
        }
    }
}

/**
 * Live 4-bar equalizer indicator — only ticks when actively playing (0 CPU when paused).
 */
@Composable
fun LiveEqualizerBars(
    playing: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    if (!playing || reducedMotion) {
        Canvas(modifier = modifier) {
            val count = 4
            val gap = size.width * 0.12f
            val barW = (size.width - gap * (count - 1)) / count
            val staticHeights = floatArrayOf(0.42f, 0.86f, 0.62f, 0.74f)
            for (i in 0 until count) {
                val h = size.height * if (playing) staticHeights[i % staticHeights.size] else 0.28f
                drawRoundRect(
                    color = if (playing) color else color.copy(alpha = 0.45f),
                    topLeft = Offset(i * (barW + gap), size.height - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
        return
    }
    val inf = rememberInfiniteTransition(label = "eq")
    val phaseState = inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "eqPhase",
    )
    Canvas(modifier = modifier) {
        val ph = phaseState.value
        val count = 4
        val gap = size.width * 0.12f
        val barW = (size.width - gap * (count - 1)) / count
        for (i in 0 until count) {
            val frac = 0.25f + 0.72f * (0.5f + 0.5f * sin(ph * (1.1f + i * 0.28f) + i * 1.4f))
            val h = (size.height * frac).coerceAtLeast(barW)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barW + gap), size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}

/**
 * Hero Studio Voice Dock:
 * - Portrait (`compact = true`): Unified Voice Studio capsule with engine status + Enter/Draft toggles
 *   above the morphing PTT bar + Lock & IME 3D keycaps.
 * - Landscape (`compact = false`): Tall glowing Studio Voice Pillar + Enter/Draft toggles + Lock & IME below.
 * - Uses `pointerInput(Unit)` + `rememberUpdatedState` so pressing PTT NEVER cancels mid-gesture on state transitions!
 * - Zero idle infinite animation ticks when VoiceUiState == IDLE.
 */
@Composable
fun StudioVoiceDock(
    voiceState: VoiceUiState,
    amplitude: Float,
    engineLabel: String,
    compact: Boolean,
    autoEnter: Boolean,
    draftMode: Boolean,
    onToggleAutoEnter: () -> Unit,
    onToggleDraftMode: () -> Unit,
    onPttDown: () -> Unit,
    onPttUp: () -> Unit,
    onToggleLockRecord: () -> Unit,
    onCancel: () -> Unit,
    onOpenIme: () -> Unit,
    modifier: Modifier = Modifier,
    showControls: Boolean = true,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val isListening = voiceState == VoiceUiState.LISTENING_PTT || voiceState == VoiceUiState.LISTENING_LOCKED
    val isRecognizing = voiceState == VoiceUiState.RECOGNIZING

    var fingerHeld by remember { mutableStateOf(false) }
    val latestState by rememberUpdatedState(voiceState)
    val latestPttDown by rememberUpdatedState(onPttDown)
    val latestPttUp by rememberUpdatedState(onPttUp)
    val latestToggleLock by rememberUpdatedState(onToggleLockRecord)
    val latestCancel by rememberUpdatedState(onCancel)

    val scale by animateFloatAsState(
        targetValue = if (fingerHeld || isListening) 0.965f else 1f,
        animationSpec = ExpressiveMotion.keyRebound(),
        label = "voiceScale",
    )
    val gradStart by animateColorAsState(
        targetValue = when {
            isListening -> p.voiceRecStart
            isRecognizing -> p.voiceBusyStart
            else -> p.voiceIdleStart
        },
        animationSpec = ExpressiveMotion.morph(),
        label = "voiceG1",
    )
    val gradEnd by animateColorAsState(
        targetValue = when {
            isListening -> p.voiceRecEnd
            isRecognizing -> p.voiceBusyEnd
            else -> p.voiceIdleEnd
        },
        animationSpec = ExpressiveMotion.morph(),
        label = "voiceG2",
    )
    val corner by animateDpAsState(
        targetValue = if (isListening) 18.dp else if (compact) 22.dp else 28.dp,
        animationSpec = ExpressiveMotion.morph(),
        label = "voiceCorner",
    )
    val shape = RoundedCornerShape(corner)

    val pttGestureModifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val stateAtDown = latestState
            if (stateAtDown == VoiceUiState.RECOGNIZING) {
                waitForUpOrCancellation()
                return@awaitEachGesture
            }
            fingerHeld = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (stateAtDown == VoiceUiState.LISTENING_LOCKED) {
                val up = waitForUpOrCancellation()
                fingerHeld = false
                if (up != null) latestToggleLock()
            } else {
                latestPttDown()
                val up = waitForUpOrCancellation()
                fingerHeld = false
                if (up != null) latestPttUp() else latestCancel()
            }
        }
    }

    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

    if (compact) {
        // Unified Portrait / Compact Voice Studio Card: fills card height symmetrically (zero dead bottom void!)
        StudioDeckPanel(
            modifier = modifier,
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val showHeaderRow = showControls && maxHeight >= 78.dp
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showHeaderRow) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isListening) p.voiceRecStart else p.accentPrimary),
                            )
                            Text(
                                text = engineLabel,
                                color = p.inkSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = tightStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TactileToggleChip(
                                label = "回车",
                                icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                                active = autoEnter,
                                minHeight = 34.dp,
                                horizontalPadding = 10.dp,
                                verticalPadding = 5.dp,
                                onClick = onToggleAutoEnter,
                            )
                            TactileToggleChip(
                                label = "草稿",
                                icon = Icons.Rounded.EditNote,
                                active = draftMode,
                                activeColor = p.accentSecondary,
                                minHeight = 34.dp,
                                horizontalPadding = 10.dp,
                                verticalPadding = 5.dp,
                                onClick = onToggleDraftMode,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val compactPttLabel = when (voiceState) {
                            VoiceUiState.LISTENING_PTT -> "松手识别上屏"
                            VoiceUiState.LISTENING_LOCKED -> "长录中 · 点击结束"
                            VoiceUiState.RECOGNIZING -> "高速识别中..."
                            else -> "按住说话"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    role = Role.Button
                                    contentDescription = compactPttLabel
                                    stateDescription = engineLabel
                                }
                                .graphicsLayer { scaleX = scale; scaleY = scale }
                                .shadow(
                                    elevation = if (isListening) 14.dp else 6.dp,
                                    shape = shape,
                                    spotColor = gradStart.copy(alpha = 0.42f),
                                )
                                .clip(shape)
                                .background(Brush.linearGradient(listOf(gradStart, gradEnd)))
                                .then(pttGestureModifier)
                                .padding(horizontal = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    Text(
                                        text = compactPttLabel,
                                        color = Color.White,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = tightStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                IsolatedWaveformCanvas(
                                    active = isListening || isRecognizing,
                                    amplitude = if (isRecognizing) 0.38f else amplitude,
                                    barCount = 9,
                                    modifier = Modifier
                                        .width(56.dp)
                                        .height(22.dp),
                                )
                            }
                        }

                        if (showControls) {
                            // Continuous Hands-Free Record 3D Keycap
                            MiniTactileKey(
                                label = "",
                                icon = if (voiceState == VoiceUiState.LISTENING_LOCKED) Icons.Rounded.Stop else Icons.Rounded.RadioButtonChecked,
                                contentDescription = if (voiceState == VoiceUiState.LISTENING_LOCKED) "结束连续录音" else "开始连续录音",
                                active = voiceState == VoiceUiState.LISTENING_LOCKED,
                                accent = p.accentDanger,
                                minHeight = 44.dp,
                                modifier = Modifier.width(50.dp).fillMaxHeight(),
                                onClick = onToggleLockRecord,
                            )

                            // Phone IME Direct Input 3D Keycap
                            MiniTactileKey(
                                label = "",
                                icon = Icons.Rounded.Keyboard,
                                contentDescription = "手机输入法直输",
                                active = false,
                                accent = p.accentSecondary,
                                minHeight = 44.dp,
                                modifier = Modifier.width(50.dp).fillMaxHeight(),
                                onClick = onOpenIme,
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Tall Studio Voice Pillar inside a consistent StudioDeckPanel with uniform 2x2 tactile action buttons
        StudioDeckPanel(
            modifier = modifier,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(10.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val tightPillar = maxHeight < 225.dp
                val btnHeight = if (tightPillar) 34.dp else 40.dp
                val rowGap = if (tightPillar) 6.dp else 7.dp

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(rowGap),
                ) {
                    val tallPttLabel = when (voiceState) {
                        VoiceUiState.LISTENING_PTT -> "正在聆听..."
                        VoiceUiState.LISTENING_LOCKED -> "连续录音中"
                        VoiceUiState.RECOGNIZING -> "识别上屏中..."
                        else -> "按住说话"
                    }
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .semantics {
                                role = Role.Button
                                contentDescription = tallPttLabel
                                stateDescription = engineLabel
                            }
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .shadow(
                                elevation = if (isListening) 16.dp else 8.dp,
                                shape = shape,
                                spotColor = gradStart.copy(alpha = 0.40f),
                            )
                            .clip(shape)
                            .background(Brush.linearGradient(listOf(gradStart, gradEnd)))
                            .then(pttGestureModifier)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val pttH = maxHeight
                        val ultraTight = pttH < 105.dp
                        val mediumTight = !ultraTight && pttH < 152.dp

                        if (isListening) {
                            VoiceSonarRings(modifier = Modifier.fillMaxSize())
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(
                                if (ultraTight) 4.dp else if (mediumTight) 6.dp else 9.dp,
                                Alignment.CenterVertically,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (ultraTight) 32.dp else if (mediumTight) 40.dp else 48.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                                    contentDescription = "按住说话",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (ultraTight) 18.dp else if (mediumTight) 22.dp else 26.dp),
                                )
                            }
                            Text(
                                text = when (voiceState) {
                                    VoiceUiState.LISTENING_PTT -> "正在聆听..."
                                    VoiceUiState.LISTENING_LOCKED -> "连续录音中"
                                    VoiceUiState.RECOGNIZING -> "识别上屏中..."
                                    else -> "按住说话"
                                },
                                color = Color.White,
                                fontSize = if (ultraTight) 13.sp else 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = tightStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IsolatedWaveformCanvas(
                                active = isListening || isRecognizing,
                                amplitude = if (isRecognizing) 0.38f else amplitude,
                                barCount = if (ultraTight) 9 else 13,
                                modifier = Modifier
                                    .fillMaxWidth(0.84f)
                                    .height(if (ultraTight) 14.dp else if (mediumTight) 20.dp else 28.dp),
                            )
                            if (!ultraTight) {
                                Text(
                                    text = when (voiceState) {
                                        VoiceUiState.LISTENING_PTT -> "松手自动上屏"
                                        VoiceUiState.LISTENING_LOCKED -> "轻点结束录音"
                                        else -> engineLabel
                                    },
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = 10.5.sp,
                                    lineHeight = 13.sp,
                                    style = tightStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (showControls) {
                        // Uniform 2x2 Tactile Keycap Rows: identical height, elevation, and crisp alignment
                        Row(
                            modifier = Modifier.fillMaxWidth().height(btnHeight),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            MiniTactileKey(
                                label = "回车",
                                icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                                active = autoEnter,
                                accent = p.accentPrimary,
                                minHeight = btnHeight,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = onToggleAutoEnter,
                            )
                            MiniTactileKey(
                                label = "草稿",
                                icon = Icons.Rounded.EditNote,
                                active = draftMode,
                                accent = p.accentSecondary,
                                minHeight = btnHeight,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = onToggleDraftMode,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().height(btnHeight),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            MiniTactileKey(
                                label = if (voiceState == VoiceUiState.LISTENING_LOCKED) "结束" else "长录",
                                icon = if (voiceState == VoiceUiState.LISTENING_LOCKED) Icons.Rounded.Stop else Icons.Rounded.RadioButtonChecked,
                                active = voiceState == VoiceUiState.LISTENING_LOCKED,
                                accent = p.accentDanger,
                                minHeight = btnHeight,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = onToggleLockRecord,
                            )
                            MiniTactileKey(
                                label = "输入法",
                                icon = Icons.Rounded.Keyboard,
                                accent = p.accentSecondary,
                                minHeight = btnHeight,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = onOpenIme,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceSonarRings(modifier: Modifier = Modifier) {
    if (LocalReducedMotion.current) return
    val inf = rememberInfiniteTransition(label = "sonar")
    val ring1 = inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing)),
        label = "r1",
    )
    val ring2 = inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, delayMillis = 550, easing = FastOutSlowInEasing)),
        label = "r2",
    )
    Canvas(modifier = modifier) {
        val maxR = minOf(size.width, size.height) * 0.56f
        val center = Offset(size.width / 2f, size.height / 2f)
        for (p in listOf(ring1.value, ring2.value)) {
            drawCircle(
                color = Color.White.copy(alpha = (1f - p) * 0.28f),
                radius = maxR * (0.28f + 0.72f * p),
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun IsolatedWaveformCanvas(
    active: Boolean,
    amplitude: Float,
    barCount: Int,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    if (!active || reducedMotion) {
        // Static resting or reduced-motion waveform bars (0 animation frames!)
        Canvas(modifier = modifier) {
            val gap = size.width / (barCount * 2f)
            val barW = (size.width - gap * (barCount - 1)) / barCount
            val midY = size.height / 2f
            val scaleFactor = if (active) (0.35f + amplitude.coerceIn(0f, 1f) * 0.55f) else 0.24f
            for (i in 0 until barCount) {
                val norm = (i.toFloat() / (barCount - 1).coerceAtLeast(1)) * 2f - 1f
                val bell = 1f - norm * norm * 0.65f
                val h = (size.height * scaleFactor * bell).coerceAtLeast(barW)
                drawRoundRect(
                    color = Color.White.copy(alpha = if (active) 0.88f else 0.52f),
                    topLeft = Offset(i * (barW + gap), midY - h / 2f),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
        return
    }

    val inf = rememberInfiniteTransition(label = "voiceWave")
    val phaseState = inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(820, easing = LinearEasing)),
        label = "voicePhase",
    )
    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 700f),
        label = "smoothAmp",
    )
    Canvas(modifier = modifier) {
        val ph = phaseState.value
        val gap = size.width / (barCount * 2f)
        val barW = (size.width - gap * (barCount - 1)) / barCount
        val midY = size.height / 2f
        val baseAmp = (0.28f + smoothAmp * 0.72f).coerceIn(0.28f, 1f)
        for (i in 0 until barCount) {
            val norm = (i.toFloat() / (barCount - 1).coerceAtLeast(1)) * 2f - 1f
            val bell = 1f - norm * norm * 0.52f
            val wave = (0.48f + 0.52f * sin(ph * 1.6f + i * 0.82f)).coerceIn(0.18f, 1f)
            val barH = (size.height * baseAmp * bell * wave).coerceIn(barW, size.height)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.94f),
                topLeft = Offset(i * (barW + gap), midY - barH / 2f),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}

fun formatSeconds(sec: Double?): String {
    if (sec == null || !sec.isFinite()) return "--:--"
    val total = sec.toInt().coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

/**
 * Pure-Black AMOLED Burn-In Protection Standby Overlay (ONLY shown after idle timeout or manual trigger).
 */
@Composable
fun OledStandbyOverlay(
    connected: Boolean,
    serverName: String,
    onWake: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    var timeText by remember { mutableStateOf("") }
    var shiftX by remember { mutableFloatStateOf(0f) }
    var shiftY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        var step = 0
        while (true) {
            timeText = fmt.format(Date())
            val angle = step * 0.9f
            shiftX = sin(angle) * 28f
            shiftY = sin(angle * 0.7f) * 22f
            step++
            delay(30_000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .semantics {
                role = Role.Button
                contentDescription = "待机中，轻触唤醒"
            }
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
                color = p.standbyClockInk,
                fontSize = 68.sp,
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
                        .background(
                            if (connected) Color(0xFF22C55E).copy(alpha = 0.75f)
                            else Color(0xFFEF4444).copy(alpha = 0.75f),
                        ),
                )
                Text(
                    text = if (connected) "$serverName · 轻触唤醒" else "等待重新连接...",
                    color = p.standbySubInk,
                    fontSize = 12.5.sp,
                )
            }
        }
    }
}
