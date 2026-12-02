package com.alancruse.wallpaper.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.alancruse.wallpaper.canvas.StickerElement
import com.alancruse.wallpaper.live.LiveTracker
import com.alancruse.wallpaper.live.StickerKinds
import com.alancruse.wallpaper.live.TouchHaptics
import com.alancruse.wallpaper.pairing.PairingPrefs
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug-only ADB simulator for Touch & Hug notifications, vibration, avatar reaction,
 * and optional Firebase RTDB round-trip verification.
 */
class TouchSimReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != null && intent.action != ACTION_SIM_TOUCH) return

        LiveTracker.init(context)

        val mode = intent?.getStringExtra("mode")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: MODE_INCOMING
        val rawType = intent?.getStringExtra("type")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: TouchHaptics.TYPE_HUG
        val rawMs = intent?.getIntExtra("ms", DEFAULT_MS) ?: DEFAULT_MS
        val parsed = TouchHaptics.parsePayload(rawType, rawMs)

        val prefs = PairingPrefs(context)
        val explicitRoom = intent?.getStringExtra("room")?.trim()?.takeIf { it.isNotEmpty() }
        val room = explicitRoom
            ?: prefs.getCoupleRoomId()
            ?: prefs.getGroupRoomIds().firstOrNull()
        val prefsPartnerUid = prefs.partnerUid?.takeIf { it.isNotBlank() }

        val pending = goAsync()
        val done = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        lateinit var timeoutRunnable: Runnable
        fun complete() {
            if (done.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutRunnable)
                pending.finish()
            }
        }
        timeoutRunnable = Runnable {
            if (done.compareAndSet(false, true)) {
                Log.w(TAG, "TouchSim timeout after ${TIMEOUT_MS}ms")
                pending.finish()
            }
        }
        mainHandler.postDelayed(timeoutRunnable, TIMEOUT_MS)

        if (mode != MODE_INCOMING && mode != MODE_ROUNDTRIP) {
            Log.w(TAG, "TouchSim unknown mode=$mode")
            complete()
            return
        }

        if (room == null) {
            if (mode == MODE_INCOMING) {
                LiveTracker.handleIncoming(
                    roomId = "sim-room",
                    from = prefsPartnerUid ?: FALLBACK_PARTNER_UID,
                    who = FALLBACK_PARTNER_NAME,
                    at = System.currentTimeMillis(),
                    type = parsed.type,
                    ms = parsed.ms,
                    simulated = true,
                )
                Log.i(TAG, "TouchSim incoming done")
            } else {
                Log.w(TAG, "TouchSim write ok=false err=no room configured")
            }
            complete()
            return
        }

        val db = FirebaseDatabase.getInstance().reference

        fun runMode(partnerUid: String, displayName: String) {
            if (done.get()) return
            when (mode) {
                MODE_INCOMING -> {
                    LiveTracker.handleIncoming(
                        roomId = room,
                        from = partnerUid,
                        who = displayName,
                        at = System.currentTimeMillis(),
                        type = parsed.type,
                        ms = parsed.ms,
                        simulated = true,
                    )
                    Log.i(TAG, "TouchSim incoming done")
                    complete()
                }
                MODE_ROUNDTRIP -> {
                    // Note: roundtrip really sends that touch/hug to the partner.
                    val started = LiveTracker.nudge(room, partnerUid, parsed.type, parsed.ms, force = true) { ok, err ->
                        if (done.get()) return@nudge
                        Log.i(TAG, "TouchSim write ok=$ok err=$err")
                        if (!ok) {
                            complete()
                            return@nudge
                        }
                        db.child("canvas_sessions").child(room).child("nudges").child(partnerUid)
                            .addListenerForSingleValueEvent(object : ValueEventListener {
                                override fun onDataChange(snapshot: DataSnapshot) {
                                    if (done.get()) return
                                    val rbFrom = snapshot.child("from").getValue(String::class.java)
                                    val rbType = snapshot.child("type").getValue(String::class.java)
                                    val rbMs = snapshot.child("ms").getValue(Long::class.java)
                                    val rbAt = snapshot.child("at").getValue(Long::class.java)
                                    val rbParsed = TouchHaptics.parsePayload(rbType, rbMs)
                                    val currentUid = FirebaseAuth.getInstance().currentUser?.uid
                                    val matches = rbFrom == currentUid &&
                                        rbParsed.type == parsed.type &&
                                        rbParsed.ms == parsed.ms &&
                                        (rbAt ?: 0L) > 0L
                                    Log.i(
                                        TAG,
                                        "TouchSim readback from=${rbFrom?.take(6)} type=$rbType ms=$rbMs at=$rbAt matches=$matches",
                                    )
                                    LiveTracker.handleIncoming(
                                        roomId = room,
                                        from = partnerUid,
                                        who = displayName,
                                        at = rbAt ?: System.currentTimeMillis(),
                                        type = rbParsed.type,
                                        ms = rbParsed.ms,
                                        simulated = true,
                                    )
                                    complete()
                                }

                                override fun onCancelled(error: DatabaseError) {
                                    if (done.get()) return
                                    Log.e(TAG, "TouchSim readback error=${error.message}")
                                    complete()
                                }
                            })
                    }
                    if (!started) {
                        Log.w(TAG, "TouchSim write ok=false err=not signed in")
                        complete()
                    }
                }
            }
        }

        val me = FirebaseAuth.getInstance().currentUser?.uid ?: prefs.currentUid
        db.child("canvas_sessions").child(room).child("stickers")
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (done.get()) return
                    val stickers = snapshot.children.mapNotNull { it.getValue(StickerElement::class.java) }
                    val partnerAvatar = if (prefsPartnerUid != null) {
                        stickers.firstOrNull { StickerKinds.needsStatus(it.kind) && it.owner == prefsPartnerUid }
                    } else {
                        stickers.firstOrNull {
                            StickerKinds.needsStatus(it.kind) && it.owner.isNotEmpty() && it.owner != me
                        }
                    }
                    val partnerUid = prefsPartnerUid ?: partnerAvatar?.owner ?: FALLBACK_PARTNER_UID
                    val displayName = partnerAvatar?.label?.trim()?.takeIf { it.isNotEmpty() }
                        ?: FALLBACK_PARTNER_NAME
                    runMode(partnerUid, displayName)
                }

                override fun onCancelled(error: DatabaseError) {
                    if (done.get()) return
                    Log.w(TAG, "TouchSim stickers read failed err=${error.message}")
                    runMode(prefsPartnerUid ?: FALLBACK_PARTNER_UID, FALLBACK_PARTNER_NAME)
                }
            })
    }

    companion object {
        private const val TAG = "TouchHug"
        const val ACTION_SIM_TOUCH = "com.alancruse.wallpaper.SIM_TOUCH"
        private const val MODE_INCOMING = "incoming"
        private const val MODE_ROUNDTRIP = "roundtrip"
        private const val DEFAULT_MS = 4000
        private const val TIMEOUT_MS = 15_000L
        private const val FALLBACK_PARTNER_UID = "sim-partner"
        private const val FALLBACK_PARTNER_NAME = "Partner"
    }
}
