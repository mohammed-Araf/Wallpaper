package com.alancruse.wallpaper.live

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NudgeDecisionTest {
    private val now = 1_800_000_000_000L

    @Test
    fun ownNudgeIsIgnoredEvenWhenFreshOrSimulated() {
        assertEquals(
            LiveTracker.NudgeDecision.IGNORED_OWN,
            LiveTracker.decideNudge(at = now - 1_000L, now = now, seen = 0L, from = "me", me = "me", simulated = false),
        )
        assertEquals(
            LiveTracker.NudgeDecision.IGNORED_OWN,
            LiveTracker.decideNudge(at = now - 1_000L, now = now, seen = 0L, from = "me", me = "me", simulated = true),
        )
    }

    @Test
    fun alreadySeenNudgeIsIgnored() {
        assertEquals(
            LiveTracker.NudgeDecision.IGNORED_SEEN,
            LiveTracker.decideNudge(at = now - 5_000L, now = now, seen = now - 5_000L, from = "partner", me = "me"),
        )
        assertEquals(
            LiveTracker.NudgeDecision.IGNORED_SEEN,
            LiveTracker.decideNudge(at = now - 10_000L, now = now, seen = now - 5_000L, from = "partner", me = "me"),
        )
    }

    @Test
    fun staleNudgeIsIgnoredBeyondFifteenMinutes() {
        assertEquals(
            LiveTracker.NudgeDecision.IGNORED_STALE,
            LiveTracker.decideNudge(
                at = now - LiveTracker.NUDGE_STALE_MS - 1L,
                now = now,
                seen = 0L,
                from = "partner",
                me = "me",
            ),
        )
        assertEquals(
            LiveTracker.NudgeDecision.PLAYED,
            LiveTracker.decideNudge(
                at = now - LiveTracker.NUDGE_STALE_MS,
                now = now,
                seen = 0L,
                from = "partner",
                me = "me",
            ),
        )
    }

    @Test
    fun simulatedNudgeBypassesSeenAndStaleChecks() {
        assertEquals(
            LiveTracker.NudgeDecision.PLAYED,
            LiveTracker.decideNudge(
                at = now - LiveTracker.NUDGE_STALE_MS - 60_000L,
                now = now,
                seen = now,
                from = "partner",
                me = "me",
                simulated = true,
            ),
        )
    }

    @Test
    fun freshUnseenPartnerNudgePlays() {
        assertEquals(
            LiveTracker.NudgeDecision.PLAYED,
            LiveTracker.decideNudge(
                at = now - 2_000L,
                now = now,
                seen = now - 10_000L,
                from = "partner",
                me = "me",
            ),
        )
        assertEquals(
            LiveTracker.NudgeDecision.PLAYED,
            LiveTracker.decideNudge(
                at = now - 2_000L,
                now = now,
                seen = 0L,
                from = "sim-partner",
                me = null,
            ),
        )
    }
}
