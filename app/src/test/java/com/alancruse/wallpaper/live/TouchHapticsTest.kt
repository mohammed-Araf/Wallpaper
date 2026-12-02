package com.alancruse.wallpaper.live

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchHapticsTest {

    @Test
    fun missingOrBlankTypeDefaultsToTouch() {
        assertEquals(TouchHaptics.ParsedNudge("touch", 0), TouchHaptics.parsePayload(null, null))
        assertEquals(TouchHaptics.ParsedNudge("touch", 0), TouchHaptics.parsePayload("", 1_500))
        assertEquals(TouchHaptics.ParsedNudge("touch", 0), TouchHaptics.parsePayload("   ", 5_000))
        assertEquals(TouchHaptics.ParsedNudge("touch", 0), TouchHaptics.parsePayload("touch", 3_000))
    }

    @Test
    fun hugMsClampedTo800Through10000() {
        assertEquals(TouchHaptics.ParsedNudge("hug", 800), TouchHaptics.parsePayload("hug", null as Long?))
        assertEquals(TouchHaptics.ParsedNudge("hug", 800), TouchHaptics.parsePayload("hug", 0))
        assertEquals(TouchHaptics.ParsedNudge("hug", 800), TouchHaptics.parsePayload("hug", 799))
        assertEquals(TouchHaptics.ParsedNudge("hug", 800), TouchHaptics.parsePayload("hug", 800))
        assertEquals(TouchHaptics.ParsedNudge("hug", 4_200), TouchHaptics.parsePayload("hug", 4_200))
        assertEquals(TouchHaptics.ParsedNudge("hug", 10_000), TouchHaptics.parsePayload("hug", 10_000))
        assertEquals(TouchHaptics.ParsedNudge("hug", 10_000), TouchHaptics.parsePayload("hug", 25_000))
    }

    @Test
    fun unknownTypePreservedForFallbackScene() {
        assertEquals(TouchHaptics.ParsedNudge("wave", 0), TouchHaptics.parsePayload("wave", 1_200))
    }

    @Test
    fun touchWaveformMatchesHeartbeatSpec() {
        val w = TouchHaptics.touchWaveform()
        assertArrayEquals(longArrayOf(0L, 60L, 120L, 90L), w.timings)
        assertArrayEquals(intArrayOf(0, 180, 0, 255), w.amplitudes)
    }

    @Test
    fun hugWaveformTotalDurationMatchesClampedMsAndAmplitudesValid() {
        for (inputMs in listOf(0, 400, 800, 1_200, 2_500, 5_000, 10_000, 15_000)) {
            val expected = inputMs.coerceIn(800, 10_000).toLong()
            val w = TouchHaptics.hugWaveform(inputMs)
            assertEquals("timings/amplitudes length mismatch for $inputMs", w.timings.size, w.amplitudes.size)
            assertEquals("total duration mismatch for $inputMs", expected, w.timings.sum())
            assertTrue("amplitudes out of 0..255 for $inputMs", w.amplitudes.all { it in 0..255 })
            val onAmps = w.amplitudes.filterIndexed { index, _ -> index % 2 == 1 }
            val offAmps = w.amplitudes.filterIndexed { index, _ -> index % 2 == 0 }
            assertTrue("active pulse amplitudes must be in 1..255 for $inputMs", onAmps.all { it in 1..255 })
            assertTrue("silent segments must be 0 for $inputMs", offAmps.all { it == 0 })

            val n = w.timings.size
            assertTrue(n >= 6)
            assertEquals(60L, w.timings[n - 3])
            assertEquals(120L, w.timings[n - 2])
            assertEquals(90L, w.timings[n - 1])
            assertEquals(180, w.amplitudes[n - 3])
            assertEquals(0, w.amplitudes[n - 2])
            assertEquals(255, w.amplitudes[n - 1])
        }
    }

    @Test
    fun hugWaveformSwellRampsUpThenDown() {
        val w = TouchHaptics.hugWaveform(4_000)
        // Exclude leading 0 and trailing 3 heartbeat entries; active swell pulses are odd indices.
        val swellOnAmps = w.amplitudes.dropLast(3).filterIndexed { index, _ -> index % 2 == 1 }
        assertTrue(swellOnAmps.size >= 5)
        val peak = swellOnAmps.max()
        assertTrue(peak > swellOnAmps.first())
        assertTrue(peak > swellOnAmps.last())
    }
}
