package com.musehelm.app

import com.musehelm.app.ui.components.TapDragAction
import com.musehelm.app.ui.components.TapDragPhase
import com.musehelm.app.ui.components.TrackpadTapDragConfig
import com.musehelm.app.ui.components.TrackpadTapDragMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadTapDragMachineTest {

    private val density = 3f

    @Test
    fun singleTapWaitsThenEmitsLeftClick() {
        val m = TrackpadTapDragMachine()
        assertEquals(emptyList<TapDragAction>(), m.onPrimaryDown(100f, 100f, density, mouseMode = true))

        val upActions = m.onAllPointersUp(
            x = 100f,
            y = 100f,
            elapsedMs = 80L,
            totalTravelPx = 4f,
            maxPointers = 1,
            density = density,
            mouseMode = true,
        )
        assertEquals(
            listOf(TapDragAction.SchedulePendingTapTimeout(TrackpadTapDragConfig.DOUBLE_TAP_WINDOW_MS)),
            upActions,
        )
        assertEquals(TapDragPhase.PENDING_SINGLE_TAP, m.phase)

        assertEquals(listOf(TapDragAction.SendLeftClick), m.onPendingTapTimeout(mouseMode = true))
        assertEquals(TapDragPhase.IDLE, m.phase)
    }

    @Test
    fun doubleTapAndMoveEmitsCleanDragWithoutPriorClick() {
        val m = TrackpadTapDragMachine()

        // First tap down & up: click is deferred, NOT sent.
        m.onPrimaryDown(100f, 100f, density, mouseMode = true)
        m.onAllPointersUp(100f, 100f, 70L, 2f, 1, density, mouseMode = true)

        // Second tap down within slop: cancels pending click, enters candidate, does NOT send click or down yet.
        val down2 = m.onPrimaryDown(108f, 104f, density, mouseMode = true)
        assertEquals(
            listOf(
                TapDragAction.CancelPendingTapTimeout,
                TapDragAction.ScheduleHoldDragTimeout(TrackpadTapDragConfig.DRAG_HOLD_MS),
            ),
            down2,
        )
        assertTrue(m.isCandidate)

        // Microscopic jitter (< 6dp) stays candidate.
        assertEquals(emptyList<TapDragAction>(), m.onPrimaryMove(112f, 104f, density, mouseMode = true))
        assertTrue(m.isCandidate)

        // Crossing 6dp engages clean left-down drag.
        val moveDrag = m.onPrimaryMove(130f, 104f, density, mouseMode = true)
        assertEquals(
            listOf(
                TapDragAction.CancelHoldDragTimeout,
                TapDragAction.SendLeftDown,
            ),
            moveDrag,
        )
        assertTrue(m.isDragging)

        // Lifting releases left button cleanly.
        val lift = m.onAllPointersUp(180f, 104f, 400L, 90f, 1, density, mouseMode = true)
        assertEquals(
            listOf(
                TapDragAction.CancelHoldDragTimeout,
                TapDragAction.SendLeftUp,
            ),
            lift,
        )
        assertEquals(TapDragPhase.IDLE, m.phase)
    }

    @Test
    fun doubleTapAndHoldEngagesDragAfterHoldTimeout() {
        val m = TrackpadTapDragMachine()
        m.onPrimaryDown(200f, 200f, density, mouseMode = true)
        m.onAllPointersUp(200f, 200f, 60L, 1f, 1, density, mouseMode = true)
        m.onPrimaryDown(205f, 202f, density, mouseMode = true)

        val holdActions = m.onHoldDragTimeout(mouseMode = true)
        assertEquals(listOf(TapDragAction.SendLeftDown), holdActions)
        assertTrue(m.isDragging)

        val upActions = m.onAllPointersUp(205f, 202f, 320L, 2f, 1, density, mouseMode = true)
        assertEquals(
            listOf(TapDragAction.CancelHoldDragTimeout, TapDragAction.SendLeftUp),
            upActions,
        )
        assertFalse(m.isDragging)
    }

    @Test
    fun quickDoubleTapEmitsDoubleClickWithoutDragging() {
        val m = TrackpadTapDragMachine()
        m.onPrimaryDown(150f, 150f, density, mouseMode = true)
        m.onAllPointersUp(150f, 150f, 55L, 3f, 1, density, mouseMode = true)
        m.onPrimaryDown(154f, 152f, density, mouseMode = true)

        val up2 = m.onAllPointersUp(154f, 152f, 65L, 2f, 1, density, mouseMode = true)
        assertEquals(
            listOf(
                TapDragAction.CancelHoldDragTimeout,
                TapDragAction.SendLeftDoubleClick,
            ),
            up2,
        )
        assertEquals(TapDragPhase.IDLE, m.phase)
    }

    @Test
    fun distantSecondDownFlushesPendingFirstClickImmediately() {
        val m = TrackpadTapDragMachine()
        m.onPrimaryDown(100f, 100f, density, mouseMode = true)
        m.onAllPointersUp(100f, 100f, 60L, 2f, 1, density, mouseMode = true)

        // 60dp away (> 52dp slop)
        val down2 = m.onPrimaryDown(100f + 60f * density, 100f, density, mouseMode = true)
        assertEquals(
            listOf(
                TapDragAction.CancelPendingTapTimeout,
                TapDragAction.SendLeftClick,
            ),
            down2,
        )
        assertEquals(TapDragPhase.IDLE, m.phase)
    }

    @Test
    fun multiTouchAndModeSwitchSafelyReleaseHeldDrag() {
        val m = TrackpadTapDragMachine()
        m.onPrimaryDown(100f, 100f, density, mouseMode = true)
        m.onAllPointersUp(100f, 100f, 60L, 1f, 1, density, mouseMode = true)
        m.onPrimaryDown(102f, 100f, density, mouseMode = true)
        m.onHoldDragTimeout(mouseMode = true)
        assertTrue(m.isDragging)

        val multi = m.onMultiTouchStarted(mouseMode = true)
        assertEquals(
            listOf(TapDragAction.CancelHoldDragTimeout, TapDragAction.SendLeftUp),
            multi,
        )
        assertEquals(TapDragPhase.IDLE, m.phase)

        // Start drag again and disable mouse mode -> must release left button
        m.onPrimaryDown(100f, 100f, density, mouseMode = true)
        m.onAllPointersUp(100f, 100f, 60L, 1f, 1, density, mouseMode = true)
        m.onPrimaryDown(102f, 100f, density, mouseMode = true)
        m.onHoldDragTimeout(mouseMode = true)
        val disabled = m.onModeDisabled()
        assertEquals(
            listOf(TapDragAction.CancelHoldDragTimeout, TapDragAction.SendLeftUp),
            disabled,
        )
        assertEquals(TapDragPhase.IDLE, m.phase)
    }

    @Test
    fun externalLeftButtonHoldSuppressesTapAndDragMachine() {
        val m = TrackpadTapDragMachine()
        m.onPrimaryDown(100f, 100f, density, mouseMode = true, externalLeftHeld = true)
        val up = m.onAllPointersUp(
            x = 100f,
            y = 100f,
            elapsedMs = 60L,
            totalTravelPx = 2f,
            maxPointers = 1,
            density = density,
            mouseMode = true,
            externalLeftHeld = true,
        )
        assertEquals(emptyList<TapDragAction>(), up)
        assertEquals(TapDragPhase.IDLE, m.phase)
    }
}
