package com.example.service

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Subtle, non-intrusive haptic cue helper (uses already-declared VIBRATE permission).
 */
object NexusHapticHelper {

    fun pulseSoft(context: Context) {
        vibratePattern(context, longArrayOf(0L, 16L), intArrayOf(0, 90))
    }

    fun pulseConfirm(context: Context) {
        vibratePattern(context, longArrayOf(0L, 18L, 45L, 22L), intArrayOf(0, 110, 0, 150))
    }

    fun pulseSleep(context: Context) {
        vibratePattern(context, longArrayOf(0L, 26L, 40L, 14L), intArrayOf(0, 120, 0, 70))
    }

    private fun vibratePattern(context: Context, timings: LongArray, amplitudes: IntArray) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        }
    }
}
