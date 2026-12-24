package com.musehelm.app

import com.musehelm.app.ui.screens.QrZoomLogic
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrZoomLogicTest {
    @Test
    fun buildsZoomPresetsFilteredByHardwareRange() {
        assertEquals(emptyList<Float>(), QrZoomLogic.buildZoomPresets(1f, 1f))
        assertEquals(listOf(1f, 1.6f), QrZoomLogic.buildZoomPresets(1f, 1.6f))
        assertEquals(listOf(1f, 2f, 3f), QrZoomLogic.buildZoomPresets(1f, 4f))
        assertEquals(listOf(1f, 2f, 3f, 5f), QrZoomLogic.buildZoomPresets(0.6f, 10f))
    }

    @Test
    fun clampsPinchAndTogglesDoubleTapZoom() {
        assertEquals(2.5f, QrZoomLogic.clampPinchZoom(1.25f, 2f, 1f, 8f), 0.001f)
        assertEquals(10f, QrZoomLogic.clampPinchZoom(8f, 3f, 1f, 30f), 0.001f)
        assertEquals(0.6f, QrZoomLogic.clampPinchZoom(1f, 0.2f, 0.6f, 10f), 0.001f)

        assertEquals(2f, QrZoomLogic.nextDoubleTapZoom(1f, 0.6f, 8f), 0.001f)
        assertEquals(1f, QrZoomLogic.nextDoubleTapZoom(2.2f, 0.6f, 8f), 0.001f)
        assertEquals(1.5f, QrZoomLogic.nextDoubleTapZoom(1f, 1f, 1.5f), 0.001f)
    }

    @Test
    fun formatsZoomLabelsCleanly() {
        assertEquals("1×", QrZoomLogic.formatZoomLabel(1.0f))
        assertEquals("2×", QrZoomLogic.formatZoomLabel(2.02f))
        assertEquals("2.4×", QrZoomLogic.formatZoomLabel(2.38f))
    }

    @Test
    fun stripsRowStridePaddingSafelyIncludingShortLastRow() {
        // 3x2 image with rowStride=4 where last row omits trailing pad byte (total 7 bytes)
        val raw = byteArrayOf(
            1, 2, 3, 99,
            4, 5, 6,
        )
        val tight = QrZoomLogic.extractTightLumaPlane(raw, width = 3, height = 2, rowStride = 4)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), tight)

        val exact = byteArrayOf(10, 20, 30, 40)
        val same = QrZoomLogic.extractTightLumaPlane(exact, width = 2, height = 2, rowStride = 2)
        assertTrue(same.contentEquals(exact))
    }
}
