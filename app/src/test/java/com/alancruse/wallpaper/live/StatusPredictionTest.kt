package com.alancruse.wallpaper.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StatusPredictionTest {
    private val min = 60_000L
    private val hour = 3_600_000L

    // UTC midnight + offset helpers (2026-12-02 00:00 UTC)
    private val utcMidnight = 1796169600000L
    private val noon = utcMidnight + 12 * hour     // 12:00 UTC
    private val night = utcMidnight + 23 * hour    // 23:00 UTC
    private val morning = utcMidnight + 10 * hour  // 10:00 UTC

    @Test
    fun nullStatsReturnsNoneAndZeroSince() {
        assertEquals(Status.NONE, Status.effective(null, noon))
        assertEquals(0L, Status.since(null, noon))
    }

    @Test
    fun ghostStaysAsIs() {
        val since = noon - 25 * min
        val st = LiveStats(status = Status.GHOST, statusAt = since, updatedAt = noon)
        assertEquals(Status.GHOST, Status.effective(st, noon))
        assertEquals(since, Status.since(st, noon))
    }

    @Test
    fun neverReturnsAwayOrNoneWhenStatsExist() {
        for (raw in listOf(Status.AWAY, Status.NONE, Status.PHONE, Status.CHARGE, Status.WALK)) {
            val st = LiveStats(status = raw, statusAt = noon - 10 * min, updatedAt = noon)
            val eff = Status.effective(st, noon)
            assertNotEquals(Status.AWAY, eff)
            assertNotEquals(Status.NONE, eff)
        }
    }

    @Test
    fun nightRestPredictsSleep() {
        val st = LiveStats(status = Status.AWAY, statusAt = night - 35 * min, updatedAt = night)
        assertEquals(Status.SLEEP, Status.effective(st, night))
        assertEquals(night - 35 * min, Status.since(st, night))

        val chargingNight = LiveStats(status = Status.CHARGE, statusAt = night - 25 * min, updatedAt = night, charging = true)
        assertEquals(Status.SLEEP, Status.effective(chargingNight, night))

        // Long rest (>4h) ending in night-ish morning stays SLEEP
        val morningRest = LiveStats(status = Status.AWAY, statusAt = morning - 7 * hour, updatedAt = morning)
        assertEquals(Status.SLEEP, Status.effective(morningRest, morning))
    }

    @Test
    fun daytimeTwoHourRestPredictsBusy() {
        val st = LiveStats(status = Status.AWAY, statusAt = noon - 2 * hour, updatedAt = noon)
        assertEquals(Status.BUSY, Status.effective(st, noon))
        assertEquals(noon - 2 * hour, Status.since(st, noon))
    }

    @Test
    fun daytimeShortRestPredictsIdle() {
        val st = LiveStats(status = Status.AWAY, statusAt = noon - 20 * min, updatedAt = noon)
        assertEquals(Status.IDLE, Status.effective(st, noon))
        assertEquals(noon - 20 * min, Status.since(st, noon))
    }

    @Test
    fun restRightAfterWalkingPredictsOut() {
        val walkedUntil = noon - 15 * min
        val restStart = noon - 10 * min
        val st = LiveStats(
            status = Status.AWAY,
            statusAt = restStart,
            updatedAt = noon,
            lastMove = Status.WALK,
            lastMoveAt = walkedUntil,
        )
        assertEquals(Status.OUT, Status.effective(st, noon))
        assertEquals(restStart, Status.since(st, noon))
    }

    @Test
    fun stalePhoneTreatedAsRestFromUpdatedAt() {
        val lastSeen = noon - 60 * min
        val st = LiveStats(status = Status.PHONE, statusAt = noon - 90 * min, updatedAt = lastSeen)
        assertEquals(Status.BUSY, Status.effective(st, noon))
        assertEquals(lastSeen, Status.since(st, noon))

        val recentStale = LiveStats(status = Status.MUSIC, statusAt = noon - 40 * min, updatedAt = noon - 25 * min)
        assertEquals(Status.IDLE, Status.effective(recentStale, noon))
        assertEquals(noon - 25 * min, Status.since(recentStale, noon))
    }

    @Test
    fun staleMovementPredictsOutFromUpdatedAt() {
        val lastSeen = noon - 35 * min
        val st = LiveStats(status = Status.WALK, statusAt = noon - 50 * min, updatedAt = lastSeen)
        assertEquals(Status.OUT, Status.effective(st, noon))
        assertEquals(lastSeen, Status.since(st, noon))
    }
}
