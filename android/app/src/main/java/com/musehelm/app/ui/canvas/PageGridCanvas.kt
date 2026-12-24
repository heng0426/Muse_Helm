package com.musehelm.app.ui.canvas

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.musehelm.app.model.PageCanvas
import com.musehelm.app.model.WidgetInstance
import com.musehelm.app.ui.theme.LocalExpressivePalette
import com.musehelm.app.ui.widgets.AdaptiveWidgetView
import com.musehelm.app.ui.widgets.WidgetHostContext
import kotlin.math.roundToInt

private data class ActiveEditDrag(
    val widgetId: String,
    val isResize: Boolean,
    val previewRect: GridRect,
    val previewWidgets: List<WidgetInstance>?,
    val valid: Boolean,
)

/**
 * 120Hz Elastic Grid Canvas:
 * - Uses a custom single-pass Compose `Layout` (`MeasurePolicy`) so widgets tile the exact
 *   `(cols x rows)` viewport with zero nested scrolling friction and 1:1 parity with Windows preview.
 * - In `editMode`, renders a dashed grid backdrop and an interactive drag/resize overlay per widget
 *   so fingers never accidentally trigger macros/trackpad while rearranging the layout.
 */
@Composable
fun PageGridCanvas(
    canvas: PageCanvas,
    isLandscape: Boolean,
    editMode: Boolean,
    selectedWidgetId: String?,
    hostContext: WidgetHostContext,
    onSelectWidget: (String?) -> Unit,
    onCommitWidgets: (List<WidgetInstance>) -> Unit,
    onRequestConfigWidget: (WidgetInstance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExpressivePalette.current
    val view = LocalView.current
    val density = LocalDensity.current
    val gapDp = if (isLandscape) 8.dp else 9.dp
    val gapPx = with(density) { gapDp.roundToPx() }

    var activeDrag by remember(canvas.cols, canvas.rows, editMode) { mutableStateOf<ActiveEditDrag?>(null) }

    BoxWithConstraints(
        modifier = modifier
            .then(
                if (editMode) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures { onSelectWidget(null) }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        val totalW = constraints.maxWidth.coerceAtLeast(1)
        val totalH = constraints.maxHeight.coerceAtLeast(1)
        val cols = canvas.cols.coerceAtLeast(1)
        val rows = canvas.rows.coerceAtLeast(1)
        val cellW = ((totalW - gapPx * (cols - 1)).toFloat() / cols).coerceAtLeast(1f)
        val cellH = ((totalH - gapPx * (rows - 1)).toFloat() / rows).coerceAtLeast(1f)

        // Subtle dashed grid guide cells in Edit Mode
        if (editMode) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
                        val r = 12.dp.toPx()
                        val strokeCol = p.accentPrimary.copy(alpha = if (p.isDark) 0.24f else 0.20f)
                        val fillCol = p.deckSurface.copy(alpha = if (p.isDark) 0.22f else 0.28f)
                        for (row in 0 until rows) {
                            for (col in 0 until cols) {
                                val left = col * (cellW + gapPx)
                                val top = row * (cellH + gapPx)
                                drawRoundRect(
                                    color = fillCol,
                                    topLeft = Offset(left, top),
                                    size = Size(cellW, cellH),
                                    cornerRadius = CornerRadius(r, r),
                                )
                                drawRoundRect(
                                    color = strokeCol,
                                    topLeft = Offset(left, top),
                                    size = Size(cellW, cellH),
                                    cornerRadius = CornerRadius(r, r),
                                    style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
                                )
                            }
                        }

                        // Highlight magnetic drop / resize ghost
                        val d = activeDrag
                        if (d != null) {
                            val gx = d.previewRect.x * (cellW + gapPx)
                            val gy = d.previewRect.y * (cellH + gapPx)
                            val gw = d.previewRect.w * cellW + (d.previewRect.w - 1) * gapPx
                            val gh = d.previewRect.h * cellH + (d.previewRect.h - 1) * gapPx
                            val ghostCol = if (d.valid) p.accentPrimary else p.accentDanger
                            drawRoundRect(
                                color = ghostCol.copy(alpha = 0.20f),
                                topLeft = Offset(gx, gy),
                                size = Size(gw, gh),
                                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                            )
                            drawRoundRect(
                                color = ghostCol.copy(alpha = 0.85f),
                                topLeft = Offset(gx, gy),
                                size = Size(gw, gh),
                                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                                style = Stroke(width = 2.dp.toPx(), pathEffect = dash),
                            )
                        }
                    },
            )
        }

        // Exact Grid Layout Placement
        val displayWidgets = activeDrag?.takeIf { it.valid }?.previewWidgets ?: canvas.widgets
        val displayById = remember(displayWidgets) { displayWidgets.associateBy { it.id } }

        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                canvas.widgets.forEach { widget ->
                    key(widget.id) {
                        val isSelected = editMode && widget.id == selectedWidgetId
                        val draggingThis = activeDrag?.widgetId == widget.id
                        val liveWidget = displayById[widget.id] ?: widget
                        val liveRect = GridRect(liveWidget.x, liveWidget.y, liveWidget.w, liveWidget.h)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (draggingThis) 30f else if (isSelected) 20f else 1f)
                                .graphicsLayer {
                                    if (draggingThis) {
                                        scaleX = 1.02f
                                        scaleY = 1.02f
                                    }
                                },
                        ) {
                            AdaptiveWidgetView(
                                widget = liveWidget,
                                ctx = hostContext,
                                modifier = Modifier.fillMaxSize(),
                            )

                            if (editMode) {
                                WidgetEditChromeOverlay(
                                    widget = widget,
                                    liveRect = liveRect,
                                    canvas = canvas,
                                    isLandscape = isLandscape,
                                    selected = isSelected,
                                    cellW = cellW,
                                    cellH = cellH,
                                    gapPx = gapPx,
                                    onSelect = {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        onSelectWidget(widget.id)
                                    },
                                    onDragUpdate = { dragState ->
                                        if (activeDrag?.previewRect != dragState?.previewRect && dragState != null) {
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                        activeDrag = dragState
                                    },
                                    onCommitWidgets = { nextWidgets ->
                                        activeDrag = null
                                        if (nextWidgets != null && nextWidgets != canvas.widgets) {
                                            onCommitWidgets(nextWidgets)
                                        }
                                    },
                                    onOpenConfig = { onRequestConfigWidget(widget) },
                                    onDelete = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onSelectWidget(null)
                                        onCommitWidgets(canvas.widgets.filterNot { it.id == widget.id })
                                    },
                                )
                            }
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val wTotal = constraints.maxWidth.coerceAtLeast(1)
            val hTotal = constraints.maxHeight.coerceAtLeast(1)
            val cW = ((wTotal - gapPx * (cols - 1)).toFloat() / cols).coerceAtLeast(1f)
            val cH = ((hTotal - gapPx * (rows - 1)).toFloat() / rows).coerceAtLeast(1f)

            val placeables = measurables.mapIndexed { idx, measurable ->
                val widget = canvas.widgets[idx]
                val liveWidget = displayById[widget.id] ?: widget
                val rect = GridRect(liveWidget.x, liveWidget.y, liveWidget.w, liveWidget.h)
                val itemW = (rect.w * cW + (rect.w - 1) * gapPx).roundToInt().coerceAtLeast(1)
                val itemH = (rect.h * cH + (rect.h - 1) * gapPx).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(itemW, itemH))
                val xPx = (rect.x * (cW + gapPx)).roundToInt()
                val yPx = (rect.y * (cH + gapPx)).roundToInt()
                Triple(placeable, xPx, yPx)
            }

            layout(wTotal, hTotal) {
                placeables.forEach { (placeable, xPx, yPx) ->
                    placeable.placeRelative(xPx, yPx)
                }
            }
        }
    }
}

@Composable
private fun WidgetEditChromeOverlay(
    widget: WidgetInstance,
    liveRect: GridRect,
    canvas: PageCanvas,
    isLandscape: Boolean,
    selected: Boolean,
    cellW: Float,
    cellH: Float,
    gapPx: Int,
    onSelect: () -> Unit,
    onDragUpdate: (ActiveEditDrag?) -> Unit,
    onCommitWidgets: (List<WidgetInstance>?) -> Unit,
    onOpenConfig: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    val latestCanvas by rememberUpdatedState(canvas)
    val latestWidget by rememberUpdatedState(widget)
    val latestOnDragUpdate by rememberUpdatedState(onDragUpdate)
    val latestOnCommitWidgets by rememberUpdatedState(onCommitWidgets)

    val borderCol = if (selected) p.accentPrimary else p.accentPrimary.copy(alpha = 0.45f)
    val shape = RoundedCornerShape(22.dp)
    val tightStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    val (minW, minH) = GridMath.minSize(widget.type, isLandscape)

    // Full-widget frosted shield intercepts taps & drags so underlying controls stay locked & visually legible
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .border(if (selected) 2.2.dp else 1.2.dp, borderCol, shape)
            .pointerInput(widget.id) {
                detectTapGestures { onSelect() }
            }
            .pointerInput(widget.id, cellW, cellH) {
                var accX = 0f
                var accY = 0f
                var lastDrag: ActiveEditDrag? = null
                detectDragGestures(
                    onDragStart = {
                        onSelect()
                        accX = 0f
                        accY = 0f
                        lastDrag = null
                    },
                    onDragEnd = {
                        val commit = lastDrag?.takeIf { it.valid }?.previewWidgets
                        latestOnCommitWidgets(commit)
                    },
                    onDragCancel = { latestOnDragUpdate(null) },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        accX += dragAmount.x
                        accY += dragAmount.y
                        val w = latestWidget
                        val stepW = (cellW + gapPx).coerceAtLeast(1f)
                        val stepH = (cellH + gapPx).coerceAtLeast(1f)
                        val desiredX = w.x + accX / stepW
                        val desiredY = w.y + accY / stepH
                        val target = GridRect(
                            x = desiredX.roundToInt().coerceIn(0, (latestCanvas.cols - w.w).coerceAtLeast(0)),
                            y = desiredY.roundToInt().coerceIn(0, (latestCanvas.rows - w.h).coerceAtLeast(0)),
                            w = w.w,
                            h = w.h,
                        )
                        val resolved = GridMath.resolveWidgetPlacement(latestCanvas, w.id, target)
                        val nextState = if (resolved != null) {
                            ActiveEditDrag(w.id, false, target, resolved, true)
                        } else {
                            ActiveEditDrag(w.id, false, target, null, false)
                        }
                        lastDrag = nextState
                        latestOnDragUpdate(nextState)
                    },
                )
            },
    ) {
        val compactRow = maxHeight < 74.dp
        val narrowCompact = compactRow && maxWidth < 220.dp
        val slimColumn = !compactRow && maxWidth < 92.dp
        val scrimAlpha = when {
            compactRow && selected -> 0.92f
            compactRow -> 0.88f
            selected -> 0.86f
            else -> 0.80f
        }
        val labelText = if ((narrowCompact && selected) || slimColumn) {
            "${liveRect.w}×${liveRect.h}"
        } else {
            "${GridMath.widgetLabel(widget.type)} · ${liveRect.w}×${liveRect.h}"
        }

        // Frosted scrim backdrop separating live widget cleanly from edit chrome
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(p.deckElevated.copy(alpha = scrimAlpha)),
        )

        if (compactRow) {
            // Single-row compact edit chrome: centered badge when idle; cleanly spaced [badge] [Tune][Close] [Resize] when selected
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = 8.dp,
                        end = 36.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (selected) Arrangement.SpaceBetween else Arrangement.Center,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(CircleShape)
                        .background(if (selected) p.accentPrimary else p.deckSurface)
                        .border(1.dp, if (selected) p.accentPrimary else p.deckBorder, CircleShape)
                        .padding(horizontal = if (narrowCompact) 7.dp else 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = null,
                        tint = if (selected) Color.White else p.inkMuted,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = labelText,
                        fontSize = if (narrowCompact) 10.sp else 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = tightStyle,
                        color = if (selected) Color.White else p.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (selected) {
                    Spacer(Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(p.accentSecondary)
                                .clickable { onOpenConfig() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "组件设置", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(p.accentDanger)
                                .clickable { onDelete() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "删除组件", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        } else {
            // Centered clean drag-and-identity badge (zero collision with underlying corners)
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = if (slimColumn) 4.dp else 10.dp)
                    .clip(CircleShape)
                    .background(if (selected) p.accentPrimary else p.deckSurface.copy(alpha = 0.96f))
                    .border(1.dp, if (selected) p.accentPrimary else p.deckBorder, CircleShape)
                    .padding(horizontal = if (slimColumn) 6.dp else 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (slimColumn) 2.dp else 4.dp),
            ) {
                if (!slimColumn) {
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = null,
                        tint = if (selected) Color.White else p.inkMuted,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = labelText,
                    fontSize = if (slimColumn) 10.sp else 11.sp,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle,
                    color = if (selected) Color.White else p.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (selected) {
                if (slimColumn) {
                    // Slim 1-column vertical widget (e.g. 1x6 Master Volume): stack buttons vertically so they never clip
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(p.accentSecondary)
                                .clickable { onOpenConfig() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "组件设置", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(p.accentDanger)
                                .clickable { onDelete() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "删除组件", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }
                } else {
                    // Top-Right Config & Delete Action Pills
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(p.accentSecondary)
                                .clickable { onOpenConfig() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "组件设置", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(p.accentDanger)
                                .clickable { onDelete() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "删除组件", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Always-visible Bottom-Right Drag-to-Resize Handle (auto-selects on drag!)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
                .size(if (compactRow || slimColumn) 26.dp else 30.dp)
                .clip(RoundedCornerShape(topStart = 11.dp, bottomEnd = 16.dp))
                .background(if (selected) p.accentPrimary else p.accentPrimary.copy(alpha = 0.52f))
                .pointerInput(widget.id, cellW, cellH, isLandscape) {
                    var accX = 0f
                    var accY = 0f
                    var lastDrag: ActiveEditDrag? = null
                    detectDragGestures(
                        onDragStart = {
                            onSelect()
                            accX = 0f
                            accY = 0f
                            lastDrag = null
                        },
                        onDragEnd = {
                            val commit = lastDrag?.takeIf { it.valid }?.previewWidgets
                            latestOnCommitWidgets(commit)
                        },
                        onDragCancel = { latestOnDragUpdate(null) },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            accX += dragAmount.x
                            accY += dragAmount.y
                            val w = latestWidget
                            val stepW = (cellW + gapPx).coerceAtLeast(1f)
                            val stepH = (cellH + gapPx).coerceAtLeast(1f)
                            val nextW = (w.w + accX / stepW).roundToInt()
                                .coerceIn(minW, (latestCanvas.cols - w.x).coerceAtLeast(minW))
                            val nextH = (w.h + accY / stepH).roundToInt()
                                .coerceIn(minH, (latestCanvas.rows - w.y).coerceAtLeast(minH))
                            val cand = GridRect(w.x, w.y, nextW, nextH)
                            val resolved = GridMath.resolveWidgetPlacement(latestCanvas, w.id, cand)
                            val nextState = ActiveEditDrag(w.id, true, cand, resolved, resolved != null)
                            lastDrag = nextState
                            latestOnDragUpdate(nextState)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.OpenInFull,
                contentDescription = "调整大小",
                tint = Color.White,
                modifier = Modifier.size(if (compactRow) 13.dp else 15.dp),
            )
        }
    }
}
