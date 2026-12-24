package com.musehelm.app.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Tactile feedback engine tuned for Xiaomi 11's flagship X-Axis Linear Motor (Android 14 / HyperOS)
 * with USAGE_TOUCH attributes so system haptic channels always deliver crisp mechanical clicks.
 */
class HapticEngine(context: Context) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private fun vibrateTouch(effect: VibrationEffect) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                v.vibrate(effect, attrs)
            } else {
                v.vibrate(effect)
            }
        }
    }

    private fun supportsPrimitive(primitive: Int): Boolean {
        val v = vibrator ?: return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { v.areAllPrimitivesSupported(primitive) }.getOrDefault(false)
    }

    /** Crisp mechanical keycap press-down feedback. */
    fun keyDown() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.65f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else -> VibrationEffect.createOneShot(8, 90)
        }
        vibrateTouch(effect)
    }

    /** Ultra-subtle caret stepping detent on the dot-grid trackpad. */
    fun cursorTick() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.42f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else -> VibrationEffect.createOneShot(7, 65)
        }
        vibrateTouch(effect)
    }

    /** Satisfying tactile confirmation click for macros, tabs, and mouse clicks. */
    fun buttonClick() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.78f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            else -> VibrationEffect.createOneShot(14, 140)
        }
        vibrateTouch(effect)
    }

    /** Distinct heavier snap when toggling mode (Cursor <-> Mouse, Shift lock, Mute). */
    fun modeToggle() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> VibrationEffect.createOneShot(18, 175)
        }
        vibrateTouch(effect)
    }

    /** Tactile lift pulse when long-press picks up a keycap for reordering. */
    fun dragPickup() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.74f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> VibrationEffect.createOneShot(20, 155)
        }
        vibrateTouch(effect)
    }

    /** Crisp magnetic detent each time dragged keycap swaps with a neighbor. */
    fun dragSwap() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.56f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else -> VibrationEffect.createOneShot(10, 95)
        }
        vibrateTouch(effect)
    }

    fun voiceStart() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.82f)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> VibrationEffect.createOneShot(24, 170)
        }
        vibrateTouch(effect)
    }

    fun voiceDone() {
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK) &&
                supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.62f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.80f, 50)
                    .compose()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            else -> VibrationEffect.createWaveform(longArrayOf(0, 16, 45, 16), -1)
        }
        vibrateTouch(effect)
    }

    fun notifyAlert() {
        vibrateTouch(VibrationEffect.createWaveform(longArrayOf(0, 90, 70, 120, 70, 140), -1))
    }
}
