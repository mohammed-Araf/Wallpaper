package com.alancruse.wallpaper.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.alancruse.wallpaper.pairing.PairingPrefs
import java.util.Locale

/**
 * Helper for OEM Auto-start / background-run settings screens on brands that
 * restrict background restarts when swiped away or after reboot.
 */
object AutoStart {

    private fun componentsForBrand(): List<ComponentName> =
        when (Build.MANUFACTURER.lowercase(Locale.US)) {
            "xiaomi", "redmi", "poco" -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            "oppo", "realme", "oneplus" -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            )
            "vivo", "iqoo" -> listOf(
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            )
            "huawei", "honor" -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            "samsung" -> listOf(
                ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                ComponentName("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            )
            "asus" -> listOf(
                ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity"),
            )
            "letv" -> listOf(
                ComponentName("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"),
            )
            else -> emptyList()
        }

    fun isSupported(): Boolean = componentsForBrand().isNotEmpty()

    fun isGranted(ctx: Context): Boolean = !isSupported() || PairingPrefs(ctx).autoStartConfirmed

    fun markConfirmed(ctx: Context) {
        PairingPrefs(ctx).autoStartConfirmed = true
    }

    fun open(ctx: Context) {
        val pm = ctx.packageManager
        for (component in componentsForBrand()) {
            val intent = Intent().setComponent(component).apply {
                if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(pm) != null) {
                try {
                    ctx.startActivity(intent)
                    return
                } catch (_: Exception) {
                    // Try the next known OEM activity
                }
            }
        }
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", ctx.packageName, null),
        ).apply {
            if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(fallback)
        } catch (_: Exception) {}
    }
}
