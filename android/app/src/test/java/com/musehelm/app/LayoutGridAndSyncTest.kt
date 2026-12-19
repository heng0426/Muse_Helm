package com.musehelm.app

import com.musehelm.app.data.PhoneLayoutStore
import com.musehelm.app.model.*
import com.musehelm.app.ui.canvas.GridMath
import com.musehelm.app.ui.canvas.GridRect
import org.junit.Assert.*
import org.junit.Test

class LayoutGridAndSyncTest {
    @Test
    fun builtin_five_pages_tile_portrait_and_landscape_without_overlap() {
        val pages = GridMath.builtinDefaultPages()
        assertEquals(5, pages.size)
        for (page in pages) {
            for (isLand in listOf(false, true)) {
                val canvas = page.canvasFor(isLand)
                var totalArea = 0
                for (i in canvas.widgets.indices) {
                    val a = canvas.widgets[i]
                    val (minW, minH) = GridMath.minSize(a.type, isLand)
                    assertTrue("${page.id} ${a.id} below minW", a.w >= minW)
                    assertTrue("${page.id} ${a.id} below minH", a.h >= minH)
                    assertTrue("${page.id} ${a.id} OOB X", a.x + a.w <= canvas.cols)
                    assertTrue("${page.id} ${a.id} OOB Y", a.y + a.h <= canvas.rows)
                    totalArea += a.w * a.h
                    for (j in i + 1 until canvas.widgets.size) {
                        val b = canvas.widgets[j]
                        assertFalse(
                            "${page.id} ${a.id} overlaps ${b.id}",
                            GridMath.rectsOverlap(GridRect(a.x, a.y, a.w, a.h), GridRect(b.x, b.y, b.w, b.h)),
                        )
                    }
                }
                assertEquals("${page.id} land=$isLand exact tile area", canvas.cols * canvas.rows, totalArea)
            }
        }
    }

    @Test
    fun find_first_open_slot_and_nearest_valid_pos_respect_obstacles() {
        val canvas = PageCanvas(
            cols = 4,
            rows = 4,
            widgets = listOf(
                WidgetInstance("w1", WidgetType.MACRO_GRID, 0, 0, 4, 2),
            ),
        )
        val slot = GridMath.findFirstOpenSlot(canvas, WidgetType.VOICE_PAD, isLandscape = false)
        assertEquals(GridRect(0, 2, 4, 2), slot)

        val nearest = GridMath.findNearestValidPos(canvas, 0f, 0f, 2, 1, ignoreWidgetId = null)
        assertEquals(GridRect(0, 2, 2, 1), nearest)
    }

    @Test
    fun should_prompt_push_to_new_pc_only_for_unseen_pc_when_phone_is_customized() {
        val pages = GridMath.builtinDefaultPages()
        val local = LocalPhoneLayoutBundle(
            deviceKey = "and-mi11",
            deviceName = "Xiaomi 11",
            customized = true,
            lastSyncedServerId = "pc-home-1",
            lastSyncedServerName = "Home-PC",
            layoutRevision = 3L,
            updatedAt = "2026-12-19T10:00:00Z",
            autoSwitchPages = true,
            activePageId = "vibe-coding",
            pages = pages,
            macroGroups = emptyList(),
        )

        val brandNewPcSnap = ConsoleSnapshot(
            serverId = "pc-office-2",
            serverName = "Office-PC",
            hasDeviceLayout = false,
            pages = pages,
        )
        assertTrue(PhoneLayoutStore.shouldPromptPushToNewPc(local, brandNewPcSnap))

        // Same PC -> never prompt
        assertFalse(PhoneLayoutStore.shouldPromptPushToNewPc(local, brandNewPcSnap.copy(serverId = "pc-home-1")))

        // New PC already has a layout for this device -> never prompt
        assertFalse(PhoneLayoutStore.shouldPromptPushToNewPc(local, brandNewPcSnap.copy(hasDeviceLayout = true)))

        // Fresh uncustomized phone -> never prompt
        assertFalse(PhoneLayoutStore.shouldPromptPushToNewPc(local.copy(customized = false), brandNewPcSnap))
    }
}
