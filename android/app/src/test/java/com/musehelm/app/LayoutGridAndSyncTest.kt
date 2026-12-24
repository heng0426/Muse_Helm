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

    @Test
    fun master_volume_allows_slim_1x6_in_landscape() {
        val (minW, minH) = GridMath.minSize(WidgetType.MASTER_VOLUME, isLandscape = true)
        assertEquals(1, minW)
        assertEquals(2, minH)
        assertEquals(1 to 6, GridMath.defaultSize(WidgetType.MASTER_VOLUME, isLandscape = true))
    }

    @Test
    fun resolve_widget_placement_auto_avoids_on_full_landscape_and_portrait_grids() {
        val pages = GridMath.builtinDefaultPages()

        // Tier 1 local swap: Vibe Coding landscape (12x6 full) -> drag MacroGrid (5x6) from x=3 to x=0
        val vcLand = pages.first { it.id == "vibe-coding" }.landscape
        val movedVc = GridMath.resolveWidgetPlacement(vcLand, "vc-l-macros", GridRect(0, 0, 5, 6))
        assertNotNull("MacroGrid should push VoicePad cleanly", movedVc)
        val vcById = movedVc!!.associateBy { it.id }
        assertEquals(0, vcById["vc-l-macros"]!!.x)
        assertEquals(5, vcById["vc-l-voice"]!!.x)
        assertEquals(8, vcById["vc-l-pad"]!!.x) // unrelated widget untouched!
        assertEquals(8, vcById["vc-l-cursor"]!!.x)

        // Tier 2 cascading reflow: Media Studio landscape (12x6 full) -> drag AppMixer (5x6) from x=7 to x=0
        val mdLand = pages.first { it.id == "media-studio" }.landscape
        val movedMd = GridMath.resolveWidgetPlacement(mdLand, "md-l-mixer", GridRect(0, 0, 5, 6))
        assertNotNull("Large AppMixer should cascade-push Player/Macros/Volume cleanly", movedMd)
        assertNoOverlapsInBounds(mdLand.cols, mdLand.rows, movedMd!!)
        assertEquals(0, movedMd.first { it.id == "md-l-mixer" }.x)

        // Portrait full-screen reorder: General Desk (4x10 full) -> move VoicePad (4x2) from y=8 to y=1
        val gnPort = pages.first { it.id == "general-desk" }.portrait
        val movedGn = GridMath.resolveWidgetPlacement(gnPort, "gn-p-voice", GridRect(0, 1, 4, 2))
        assertNotNull("Portrait VoicePad should swap/avoid WindowSwitcher cleanly", movedGn)
        assertNoOverlapsInBounds(gnPort.cols, gnPort.rows, movedGn!!)
        assertEquals(1, movedGn.first { it.id == "gn-p-voice" }.y)
        assertEquals(0, movedGn.first { it.id == "gn-p-hud" }.y)

        // Geometrically impossible placement returns null (two 4x4 + one 4x2 cannot split around y=1)
        val tight = PageCanvas(
            cols = 4,
            rows = 10,
            widgets = listOf(
                WidgetInstance("a", WidgetType.MACRO_GRID, 0, 0, 4, 4),
                WidgetInstance("b", WidgetType.MACRO_GRID, 0, 4, 4, 4),
                WidgetInstance("c", WidgetType.VOICE_PAD, 0, 8, 4, 2),
            ),
        )
        assertNull(GridMath.resolveWidgetPlacement(tight, "c", GridRect(0, 1, 4, 2)))
        assertNotNull(GridMath.resolveWidgetPlacement(tight, "c", GridRect(0, 0, 4, 2)))
    }

    private fun assertNoOverlapsInBounds(cols: Int, rows: Int, widgets: List<WidgetInstance>) {
        for (i in widgets.indices) {
            val a = widgets[i]
            assertTrue("${a.id} in bounds X", a.x >= 0 && a.x + a.w <= cols)
            assertTrue("${a.id} in bounds Y", a.y >= 0 && a.y + a.h <= rows)
            for (j in i + 1 until widgets.size) {
                val b = widgets[j]
                assertFalse(
                    "${a.id} overlaps ${b.id}",
                    GridMath.rectsOverlap(GridRect(a.x, a.y, a.w, a.h), GridRect(b.x, b.y, b.w, b.h)),
                )
            }
        }
    }
}
