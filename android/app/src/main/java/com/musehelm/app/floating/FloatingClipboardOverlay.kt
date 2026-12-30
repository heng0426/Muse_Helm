package com.musehelm.app.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.musehelm.app.MainActivity
import com.musehelm.app.clipboard.ClipboardRelayActivity
import com.musehelm.app.clipboard.ClipboardSyncActivity
import com.musehelm.app.clipboard.ClipboardSyncDirection
import com.musehelm.app.clipboard.ClipboardSyncManager
import com.musehelm.app.data.PrefsStore
import com.musehelm.app.haptics.HapticEngine
import com.musehelm.app.model.ClipboardEntry
import com.musehelm.app.model.ConnectionState
import com.musehelm.app.model.ThemeMode
import com.musehelm.app.model.TransportMode
import com.musehelm.app.network.EndpointResolver
import com.musehelm.app.network.MuseHelmClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.roundToInt

private data class OverlayPalette(
    val isDark: Boolean,
    val surface: Int,
    val cardBg: Int,
    val insetBg: Int,
    val border: Int,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val inkMuted: Int,
    val accent: Int,
    val mint: Int,
    val amber: Int,
    val danger: Int,
)

private data class ScreenBounds(
    val width: Int,
    val height: Int,
    val topInset: Int,
    val bottomInset: Int,
)

/**
 * Pure Android View + WindowManager overlay host for Floating Clipboard Mode.
 * Avoids ComposeView in background Service/Application contexts for rock-solid lifecycle safety.
 */
class FloatingClipboardOverlay(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefs: PrefsStore,
    private val client: MuseHelmClient,
    private val clipboardSync: ClipboardSyncManager,
    private val haptics: HapticEngine,
    private val controller: FloatingClipboardController,
) {
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val clipboardManager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(appContext).scaledTouchSlop.toFloat()

    private val ballContainerSizePx = dp(52)
    private val ballVisualSizePx = dp(44)
    private val rippleWindowSizePx = dp(72)
    private val edgeMarginPx = dp(6)
    private val closeZoneSizePx = dp(60)
    private val closeZoneBottomMarginPx = dp(48)
    private val closeZoneHitRadiusPx = dp(76).toFloat()
    private val idleTuckPx = dp(14).toFloat()

    private var ballContainer: FrameLayout? = null
    private var ballView: FloatingBallView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var isBallShown = false

    private var closeZoneRoot: FrameLayout? = null
    private var closeZoneCircle: CloseZoneView? = null
    private var insideCloseZone = false

    private var capsuleView: TextView? = null
    private var capsuleDismissRunnable: Runnable? = null

    private var rippleView: RippleOverlayView? = null

    private var popoverRoot: PopoverRootFrame? = null
    private var popoverJob: Job? = null
    private val popoverScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeProbeView: View? = null
    private var probeTimeoutRunnable: Runnable? = null
    private val captureInFlight = AtomicBoolean(false)

    private var snapAnimator: ValueAnimator? = null
    private var idleRunnable: Runnable? = null
    private var longPressRunnable: Runnable? = null
    private var isIdleTucked = false
    private var componentCallbacksRegistered = false

    private var currentEdgeRight: Boolean = prefs.floatingBallEdgeRight
    private var currentYFraction: Float = prefs.floatingBallYFraction

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            runOnMain {
                if (!isBallShown) return@runOnMain
                dismissPopover()
                dismissCapsule()
                applyDockedPlacement(animate = false)
                ballView?.invalidate()
            }
        }

        override fun onLowMemory() = Unit
    }

    fun show() = runOnMain {
        if (!controller.canDrawOverlays()) {
            controller.exitMode()
            return@runOnMain
        }
        if (isBallShown) {
            refreshStatusAppearance()
            return@runOnMain
        }
        if (!componentCallbacksRegistered) {
            runCatching { appContext.registerComponentCallbacks(componentCallbacks) }
            componentCallbacksRegistered = true
        }

        currentEdgeRight = prefs.floatingBallEdgeRight
        currentYFraction = prefs.floatingBallYFraction

        val bounds = queryScreenBounds()
        val placement = FloatingBallSnapMath.computeDockedPosition(
            edgeRight = currentEdgeRight,
            yFraction = currentYFraction,
            screenW = bounds.width,
            screenH = bounds.height,
            ballW = ballContainerSizePx,
            ballH = ballContainerSizePx,
            topInset = bounds.topInset,
            bottomInset = bounds.bottomInset,
            edgeMarginPx = edgeMarginPx,
        )

        val container = FrameLayout(appContext).apply {
            clipChildren = false
            clipToPadding = false
        }
        val ball = FloatingBallView(appContext, visualSizePx = ballVisualSizePx)
        container.addView(
            ball,
            FrameLayout.LayoutParams(
                ballContainerSizePx,
                ballContainerSizePx,
                Gravity.CENTER,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            container.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width > 0 && v.height > 0) {
                    runCatching {
                        v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
                    }
                }
            }
        }
        installBallTouchHandler(container)

        val params = WindowManager.LayoutParams(
            ballContainerSizePx,
            ballContainerSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = placement.xPx
            y = placement.yPx
        }

        ballContainer = container
        ballView = ball
        ballParams = params
        applyBallVisualState(ball)

        val added = runCatching { wm.addView(container, params) }.isSuccess
        if (!added) {
            ballContainer = null
            ballView = null
            ballParams = null
            controller.exitMode()
            return@runOnMain
        }
        isBallShown = true
        isIdleTucked = false
        scheduleIdleTuck()
    }

    fun hideAll() = runOnMain {
        cancelIdleTuck()
        cancelLongPress()
        snapAnimator?.cancel()
        snapAnimator = null
        dismissPopover()
        dismissCapsule()
        removeRippleView()
        hideCloseZone()
        removeProbeView()
        val container = ballContainer
        if (container != null) {
            runCatching { wm.removeViewImmediate(container) }
        }
        ballContainer = null
        ballView = null
        ballParams = null
        isBallShown = false
        isIdleTucked = false
        if (componentCallbacksRegistered) {
            runCatching { appContext.unregisterComponentCallbacks(componentCallbacks) }
            componentCallbacksRegistered = false
        }
    }

    fun refreshStatusAppearance() = runOnMain {
        val ball = ballView ?: return@runOnMain
        applyBallVisualState(ball)
    }

    fun showSyncFeedback(activity: ClipboardSyncActivity) = runOnMain {
        if (!isBallShown) return@runOnMain
        val isUnchanged = activity.direction == ClipboardSyncDirection.UNCHANGED
        val showRipple = controller.rippleEnabled.value && !isUnchanged
        val showCapsule = controller.capsuleEnabled.value
        if (!showRipple && !showCapsule) return@runOnMain

        val palette = currentPalette()
        val pulseColor = when {
            activity.isError -> palette.danger
            activity.direction == ClipboardSyncDirection.INCOMING -> palette.accent
            else -> palette.mint
        }
        wakeBallFromIdle()
        if (showRipple) {
            spawnRipple(pulseColor)
        }
        if (showCapsule) {
            showCapsule(
                text = FloatingCapsuleFormatter.formatSyncCapsule(activity),
                accentColor = pulseColor,
                isError = activity.isError,
                durationMs = if (activity.isError) 2200L else 1500L,
            )
        }
        scheduleIdleTuck()
    }

    private inline fun runHaptic(block: HapticEngine.() -> Unit) {
        if (controller.hapticsEnabled.value) {
            haptics.block()
        }
    }

    private fun spawnRipple(color: Int) {
        if (!isBallShown || !controller.canDrawOverlays()) return
        val bParams = ballParams ?: return
        removeRippleView()

        // Ensure the ball sits at its exact untucked center before aligning the ripple overlay.
        ballView?.let { ball ->
            ball.animate().cancel()
            ball.alpha = 1f
            ball.translationX = 0f
            isIdleTucked = false
        }

        val centerX = bParams.x + ballContainerSizePx / 2
        val centerY = bParams.y + ballContainerSizePx / 2
        val view = RippleOverlayView(
            context = appContext,
            baseRadiusPx = ballVisualSizePx / 2f,
            maxExpandPx = dp(9).toFloat(),
            strokeWidthPx = dp(2).toFloat(),
            rippleColor = color,
        )
        val winParams = WindowManager.LayoutParams(
            rippleWindowSizePx,
            rippleWindowSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = centerX - rippleWindowSizePx / 2
            y = centerY - rippleWindowSizePx / 2
        }
        if (!runCatching { wm.addView(view, winParams) }.isSuccess) return
        rippleView = view
        view.start {
            if (rippleView === view) {
                removeRippleView()
            }
        }
    }

    private fun removeRippleView() {
        val view = rippleView ?: return
        rippleView = null
        view.cancel()
        runCatching { wm.removeViewImmediate(view) }
    }

    /**
     * Reads Android 10+ clipboard cleanly:
     * - If the popover already holds window focus, reads immediately without spawning a probe window.
     * - Otherwise spawns a transient 1x1 transparent focusable overlay (FLAG_ALT_FOCUSABLE_IM so IME stays up),
     *   reads primaryClip after focus settles (~30ms), immediately removes the probe in finally, then pushes async.
     * - On manual taps, falls back to ClipboardRelayActivity only if the ROM blocks overlay focus reading.
     */
    fun captureAndPushClipboard(manual: Boolean) = runOnMain {
        if (!captureInFlight.compareAndSet(false, true)) return@runOnMain

        val focusedPopover = popoverRoot
        if (focusedPopover != null && focusedPopover.hasWindowFocus()) {
            val clip = runCatching { clipboardManager.primaryClip }.getOrNull()
            dismissPopover()
            dispatchClipPush(clip, manual = manual, allowRelayFallback = false)
            return@runOnMain
        }

        if (!controller.canDrawOverlays()) {
            captureInFlight.set(false)
            if (manual) launchRelayFallback()
            return@runOnMain
        }

        removeProbeView()
        var completed = false

        val probe = object : View(appContext) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (!hasWindowFocus || completed) return
                mainHandler.postDelayed({
                    if (completed) return@postDelayed
                    completed = true
                    cancelProbeTimeout()
                    val clip = try {
                        runCatching { clipboardManager.primaryClip }.getOrNull()
                    } finally {
                        removeProbeView()
                    }
                    dispatchClipPush(clip, manual = manual, allowRelayFallback = manual && clip == null)
                }, 30L)
            }
        }.apply {
            alpha = 0f
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val probeParams = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            title = "MuseHelmClipProbe"
        }

        val added = runCatching { wm.addView(probe, probeParams) }.isSuccess
        if (!added) {
            captureInFlight.set(false)
            if (manual) launchRelayFallback()
            return@runOnMain
        }
        activeProbeView = probe
        runCatching { probe.requestFocus() }

        val timeout = Runnable {
            if (completed) return@Runnable
            completed = true
            val clip = try {
                runCatching { clipboardManager.primaryClip }.getOrNull()
            } finally {
                removeProbeView()
            }
            dispatchClipPush(clip, manual = manual, allowRelayFallback = manual && clip == null)
        }
        probeTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, 240L)
    }

    private fun dispatchClipPush(
        clip: ClipData?,
        manual: Boolean,
        allowRelayFallback: Boolean,
    ) {
        if (allowRelayFallback) {
            captureInFlight.set(false)
            launchRelayFallback()
            return
        }
        scope.launch {
            try {
                clipboardSync.pushClipData(clip, manual = manual)
            } finally {
                captureInFlight.set(false)
            }
        }
    }

    private fun launchRelayFallback() {
        val intent = Intent(appContext, ClipboardRelayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        runCatching { appContext.startActivity(intent) }
    }

    private fun removeProbeView() {
        cancelProbeTimeout()
        val probe = activeProbeView ?: return
        activeProbeView = null
        runCatching { wm.removeViewImmediate(probe) }
    }

    private fun cancelProbeTimeout() {
        probeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        probeTimeoutRunnable = null
    }

    private fun installBallTouchHandler(container: FrameLayout) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressFired = false

        container.setOnTouchListener { _, event ->
            val params = ballParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    dismissCapsule()
                    wakeBallFromIdle()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressFired = false
                    insideCloseZone = false
                    ballView?.setPressedVisual(true)

                    cancelLongPress()
                    val lp = Runnable {
                        longPressFired = true
                        ballView?.setPressedVisual(false)
                        runHaptic { modeToggle() }
                        togglePopover()
                    }
                    longPressRunnable = lp
                    mainHandler.postDelayed(lp, LONG_PRESS_TIMEOUT_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && !longPressFired && hypot(dx, dy) > touchSlop) {
                        dragging = true
                        cancelLongPress()
                        dismissPopover()
                        showCloseZone()
                    }
                    if (dragging) {
                        val bounds = queryScreenBounds()
                        val nextX = (startX + dx).roundToInt().coerceIn(0, (bounds.width - ballContainerSizePx).coerceAtLeast(0))
                        val nextY = (startY + dy).roundToInt().coerceIn(
                            bounds.topInset.coerceAtLeast(0),
                            (bounds.height - ballContainerSizePx).coerceAtLeast(bounds.topInset.coerceAtLeast(0)),
                        )
                        params.x = nextX
                        params.y = nextY
                        safeUpdateBallLayout()

                        val ballCenterX = nextX + ballContainerSizePx / 2f
                        val ballCenterY = nextY + ballContainerSizePx / 2f
                        val closeCenterX = bounds.width / 2f
                        val closeCenterY = bounds.height - bounds.bottomInset - closeZoneBottomMarginPx - closeZoneSizePx / 2f
                        val nowInside = FloatingBallSnapMath.isInsideCloseZone(
                            ballCenterX = ballCenterX,
                            ballCenterY = ballCenterY,
                            closeCenterX = closeCenterX,
                            closeCenterY = closeCenterY,
                            hitRadiusPx = closeZoneHitRadiusPx,
                        )
                        if (nowInside != insideCloseZone) {
                            insideCloseZone = nowInside
                            closeZoneCircle?.setHighlighted(nowInside)
                            if (nowInside) runHaptic { dragSwap() }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                    ballView?.setPressedVisual(false)
                    if (dragging) {
                        val dropToClose = event.actionMasked == MotionEvent.ACTION_UP && insideCloseZone
                        hideCloseZone()
                        if (dropToClose) {
                            runHaptic { modeToggle() }
                            controller.exitMode()
                            return@setOnTouchListener true
                        }
                        val bounds = queryScreenBounds()
                        val target = FloatingBallSnapMath.snapAfterDrag(
                            centerX = params.x + ballContainerSizePx / 2f,
                            topY = params.y,
                            screenW = bounds.width,
                            screenH = bounds.height,
                            ballW = ballContainerSizePx,
                            ballH = ballContainerSizePx,
                            topInset = bounds.topInset,
                            bottomInset = bounds.bottomInset,
                            edgeMarginPx = edgeMarginPx,
                        )
                        currentEdgeRight = target.edgeRight
                        currentYFraction = target.yFraction
                        prefs.floatingBallEdgeRight = target.edgeRight
                        prefs.floatingBallYFraction = target.yFraction
                        animateBallTo(target.xPx, target.yPx)
                        scheduleIdleTuck()
                    } else if (!longPressFired && event.actionMasked == MotionEvent.ACTION_UP) {
                        runHaptic { buttonClick() }
                        if (popoverRoot != null) {
                            dismissPopover()
                        } else if (client.connectionState.value == ConnectionState.CONNECTED) {
                            captureAndPushClipboard(manual = true)
                        } else {
                            showPopover()
                        }
                        scheduleIdleTuck()
                    } else {
                        scheduleIdleTuck()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun applyDockedPlacement(animate: Boolean) {
        val params = ballParams ?: return
        val bounds = queryScreenBounds()
        val target = FloatingBallSnapMath.computeDockedPosition(
            edgeRight = currentEdgeRight,
            yFraction = currentYFraction,
            screenW = bounds.width,
            screenH = bounds.height,
            ballW = ballContainerSizePx,
            ballH = ballContainerSizePx,
            topInset = bounds.topInset,
            bottomInset = bounds.bottomInset,
            edgeMarginPx = edgeMarginPx,
        )
        if (animate) {
            animateBallTo(target.xPx, target.yPx)
        } else {
            params.x = target.xPx
            params.y = target.yPx
            safeUpdateBallLayout()
        }
    }

    private fun animateBallTo(targetX: Int, targetY: Int) {
        val params = ballParams ?: return
        snapAnimator?.cancel()
        val startX = params.x
        val startY = params.y
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 210L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                params.x = (startX + (targetX - startX) * f).roundToInt()
                params.y = (startY + (targetY - startY) * f).roundToInt()
                safeUpdateBallLayout()
            }
            start()
        }
    }

    private fun safeUpdateBallLayout() {
        val container = ballContainer ?: return
        val params = ballParams ?: return
        if (!isBallShown) return
        runCatching { wm.updateViewLayout(container, params) }
    }

    private fun scheduleIdleTuck() {
        cancelIdleTuck()
        if (!isBallShown || popoverRoot != null) return
        val r = Runnable {
            idleRunnable = null
            if (!isBallShown || popoverRoot != null) return@Runnable
            isIdleTucked = true
            val shift = if (currentEdgeRight) idleTuckPx else -idleTuckPx
            ballView?.animate()
                ?.alpha(0.48f)
                ?.translationX(shift)
                ?.setDuration(260L)
                ?.start()
        }
        idleRunnable = r
        mainHandler.postDelayed(r, IDLE_DELAY_MS)
    }

    private fun wakeBallFromIdle() {
        cancelIdleTuck()
        val ball = ballView ?: return
        if (isIdleTucked || ball.alpha < 0.99f || ball.translationX != 0f) {
            isIdleTucked = false
            ball.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(140L)
                .start()
        }
    }

    private fun cancelIdleTuck() {
        idleRunnable?.let { mainHandler.removeCallbacks(it) }
        idleRunnable = null
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun showCloseZone() {
        if (closeZoneRoot != null || !controller.canDrawOverlays()) return
        val palette = currentPalette()
        val bounds = queryScreenBounds()
        val root = FrameLayout(appContext).apply {
            alpha = 0f
        }
        val circle = CloseZoneView(appContext, palette)
        val lp = FrameLayout.LayoutParams(
            closeZoneSizePx + dp(24),
            closeZoneSizePx + dp(24),
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            bottomMargin = bounds.bottomInset + closeZoneBottomMarginPx - dp(12)
        }
        root.addView(circle, lp)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        if (runCatching { wm.addView(root, params) }.isSuccess) {
            closeZoneRoot = root
            closeZoneCircle = circle
            root.animate().alpha(1f).setDuration(160L).start()
        }
    }

    private fun hideCloseZone() {
        insideCloseZone = false
        val root = closeZoneRoot ?: return
        closeZoneRoot = null
        closeZoneCircle = null
        runCatching { wm.removeViewImmediate(root) }
    }

    private fun showCapsule(
        text: String,
        accentColor: Int,
        isError: Boolean,
        durationMs: Long,
    ) {
        dismissCapsule()
        val params = ballParams ?: return
        if (!controller.canDrawOverlays()) return

        val palette = currentPalette()
        val bounds = queryScreenBounds()
        val maxW = dp(210).coerceAtMost((bounds.width - ballContainerSizePx - dp(24)).coerceAtLeast(dp(120)))

        val pill = TextView(appContext).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (isError) palette.danger else palette.inkPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = maxW
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                setColor(palette.cardBg)
                setStroke(dp(1), if (isError) palette.danger else withAlpha(accentColor, 140))
            }
            alpha = 0f
            elevation = dp(6).toFloat()
        }

        pill.measure(
            View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dp(44), View.MeasureSpec.AT_MOST),
        )
        val pillW = pill.measuredWidth.coerceAtLeast(dp(64))
        val pillH = pill.measuredHeight.coerceAtLeast(dp(30))
        val xPos = if (currentEdgeRight) {
            (params.x - pillW - dp(8)).coerceAtLeast(dp(8))
        } else {
            (params.x + ballContainerSizePx + dp(8)).coerceAtMost((bounds.width - pillW - dp(8)).coerceAtLeast(dp(8)))
        }
        val yPos = (params.y + (ballContainerSizePx - pillH) / 2)
            .coerceIn(bounds.topInset + dp(4), (bounds.height - bounds.bottomInset - pillH - dp(4)).coerceAtLeast(bounds.topInset + dp(4)))

        val winParams = WindowManager.LayoutParams(
            pillW,
            pillH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = xPos
            y = yPos
        }

        if (runCatching { wm.addView(pill, winParams) }.isSuccess) {
            capsuleView = pill
            pill.animate().alpha(1f).setDuration(140L).start()
            val dismiss = Runnable {
                capsuleDismissRunnable = null
                val target = capsuleView ?: return@Runnable
                target.animate()
                    .alpha(0f)
                    .setDuration(200L)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (capsuleView === target) {
                                capsuleView = null
                                runCatching { wm.removeViewImmediate(target) }
                            }
                        }
                    })
                    .start()
            }
            capsuleDismissRunnable = dismiss
            mainHandler.postDelayed(dismiss, durationMs)
        }
    }

    private fun dismissCapsule() {
        capsuleDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        capsuleDismissRunnable = null
        val target = capsuleView ?: return
        capsuleView = null
        target.animate().cancel()
        runCatching { wm.removeViewImmediate(target) }
    }

    private fun togglePopover() {
        if (popoverRoot != null) dismissPopover() else showPopover()
    }

    private fun showPopover() {
        dismissPopover()
        dismissCapsule()
        wakeBallFromIdle()
        val bParams = ballParams ?: return
        if (!controller.canDrawOverlays()) return

        val bounds = queryScreenBounds()
        val cardWidth = dp(296).coerceAtMost((bounds.width - dp(32)).coerceAtLeast(dp(220)))
        val root = PopoverRootFrame(appContext, onDismiss = { dismissPopover() })
        val contentHost = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
        }

        val cardLeft = if (currentEdgeRight) {
            (bounds.width - cardWidth - dp(16)).coerceAtLeast(dp(12))
        } else {
            dp(16).coerceAtMost((bounds.width - cardWidth - dp(12)).coerceAtLeast(dp(12)))
        }
        val cardTop = (bParams.y - dp(12))
            .coerceIn(bounds.topInset + dp(12), (bounds.height - bounds.bottomInset - dp(340)).coerceAtLeast(bounds.topInset + dp(12)))

        val scrollWrapper = ScrollView(appContext).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                contentHost,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val cardLp = FrameLayout.LayoutParams(
            cardWidth,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START,
        ).apply {
            leftMargin = cardLeft
            topMargin = cardTop
            bottomMargin = bounds.bottomInset + dp(12)
        }
        root.addView(scrollWrapper, cardLp)

        val winParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT,
        )

        if (!runCatching { wm.addView(root, winParams) }.isSuccess) return
        popoverRoot = root
        root.requestFocus()

        popoverJob = popoverScope.launch {
            val baseFlow = combine(
                client.connectionState,
                client.transportMode,
                client.snapshot,
                controller.isAutoCaptureEnabled,
                controller.isAccessibilityServiceConnected,
            ) { conn, transport, snap, autoCap, a11yConn ->
                PopoverBaseState(conn, transport, snap, autoCap, a11yConn)
            }
            val feedbackFlow = combine(
                controller.hapticsEnabled,
                controller.rippleEnabled,
                controller.capsuleEnabled,
            ) { hapticsOn, rippleOn, capsuleOn ->
                Triple(hapticsOn, rippleOn, capsuleOn)
            }
            combine(baseFlow, feedbackFlow) { base, fb ->
                PopoverState(
                    connState = base.connState,
                    transport = base.transport,
                    snap = base.snap,
                    autoCaptureEnabled = base.autoCaptureEnabled,
                    a11yConnected = base.a11yConnected,
                    hapticsEnabled = fb.first,
                    rippleEnabled = fb.second,
                    capsuleEnabled = fb.third,
                )
            }.collect { st ->
                renderPopover(contentHost, st)
            }
        }
    }

    private data class PopoverBaseState(
        val connState: ConnectionState,
        val transport: TransportMode,
        val snap: com.musehelm.app.model.ConsoleSnapshot,
        val autoCaptureEnabled: Boolean,
        val a11yConnected: Boolean,
    )

    private data class PopoverState(
        val connState: ConnectionState,
        val transport: TransportMode,
        val snap: com.musehelm.app.model.ConsoleSnapshot,
        val autoCaptureEnabled: Boolean,
        val a11yConnected: Boolean,
        val hapticsEnabled: Boolean,
        val rippleEnabled: Boolean,
        val capsuleEnabled: Boolean,
    )

    private fun renderPopover(host: LinearLayout, st: PopoverState) {
        val palette = currentPalette()
        host.removeAllViews()
        host.setPadding(dp(12), dp(12), dp(12), dp(12))
        host.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(palette.cardBg)
            setStroke(dp(1), palette.border)
        }
        host.elevation = dp(10).toFloat()

        val connected = st.connState == ConnectionState.CONNECTED
        val dotColor = when (st.connState) {
            ConnectionState.CONNECTED -> palette.mint
            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> palette.amber
            else -> palette.danger
        }
        val pcName = st.snap.serverName.ifBlank { prefs.serverName.ifBlank { "未连接电脑" } }
        val statusLabel = when {
            connected -> EndpointResolver.transportDisplayName(st.transport)
            st.connState == ConnectionState.CONNECTING || st.connState == ConnectionState.RECONNECTING -> "重连中…"
            else -> "未连接"
        }

        // 1. Header Row: Status Dot + PC Name + Open Main / Close Floating buttons
        val header = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(appContext).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        }
        header.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) })

        val titleCol = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleTv = TextView(appContext).apply {
            text = pcName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(palette.inkPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subTv = TextView(appContext).apply {
            text = statusLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(palette.inkMuted)
            maxLines = 1
        }
        titleCol.addView(titleTv)
        titleCol.addView(subTv)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(
            makeHeaderChipButton("主界面", palette.insetBg, palette.inkSecondary) {
                dismissPopover()
                openMainApp()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) },
        )
        header.addView(
            makeHeaderChipButton("关闭", withAlpha(palette.danger, 34), palette.danger) {
                controller.exitMode()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)),
        )
        host.addView(header)

        // 2. Action Row: Primary Push + Auto-Capture Chip
        val actions = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pushBtn = TextView(appContext).apply {
            text = "推送本机剪贴板"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(palette.accent)
            }
            setOnClickListener {
                runHaptic { buttonClick() }
                captureAndPushClipboard(manual = true)
            }
        }
        actions.addView(pushBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })

        val a11yReady = st.a11yConnected || controller.isAccessibilityServiceEnabledInSettings()
        val autoActive = st.autoCaptureEnabled && a11yReady
        val autoChip = TextView(appContext).apply {
            text = when {
                autoActive -> "自动捕获开"
                a11yReady -> "自动捕获关"
                else -> "开启自动"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (autoActive) palette.mint else palette.inkSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(11), 0, dp(11), 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(if (autoActive) withAlpha(palette.mint, 38) else palette.insetBg)
                setStroke(dp(1), if (autoActive) withAlpha(palette.mint, 140) else palette.border)
            }
            setOnClickListener {
                runHaptic { buttonClick() }
                if (!a11yReady) {
                    controller.setAutoCaptureEnabled(true)
                    dismissPopover()
                    controller.openAccessibilitySettings()
                } else {
                    controller.setAutoCaptureEnabled(!st.autoCaptureEnabled)
                }
            }
        }
        actions.addView(autoChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        host.addView(
            actions,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            },
        )

        // 2.5 Feedback Toggle Chips Row: 震动 / 涟漪 / 弹窗
        val feedbackRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        feedbackRow.addView(
            makeFeedbackToggleChip("震动", st.hapticsEnabled, palette) {
                val next = !st.hapticsEnabled
                controller.setHapticsEnabled(next)
                if (next) haptics.buttonClick()
            },
            LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginEnd = dp(6) },
        )
        feedbackRow.addView(
            makeFeedbackToggleChip("涟漪", st.rippleEnabled, palette) {
                controller.setRippleEnabled(!st.rippleEnabled)
            },
            LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginEnd = dp(6) },
        )
        feedbackRow.addView(
            makeFeedbackToggleChip("弹窗", st.capsuleEnabled, palette) {
                controller.setCapsuleEnabled(!st.capsuleEnabled)
            },
            LinearLayout.LayoutParams(0, dp(28), 1f),
        )
        host.addView(
            feedbackRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )

        // 3. Conditional Warning Bar (only when disconnected / PC disabled / route blocked)
        val pcPeer = st.snap.clipboard.peers.firstOrNull { it.deviceKey == "__pc__" }
        val warnData: Triple<String, String?, (() -> Unit)?>? = when {
            !connected -> Triple("未连接到电脑，可回主界面重连", "连接") {
                dismissPopover()
                openMainApp()
            }
            !st.snap.clipboard.config.enabled -> Triple("电脑端剪贴板同步已暂停", "开启") {
                client.setClipboardConfig(enabled = true)
            }
            pcPeer != null && (!pcPeer.pushTo || !pcPeer.acceptFrom) -> Triple("手机与电脑双向路由未全开", "开启") {
                client.setClipboardRoute("__pc__", pushTo = true, acceptFrom = true)
            }
            pcPeer != null && (!pcPeer.peerAcceptsMe || !pcPeer.peerPushesToMe) -> {
                val msg = if (!pcPeer.peerPushesToMe && !pcPeer.peerAcceptsMe) {
                    "电脑端未勾选与本机双向互通"
                } else if (!pcPeer.peerPushesToMe) {
                    "电脑端未勾选向本机推送"
                } else {
                    "电脑端未勾选接收本机剪贴板"
                }
                Triple(msg, null, null)
            }
            else -> null
        }

        if (warnData != null) {
            val warnBar = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(11).toFloat()
                    setColor(withAlpha(palette.amber, 32))
                    setStroke(dp(1), withAlpha(palette.amber, 100))
                }
            }
            val warnTv = TextView(appContext).apply {
                text = warnData.first
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(palette.inkPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            warnBar.addView(warnTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val actionLabel = warnData.second
            val actionBlock = warnData.third
            if (actionLabel != null && actionBlock != null) {
                val btn = TextView(appContext).apply {
                    text = actionLabel
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(palette.amber)
                    setPadding(dp(8), dp(2), dp(2), dp(2))
                    setOnClickListener {
                        runHaptic { buttonClick() }
                        actionBlock()
                    }
                }
                warnBar.addView(btn)
            }
            host.addView(
                warnBar,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                },
            )
        }

        // 4. Recent 5 Clipboard Entries
        val recent = st.snap.clipboard.entries.take(5)
        if (recent.isNotEmpty()) {
            val divider = View(appContext).apply { setBackgroundColor(withAlpha(palette.border, 160)) }
            host.addView(
                divider,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(6)
                },
            )
            val listCol = LinearLayout(appContext).apply { orientation = LinearLayout.VERTICAL }
            for ((idx, entry) in recent.withIndex()) {
                listCol.addView(
                    makeHistoryRow(entry, connected && st.snap.clipboard.config.enabled, palette),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = dp(4)
                    },
                )
            }
            host.addView(listCol)
        } else {
            val emptyTv = TextView(appContext).apply {
                text = if (connected) "暂无剪贴板记录" else "连接后显示最近记录"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(palette.inkMuted)
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(4))
            }
            host.addView(emptyTv)
        }
    }

    private fun makeHeaderChipButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(appContext).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(fgColor)
        gravity = Gravity.CENTER
        setPadding(dp(9), 0, dp(9), 0)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(bgColor)
        }
        setOnClickListener {
            runHaptic { buttonClick() }
            onClick()
        }
    }

    private fun makeFeedbackToggleChip(
        label: String,
        active: Boolean,
        palette: OverlayPalette,
        onClick: () -> Unit,
    ): TextView = TextView(appContext).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(if (active) palette.accent else palette.inkMuted)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(if (active) withAlpha(palette.accent, 34) else palette.insetBg)
            setStroke(dp(1), if (active) withAlpha(palette.accent, 145) else palette.border)
        }
        setOnClickListener {
            if (label != "震动") {
                runHaptic { buttonClick() }
            }
            onClick()
        }
    }

    private fun makeHistoryRow(
        entry: ClipboardEntry,
        canRepush: Boolean,
        palette: OverlayPalette,
    ): LinearLayout {
        val row = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(7), dp(7), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(11).toFloat()
                setColor(palette.insetBg)
            }
            setOnClickListener {
                dismissPopover()
                scope.launch {
                    val ok = clipboardSync.copyEntryToLocal(entry)
                    if (ok && isBallShown && controller.capsuleEnabled.value) {
                        val preview = if (entry.kind == "image") "已复制图片" else FloatingCapsuleFormatter.truncateSingleLine(entry.preview, 14)
                        showCapsule("✓ $preview", palette.mint, isError = false, durationMs = 1500L)
                    }
                }
            }
        }

        val kindTag = TextView(appContext).apply {
            text = if (entry.kind == "image") "图" else "文"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (entry.kind == "image") palette.accent else palette.inkSecondary)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(if (entry.kind == "image") withAlpha(palette.accent, 34) else withAlpha(palette.border, 90))
            }
        }
        row.addView(kindTag, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })

        val preview = TextView(appContext).apply {
            val raw = if (entry.kind == "image") entry.preview.ifBlank { "图片" } else (entry.text ?: entry.preview)
            text = FloatingCapsuleFormatter.truncateSingleLine(raw, 28)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.inkPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(preview, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (canRepush) {
            val repushBtn = TextView(appContext).apply {
                text = "↗"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(palette.accent)
                gravity = Gravity.CENTER
                contentDescription = "重推至电脑"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(withAlpha(palette.accent, 26))
                }
                setOnClickListener {
                    runHaptic { buttonClick() }
                    client.applyClipboardEntry(entry.id)
                    dismissPopover()
                    if (controller.capsuleEnabled.value) {
                        showCapsule("↗ 已重推至电脑", palette.mint, isError = false, durationMs = 1500L)
                    }
                }
            }
            row.addView(repushBtn, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(6) })
        }
        return row
    }

    private fun dismissPopover() {
        popoverJob?.cancel()
        popoverJob = null
        val root = popoverRoot ?: return
        popoverRoot = null
        runCatching { wm.removeViewImmediate(root) }
        scheduleIdleTuck()
    }

    private fun openMainApp() {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { appContext.startActivity(intent) }
    }

    private fun applyBallVisualState(ball: FloatingBallView) {
        val palette = currentPalette()
        val connState = client.connectionState.value
        val statusColor = when (connState) {
            ConnectionState.CONNECTED -> palette.mint
            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> palette.amber
            else -> palette.danger
        }
        ball.updateState(
            palette = palette,
            statusColor = statusColor,
        )
    }

    private fun currentPalette(): OverlayPalette {
        val sysDark = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = when (prefs.themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> sysDark
        }
        return if (isDark) {
            OverlayPalette(
                isDark = true,
                surface = 0xFF22213C.toInt(),
                cardBg = 0xFF2A2949.toInt(),
                insetBg = 0xFF1A1932.toInt(),
                border = 0x55A5B4FC,
                inkPrimary = 0xFFF1F4FF.toInt(),
                inkSecondary = 0xFFC5CEEE.toInt(),
                inkMuted = 0xFF9AA6CE.toInt(),
                accent = 0xFF818CF8.toInt(),
                mint = 0xFF34D399.toInt(),
                amber = 0xFFF5A524.toInt(),
                danger = 0xFFFB7185.toInt(),
            )
        } else {
            OverlayPalette(
                isDark = false,
                surface = 0xFFF3F5FC.toInt(),
                cardBg = 0xFFFFFFFF.toInt(),
                insetBg = 0xFFEFF2F9.toInt(),
                border = 0x385B5CE6,
                inkPrimary = 0xFF16162E.toInt(),
                inkSecondary = 0xFF484E6B.toInt(),
                inkMuted = 0xFF6B7290.toInt(),
                accent = 0xFF5B5CE6.toInt(),
                mint = 0xFF10B981.toInt(),
                amber = 0xFFF5A524.toInt(),
                danger = 0xFFE11D48.toInt(),
            )
        }
    }

    private fun queryScreenBounds(): ScreenBounds {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            ScreenBounds(
                width = metrics.bounds.width(),
                height = metrics.bounds.height(),
                topInset = insets.top,
                bottomInset = insets.bottom,
            )
        } else {
            val dm = appContext.resources.displayMetrics
            val statusRes = appContext.resources.getIdentifier("status_bar_height", "dimen", "android")
            val topInset = if (statusRes > 0) appContext.resources.getDimensionPixelSize(statusRes) else dp(24)
            ScreenBounds(
                width = dm.widthPixels,
                height = dm.heightPixels,
                topInset = topInset,
                bottomInset = dp(16),
            )
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), appContext.resources.displayMetrics)
            .roundToInt()

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private class PopoverRootFrame(
        context: Context,
        private val onDismiss: () -> Unit,
    ) : FrameLayout(context) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(Color.argb(46, 8, 10, 22))
            setOnClickListener { onDismiss() }
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                onDismiss()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    private inner class FloatingBallView(
        context: Context,
        private val visualSizePx: Int,
    ) : View(context) {
        private var palette = currentPalette()
        private var statusColor = palette.amber
        private var pressedDown = false

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val rectTmp = RectF()

        fun updateState(palette: OverlayPalette, statusColor: Int) {
            this.palette = palette
            this.statusColor = statusColor
            invalidate()
        }

        fun setPressedVisual(pressed: Boolean) {
            pressedDown = pressed
            animate()
                .scaleX(if (pressed) 0.91f else 1f)
                .scaleY(if (pressed) 0.91f else 1f)
                .setDuration(90L)
                .start()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val radius = visualSizePx / 2f

            // Concentric ambient halo ring (strictly centered at cx, cy)
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = if (palette.isDark) Color.argb(95, 0, 0, 0) else Color.argb(42, 20, 26, 60)
            canvas.drawCircle(cx, cy, radius + dp(2).toFloat(), fillPaint)

            // Main ball surface
            fillPaint.color = if (pressedDown) palette.insetBg else palette.cardBg
            canvas.drawCircle(cx, cy, radius, fillPaint)

            // Concentric outer ring expressing connection state (mint / amber / danger)
            strokePaint.strokeWidth = dp(2).toFloat()
            strokePaint.color = statusColor
            canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth / 2f, strokePaint)

            // Minimal crisp clipboard glyph
            val bodyW = radius * 0.66f
            val bodyH = radius * 0.78f
            val left = cx - bodyW / 2f
            val top = cy - bodyH / 2f + dp(1).toFloat()
            iconPaint.color = palette.inkPrimary
            iconPaint.strokeWidth = dp(2).toFloat() * 0.9f
            rectTmp.set(left, top, left + bodyW, top + bodyH)
            canvas.drawRoundRect(rectTmp, dp(3).toFloat(), dp(3).toFloat(), iconPaint)

            val clipW = bodyW * 0.48f
            val clipH = dp(4).toFloat()
            rectTmp.set(cx - clipW / 2f, top - clipH / 2f, cx + clipW / 2f, top + clipH / 2f)
            fillPaint.color = palette.cardBg
            canvas.drawRoundRect(rectTmp, dp(2).toFloat(), dp(2).toFloat(), fillPaint)
            canvas.drawRoundRect(rectTmp, dp(2).toFloat(), dp(2).toFloat(), iconPaint)

            // Two horizontal text strokes inside clipboard glyph
            val lineStart = left + bodyW * 0.24f
            val lineEnd = left + bodyW * 0.76f
            val lineY1 = top + bodyH * 0.46f
            val lineY2 = top + bodyH * 0.69f
            iconPaint.color = palette.accent
            canvas.drawLine(lineStart, lineY1, lineEnd, lineY1, iconPaint)
            canvas.drawLine(lineStart, lineY2, lineEnd - bodyW * 0.14f, lineY2, iconPaint)
        }
    }

    private class RippleOverlayView(
        context: Context,
        private val baseRadiusPx: Float,
        private val maxExpandPx: Float,
        private val strokeWidthPx: Float,
        private val rippleColor: Int,
    ) : View(context) {
        private var progress = 0f
        private var animator: ValueAnimator? = null
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
        }

        fun start(onEnd: () -> Unit) {
            animator?.cancel()
            var endedByCancel = false
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 520L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        endedByCancel = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!endedByCancel) onEnd()
                    }
                })
                start()
            }
        }

        fun cancel() {
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: Canvas) {
            if (progress <= 0f || progress >= 1f) return
            val cx = width / 2f
            val cy = height / 2f
            val radius = baseRadiusPx + maxExpandPx * progress
            val alpha = ((1f - progress) * 205f).roundToInt().coerceIn(0, 255)
            ringPaint.color = Color.argb(
                alpha,
                Color.red(rippleColor),
                Color.green(rippleColor),
                Color.blue(rippleColor),
            )
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }
    }

    private inner class CloseZoneView(
        context: Context,
        private val palette: OverlayPalette,
    ) : View(context) {
        private var highlighted = false
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        fun setHighlighted(active: Boolean) {
            highlighted = active
            animate()
                .scaleX(if (active) 1.16f else 1f)
                .scaleY(if (active) 1.16f else 1f)
                .setDuration(130L)
                .start()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val radius = closeZoneSizePx / 2f
            fillPaint.color = if (highlighted) palette.danger else Color.argb(215, 24, 26, 38)
            canvas.drawCircle(cx, cy, radius, fillPaint)
            strokePaint.strokeWidth = dp(1).toFloat() * 1.5f
            strokePaint.color = if (highlighted) Color.WHITE else Color.argb(120, 255, 255, 255)
            canvas.drawCircle(cx, cy, radius - dp(1).toFloat(), strokePaint)

            val half = radius * 0.30f
            crossPaint.color = Color.WHITE
            crossPaint.strokeWidth = dp(2).toFloat() * 1.15f
            canvas.drawLine(cx - half, cy - half, cx + half, cy + half, crossPaint)
            canvas.drawLine(cx + half, cy - half, cx - half, cy + half, crossPaint)
        }
    }

    companion object {
        private const val IDLE_DELAY_MS = 3000L
        private const val LONG_PRESS_TIMEOUT_MS = 320L
    }
}
