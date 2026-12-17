package com.musehelm.app.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Tactile feedback tuned for Xiaomi 11's flagship X-Axis Linear Motor (Android 11 / API 30+).
 */
class HapticEngine(context: Context) {
    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    fun cursorTick() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val comp = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.45f)
                .compose()
            v.vibrate(comp)
        } else {
            v.vibrate(VibrationEffect.createOneShot(10, 60))
        }
    }

    fun buttonClick() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val comp = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f)
                .compose()
            v.vibrate(comp)
        } else {
            v.vibrate(VibrationEffect.createOneShot(16, 120))
        }
    }

    fun voiceStart() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val comp = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.78f)
                .compose()
            v.vibrate(comp)
        } else {
            v.vibrate(VibrationEffect.createOneShot(24, 160))
        }
    }

    fun voiceDone() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val comp = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f, 55)
                .compose()
            v.vibrate(comp)
        } else {
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 18, 45, 16), -1))
        }
    }

    fun notifyAlert() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 110, 80, 140, 80, 160), -1))
    }
}
