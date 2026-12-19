package com.musehelm.app.ui.components

import kotlin.math.hypot

internal object TrackpadTapDragConfig {
    const val TAP_MAX_DURATION_MS = 240L
    const val TAP_MAX_TRAVEL_DP = 14f
    const val DOUBLE_TAP_WINDOW_MS = 185L
    const val DOUBLE_TAP_SLOP_DP = 52f
    const val DRAG_START_MOVE_DP = 6f
    const val DRAG_HOLD_MS = 150L
    const val DOUBLE_CLICK_GAP_MS = 28L
}

internal enum class TapDragPhase {
    IDLE,
    PENDING_SINGLE_TAP,
    CANDIDATE_DOUBLE_OR_DRAG,
    DRAGGING,
}

internal sealed interface TapDragAction {
    data object SendLeftClick : TapDragAction
    data object SendLeftDoubleClick : TapDragAction
    data object SendLeftDown : TapDragAction
    data object SendLeftUp : TapDragAction
    data class SchedulePendingTapTimeout(val delayMs: Long) : TapDragAction
    data object CancelPendingTapTimeout : TapDragAction
    data class ScheduleHoldDragTimeout(val delayMs: Long) : TapDragAction
    data object CancelHoldDragTimeout : TapDragAction
}

/**
 * Pure tap / double-click / double-tap-and-drag state machine modeled after
 * Precision Touchpad / libinput delayed-tap semantics:
 *
 * - First tap up does NOT immediately emit a Win32 click; it waits [DOUBLE_TAP_WINDOW_MS].
 * - A second down within the window & slop cancels the pending first click (Windows never sees it)
 *   and enters [TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG].
 * - Moving >= [DRAG_START_MOVE_DP] or holding >= [DRAG_HOLD_MS] emits a single clean `left down`
 *   so Windows receives `LEFTDOWN -> MOVE -> LEFTUP` without ever triggering `WM_LBUTTONDBLCLK`.
 * - Lifting quickly before crossing drag thresholds emits a real double-click instead.
 */
internal class TrackpadTapDragMachine {
    var phase: TapDragPhase = TapDragPhase.IDLE
        private set

    private var pendingTapX = 0f
    private var pendingTapY = 0f
    private var downX = 0f
    private var downY = 0f

    val isDragging: Boolean
        get() = phase == TapDragPhase.DRAGGING

    val isCandidate: Boolean
        get() = phase == TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG

    fun onPrimaryDown(
        x: Float,
        y: Float,
        density: Float,
        mouseMode: Boolean,
        externalLeftHeld: Boolean = false,
    ): List<TapDragAction> {
        if (!mouseMode || externalLeftHeld) {
            return onModeDisabled(flushPendingTap = false)
        }
        return when (phase) {
            TapDragPhase.PENDING_SINGLE_TAP -> {
                val dist = hypot(x - pendingTapX, y - pendingTapY)
                if (dist <= TrackpadTapDragConfig.DOUBLE_TAP_SLOP_DP * density) {
                    phase = TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG
                    downX = x
                    downY = y
                    listOf(
                        TapDragAction.CancelPendingTapTimeout,
                        TapDragAction.ScheduleHoldDragTimeout(TrackpadTapDragConfig.DRAG_HOLD_MS),
                    )
                } else {
                    phase = TapDragPhase.IDLE
                    listOf(
                        TapDragAction.CancelPendingTapTimeout,
                        TapDragAction.SendLeftClick,
                    )
                }
            }
            TapDragPhase.DRAGGING -> {
                phase = TapDragPhase.IDLE
                listOf(
                    TapDragAction.CancelHoldDragTimeout,
                    TapDragAction.SendLeftUp,
                )
            }
            TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG -> {
                phase = TapDragPhase.IDLE
                listOf(TapDragAction.CancelHoldDragTimeout)
            }
            TapDragPhase.IDLE -> emptyList()
        }
    }

    fun onPendingTapTimeout(mouseMode: Boolean, externalLeftHeld: Boolean = false): List<TapDragAction> {
        if (phase != TapDragPhase.PENDING_SINGLE_TAP) return emptyList()
        phase = TapDragPhase.IDLE
        return if (mouseMode && !externalLeftHeld) {
            listOf(TapDragAction.SendLeftClick)
        } else {
            emptyList()
        }
    }

    fun onHoldDragTimeout(mouseMode: Boolean, externalLeftHeld: Boolean = false): List<TapDragAction> {
        if (phase != TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG) return emptyList()
        if (!mouseMode || externalLeftHeld) {
            phase = TapDragPhase.IDLE
            return emptyList()
        }
        phase = TapDragPhase.DRAGGING
        return listOf(TapDragAction.SendLeftDown)
    }

    fun onPrimaryMove(
        x: Float,
        y: Float,
        density: Float,
        mouseMode: Boolean,
        externalLeftHeld: Boolean = false,
    ): List<TapDragAction> {
        if (!mouseMode || externalLeftHeld) {
            return onModeDisabled(flushPendingTap = false)
        }
        if (phase != TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG) return emptyList()
        val displacement = hypot(x - downX, y - downY)
        if (displacement >= TrackpadTapDragConfig.DRAG_START_MOVE_DP * density) {
            phase = TapDragPhase.DRAGGING
            return listOf(
                TapDragAction.CancelHoldDragTimeout,
                TapDragAction.SendLeftDown,
            )
        }
        return emptyList()
    }

    fun onMultiTouchStarted(mouseMode: Boolean, externalLeftHeld: Boolean = false): List<TapDragAction> {
        return when (phase) {
            TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG -> {
                phase = TapDragPhase.IDLE
                buildList {
                    add(TapDragAction.CancelHoldDragTimeout)
                    if (mouseMode && !externalLeftHeld) add(TapDragAction.SendLeftClick)
                }
            }
            TapDragPhase.DRAGGING -> {
                phase = TapDragPhase.IDLE
                listOf(
                    TapDragAction.CancelHoldDragTimeout,
                    TapDragAction.SendLeftUp,
                )
            }
            TapDragPhase.PENDING_SINGLE_TAP -> {
                phase = TapDragPhase.IDLE
                buildList {
                    add(TapDragAction.CancelPendingTapTimeout)
                    if (mouseMode && !externalLeftHeld) add(TapDragAction.SendLeftClick)
                }
            }
            TapDragPhase.IDLE -> emptyList()
        }
    }

    fun onAllPointersUp(
        x: Float,
        y: Float,
        elapsedMs: Long,
        totalTravelPx: Float,
        maxPointers: Int,
        density: Float,
        mouseMode: Boolean,
        externalLeftHeld: Boolean = false,
    ): List<TapDragAction> {
        return when (phase) {
            TapDragPhase.DRAGGING -> {
                phase = TapDragPhase.IDLE
                listOf(
                    TapDragAction.CancelHoldDragTimeout,
                    TapDragAction.SendLeftUp,
                )
            }
            TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG -> {
                phase = TapDragPhase.IDLE
                buildList {
                    add(TapDragAction.CancelHoldDragTimeout)
                    if (mouseMode && !externalLeftHeld) add(TapDragAction.SendLeftDoubleClick)
                }
            }
            TapDragPhase.IDLE -> {
                if (
                    mouseMode &&
                    !externalLeftHeld &&
                    maxPointers == 1 &&
                    elapsedMs < TrackpadTapDragConfig.TAP_MAX_DURATION_MS &&
                    totalTravelPx < TrackpadTapDragConfig.TAP_MAX_TRAVEL_DP * density
                ) {
                    phase = TapDragPhase.PENDING_SINGLE_TAP
                    pendingTapX = x
                    pendingTapY = y
                    listOf(TapDragAction.SchedulePendingTapTimeout(TrackpadTapDragConfig.DOUBLE_TAP_WINDOW_MS))
                } else {
                    emptyList()
                }
            }
            TapDragPhase.PENDING_SINGLE_TAP -> emptyList()
        }
    }

    fun onModeDisabled(flushPendingTap: Boolean = false): List<TapDragAction> {
        return when (phase) {
            TapDragPhase.DRAGGING -> {
                phase = TapDragPhase.IDLE
                listOf(
                    TapDragAction.CancelHoldDragTimeout,
                    TapDragAction.SendLeftUp,
                )
            }
            TapDragPhase.CANDIDATE_DOUBLE_OR_DRAG -> {
                phase = TapDragPhase.IDLE
                listOf(TapDragAction.CancelHoldDragTimeout)
            }
            TapDragPhase.PENDING_SINGLE_TAP -> {
                phase = TapDragPhase.IDLE
                buildList {
                    add(TapDragAction.CancelPendingTapTimeout)
                    if (flushPendingTap) add(TapDragAction.SendLeftClick)
                }
            }
            TapDragPhase.IDLE -> emptyList()
        }
    }
}
