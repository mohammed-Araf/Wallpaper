package com.alancruse.wallpaper.live

import com.alancruse.wallpaper.wallpaper.sentReactionActive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentReactionTest {
    private val base = 1_800_000_000_000L

    @Test
    fun hugWithinWindowIsActive() {
        // Short hug (1_000 ms) uses minimum 4_000 ms window.
        assertTrue(sentReactionActive(now = base + 3_999L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 1_000, nudgedAt = 0L))
        // Longer hug (5_000 ms) uses ms + 1_500 = 6_500 ms window.
        assertTrue(sentReactionActive(now = base + 6_499L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 5_000, nudgedAt = 0L))
    }

    @Test
    fun hugExpiredAtAndPastWindowIsInactive() {
        assertFalse(sentReactionActive(now = base + 4_000L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 1_000, nudgedAt = 0L))
        assertFalse(sentReactionActive(now = base + 6_500L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 5_000, nudgedAt = 0L))
        assertFalse(sentReactionActive(now = base + 12_000L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 5_000, nudgedAt = 0L))
    }

    @Test
    fun touchUses3500MsWindow() {
        assertTrue(sentReactionActive(now = base, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = 0L))
        assertTrue(sentReactionActive(now = base + 3_499L, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = 0L))
        assertFalse(sentReactionActive(now = base + 3_500L, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = 0L))
        assertFalse(sentReactionActive(now = base + 5_000L, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = 0L))
    }

    @Test
    fun receivedNudgeNewerThanSentTakesPrecedence() {
        assertFalse(sentReactionActive(now = base + 1_000L, sentAt = base, sentType = TouchHaptics.TYPE_HUG, sentMs = 5_000, nudgedAt = base + 500L))
        assertFalse(sentReactionActive(now = base + 1_000L, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = base))
        // An older received nudge does not suppress a newer sent reaction.
        assertTrue(sentReactionActive(now = base + 1_000L, sentAt = base, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = base - 1_000L))
    }

    @Test
    fun unsetOrFutureSentAtIsInactive() {
        assertFalse(sentReactionActive(now = 1_000L, sentAt = 0L, sentType = TouchHaptics.TYPE_TOUCH, sentMs = 0, nudgedAt = 0L))
        assertFalse(sentReactionActive(now = base, sentAt = base + 500L, sentType = TouchHaptics.TYPE_HUG, sentMs = 3_000, nudgedAt = 0L))
    }
}
