package com.alancruse.wallpaper.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

/** Handles the "Send one back 💗" action on touch/hug notifications. */
class NudgeReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_SEND_BACK) return
        val roomId = intent.getStringExtra(EXTRA_ROOM_ID)?.takeIf { it.isNotBlank() } ?: return
        val toUid = intent.getStringExtra(EXTRA_TO_UID)?.takeIf { it.isNotBlank() } ?: return
        LiveTracker.nudge(roomId, toUid, TouchHaptics.TYPE_TOUCH, 0)
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        if (notifId != 0) {
            try { NotificationManagerCompat.from(context).cancel(notifId) } catch (_: SecurityException) {}
        }
    }

    companion object {
        const val ACTION_SEND_BACK = "com.alancruse.wallpaper.ACTION_NUDGE_SEND_BACK"
        const val EXTRA_ROOM_ID = "room_id"
        const val EXTRA_TO_UID = "to_uid"
        const val EXTRA_NOTIF_ID = "notif_id"
    }
}
