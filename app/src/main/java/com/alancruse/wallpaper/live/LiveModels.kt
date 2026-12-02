package com.alancruse.wallpaper.live

/** Today's activity numbers a user shares with their canvases (no location). */
data class LiveStats(
    val steps: Int = 0,
    val km: Float = 0f,
    val speed: Float = 0f,     // km/h
    val speedAt: Long = 0L,    // when speed was measured
    val day: String = "",
    val name: String = "",
    val updatedAt: Long = 0L,
    /** What I'm doing right now (see [Status]); only filled while I have a status sticker. */
    val status: String = "",
    /** When the current status (or rest period) began. */
    val statusAt: Long = 0L,
    /** Battery percent, -1 when unknown. */
    val battery: Int = -1,
    val charging: Boolean = false,
    /** My UTC offset in minutes, so others can tell when it's night for me. */
    val tz: Int = 0,
    /** Last time RIDE/CYCLE/WALK was active (epoch ms). */
    val lastMoveAt: Long = 0L,
    /** Which movement status was last active (ride, cycle, walk). */
    val lastMove: String = "",
)

/** Raw states published by the owner's phone; the renderer derives predicted states from rests and staleness. */
object Status {
    const val PHONE = "phone"
    const val RIDE = "ride"
    const val CYCLE = "cycle"
    const val WALK = "walk"
    const val MUSIC = "music"
    const val CHARGE = "charge"
    const val AWAY = "away"
    const val SLEEP = "sleep"   // derived only
    const val IDLE = "idle"     // derived only: phone down, short rest
    const val BUSY = "busy"     // derived only: long daytime rest (unplugged)
    const val OUT = "out"       // derived only: rest soon after movement, or stale movement
    /** Ghost mode: the owner paused sharing for a while. */
    const val GHOST = "ghost"
    const val NONE = ""

    val REST = setOf(AWAY, CHARGE)
    val MOVE = setOf(RIDE, CYCLE, WALK)

    private fun localHour(st: LiveStats, now: Long): Int =
        Math.floorMod(Math.floorDiv(now + st.tz * 60_000L, 3_600_000L), 24L).toInt()

    private fun night(st: LiveStats, now: Long): Boolean = localHour(st, now).let { it >= 22 || it < 9 }
    private fun nightIsh(st: LiveStats, now: Long): Boolean = localHour(st, now).let { it >= 20 || it < 12 }

    private fun restAt(st: LiveStats): Long = if (st.statusAt > 0L) st.statusAt else st.updatedAt

    private fun predictRest(st: LiveStats, restStart: Long, charging: Boolean, now: Long): String {
        val restDur = if (restStart > 0L) (now - restStart).coerceAtLeast(0L) else 0L
        val isNight = night(st, now)
        val isNightIsh = nightIsh(st, now)
        val sleep = (isNight && restDur > 30 * 60_000L) ||
            (charging && isNight && restDur > 20 * 60_000L) ||
            (isNightIsh && restDur > 4 * 3_600_000L)
        if (sleep) return SLEEP
        if (charging) return CHARGE
        val afterMove = st.lastMoveAt > 0L && restStart >= st.lastMoveAt && (restStart - st.lastMoveAt) < 20 * 60_000L
        if (afterMove && restDur < 3 * 3_600_000L) return OUT
        if (restDur > 45 * 60_000L) return BUSY
        return IDLE
    }

    /** What to show for [st] at [now]: predicts sleep/busy/out/idle from rests and treats stale reports as rest. */
    fun effective(st: LiveStats?, now: Long = System.currentTimeMillis()): String {
        if (st == null) return NONE
        val silent = if (st.updatedAt > 0L) (now - st.updatedAt).coerceAtLeast(0L) else 0L
        return when (st.status) {
            GHOST -> GHOST
            SLEEP, IDLE, BUSY, OUT -> st.status
            AWAY, CHARGE -> predictRest(st, restAt(st), st.status == CHARGE || st.charging, now)
            // The owner's phone stopped reporting: don't leave them moving forever.
            RIDE, CYCLE, WALK -> if (st.updatedAt > 0L && silent > 30 * 60_000L) OUT else st.status
            PHONE, MUSIC -> if (st.updatedAt > 0L && silent > 20 * 60_000L) {
                predictRest(st, st.updatedAt, charging = false, now = now)
            } else {
                st.status
            }
            NONE -> predictRest(st, restAt(st), charging = st.charging, now = now)
            else -> st.status
        }
    }

    /** Timestamp the avatar caption should count from (rest start, or updatedAt for stale data). */
    fun since(st: LiveStats?, now: Long = System.currentTimeMillis()): Long {
        if (st == null) return 0L
        val silent = if (st.updatedAt > 0L) (now - st.updatedAt).coerceAtLeast(0L) else 0L
        return when (st.status) {
            PHONE, MUSIC -> if (st.updatedAt > 0L && silent > 20 * 60_000L) st.updatedAt else st.statusAt
            RIDE, CYCLE, WALK -> if (st.updatedAt > 0L && silent > 30 * 60_000L) st.updatedAt else st.statusAt
            NONE -> restAt(st)
            else -> if (st.statusAt > 0L) st.statusAt else st.updatedAt
        }
    }
}

/** Rounded (~110 m) position, only written to canvases that hold a distance sticker. */
data class Presence(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val at: Long = 0L,
    val name: String = "",
)

object StickerKinds {
    val animated = listOf("a:heart", "a:star", "a:fire", "a:sun", "a:moon", "a:ghost", "a:party", "a:rainbow", "a:love")
    val widgets = listOf("w:me", "w:clock", "w:analog", "w:pet", "w:food", "w:countdown", "w:dist", "w:steps", "w:km", "w:speed", "w:steps_km", "w:speed_km", "w:board")

    fun isWidget(k: String) = k.startsWith("w:")
    /** Plain clocks: the viewer's own local time, no data shared. */
    fun isClock(k: String) = k == "w:clock" || k == "w:analog"
    /** Counts down to a date everyone in the room shares (StickerElement.until). */
    fun isCountdown(k: String) = k == "w:countdown"
    /** Drawn from the viewer's clock, so a still lock-screen image would go stale. */
    fun ticksLocally(k: String) = isClock(k) || isCountdown(k)
    /** A pet everyone in the canvas looks after together. */
    fun isPet(k: String) = k == "w:pet"
    /** Food you drop for the pet; it runs over and eats it. */
    fun isFood(k: String) = k == "w:food"
    fun needsStats(k: String) = isWidget(k) && k != "w:dist" && !ticksLocally(k) && !isPet(k) && !isFood(k)
    /** The avatar that acts out what its owner is doing. */
    fun needsStatus(k: String) = k == "w:me"
    fun needsActivity(k: String) = needsSteps(k) || needsStatus(k)
    fun needsSteps(k: String) = k in setOf("w:steps", "w:km", "w:steps_km", "w:board")
    fun needsLocation(k: String) = k in setOf("w:dist", "w:km", "w:speed", "w:speed_km", "w:board")
}

/** Read side used by the renderer. */
interface LiveSource {
    val myUid: String?
    fun stats(uid: String): LiveStats?
    fun presence(roomId: String): Map<String, Presence>
    /** When [uid] last nudged me (epoch ms), so their avatar can wave on my screen. */
    fun nudgedAt(uid: String): Long = 0L
    fun nudgeType(uid: String): String = TouchHaptics.TYPE_TOUCH
    fun nudgeMs(uid: String): Int = 0
    /** When I last sent a touch/hug to [uid] (epoch ms), so their avatar can react on my screen. */
    fun sentAt(uid: String): Long = 0L
    fun sentType(uid: String): String = TouchHaptics.TYPE_TOUCH
    fun sentMs(uid: String): Int = 0
}

fun haversineKm(a: Presence, b: Presence): Double {
    val r = 6371.0
    val dLat = Math.toRadians(b.lat - a.lat); val dLng = Math.toRadians(b.lng - a.lng)
    val h = Math.sin(dLat / 2).let { it * it } +
        Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.sin(dLng / 2).let { it * it }
    return 2 * r * Math.asin(Math.sqrt(h))
}
