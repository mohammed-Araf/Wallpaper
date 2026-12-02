package com.alancruse.wallpaper.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.alancruse.wallpaper.live.LiveTrackerService
import com.alancruse.wallpaper.pairing.PairingPrefs
import com.alancruse.wallpaper.ui.registerAlarms
import com.google.firebase.auth.FirebaseAuth

/**
 * Receives AlarmManager broadcasts to switch the active wallpaper canvas
 * at scheduled times. Also handles BOOT_COMPLETED and MY_PACKAGE_REPLACED
 * to re-register alarms and start [LiveTrackerService] when signed in.
 */
class WallpaperSwitchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = PairingPrefs(context)

        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Log.d("WallpaperSwitch", "${intent.action} — restoring alarms and live service")
            if (prefs.isAutoSwitchEnabled) {
                registerAlarms(context, prefs)
            }
            if (FirebaseAuth.getInstance().currentUser != null) {
                LiveTrackerService.start(context)
            }
            return
        }

        // Scheduled auto-switch
        val roomId = intent.getStringExtra("room_id") ?: return
        val roomType = intent.getStringExtra("room_type") ?: "group"
        val slotIndex = intent.getIntExtra("slot_index", -1)

        Log.d("WallpaperSwitch", "Switching wallpaper to room=$roomId type=$roomType (slot $slotIndex)")

        prefs.setActiveWallpaper(roomId, roomType)
        // The LiveWallpaperService's SharedPreferences listener will pick this up
    }
}
