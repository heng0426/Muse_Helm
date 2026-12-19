package com.musehelm.app.ui.components

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.ui.theme.ExpressiveMotion
import com.musehelm.app.ui.theme.LocalExpressivePalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private class TrackpadTimers {
    var pendingTapJob: Job? = null
    var holdDragJob: Job? = null
    var doubleClickJob: Job? = null
}

/**
 * Draw-phase only mutable visual state so 120Hz/240Hz finger tracking triggers ZERO recompositions.
 */
private class TrackpadVisualState {
    var finger1Id: Long = -1L
    var finger2Id: Long = -1L
    var activeFinger: Offset? = null
    var secondFinger: Offset? = null
    var lastTapPos: Offset? = null
    var lastTapTimeMs: Long = 0L
    val trail1 = ArrayDeque<Offset>(16)
    val trail2 = ArrayDeque<Offset>(16)
    var drawTick by mutableLongStateOf(0L)

    fun updateFingers(
        id1: Long,
        pos1: Offset,
        id2: Long = -1L,
        pos2: Offset? = null,
    ) {
        if (pos2 == null) {
            // Preserve the remaining finger's trail cleanly if the first finger lifted first
            if (id1 == finger2Id && finger2Id != -1L) {
                finger1Id = finger2Id
                finger2Id = -1L
                trail1.clear()
                trail1.addAll(trail2)
                trail2.clear()
            } else if (id1 != finger1Id) {
                finger1Id = id1
                trail1.clear()
            }
            finger2Id = -1L
            secondFinger = null
            trail2.clear()
            activeFinger = pos1
            appendTrail(trail1, pos1)
        } else {
            val swapped = (finger1Id != -1L && id2 == finger1Id) || (finger2Id != -1L && id1 == finger2Id)
            val p1Id = if (swapped) id2 else id1
            val p1Pos = if (swapped) pos2 else pos1
            val p2Id = if (swapped) id1 else id2
            val p2Pos = if (swapped) pos1 else pos2

            if (p1Id != finger1Id) {
                finger1Id = p1Id
                trail1.clear()
            }
            if (p2Id != finger2Id) {
                finger2Id = p2Id
                trail2.clear()
            }
            activeFinger = p1Pos
            secondFinger = p2Pos
            appendTrail(trail1, p1Pos)
            appendTrail(trail2, p2Pos)
        }
        drawTick++
    }

    private fun appendTrail(queue: ArrayDeque<Offset>, pos: Offset) {
        if (queue.isNotEmpty()) {
            val last = queue.last()
            val dx = pos.x - last.x
            val dy = pos.y - last.y
            if (dx * dx + dy * dy < 1.5f) return
        }
        if (queue.size >= 14) queue.removeFirst()
        queue.addLast(pos)
    }

    fun clearFinger() {
        finger1Id = -1L
        finger2Id = -1L
        activeFinger = null
        secondFinger = null
        trail1.clear()
        trail2.clear()
        drawTick++
    }

    fun flashTap(pos: Offset) {
        lastTapPos = pos
        lastTapTimeMs = SystemClock.uptimeMillis()
        drawTick++
    }
}

/**
 * High-Precision 120Hz Magnetic Dot-Grid Trackpad:
 * - Single raw `awaitPointerEventScope` with ZERO touchSlop deadzone.
 * - Sub-pixel floating-point residual accumulator + natural macOS-style velocity acceleration curve.
 * - Frame-coalesced (~7ms / 120Hz) binary transport with zero GC churn.
 * - Multi-touch gestures:
 *     * 1-finger move: pixel-accurate mouse (Mouse mode) or caret step (Cursor mode)
 *     * 1-finger tap: Left click (Mouse mode)
 *     * 2-finger tap: Right click (Mouse mode)
 *     * 2-finger vertical drag: Silky smooth high-resolution scrolling in BOTH modes!
 *     * Double-tap & hold drag: Left-button drag-to-select / window drag (Mouse mode)!
 * - Reactive magnetic dot-grid & luminous comet trail rendered purely in Canvas draw phase.
 */
@Composable
fun MagneticTrackpad(
    stepPx: Float,
    mouseSpeed: Float,
    mouseMode: Boolean,
    shiftLocked: Boolean,
    onToggleMouse: (Boolean) -> Unit,
    onToggleShift: () -> Unit,
    onCursorStep: (dir: String, word: Boolean, select: Boolean) -> Unit,
    onCursorKey: (key: String) -> Unit,
    onMouseMove: (dx: Int, dy: Int) -> Unit,
    onMouseClick: (button: String, action: String) -> Unit,
    onMouseScroll: (dy: Int) -> Unit,
    onMouseScrollSmooth: (wheelDelta: Int) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
    showExtendedKeys: Boolean = true,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val density = LocalDensity.current.density
    val visual = remember { TrackpadVisualState() }
    val coroutineScope = rememberCoroutineScope()
    val tapDragMachine = remember { TrackpadTapDragMachine() }
    val timers = remember { TrackpadTimers() }

    var isDragLocked by remember { mutableStateOf(false) }
    var isLeftButtonHeld by remember { mutableStateOf(false) }
    var isTwoFingerScrolling by remember { mutableStateOf(false) }

    // Always read freshest callbacks/settings inside long-lived pointerInput(Unit)
    val latestMouseMode by rememberUpdatedState(mouseMode)
    val latestShiftLocked by rememberUpdatedState(shiftLocked)
    val latestStepPx by rememberUpdatedState(stepPx)
    val latestMouseSpeed by rememberUpdatedState(mouseSpeed)
    val latestCursorStep by rememberUpdatedState(onCursorStep)
    val latestMouseMove by rememberUpdatedState(onMouseMove)
    val latestMouseClick by rememberUpdatedState(onMouseClick)
    val latestScrollSmooth by rememberUpdatedState(onMouseScrollSmooth)
    val latestInteraction by rememberUpdatedState(onInteraction)
    val latestLeftButtonHeld by rememberUpdatedState(isLeftButtonHeld)

    fun executeTapDragActions(actions: List<TapDragAction>) {
        for (action in actions) {
            when (action) {
                TapDragAction.SendLeftClick -> {
                    latestMouseClick("left", "click")
                }
                TapDragAction.SendLeftDoubleClick -> {
                    timers.doubleClickJob?.cancel()
                    latestMouseClick("left", "click")
                    timers.doubleClickJob = coroutineScope.launch {
                        delay(TrackpadTapDragConfig.DOUBLE_CLICK_GAP_MS)
                        if (latestMouseMode && !latestLeftButtonHeld) {
                            latestMouseClick("left", "click")
                        }
                    }
                }
                TapDragAction.SendLeftDown -> {
                    isDragLocked = true
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    latestMouseClick("left", "down")
                }
                TapDragAction.SendLeftUp -> {
                    isDragLocked = false
                    latestMouseClick("left", "up")
                }
                is TapDragAction.SchedulePendingTapTimeout -> {
                    timers.pendingTapJob?.cancel()
                    timers.pendingTapJob = coroutineScope.launch {
                        delay(action.delayMs)
                        executeTapDragActions(
                            tapDragMachine.onPendingTapTimeout(
                                mouseMode = latestMouseMode,
                                externalLeftHeld = latestLeftButtonHeld,
                            ),
                        )
                    }
                }
                TapDragAction.CancelPendingTapTimeout -> {
                    timers.pendingTapJob?.cancel()
                    timers.pendingTapJob = null
                }
                is TapDragAction.ScheduleHoldDragTimeout -> {
                    timers.holdDragJob?.cancel()
                    timers.holdDragJob = coroutineScope.launch {
                        delay(action.delayMs)
                        executeTapDragActions(
                            tapDragMachine.onHoldDragTimeout(
                                mouseMode = latestMouseMode,
                                externalLeftHeld = latestLeftButtonHeld,
                            ),
                        )
                    }
                }
                TapDragAction.CancelHoldDragTimeout -> {
                    timers.holdDragJob?.cancel()
                    timers.holdDragJob = null
                }
            }
        }
    }

    LaunchedEffect(mouseMode) {
        if (!mouseMode) {
            timers.doubleClickJob?.cancel()
            executeTapDragActions(tapDragMachine.onModeDisabled(flushPendingTap = false))
            if (isLeftButtonHeld) {
                isLeftButtonHeld = false
                latestMouseClick("left", "up")
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            timers.doubleClickJob?.cancel()
            executeTapDragActions(tapDragMachine.onModeDisabled(flushPendingTap = false))
            if (isLeftButtonHeld) {
                isLeftButtonHeld = false
                latestMouseClick("left", "up")
            }
        }
    }

    StudioDeckPanel(
        modifier = modifier,
        cornerRadius = 26.dp,
        contentPadding = PaddingValues(12.dp),
    ) {
        // Header: Sliding Cursor <-> Mouse Mode Switcher + Shift / Middle-Click toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SlidingCapsuleBar(
                items = listOf(
                    CapsuleTabItem("cursor", "文字光标", Icons.Rounded.TextFields),
                    CapsuleTabItem("mouse", "顺滑鼠标", Icons.Rounded.Mouse),
                ),
                selectedId = if (mouseMode) "mouse" else "cursor",
                onSelect = { id -> onToggleMouse(id == "mouse") },
                height = 40.dp,
                accentIndicator = true,
                indicatorColor = if (mouseMode) p.accentCoral else p.accentPrimary,
                modifier = Modifier.weight(1f),
            )

            if (!mouseMode) {
                TactileToggleChip(
                    label = "Shift",
                    icon = Icons.Rounded.SelectAll,
                    active = shiftLocked,
                    activeColor = p.accentSecondary,
                    onClick = onToggleShift,
                )
            } else {
                TactileToggleChip(
                    label = "中键",
                    icon = Icons.Rounded.RadioButtonChecked,
                    active = false,
                    activeColor = p.accentCoral,
                    onClick = { onMouseClick("middle", "click") },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Giant Magnetic Dot-Grid Touch Surface
        val padShape = RoundedCornerShape(22.dp)
        val isActiveLeftDrag = isDragLocked || isLeftButtonHeld
        val borderCol by animateColorAsState(
            targetValue = when {
                isActiveLeftDrag -> p.accentMint
                mouseMode -> p.padGlowMouse.copy(alpha = 0.55f)
                else -> p.padGlowCursor.copy(alpha = 0.42f)
            },
            animationSpec = ExpressiveMotion.snappy(),
            label = "padBorderColor",
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(padShape)
                .background(p.padSurface)
                .border(1.5.dp, borderCol, padShape)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            firstDown.consume()
                            latestInteraction()

                            val downTimeMs = SystemClock.uptimeMillis()
                            val startPos = firstDown.position
                            var maxPointers = 1
                            var totalTravel = 0f

                            // Engage delayed double-tap / drag state machine cleanly
                            executeTapDragActions(
                                tapDragMachine.onPrimaryDown(
                                    x = startPos.x,
                                    y = startPos.y,
                                    density = density,
                                    mouseMode = latestMouseMode,
                                    externalLeftHeld = latestLeftButtonHeld,
                                ),
                            )
                            var gestureHadDragOrCandidate = tapDragMachine.isCandidate || tapDragMachine.isDragging

                            var remX = 0f
                            var remY = 0f
                            var cursorAccX = 0f
                            var cursorAccY = 0f
                            var scrollAccY = 0f
                            var pendingSendX = 0
                            var pendingSendY = 0
                            var lastFlushMs = downTimeMs
                            var lastScrollTickMs = downTimeMs
                            var prevTwoFingerCenterY = 0f
                            var twoFingerActive = false

                            visual.updateFingers(firstDown.id.value, startPos)

                            try {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    val pressedChanges = ev.changes.filter { it.pressed }
                                    val now = SystemClock.uptimeMillis()

                                    if (pressedChanges.isEmpty()) {
                                        // Flush any remaining mouse delta immediately on finger lift
                                        if (pendingSendX != 0 || pendingSendY != 0) {
                                            latestMouseMove(pendingSendX, pendingSendY)
                                            pendingSendX = 0
                                            pendingSendY = 0
                                        }
                                        val elapsed = now - downTimeMs
                                        if (
                                            latestMouseMode &&
                                            !latestLeftButtonHeld &&
                                            !gestureHadDragOrCandidate &&
                                            maxPointers >= 2 &&
                                            elapsed < TrackpadTapDragConfig.TAP_MAX_DURATION_MS &&
                                            totalTravel < TrackpadTapDragConfig.TAP_MAX_TRAVEL_DP * density
                                        ) {
                                            visual.flashTap(startPos)
                                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                            latestMouseClick("right", "click")
                                        } else {
                                            val upActions = tapDragMachine.onAllPointersUp(
                                                x = startPos.x,
                                                y = startPos.y,
                                                elapsedMs = elapsed,
                                                totalTravelPx = totalTravel,
                                                maxPointers = maxPointers,
                                                density = density,
                                                mouseMode = latestMouseMode,
                                                externalLeftHeld = latestLeftButtonHeld,
                                            )
                                            if (upActions.any { it is TapDragAction.SchedulePendingTapTimeout || it is TapDragAction.SendLeftDoubleClick }) {
                                                visual.flashTap(startPos)
                                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            }
                                            executeTapDragActions(upActions)
                                        }
                                        if (twoFingerActive) {
                                            isTwoFingerScrolling = false
                                        }
                                        visual.clearFinger()
                                        break
                                    }

                                    maxPointers = maxOf(maxPointers, pressedChanges.size)
                                    latestInteraction()

                                    if (pressedChanges.size >= 2) {
                                        // Release any active drag/candidate before entering two-finger scroll
                                        executeTapDragActions(
                                            tapDragMachine.onMultiTouchStarted(
                                                mouseMode = latestMouseMode,
                                                externalLeftHeld = latestLeftButtonHeld,
                                            ),
                                        )
                                        // Two-finger smooth scroll (works in BOTH Mouse & Cursor modes!)
                                        val p0 = pressedChanges[0].position
                                        val p1 = pressedChanges[1].position
                                        pressedChanges.forEach { it.consume() }
                                        val centerY = (p0.y + p1.y) * 0.5f
                                        if (!twoFingerActive) {
                                            twoFingerActive = true
                                            isTwoFingerScrolling = true
                                            prevTwoFingerCenterY = centerY
                                            scrollAccY = 0f
                                        } else {
                                            val dy = centerY - prevTwoFingerCenterY
                                            prevTwoFingerCenterY = centerY
                                            totalTravel += abs(dy)
                                            // Natural scroll direction: swipe fingers up -> scroll page down (negative wheel)
                                            scrollAccY += (-dy / density) * 4.4f
                                            val wheel = scrollAccY.roundToInt()
                                            if (abs(wheel) >= 12) {
                                                scrollAccY -= wheel
                                                latestScrollSmooth(wheel)
                                                if (now - lastScrollTickMs >= 65L) {
                                                    lastScrollTickMs = now
                                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                }
                                            }
                                        }
                                        visual.updateFingers(
                                            pressedChanges[0].id.value,
                                            p0,
                                            pressedChanges[1].id.value,
                                            p1,
                                        )
                                    } else {
                                        if (twoFingerActive) {
                                            twoFingerActive = false
                                            isTwoFingerScrolling = false
                                            remX = 0f
                                            remY = 0f
                                        }
                                        val primary = pressedChanges[0]
                                        // Read exact raw displacement BEFORE consuming the pointer change!
                                        val delta = primary.position - primary.previousPosition
                                        primary.consume()
                                        val dist = hypot(delta.x, delta.y)
                                        totalTravel += dist
                                        visual.updateFingers(primary.id.value, primary.position)

                                        if (dist > 0.01f) {
                                            if (latestMouseMode) {
                                                val wasCandidate = tapDragMachine.isCandidate
                                                executeTapDragActions(
                                                    tapDragMachine.onPrimaryMove(
                                                        x = primary.position.x,
                                                        y = primary.position.y,
                                                        density = density,
                                                        mouseMode = true,
                                                        externalLeftHeld = latestLeftButtonHeld,
                                                    ),
                                                )
                                                val nowDragging = tapDragMachine.isDragging
                                                val stillCandidate = tapDragMachine.isCandidate
                                                if (nowDragging || stillCandidate) {
                                                    gestureHadDragOrCandidate = true
                                                }

                                                // Hold cursor still while deciding double-click vs drag so left-down lands accurately
                                                if (!stillCandidate) {
                                                    val moveDelta = if (wasCandidate && nowDragging) {
                                                        primary.position - startPos
                                                    } else {
                                                        delta
                                                    }
                                                    val moveDist = hypot(moveDelta.x, moveDelta.y)
                                                    if (moveDist > 0.01f && (totalTravel >= 3f * density || nowDragging || latestLeftButtonHeld)) {
                                                        val speedDp = moveDist / density
                                                        val accel = when {
                                                            speedDp < 1.1f -> 0.82f
                                                            speedDp < 5.5f -> 0.82f + (speedDp - 1.1f) * 0.25f
                                                            else -> (1.92f + (speedDp - 5.5f) * 0.14f).coerceAtMost(3.2f)
                                                        }
                                                        val gain = (latestMouseSpeed * accel * 1.45f) / density
                                                        remX += moveDelta.x * gain
                                                        remY += moveDelta.y * gain
                                                        val ix = remX.toInt()
                                                        val iy = remY.toInt()
                                                        if (ix != 0 || iy != 0) {
                                                            remX -= ix
                                                            remY -= iy
                                                            pendingSendX += ix
                                                            pendingSendY += iy
                                                        }
                                                        // Coalesce to 120Hz (~7ms) to prevent Wi-Fi/TCP micro-stutter
                                                        if ((pendingSendX != 0 || pendingSendY != 0) && (now - lastFlushMs >= 7L)) {
                                                            latestMouseMove(pendingSendX, pendingSendY)
                                                            pendingSendX = 0
                                                            pendingSendY = 0
                                                            lastFlushMs = now
                                                        }
                                                    }
                                                }
                                            } else {
                                                // Precision Caret Stepping Mode
                                                val curStep = latestStepPx
                                                cursorAccX += delta.x
                                                cursorAccY += delta.y
                                                val fastWord = abs(delta.x) > curStep * 1.65f
                                                while (abs(cursorAccX) >= curStep) {
                                                    val dir = if (cursorAccX > 0f) "right" else "left"
                                                    latestCursorStep(dir, fastWord, latestShiftLocked)
                                                    cursorAccX -= if (cursorAccX > 0f) curStep else -curStep
                                                }
                                                val rowStep = curStep * 1.32f
                                                while (abs(cursorAccY) >= rowStep) {
                                                    val dir = if (cursorAccY > 0f) "down" else "up"
                                                    latestCursorStep(dir, false, latestShiftLocked)
                                                    cursorAccY -= if (cursorAccY > 0f) rowStep else -rowStep
                                                }
                                            }
                                        }
                                    }
                                }
                            } finally {
                                if (tapDragMachine.isDragging || tapDragMachine.isCandidate) {
                                    executeTapDragActions(tapDragMachine.onModeDisabled(flushPendingTap = false))
                                }
                                if (twoFingerActive) {
                                    isTwoFingerScrolling = false
                                }
                                visual.clearFinger()
                            }
                        }
                    }
                },
        ) {
            // 120Hz Draw-Phase Magnetic Dot Grid + Luminous Comet Trail
            val accentCol = if (mouseMode) p.padGlowMouse else p.padGlowCursor
            val baseDotColor = p.padDot
            val isDark = p.isDark

            Canvas(modifier = Modifier.fillMaxSize()) {
                // Subscribe to visual.drawTick ONLY inside Canvas draw lambda (0 recompositions!)
                val _tick = visual.drawTick
                val finger = visual.activeFinger
                val finger2 = visual.secondFinger
                val spacing = 18.dp.toPx()
                val magnetRadius = 74.dp.toPx()
                val baseRadius = 1.4.dp.toPx()
                val maxBoost = 2.2.dp.toPx()
                val baseAlpha = if (isDark) 0.22f else 0.16f

                var x = spacing
                while (x < size.width - spacing * 0.4f) {
                    var y = spacing
                    while (y < size.height - spacing * 0.4f) {
                        var influence = 0f
                        if (finger != null) {
                            val d = hypot(x - finger.x, y - finger.y)
                            if (d < magnetRadius) {
                                influence = (1f - d / magnetRadius)
                            }
                        }
                        if (finger2 != null) {
                            val d2 = hypot(x - finger2.x, y - finger2.y)
                            if (d2 < magnetRadius) {
                                influence = maxOf(influence, 1f - d2 / magnetRadius)
                            }
                        }
                        val col = if (influence > 0.05f) {
                            accentCol.copy(alpha = (baseAlpha + influence * 0.72f).coerceIn(0f, 0.95f))
                        } else {
                            baseDotColor.copy(alpha = baseAlpha)
                        }
                        drawCircle(
                            color = col,
                            radius = baseRadius + maxBoost * influence * influence,
                            center = Offset(x, y),
                        )
                        y += spacing
                    }
                    x += spacing
                }

                // Comet trails behind active finger(s)
                val pts1 = visual.trail1
                if (pts1.size >= 2) {
                    for (i in 1 until pts1.size) {
                        val frac = i.toFloat() / pts1.size
                        drawLine(
                            color = accentCol.copy(alpha = frac * 0.38f),
                            start = pts1[i - 1],
                            end = pts1[i],
                            strokeWidth = (2.dp.toPx() + 5.dp.toPx() * frac),
                            cap = StrokeCap.Round,
                        )
                    }
                }
                val pts2 = visual.trail2
                if (pts2.size >= 2) {
                    for (i in 1 until pts2.size) {
                        val frac = i.toFloat() / pts2.size
                        drawLine(
                            color = p.accentSecondary.copy(alpha = frac * 0.38f),
                            start = pts2[i - 1],
                            end = pts2[i],
                            strokeWidth = (2.dp.toPx() + 5.dp.toPx() * frac),
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // Luminous radial halo under active finger(s)
                if (finger != null) {
                    val haloR = 62.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accentCol.copy(alpha = 0.34f), Color.Transparent),
                            center = finger,
                            radius = haloR,
                        ),
                        radius = haloR,
                        center = finger,
                    )
                }
                if (finger2 != null) {
                    val haloR = 52.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(p.accentSecondary.copy(alpha = 0.32f), Color.Transparent),
                            center = finger2,
                            radius = haloR,
                        ),
                        radius = haloR,
                        center = finger2,
                    )
                }

                // Subtle click confirmation ring
                val tapPos = visual.lastTapPos
                if (tapPos != null && SystemClock.uptimeMillis() - visual.lastTapTimeMs < 240L) {
                    drawCircle(
                        color = accentCol.copy(alpha = 0.40f),
                        radius = 22.dp.toPx(),
                        center = tapPos,
                    )
                }
            }

            // Corner Active Mode Badge (Drag Lock / Two-Finger Scroll)
            androidx.compose.animation.AnimatedVisibility(
                visible = isActiveLeftDrag || isTwoFingerScrolling,
                enter = fadeIn(tween(100)),
                exit = fadeOut(tween(150)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
            ) {
                Text(
                    text = if (isActiveLeftDrag) "左键拖拽中" else "双指平滑滚动",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isActiveLeftDrag) p.accentMint else p.accentSecondary)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            // Clean unobtrusive gesture cue anchored softly at bottom-center of pad
            Text(
                text = if (mouseMode) {
                    "单指移动 · 轻点左键 · 双指右键/滚动 · 双击或按住左键拖拽"
                } else {
                    "单指滑移光标 · 快滑按词跳 · 双指上下滚动"
                },
                fontSize = 10.5.sp,
                color = p.inkMuted.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, start = 12.dp, end = 12.dp),
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(10.dp))

        // Bottom Physical Key Strip (>=48dp touch height, clean 3D keycaps)
        AnimatedContent(
            targetState = mouseMode,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
            label = "padKeysSwitch",
        ) { isMouse ->
            if (isMouse) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniTactileKey(
                            label = "左 键",
                            icon = Icons.Rounded.TouchApp,
                            active = isLeftButtonHeld,
                            accent = if (isLeftButtonHeld) p.accentMint else p.accentCoral,
                            minHeight = 52.dp,
                            modifier = Modifier.weight(1.2f),
                            onClick = {},
                            onHoldChange = { held ->
                                latestInteraction()
                                if (held) {
                                    timers.doubleClickJob?.cancel()
                                    executeTapDragActions(tapDragMachine.onModeDisabled(flushPendingTap = false))
                                    if (!isLeftButtonHeld) {
                                        isLeftButtonHeld = true
                                        latestMouseClick("left", "down")
                                    }
                                } else {
                                    if (isLeftButtonHeld) {
                                        isLeftButtonHeld = false
                                        latestMouseClick("left", "up")
                                    }
                                }
                            },
                        )
                        MiniTactileKey(
                            label = "右 键",
                            icon = Icons.Rounded.AdsClick,
                            accent = p.accentPrimary,
                            minHeight = 52.dp,
                            modifier = Modifier.weight(1f),
                            onClick = { onMouseClick("right", "click") },
                        )
                    }
                    if (showExtendedKeys) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MiniTactileKey(
                                label = "双击",
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { onMouseClick("left", "double") },
                            )
                            MiniTactileKey(
                                label = "上滚",
                                icon = Icons.Rounded.KeyboardArrowUp,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { onMouseScroll(3) },
                            )
                            MiniTactileKey(
                                label = "下滚",
                                icon = Icons.Rounded.KeyboardArrowDown,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { onMouseScroll(-3) },
                            )
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MiniTactileKey(
                            label = "",
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(0.9f),
                            onClick = { onCursorStep("left", false, shiftLocked) },
                        )
                        MiniTactileKey(
                            label = "",
                            icon = Icons.AutoMirrored.Rounded.ArrowForward,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(0.9f),
                            onClick = { onCursorStep("right", false, shiftLocked) },
                        )
                        MiniTactileKey(
                            label = "退格",
                            icon = Icons.AutoMirrored.Rounded.Backspace,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1.2f),
                            onClick = { onCursorKey("backspace") },
                        )
                        MiniTactileKey(
                            label = "删词",
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1f),
                            onClick = { onCursorKey("delete_word") },
                        )
                        MiniTactileKey(
                            label = "回车",
                            icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                            active = true,
                            accent = p.accentPrimary,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1.15f),
                            onClick = { onCursorKey("enter") },
                        )
                    }
                    if (showExtendedKeys) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MiniTactileKey("Home", { onCursorKey("home") }, Modifier.weight(1f), minHeight = 46.dp)
                            MiniTactileKey("End", { onCursorKey("end") }, Modifier.weight(1f), minHeight = 46.dp)
                            MiniTactileKey("全选", { onCursorKey("select_all") }, Modifier.weight(1f), minHeight = 46.dp)
                            MiniTactileKey(
                                label = "撤销",
                                icon = Icons.AutoMirrored.Rounded.Undo,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1.05f),
                                onClick = { onCursorKey("undo") },
                            )
                            MiniTactileKey(
                                label = "重做",
                                icon = Icons.AutoMirrored.Rounded.Redo,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1.05f),
                                onClick = { onCursorKey("redo") },
                            )
                        }
                    }
                }
            }
        }
    }
}
