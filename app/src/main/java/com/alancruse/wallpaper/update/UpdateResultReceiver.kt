package com.alancruse.wallpaper.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val fromBackground = intent.getBooleanExtra(UpdateInstaller.EXTRA_FROM_BACKGROUND, false)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                UpdateManager.restoreReadyState(context)
                if (confirmIntent != null) {
                    if (fromBackground && !UpdateManager.isAppInForeground) {
                        UpdateNotifier.showUpdateReady(context, UpdateManager.readyVersionName(context))
                    } else {
                        try {
                            context.startActivity(confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) {
                            Log.w(TAG, "Unable to launch system update confirmation", e)
                            UpdateNotifier.showUpdateReady(context, UpdateManager.readyVersionName(context))
                        }
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "App update installed successfully")
                UpdateNotifier.cancel(context)
                UpdateManager.clearReady(context)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Log.i(TAG, "App update aborted: $message")
                UpdateManager.restoreReadyState(context)
            }

            else -> {
                Log.w(TAG, "App update status=$status message=$message")
                UpdateManager.restoreReadyState(context)
            }
        }
    }

    private companion object {
        const val TAG = "UpdateResultReceiver"
    }
}
