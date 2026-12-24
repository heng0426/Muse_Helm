package com.musehelm.app.ui.canvas

import com.musehelm.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.roundToInt

data class GridRect(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

object GridMath {
    fun minSize(type: WidgetType, isLandscape: Boolean): Pair<Int, Int> = when (type) {
        WidgetType.MACRO_GRID -> if (isLandscape) 3 to 2 else 2 to 2
        WidgetType.SINGLE_MACRO -> if (isLandscape) 2 to 1 else 1 to 1
        WidgetType.VOICE_PAD -> if (isLandscape) 3 to 2 else 2 to 1
        WidgetType.TRACKPAD -> if (isLandscape) 3 to 3 else 2 to 3
        WidgetType.CURSOR_BAR -> if (isLandscape) 3 to 1 else 2 to 1
        WidgetType.MEDIA_PLAYER -> if (isLandscape) 4 to 1 else 2 to 1
        WidgetType.MASTER_VOLUME -> if (isLandscape) 1 to 2 else 2 to 1
        WidgetType.APP_MIXER -> if (isLandscape) 3 to 2 else 2 to 2
        WidgetType.WINDOW_SWITCHER -> if (isLandscape) 3 to 2 else 2 to 2
        WidgetType.SYSTEM_HUD -> if (isLandscape) 3 to 1 else 2 to 1
        WidgetType.PAGE_JUMP -> if (isLandscape) 2 to 1 else 1 to 1
    }

    fun defaultSize(type: WidgetType, isLandscape: Boolean): Pair<Int, Int> = when (type) {
        WidgetType.MACRO_GRID -> if (isLandscape) 5 to 6 else 4 to 4
        WidgetType.SINGLE_MACRO -> if (isLandscape) 2 to 2 else 2 to 1
        WidgetType.VOICE_PAD -> if (isLandscape) 3 to 6 else 4 to 2
        WidgetType.TRACKPAD -> if (isLandscape) 4 to 6 else 4 to 5
        WidgetType.CURSOR_BAR -> if (isLandscape) 4 to 1 else 4 to 1
        WidgetType.MEDIA_PLAYER -> if (isLandscape) 6 to 4 else 4 to 4
        WidgetType.MASTER_VOLUME -> if (isLandscape) 1 to 6 else 4 to 1
        WidgetType.APP_MIXER -> if (isLandscape) 4 to 6 else 4 to 3
        WidgetType.WINDOW_SWITCHER -> if (isLandscape) 3 to 4 else 4 to 2
        WidgetType.SYSTEM_HUD -> if (isLandscape) 4 to 2 else 4 to 1
        WidgetType.PAGE_JUMP -> if (isLandscape) 2 to 1 else 2 to 1
    }

    fun widgetLabel(type: WidgetType): String = when (type) {
        WidgetType.MACRO_GRID -> "按键组面板"
        WidgetType.SINGLE_MACRO -> "单个独立按键"
        WidgetType.VOICE_PAD -> "语音舱"
        WidgetType.TRACKPAD -> "磁力触控板"
        WidgetType.CURSOR_BAR -> "光标编辑键条"
        WidgetType.MEDIA_PLAYER -> "媒体播控"
        WidgetType.MASTER_VOLUME -> "主音量推子"
        WidgetType.APP_MIXER -> "应用混音台"
        WidgetType.WINDOW_SWITCHER -> "快捷窗口列表"
        WidgetType.SYSTEM_HUD -> "系统状态 HUD"
        WidgetType.PAGE_JUMP -> "页面跳转按钮"
    }

    fun widgetDescription(type: WidgetType): String = when (type) {
        WidgetType.MACRO_GRID -> "3D 物理键帽网格，绑定共享按键组"
        WidgetType.SINGLE_MACRO -> "高频动作独立摆放至任意格"
        WidgetType.VOICE_PAD -> "按住说话 / 锁录 / 输入法，大格带历史"
        WidgetType.TRACKPAD -> "120Hz 零死区光标与鼠标双模滑板"
        WidgetType.CURSOR_BAR -> "退格 / 删词 / 回车 / 撤销 / 全选键条"
        WidgetType.MEDIA_PLAYER -> "多源播控，1 行呈迷你条、大格呈全屏卡"
        WidgetType.MASTER_VOLUME -> "横向胶囊或竖向调音台主音量推子"
        WidgetType.APP_MIXER -> "WASAPI 分应用独立音量混音台"
        WidgetType.WINDOW_SWITCHER -> "常驻电脑窗口列表，轻点一键置顶"
        WidgetType.SYSTEM_HUD -> "前台窗口、CPU/RAM 与网络延迟监控"
        WidgetType.PAGE_JUMP -> "一键直达指定专属大屏页面"
    }

    fun defaultConfig(
        type: WidgetType,
        firstGroupId: String,
        firstButtonId: String,
        targetPageId: String,
    ): String = when (type) {
        WidgetType.MACRO_GRID -> JSONObject()
            .put("groupId", firstGroupId.ifBlank { "vibe-coding" })
            .put("columns", "auto")
            .put("showHeader", false)
            .toString()
        WidgetType.SINGLE_MACRO -> JSONObject()
            .put("source", "ref")
            .put("groupId", firstGroupId.ifBlank { "vibe-coding" })
            .put("buttonId", firstButtonId.ifBlank { "vc-continue" })
            .toString()
        WidgetType.VOICE_PAD -> JSONObject()
            .put("showHistory", false)
            .put("showControls", true)
            .toString()
        WidgetType.TRACKPAD -> JSONObject()
            .put("defaultMode", "cursor")
            .put("showBottomKeys", true)
            .toString()
        WidgetType.CURSOR_BAR -> JSONObject()
            .put("keys", JSONArray(listOf("backspace", "delete_word", "enter", "undo", "select_all")))
            .toString()
        WidgetType.MEDIA_PLAYER -> JSONObject()
            .put("showSourcePills", true)
            .toString()
        WidgetType.MASTER_VOLUME -> JSONObject()
            .put("orientation", "auto")
            .toString()
        WidgetType.APP_MIXER -> JSONObject()
            .put("maxVisible", 8)
            .toString()
        WidgetType.WINDOW_SWITCHER -> JSONObject()
            .put("showRefresh", true)
            .toString()
        WidgetType.SYSTEM_HUD -> JSONObject()
            .put("showCpuRam", true)
            .put("showRtt", true)
            .put("showWindowTitle", true)
            .toString()
        WidgetType.PAGE_JUMP -> JSONObject()
            .put("targetPageId", targetPageId.ifBlank { "media-studio" })
            .put("label", "快捷跳页")
            .put("icon", "layers")
            .put("color", "secondary")
            .toString()
    }

    fun rectsOverlap(a: GridRect, b: GridRect): Boolean {
        return a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y
    }

    fun canPlace(canvas: PageCanvas, rect: GridRect, ignoreWidgetId: String? = null): Boolean {
        if (rect.x < 0 || rect.y < 0 || rect.w <= 0 || rect.h <= 0) return false
        if (rect.x + rect.w > canvas.cols || rect.y + rect.h > canvas.rows) return false
        return canvas.widgets.none { w ->
            w.id != ignoreWidgetId && rectsOverlap(rect, GridRect(w.x, w.y, w.w, w.h))
        }
    }

    fun findNearestValidPos(
        canvas: PageCanvas,
        desiredX: Float,
        desiredY: Float,
        w: Int,
        h: Int,
        ignoreWidgetId: String? = null,
    ): GridRect? {
        val cx = desiredX.roundToInt().coerceIn(0, (canvas.cols - w).coerceAtLeast(0))
        val cy = desiredY.roundToInt().coerceIn(0, (canvas.rows - h).coerceAtLeast(0))
        val direct = GridRect(cx, cy, w, h)
        if (canPlace(canvas, direct, ignoreWidgetId)) return direct

        var best: GridRect? = null
        var bestDist = Float.MAX_VALUE
        for (y in 0..(canvas.rows - h)) {
            for (x in 0..(canvas.cols - w)) {
                val cand = GridRect(x, y, w, h)
                if (canPlace(canvas, cand, ignoreWidgetId)) {
                    val d = hypot((x - desiredX).toDouble(), (y - desiredY).toDouble()).toFloat()
                    if (d < bestDist) {
                        bestDist = d
                        best = cand
                    }
                }
            }
        }
        return best
    }

    private data class RankedCandidate(val x: Int, val y: Int, val score: Double)

    private fun gridFits(grid: BooleanArray, cols: Int, x: Int, y: Int, w: Int, h: Int): Boolean {
        for (row in y until y + h) {
            val base = row * cols
            for (col in x until x + w) {
                if (grid[base + col]) return false
            }
        }
        return true
    }

    private fun gridMark(
        grid: BooleanArray,
        cols: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        occupied: Boolean,
    ) {
        for (row in y until y + h) {
            val base = row * cols
            for (col in x until x + w) {
                grid[base + col] = occupied
            }
        }
    }

    private fun gridHasAnySpot(grid: BooleanArray, cols: Int, rows: Int, w: Int, h: Int): Boolean {
        for (y in 0..(rows - h)) {
            for (x in 0..(cols - w)) {
                if (gridFits(grid, cols, x, y, w, h)) return true
            }
        }
        return false
    }

    private fun rankCandidatesForWidget(
        u: WidgetInstance,
        grid: BooleanArray,
        cols: Int,
        rows: Int,
        dragDx: Int,
        dragDy: Int,
    ): List<RankedCandidate> {
        val list = ArrayList<RankedCandidate>()
        for (y in 0..(rows - u.h)) {
            for (x in 0..(cols - u.w)) {
                if (!gridFits(grid, cols, x, y, u.w, u.h)) continue
                val dx = x - u.x
                val dy = y - u.y
                val manhattan = kotlin.math.abs(dx) + kotlin.math.abs(dy)
                var score = 0.0
                if (manhattan > 0) {
                    score = manhattan + 0.35
                    if (dragDx != 0 && dragDy == 0 && dy == 0) score -= 0.08
                    else if (dragDy != 0 && dragDx == 0 && dx == 0) score -= 0.08
                    if (dx * -dragDx + dy * -dragDy > 0) score -= 0.04
                }
                list.add(RankedCandidate(x, y, score))
            }
        }
        list.sortWith(compareBy<RankedCandidate> { it.score }.thenBy { it.y }.thenBy { it.x })
        return list
    }

    private fun solveReflowSubset(
        cols: Int,
        rows: Int,
        fixedRects: List<GridRect>,
        movable: List<WidgetInstance>,
        maxNodes: Int,
        dragDx: Int,
        dragDy: Int,
    ): Map<String, Pair<Int, Int>>? {
        val grid = BooleanArray(cols * rows)
        for (r in fixedRects) {
            if (!gridFits(grid, cols, r.x, r.y, r.w, r.h)) return null
            gridMark(grid, cols, r.x, r.y, r.w, r.h, true)
        }

        val ordered = movable.sortedWith(
            compareByDescending<WidgetInstance> { it.w * it.h }
                .thenByDescending { maxOf(it.w, it.h) },
        )

        var bestCost = Double.POSITIVE_INFINITY
        var bestMap: Map<String, Pair<Int, Int>>? = null
        var nodes = 0
        var nodesAfterFirst = 0
        val current = HashMap<String, Pair<Int, Int>>(ordered.size)

        fun dfs(idx: Int, accCost: Double) {
            if (accCost >= bestCost) return
            if (idx == ordered.size) {
                bestCost = accCost
                bestMap = HashMap(current)
                return
            }
            if (nodes >= maxNodes || (bestMap != null && nodesAfterFirst >= 350)) return
            nodes++
            if (bestMap != null) nodesAfterFirst++

            val u = ordered[idx]
            val candidates = rankCandidatesForWidget(u, grid, cols, rows, dragDx, dragDy)
            for (cand in candidates) {
                val nextCost = accCost + cand.score
                if (nextCost >= bestCost) break

                gridMark(grid, cols, cand.x, cand.y, u.w, u.h, true)
                var feasible = true
                for (k in (idx + 1) until ordered.size) {
                    val rem = ordered[k]
                    if (!gridHasAnySpot(grid, cols, rows, rem.w, rem.h)) {
                        feasible = false
                        break
                    }
                }
                if (feasible) {
                    current[u.id] = cand.x to cand.y
                    dfs(idx + 1, nextCost)
                    current.remove(u.id)
                }
                gridMark(grid, cols, cand.x, cand.y, u.w, u.h, false)
                if (nodes >= maxNodes || (bestMap != null && nodesAfterFirst >= 350)) break
            }
        }

        dfs(0, 0.0)
        return bestMap
    }

    /**
     * Resolve placing [widgetId] at [target] with automatic zero-overlap avoidance for other widgets:
     * - Tier 0: zero collisions -> direct placement.
     * - Tier 1: relocate only colliding widgets into free space (zero unrelated disruption).
     * - Tier 2: bounded branch-and-bound cascading reflow minimizing total displacement.
     */
    fun resolveWidgetPlacement(
        canvas: PageCanvas,
        widgetId: String,
        target: GridRect,
    ): List<WidgetInstance>? {
        if (target.x < 0 || target.y < 0 || target.w <= 0 || target.h <= 0) return null
        if (target.x + target.w > canvas.cols || target.y + target.h > canvas.rows) return null

        val moving = canvas.widgets.firstOrNull { it.id == widgetId } ?: return null
        val others = canvas.widgets.filterNot { it.id == widgetId }
        val totalArea = target.w * target.h + others.sumOf { it.w * it.h }
        if (totalArea > canvas.cols * canvas.rows) return null

        val colliding = others.filter { rectsOverlap(target, GridRect(it.x, it.y, it.w, it.h)) }
        if (colliding.isEmpty()) {
            return canvas.widgets.map {
                if (it.id == widgetId) it.copy(x = target.x, y = target.y, w = target.w, h = target.h) else it
            }
        }

        val dragDx = target.x - moving.x
        val dragDy = target.y - moving.y
        val nonCollidingRects = others
            .filterNot { rectsOverlap(target, GridRect(it.x, it.y, it.w, it.h)) }
            .map { GridRect(it.x, it.y, it.w, it.h) }

        var solved = solveReflowSubset(
            cols = canvas.cols,
            rows = canvas.rows,
            fixedRects = listOf(target) + nonCollidingRects,
            movable = colliding,
            maxNodes = 500,
            dragDx = dragDx,
            dragDy = dragDy,
        )
        if (solved == null) {
            solved = solveReflowSubset(
                cols = canvas.cols,
                rows = canvas.rows,
                fixedRects = listOf(target),
                movable = others,
                maxNodes = 1600,
                dragDx = dragDx,
                dragDy = dragDy,
            )
        }
        val finalPos = solved ?: return null
        return canvas.widgets.map { w ->
            if (w.id == widgetId) {
                w.copy(x = target.x, y = target.y, w = target.w, h = target.h)
            } else {
                val moved = finalPos[w.id]
                if (moved != null) w.copy(x = moved.first, y = moved.second) else w
            }
        }
    }

    fun findFirstOpenSlot(
        canvas: PageCanvas,
        type: WidgetType,
        isLandscape: Boolean,
    ): GridRect? {
        val def = defaultSize(type, isLandscape)
        val min = minSize(type, isLandscape)
        val candidates = buildList {
            add(def)
            if (min != def) add(min)
        }
        for ((w, h) in candidates) {
            if (w > canvas.cols || h > canvas.rows) continue
            for (y in 0..(canvas.rows - h)) {
                for (x in 0..(canvas.cols - w)) {
                    val rect = GridRect(x, y, w, h)
                    if (canPlace(canvas, rect)) return rect
                }
            }
        }
        return null
    }

    fun builtinDefaultPages(): List<WorkspacePage> {
        fun w(id: String, t: WidgetType, x: Int, y: Int, w: Int, h: Int, cfg: String = "{}") =
            WidgetInstance(id, t, x, y, w, h, cfg)

        val stdKeys = """{"keys":["backspace","delete_word","enter","undo","select_all"]}"""
        val extKeys = """{"keys":["home","end","backspace","delete_word","undo","redo","select_all","enter"]}"""

        return listOf(
            WorkspacePage(
                id = "vibe-coding",
                name = "Vibe Coding",
                icon = "code",
                matchProcesses = listOf("Code.exe", "Antigravity.exe", "WindowsTerminal.exe", "Cursor.exe"),
                portrait = PageCanvas(
                    PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS,
                    listOf(
                        w("vc-p-media", WidgetType.MEDIA_PLAYER, 0, 0, 4, 1, """{"showSourcePills":false}"""),
                        w("vc-p-macros", WidgetType.MACRO_GRID, 0, 1, 4, 5, """{"groupId":"vibe-coding"}"""),
                        w("vc-p-cursor", WidgetType.CURSOR_BAR, 0, 6, 4, 1, stdKeys),
                        w("vc-p-voice", WidgetType.VOICE_PAD, 0, 7, 4, 2, """{"showControls":true}"""),
                        w("vc-p-jump-pad", WidgetType.PAGE_JUMP, 0, 9, 2, 1, """{"targetPageId":"trackpad-studio","label":"触控大屏","color":"secondary"}"""),
                        w("vc-p-jump-media", WidgetType.PAGE_JUMP, 2, 9, 2, 1, """{"targetPageId":"media-studio","label":"影音大屏","color":"tertiary"}"""),
                    ),
                ),
                landscape = PageCanvas(
                    LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS,
                    listOf(
                        w("vc-l-voice", WidgetType.VOICE_PAD, 0, 0, 3, 6, """{"showControls":true}"""),
                        w("vc-l-macros", WidgetType.MACRO_GRID, 3, 0, 5, 6, """{"groupId":"vibe-coding"}"""),
                        w("vc-l-pad", WidgetType.TRACKPAD, 8, 0, 4, 5, """{"defaultMode":"cursor","showBottomKeys":false}"""),
                        w("vc-l-cursor", WidgetType.CURSOR_BAR, 8, 5, 4, 1, stdKeys),
                    ),
                ),
            ),
            WorkspacePage(
                id = "media-studio",
                name = "影音大屏",
                icon = "film",
                matchProcesses = listOf("Douyin.exe", "PotPlayerMini64.exe", "vlc.exe", "cloudmusic.exe"),
                portrait = PageCanvas(
                    PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS,
                    listOf(
                        w("md-p-player", WidgetType.MEDIA_PLAYER, 0, 0, 4, 4, """{"showSourcePills":true}"""),
                        w("md-p-vol", WidgetType.MASTER_VOLUME, 0, 4, 4, 1),
                        w("md-p-mixer", WidgetType.APP_MIXER, 0, 5, 4, 2),
                        w("md-p-macros", WidgetType.MACRO_GRID, 0, 7, 4, 3, """{"groupId":"media-chill","columns":3}"""),
                    ),
                ),
                landscape = PageCanvas(
                    LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS,
                    listOf(
                        w("md-l-player", WidgetType.MEDIA_PLAYER, 0, 0, 6, 4, """{"showSourcePills":true}"""),
                        w("md-l-macros", WidgetType.MACRO_GRID, 0, 4, 6, 2, """{"groupId":"media-chill","columns":3}"""),
                        w("md-l-vol", WidgetType.MASTER_VOLUME, 6, 0, 1, 6),
                        w("md-l-mixer", WidgetType.APP_MIXER, 7, 0, 5, 6),
                    ),
                ),
            ),
            WorkspacePage(
                id = "voice-studio",
                name = "语音大屏",
                icon = "mic",
                lockAutoLeave = true,
                portrait = PageCanvas(
                    PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS,
                    listOf(
                        w("vo-p-voice", WidgetType.VOICE_PAD, 0, 0, 4, 7, """{"showHistory":true,"showControls":true}"""),
                        w("vo-p-cursor", WidgetType.CURSOR_BAR, 0, 7, 4, 1, stdKeys),
                        w("vo-p-key1", WidgetType.SINGLE_MACRO, 0, 8, 2, 2, """{"source":"ref","groupId":"vibe-coding","buttonId":"vc-continue"}"""),
                        w("vo-p-key2", WidgetType.SINGLE_MACRO, 2, 8, 2, 2, """{"source":"ref","groupId":"vibe-coding","buttonId":"vc-ctrl-c"}"""),
                    ),
                ),
                landscape = PageCanvas(
                    LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS,
                    listOf(
                        w("vo-l-voice", WidgetType.VOICE_PAD, 0, 0, 8, 5, """{"showHistory":true,"showControls":true}"""),
                        w("vo-l-cursor", WidgetType.CURSOR_BAR, 0, 5, 8, 1, stdKeys),
                        w("vo-l-macros", WidgetType.MACRO_GRID, 8, 0, 4, 6, """{"groupId":"vibe-coding","columns":2}"""),
                    ),
                ),
            ),
            WorkspacePage(
                id = "trackpad-studio",
                name = "触控大屏",
                icon = "touch",
                lockAutoLeave = true,
                portrait = PageCanvas(
                    PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS,
                    listOf(
                        w("tp-p-pad", WidgetType.TRACKPAD, 0, 0, 4, 7, """{"defaultMode":"mouse","showBottomKeys":true}"""),
                        w("tp-p-cursor", WidgetType.CURSOR_BAR, 0, 7, 4, 1, stdKeys),
                        w("tp-p-wins", WidgetType.WINDOW_SWITCHER, 0, 8, 4, 2),
                    ),
                ),
                landscape = PageCanvas(
                    LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS,
                    listOf(
                        w("tp-l-pad", WidgetType.TRACKPAD, 0, 0, 9, 6, """{"defaultMode":"mouse","showBottomKeys":true}"""),
                        w("tp-l-wins", WidgetType.WINDOW_SWITCHER, 9, 0, 3, 4),
                        w("tp-l-cursor", WidgetType.CURSOR_BAR, 9, 4, 3, 2, extKeys),
                    ),
                ),
            ),
            WorkspacePage(
                id = "general-desk",
                name = "常用桌面",
                icon = "layout",
                portrait = PageCanvas(
                    PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS,
                    listOf(
                        w("gn-p-hud", WidgetType.SYSTEM_HUD, 0, 0, 4, 1),
                        w("gn-p-wins", WidgetType.WINDOW_SWITCHER, 0, 1, 4, 2),
                        w("gn-p-macros", WidgetType.MACRO_GRID, 0, 3, 4, 4, """{"groupId":"general-desk"}"""),
                        w("gn-p-vol", WidgetType.MASTER_VOLUME, 0, 7, 4, 1),
                        w("gn-p-voice", WidgetType.VOICE_PAD, 0, 8, 4, 2),
                    ),
                ),
                landscape = PageCanvas(
                    LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS,
                    listOf(
                        w("gn-l-hud", WidgetType.SYSTEM_HUD, 0, 0, 4, 2),
                        w("gn-l-wins", WidgetType.WINDOW_SWITCHER, 0, 2, 4, 4),
                        w("gn-l-macros", WidgetType.MACRO_GRID, 4, 0, 5, 6, """{"groupId":"general-desk"}"""),
                        w("gn-l-voice", WidgetType.VOICE_PAD, 9, 0, 3, 4),
                        w("gn-l-vol", WidgetType.MASTER_VOLUME, 9, 4, 3, 2),
                    ),
                ),
            ),
        )
    }

    fun cloneTemplatePage(template: WorkspacePage, nameOverride: String? = null): WorkspacePage {
        val suffix = System.currentTimeMillis().toString(36)
        fun remap(list: List<WidgetInstance>, tag: String) = list.mapIndexed { idx, w ->
            w.copy(id = "${w.type.wireName}-${tag}-${idx}-$suffix")
        }
        return template.copy(
            id = "page-$suffix",
            name = nameOverride?.trim()?.ifBlank { null } ?: template.name,
            portrait = template.portrait.copy(widgets = remap(template.portrait.widgets, "p")),
            landscape = template.landscape.copy(widgets = remap(template.landscape.widgets, "l")),
        )
    }

    fun createBlankPage(name: String): WorkspacePage {
        val suffix = System.currentTimeMillis().toString(36)
        return WorkspacePage(
            id = "page-$suffix",
            name = name.trim().ifBlank { "新建页面" },
            icon = "layout",
            portrait = PageCanvas(PORTRAIT_GRID_COLS, PORTRAIT_GRID_ROWS, emptyList()),
            landscape = PageCanvas(LANDSCAPE_GRID_COLS, LANDSCAPE_GRID_ROWS, emptyList()),
        )
    }
}
