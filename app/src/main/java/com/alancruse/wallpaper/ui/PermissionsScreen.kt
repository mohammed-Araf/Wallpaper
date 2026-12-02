package com.alancruse.wallpaper.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.alancruse.wallpaper.live.LiveTracker
import com.alancruse.wallpaper.live.LiveTrackerService
import com.alancruse.wallpaper.ui.components.*
import com.alancruse.wallpaper.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay

private enum class PermId {
    NOTIFICATIONS, EXACT_ALARMS, BATTERY, ACTIVITY, LOCATION, INSTALL_UPDATES, AUTO_START
}

private data class Perm(
    val id: PermId,
    val icon: ImageVector,
    val color: Color,
    val title: String,
    val reason: (Context) -> String,
    val dialogTitle: (Context) -> String,
    val dialogMessage: (Context) -> String,
    val granted: (Context) -> Boolean,
    val request: () -> Unit,
)

object AppPermissions {
    private fun granted(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun notifications(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        granted(ctx, Manifest.permission.POST_NOTIFICATIONS)

    fun exactAlarms(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    fun battery(ctx: Context) =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    fun activity(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        granted(ctx, Manifest.permission.ACTIVITY_RECOGNITION)

    fun locationForeground(ctx: Context) =
        granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ||
            granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** "All the time" — needed so distance & status keep updating while the app is closed. */
    fun location(ctx: Context) = locationForeground(ctx) &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    fun installUpdates(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        ctx.packageManager.canRequestPackageInstalls()

    fun autoStart(ctx: Context) = AutoStart.isGranted(ctx)

    fun allGranted(ctx: Context) =
        notifications(ctx) && exactAlarms(ctx) && battery(ctx) && activity(ctx) && location(ctx) &&
            installUpdates(ctx) && autoStart(ctx)

    fun missing(ctx: Context): List<String> = buildList {
        if (!notifications(ctx)) add("Notifications")
        if (!exactAlarms(ctx)) add("Scheduled switching")
        if (!battery(ctx)) add("Background sync")
        if (!activity(ctx)) add("Steps")
        if (!location(ctx)) add("Location")
        if (!installUpdates(ctx)) add("Install updates")
        if (!autoStart(ctx)) add("Auto-start")
    }
}

@SuppressLint("BatteryLife")
@Composable
fun PermissionsScreen(onDone: () -> Unit, onBack: (() -> Unit)? = null) {
    val c = LocalWallpaperColors.current
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }

    var notifDenied by remember { mutableStateOf(false) }
    var activityDenied by remember { mutableStateOf(false) }
    var locFgDenied by remember { mutableStateOf(false) }
    var locBgDenied by remember { mutableStateOf(false) }
    var activePermId by remember { mutableStateOf<PermId?>(null) }

    val pkg = remember(ctx) { Uri.fromParts("package", ctx.packageName, null) }

    fun openAppSettings() {
        try {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        } catch (_: Exception) {}
    }

    fun open(intent: Intent) {
        try {
            ctx.startActivity(intent)
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    fun onPermissionChange() {
        LiveTracker.refresh()
        if (FirebaseAuth.getInstance().currentUser != null) {
            LiveTrackerService.start(ctx)
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !AppPermissions.notifications(ctx)) notifDenied = true
        tick++
        onPermissionChange()
    }

    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !AppPermissions.activity(ctx)) activityDenied = true
        tick++
        onPermissionChange()
    }

    val fgLocationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (!AppPermissions.locationForeground(ctx)) locFgDenied = true
        tick++
        onPermissionChange()
    }

    val bgLocationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val hasBg = granted || AppPermissions.location(ctx)
        if (!hasBg) {
            locBgDenied = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                openAppSettings()
            }
        }
        tick++
        onPermissionChange()
    }

    val perms = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(
                Perm(
                    id = PermId.NOTIFICATIONS,
                    icon = Icons.Rounded.Notifications,
                    color = Tints.Red,
                    title = "Notifications",
                    reason = { "Needed for the always-on status notification" },
                    dialogTitle = { "Allow notifications" },
                    dialogMessage = {
                        if (notifDenied) "Tap Notifications and turn on Allow notifications."
                        else "Tap Open and allow notifications so your always-on status stays active."
                    },
                    granted = AppPermissions::notifications,
                    request = {
                        if (notifDenied) {
                            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                        } else {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(
                Perm(
                    id = PermId.EXACT_ALARMS,
                    icon = Icons.Rounded.Schedule,
                    color = Tints.Indigo,
                    title = "Scheduled switching",
                    reason = { "Switches wallpapers on time" },
                    dialogTitle = { "Allow alarms & reminders" },
                    dialogMessage = { "Turn on Allow setting alarms and reminders so wallpapers switch on time." },
                    granted = AppPermissions::exactAlarms,
                    request = { open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)) },
                )
            )
            add(
                Perm(
                    id = PermId.BATTERY,
                    icon = Icons.Rounded.BatteryChargingFull,
                    color = Tints.Green,
                    title = "Background sync",
                    reason = { "Keeps the app running in the background" },
                    dialogTitle = { "Allow background usage" },
                    dialogMessage = { "Allow WallPaper to run without battery restrictions so live status keeps updating." },
                    granted = AppPermissions::battery,
                    request = { open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) },
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(
                Perm(
                    id = PermId.ACTIVITY,
                    icon = Icons.Rounded.DirectionsWalk,
                    color = Tints.Teal,
                    title = "Steps",
                    reason = { "Detects walking, cycling and riding" },
                    dialogTitle = { "Allow physical activity" },
                    dialogMessage = {
                        if (activityDenied) "Tap Permissions → Physical activity → Allow."
                        else "Tap Open and allow physical activity so walking, cycling, and riding are detected."
                    },
                    granted = AppPermissions::activity,
                    request = {
                        if (activityDenied) openAppSettings()
                        else activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                )
            )
            add(
                Perm(
                    id = PermId.LOCATION,
                    icon = Icons.Rounded.NearMe,
                    color = Tints.Blue,
                    title = "Location",
                    reason = { context ->
                        if (AppPermissions.locationForeground(context) && !AppPermissions.location(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            "Pick \"Allow all the time\" in Location settings"
                        } else {
                            "Allow all the time so distance & riding update while closed"
                        }
                    },
                    dialogTitle = { context ->
                        if (AppPermissions.locationForeground(context)) "Allow location all the time"
                        else "Allow location access"
                    },
                    dialogMessage = { context ->
                        when {
                            !AppPermissions.locationForeground(context) && locFgDenied ->
                                "Tap Permissions → Location → Allow all the time."
                            !AppPermissions.locationForeground(context) ->
                                "Tap Open and choose While using the app first, then allow all the time."
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || locBgDenied ->
                                "Tap Permissions → Location → Allow all the time."
                            else ->
                                "Choose Allow all the time so distance and riding update while closed."
                        }
                    },
                    granted = AppPermissions::location,
                    request = {
                        if (!AppPermissions.locationForeground(ctx)) {
                            if (locFgDenied) openAppSettings()
                            else fgLocationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !AppPermissions.location(ctx)) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || locBgDenied) {
                                openAppSettings()
                            } else {
                                bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            }
                        }
                    },
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) add(
                Perm(
                    id = PermId.INSTALL_UPDATES,
                    icon = Icons.Rounded.SystemUpdate,
                    color = Tints.Purple,
                    title = "Install updates",
                    reason = { "Lets the app update itself from new releases" },
                    dialogTitle = { "Allow app updates" },
                    dialogMessage = { "Turn on Allow from this source so WallPaper can install new releases." },
                    granted = AppPermissions::installUpdates,
                    request = { open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg)) },
                )
            )
            if (AutoStart.isSupported()) add(
                Perm(
                    id = PermId.AUTO_START,
                    icon = Icons.Rounded.RestartAlt,
                    color = Tints.Orange,
                    title = "Auto-start",
                    reason = { "Lets the app restart after you swipe it away or reboot" },
                    dialogTitle = { "Turn on Auto-start" },
                    dialogMessage = { "Find WallPaper and turn on Auto-start / Allow background activity." },
                    granted = AppPermissions::autoStart,
                    request = { AutoStart.open(ctx) },
                )
            )
        }
    }

    // Refresh immediately on return from settings, plus periodic fallback while visible.
    val lifecycleOwner = ctx as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { while (true) { delay(800); tick++ } }

    // Automatically pop the first missing item when the permissions gate opens.
    LaunchedEffect(Unit) {
        val firstMissing = perms.firstOrNull { !it.granted(ctx) }?.id
        if (firstMissing != null) activePermId = firstMissing
    }

    val granted = remember(tick) { perms.map { it.granted(ctx) } }
    val reasons = remember(tick) { perms.map { it.reason(ctx) } }

    var prevGranted by remember { mutableStateOf<List<Boolean>?>(null) }
    LaunchedEffect(granted) {
        val prev = prevGranted
        prevGranted = granted
        if (prev != null && prev != granted) {
            onPermissionChange()
            val curId = activePermId
            if (curId != null) {
                val curPerm = perms.firstOrNull { it.id == curId }
                if (curPerm != null && curPerm.granted(ctx)) {
                    activePermId = perms.firstOrNull { !it.granted(ctx) }?.id
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            GlassTopBar(null, onBack)
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Spacer(Modifier.height(if (onBack == null) 24.dp else 0.dp))
                AppLogo(84.dp, Modifier.enterAnim(0))
                Text("Permissions", color = c.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                Spacer(Modifier.height(4.dp))
                GlassGroup(Modifier.enterAnim(2)) {
                    perms.forEachIndexed { i, p ->
                        val ok = granted[i]
                        SettingRow(
                            icon = p.icon,
                            color = p.color,
                            title = p.title,
                            onClick = if (ok) null else ({ activePermId = p.id }),
                            subtitle = reasons[i],
                            trailing = {
                                Crossfade(ok, label = "ok") { g ->
                                    if (g) Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
                                    else Icon(Icons.Rounded.AddCircleOutline, null, tint = c.accent)
                                }
                            },
                        )
                    }
                }
            }
            val all = remember(tick) { AppPermissions.allGranted(ctx) }
            AccentButton(
                onClick = {
                    if (all) onDone()
                    else activePermId = perms.firstOrNull { !it.granted(ctx) }?.id
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                text = if (all) "Continue" else "Enable all to continue",
                icon = if (all) Icons.Rounded.Check else null,
                enabled = all,
                clickableWhenDisabled = true,
            )
        }
    }

    val activePerm = activePermId?.let { id -> perms.firstOrNull { it.id == id } }
    if (activePerm != null) {
        PermissionRedirectDialog(
            icon = activePerm.icon,
            tint = activePerm.color,
            title = activePerm.dialogTitle(ctx),
            message = activePerm.dialogMessage(ctx),
            onOpen = activePerm.request,
            onConfirmAutoStart = if (activePerm.id == PermId.AUTO_START) ({
                AutoStart.markConfirmed(ctx)
                tick++
                onPermissionChange()
                activePermId = perms.firstOrNull { !it.granted(ctx) }?.id
            }) else null,
            onDismiss = { activePermId = null },
        )
    }
}

@Composable
private fun PermissionRedirectDialog(
    icon: ImageVector,
    tint: Color,
    title: String,
    message: String,
    onOpen: () -> Unit,
    onConfirmAutoStart: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val c = LocalWallpaperColors.current
    val pop = remember { Animatable(0.85f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, Motion.bouncy()) }
    val panelTint = if (c.isDark) Color(0xF0382416) else Color(0xF5FFF6EA)
    val blurPx = with(LocalDensity.current) { 24.dp.roundToPx() }

    Dialog(onDismissRequest = onDismiss) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            val blurEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                view.context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (blurEnabled) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
            val lp = window.attributes
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.blurBehindRadius = if (blurEnabled) blurPx else 0
            }
            lp.dimAmount = if (blurEnabled) 0.55f else 0.7f
            window.attributes = lp
        }
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                    alpha = ((pop.value - 0.85f) / 0.15f).coerceIn(0f, 1f)
                }
                .glass(RoundedCornerShape(30.dp), tint = panelTint)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(tint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(title, color = c.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(message, color = c.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 19.sp)
            Spacer(Modifier.height(22.dp))
            AccentButton(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                text = "Open",
                height = 52.dp,
            )
            if (onConfirmAutoStart != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(c.textPrimary.copy(alpha = 0.08f))
                        .clickable(onClick = onConfirmAutoStart),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("I've turned it on", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("Not now", color = c.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
