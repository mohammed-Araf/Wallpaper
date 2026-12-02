package com.alancruse.wallpaper.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure payload parsing, waveform builders, and vibration playback for touch & hug nudges.
 */
object TouchHaptics {
    const val TYPE_TOUCH = "touch"
    const val TYPE_HUG = "hug"
    const val MIN_HUG_MS = 800
    const val MAX_HUG_MS = 10_000
    const val COOLDOWN_TOUCH_MS = 3_000L
    const val COOLDOWN_HUG_MS = 8_000L

    data class ParsedNudge(val type: String, val ms: Int)

    data class Waveform(val timings: LongArray, val amplitudes: IntArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Waveform) return false
            return timings.contentEquals(other.timings) && amplitudes.contentEquals(other.amplitudes)
        }

        override fun hashCode(): Int = 31 * timings.contentHashCode() + amplitudes.contentHashCode()
    }

    /** Normalizes a nudge payload from Firebase (missing type -> "touch", hug ms -> 800..10000). */
    fun parsePayload(rawType: String?, rawMs: Long?): ParsedNudge {
        val cleanType = rawType?.trim()?.takeIf { it.isNotEmpty() } ?: TYPE_TOUCH
        return when (cleanType) {
            TYPE_HUG -> {
                val clamped = (rawMs ?: MIN_HUG_MS.toLong())
                    .coerceIn(MIN_HUG_MS.toLong(), MAX_HUG_MS.toLong())
                    .toInt()
                ParsedNudge(TYPE_HUG, clamped)
            }
            TYPE_TOUCH -> ParsedNudge(TYPE_TOUCH, 0)
            else -> ParsedNudge(cleanType, 0)
        }
    }

    fun parsePayload(rawType: String?, rawMs: Int?): ParsedNudge = parsePayload(rawType, rawMs?.toLong())

    /** Two-beat "ba-dum" heartbeat waveform for touches. */
    fun touchWaveform(): Waveform = Waveform(
        timings = longArrayOf(0L, 60L, 120L, 90L),
        amplitudes = intArrayOf(0, 180, 0, 255),
    )

    /**
     * Soft swelling waveform lasting [ms] (clamped to 800..10000): repeating ~400 ms gentle
     * pulses ramping up then down, ending with a heartbeat.
     */
    fun hugWaveform(ms: Int): Waveform {
        val total = ms.coerceIn(MIN_HUG_MS, MAX_HUG_MS).toLong()
        val heartbeatMs = 270L // 60 + 120 + 90
        val swellBudget = total - heartbeatMs
        val count = ((swellBudget + 200L) / 400L).toInt().coerceAtLeast(1)

        val timings = ArrayList<Long>(count * 2 + 4)
        val amps = ArrayList<Int>(count * 2 + 4)
        // Leading 0 ms silent marker keeps even/odd OFF/ON parity when amplitude control is absent.
        timings.add(0L)
        amps.add(0)

        var remaining = swellBudget
        val baseDur = swellBudget / count
        for (i in 0 until count) {
            val dur = if (i == count - 1) remaining else baseDur
            remaining -= dur
            val off = (dur * 3L / 10L).coerceIn(60L, dur / 2L)
            val on = dur - off
            val phase = (i + 0.5f) / count.toFloat()
            val swell = sin(phase * PI).toFloat()
            val amp = (55f + 120f * swell).roundToInt().coerceIn(1, 255)
            timings.add(on)
            amps.add(amp)
            timings.add(off)
            amps.add(0)
        }

        // Ending heartbeat
        timings.add(60L); amps.add(180)
        timings.add(120L); amps.add(0)
        timings.add(90L); amps.add(255)

        return Waveform(timings.toLongArray(), amps.toIntArray())
    }

    /** Plays the incoming touch or hug vibration on the receiver's phone unless ringer is silent. */
    fun playIncoming(context: Context, type: String, ms: Int) {
        if (type == TYPE_HUG) playHug(context, ms, respectRinger = true)
        else playTouch(context, respectRinger = true)
    }

    fun playTouch(context: Context, respectRinger: Boolean = true) {
        playWaveform(context, touchWaveform(), respectRinger)
    }

    fun playHug(context: Context, ms: Int, respectRinger: Boolean = true) {
        playWaveform(context, hugWaveform(ms), respectRinger)
    }

    @SuppressLint("MissingPermission")
    private fun playWaveform(context: Context, wave: Waveform, respectRinger: Boolean) {
        if (respectRinger) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am?.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        }
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        if (!vibrator.hasVibrator()) return

        val effect = if (vibrator.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(wave.timings, wave.amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(wave.timings, -1)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_COMMUNICATION_REQUEST)
                .build()
            vibrator.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, attrs)
        }
    }
}
