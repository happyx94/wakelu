package com.lulabs.wakelu.alarm

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/*
 * Ring vibration (lane B). Alarm.vibrationPattern indexes [PATTERNS] (same order as Vibes.nameRes:
 * basic, heartbeat, ticktock, waltz). USAGE_ALARM so it is treated as an alarm vibration.
 */
object AlarmVibe {
    private const val TAG = "Wakelu"

    /** Waveforms: timings (ms, starting with an off delay) + amplitudes (0..255). Each loops from index 0. */
    private val PATTERNS: List<Pair<LongArray, IntArray>> = listOf(
        longArrayOf(0, 600, 400) to intArrayOf(0, 255, 0),
        longArrayOf(0, 90, 110, 160, 840) to intArrayOf(0, 200, 0, 255, 0),
        longArrayOf(0, 50, 450, 50, 450) to intArrayOf(0, 255, 0, 160, 0),
        longArrayOf(0, 220, 250, 90, 250, 90, 600) to intArrayOf(0, 255, 0, 170, 0, 170, 0),
    )

    fun vibrator(ctx: Context): Vibrator? = try {
        ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } catch (e: Exception) { null }

    fun effect(pattern: Int, repeat: Boolean): VibrationEffect {
        val (t, a) = PATTERNS[pattern.coerceIn(0, PATTERNS.size - 1)]
        return VibrationEffect.createWaveform(t, a, if (repeat) 0 else -1)
    }

    /** Start the looping alarm vibration. */
    fun start(ctx: Context, pattern: Int) {
        val v = vibrator(ctx) ?: return
        if (!v.hasVibrator()) return
        try {
            val e = effect(pattern, true)
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(e, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
            Log.i(TAG, "ring vibration start pattern=$pattern")
        } catch (e: Exception) {
            Log.w(TAG, "ring vibration failed: ${e.javaClass.simpleName}")
        }
    }

    /** One pass of the pattern (editor preview). */
    fun once(ctx: Context, pattern: Int) {
        val v = vibrator(ctx) ?: return
        try {
            val e = effect(pattern, false)
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(e, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
        } catch (e: Exception) { }
    }

    fun stop(ctx: Context) {
        try { vibrator(ctx)?.cancel() } catch (e: Exception) { }
    }
}
