package com.alancruse.wallpaper

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.alancruse.wallpaper.auth.GoogleAuthManager
import com.alancruse.wallpaper.live.LiveTrackerService
import com.alancruse.wallpaper.pairing.GroupManager
import com.alancruse.wallpaper.pairing.PairingManager
import com.alancruse.wallpaper.pairing.PairingPrefs
import com.alancruse.wallpaper.ui.*
import com.alancruse.wallpaper.ui.components.LocalHazeState
import com.alancruse.wallpaper.ui.components.LocalLiquidBackdrop
import com.alancruse.wallpaper.ui.components.rememberLiquidBackdropState
import com.alancruse.wallpaper.ui.theme.WallPaperTheme
import com.alancruse.wallpaper.update.UpdateManager
import com.alancruse.wallpaper.wallpaper.LiveWallpaperService
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

private enum class AppState {
    LOADING, SIGNED_OUT, PERMISSIONS, NEEDS_PAIRING, HOME, GROUP_SCREEN, GROUP_MANAGE, CANVAS
}

class MainActivity : ComponentActivity() {

    private lateinit var googleAuthManager: GoogleAuthManager
    private lateinit var pairingPrefs: PairingPrefs

    // Compose state at activity level
    private var appState by mutableStateOf(AppState.LOADING)
    private var currentUser by mutableStateOf<FirebaseUser?>(null)
    private var partnerUid by mutableStateOf<String?>(null)
    private var groups by mutableStateOf<List<GroupManager.GroupInfo>>(emptyList())

    // Canvas navigation state
    private var pendingRoomId by mutableStateOf<String?>(null)
    private var pendingRoomType by mutableStateOf<String?>(null)
    private var managingGroupId by mutableStateOf<String?>(null)
    private var pairingFromApp by mutableStateOf(false)
    private var showSchedule by mutableStateOf(false)
    private var showSettings by mutableStateOf(false)
    private var homeRoomId by mutableStateOf<String?>(null)
    private var lockRoomId by mutableStateOf<String?>(null)
    private var thumbVersion by mutableIntStateOf(0)
    private var afterPermissions by mutableStateOf(AppState.HOME)
    private var permissionsFromSettings by mutableStateOf(false)

    private var showIntro by mutableStateOf(false)

    private val roomNames = mutableStateMapOf<String, String?>()
    private val nameListeners = HashMap<String, Pair<DatabaseReference, ValueEventListener>>()

    private var authBusy by mutableStateOf(false)
    private var authError by mutableStateOf<String?>(null)

    private val isDeveloper get() = currentUser?.email.equals(DEVELOPER_EMAIL, ignoreCase = true)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Log.d("Permissions", "Notification permission granted: $granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        googleAuthManager = GoogleAuthManager(this)
        pairingPrefs = PairingPrefs(this)
        currentUser = googleAuthManager.getCurrentUser()
        showIntro = savedInstanceState == null

        val user = currentUser
        if (user == null) {
            appState = AppState.SIGNED_OUT
        } else {
            if (!AppPermissions.allGranted(this)) {
                afterPermissions = if (pairingPrefs.isPaired || pairingPrefs.getGroupRoomIds().isNotEmpty()) AppState.HOME else AppState.NEEDS_PAIRING
                permissionsFromSettings = false
                appState = AppState.PERMISSIONS
            } else {
                appState = AppState.LOADING
            }
            checkPairingAndLoadGroups(user.uid)
        }

        setContent {
            WallPaperTheme {
                val c = com.alancruse.wallpaper.ui.theme.LocalWallpaperColors.current
                val canLeavePermissions = permissionsFromSettings && AppPermissions.allGranted(this@MainActivity)
                val back: (() -> Unit)? = when {
                    appState == AppState.HOME && showSettings -> ({ showSettings = false })
                    appState == AppState.GROUP_SCREEN || appState == AppState.GROUP_MANAGE -> ({ goHome() })
                    appState == AppState.PERMISSIONS -> if (canLeavePermissions) ({ permissionsFromSettings = false; showSettings = true; appState = AppState.HOME }) else ({ finish() })
                    appState == AppState.NEEDS_PAIRING -> if (pairingFromApp) ({ pairingFromApp = false; appState = AppState.HOME }) else null
                    else -> null
                }
                BackHandler(enabled = back != null) { back?.invoke() }

                Surface(modifier = Modifier.fillMaxSize(), color = c.background) {
                    AnimatedContent(
                        targetState = appState,
                        transitionSpec = {
                            val forward = targetState.ordinal > initialState.ordinal
                            (fadeIn(tween(280)) + scaleIn(spring(0.8f, 300f), 0.96f) + slideInHorizontally(spring(0.85f, 320f)) { if (forward) it / 5 else -it / 5 }) togetherWith
                                (fadeOut(tween(180)) + scaleOut(tween(260), 0.97f) + slideOutHorizontally(tween(300)) { if (forward) -it / 6 else it / 6 })
                        },
                        label = "nav"
                    ) { state ->
                        when (state) {
                            AppState.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp)
                            }

                            AppState.SIGNED_OUT -> AuthScreen(
                                loading = authBusy,
                                errorMessage = authError,
                                onSignInClick = {
                                    if (authBusy) return@AuthScreen
                                    authBusy = true
                                    authError = null
                                    lifecycleScope.launch {
                                        val user = googleAuthManager.signIn(this@MainActivity)
                                        authBusy = false
                                        if (user != null) {
                                            currentUser = user
                                            checkPairingAndLoadGroups(user.uid)
                                        } else {
                                            googleAuthManager.lastError?.let { errorMsg ->
                                                authError = errorMsg
                                                Toast.makeText(this@MainActivity, "Sign in failed: $errorMsg", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                },
                            )

                            AppState.PERMISSIONS -> PermissionsScreen(
                                onDone = {
                                    pairingPrefs.permissionsOnboarded = true
                                    LiveTrackerService.start(this@MainActivity)
                                    if (permissionsFromSettings) { permissionsFromSettings = false; showSettings = true; appState = AppState.HOME }
                                    else appState = afterPermissions
                                },
                                onBack = if (canLeavePermissions) ({ permissionsFromSettings = false; showSettings = true; appState = AppState.HOME }) else null
                            )

                            AppState.NEEDS_PAIRING -> PairingScreen(
                                currentUid = currentUser!!.uid,
                                    onPairedSuccess = { pUid ->
                                    partnerUid = pUid
                                    pairingPrefs.savePairing(currentUser!!.uid, pUid)
                                    refreshWallpaperIds()
                                    pairingFromApp = false
                                    loadGroups(currentUser!!.uid)
                                    syncRoomNameListeners()
                                    appState = AppState.HOME
                                },
                                onSkipToGroups = { loadGroups(currentUser!!.uid); appState = AppState.GROUP_SCREEN },
                                onBack = if (pairingFromApp) ({ pairingFromApp = false; appState = AppState.HOME }) else null,
                                onDeveloperBypass = if (isDeveloper) ({ enterDeveloperMode() }) else null
                            )

                            AppState.HOME -> {
                                val homeHaze = remember { HazeState() }
                                val homeBackdrop = rememberLiquidBackdropState()
                                Box(Modifier.fillMaxSize()) {
                                    HomeScreen(
                                        rooms = rooms(),
                                        isPaired = partnerUid != null,
                                        homeRoomId = homeRoomId,
                                        lockRoomId = lockRoomId,
                                        thumbVersion = thumbVersion,
                                        onOpenCanvas = { openCanvas(it.roomId) },
                                        onSetHome = {
                                            pairingPrefs.setActiveWallpaper(it.roomId, it.roomType)
                                            // Not applied yet: hand over to Android's picker (home / home + lock).
                                            if (!isLiveWallpaperActive()) launchWallpaperPicker()
                                            refreshWallpaperIds()
                                        },
                                        onSetLock = {
                                            if (pairingPrefs.lockscreenRoomId == it.roomId) {
                                                // Tapping the active lock canvas again stops syncing it.
                                                pairingPrefs.clearLockscreenWallpaper()
                                                com.alancruse.wallpaper.wallpaper.LockscreenWallpaperService.stop(this@MainActivity)
                                            } else {
                                                pairingPrefs.setLockscreenWallpaper(it.roomId, it.roomType)
                                                com.alancruse.wallpaper.wallpaper.LockscreenWallpaperService.start(this@MainActivity)
                                            }
                                            refreshWallpaperIds()
                                        },
                                        onManageGroup = { managingGroupId = it; appState = AppState.GROUP_MANAGE },
                                        onLeaveGroup = { gid ->
                                            GroupManager(currentUser!!.uid).leaveGroup(gid) {
                                                pairingPrefs.removeGroupRoomId("group_$gid")
                                                refreshWallpaperIds()
                                                loadGroups(currentUser!!.uid)
                                            }
                                        },
                                        onGroups = { appState = AppState.GROUP_SCREEN },
                                        onPair = { pairingFromApp = true; appState = AppState.NEEDS_PAIRING },
                                        onSchedule = { showSchedule = true },
                                        onSettings = { showSettings = true },
                                        haze = homeHaze,
                                        liquidBackdrop = homeBackdrop,
                                    )

                                    CompositionLocalProvider(
                                        LocalHazeState provides homeHaze,
                                        LocalLiquidBackdrop provides homeBackdrop,
                                    ) {
                                        SettingsSlideOverPanel(
                                            visible = showSettings,
                                            onDismiss = { showSettings = false },
                                        ) {
                                            currentUser?.let { user ->
                                                SettingsScreen(
                                                    currentUser = user,
                                                    isPaired = partnerUid != null,
                                                    onPair = { showSettings = false; pairingFromApp = true; appState = AppState.NEEDS_PAIRING },
                                                    onUnpair = {
                                                        val uid = user.uid
                                                        val pUid = partnerUid ?: return@SettingsScreen
                                                        val unpair: (() -> Unit) -> Unit = { done ->
                                                            if (pUid == DEV_PARTNER_UID) { pairingPrefs.developerPaired = false; done() }
                                                            else PairingManager(uid).unpair(pUid, done)
                                                        }
                                                        unpair {
                                                            partnerUid = null
                                                            pairingPrefs.clearCoupleOnly()
                                                            refreshWallpaperIds()
                                                            syncRoomNameListeners()
                                                            showSettings = false
                                                            appState = if (groups.isEmpty()) AppState.NEEDS_PAIRING else AppState.HOME
                                                        }
                                                    },
                                                    onSignOut = {
                                                        val uid = user.uid
                                                        val pUid = partnerUid
                                                        val doSignOut: () -> Unit = {
                                                            lifecycleScope.launch {
                                                                LiveTrackerService.stop(this@MainActivity)
                                                                googleAuthManager.signOut()
                                                                currentUser = null; partnerUid = null; groups = emptyList()
                                                                syncRoomNameListeners()
                                                                pairingPrefs.clear()
                                                                showSettings = false
                                                                appState = AppState.SIGNED_OUT
                                                            }
                                                        }
                                                        if (pUid != null && pUid != DEV_PARTNER_UID) PairingManager(uid).unpair(pUid) { doSignOut() } else doSignOut()
                                                    },
                                                    onSchedule = { showSchedule = true },
                                                    onPermissions = { permissionsFromSettings = true; appState = AppState.PERMISSIONS },
                                                    onBack = { showSettings = false },
                                                    inPanel = true,
                                                    onPreviewsCleared = { thumbVersion++ },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AppState.GROUP_SCREEN -> GroupScreen(
                                currentUid = currentUser!!.uid,
                                displayName = currentUser?.displayName ?: "User",
                                onGroupCreated = { _, roomId ->
                                    pairingPrefs.addGroupRoomId(roomId)
                                    loadGroups(currentUser!!.uid)
                                    appState = AppState.HOME
                                    openCanvas(roomId)
                                },
                                onGroupJoined = { _, roomId ->
                                    pairingPrefs.addGroupRoomId(roomId)
                                    loadGroups(currentUser!!.uid)
                                    appState = AppState.HOME
                                },
                                onBack = { goHome() }
                            )

                            AppState.GROUP_MANAGE -> {
                                val gid = managingGroupId
                                if (gid != null) GroupManageScreen(currentUid = currentUser!!.uid, groupId = gid, onBack = { goHome() })
                            }

                            AppState.CANVAS -> {}
                        }
                    }

                    if (showIntro) IntroOverlay(onFinished = { showIntro = false })

                    if (showSchedule) {
                        AutoSwitchDialog(
                            availableRooms = rooms().map { Triple(it.roomId, it.roomType, it.displayName) },
                            onDismiss = { showSchedule = false }
                        )
                    }
                }
            }
        }
    }

    /** Developer account: pretend to be paired so the canvas can be used without a partner. */
    private fun enterDeveloperMode() {
        val uid = currentUser?.uid ?: return
        pairingPrefs.developerPaired = true
        partnerUid = DEV_PARTNER_UID
        pairingPrefs.savePairing(uid, DEV_PARTNER_UID)
        refreshWallpaperIds()
        pairingFromApp = false
        loadGroups(uid)
        syncRoomNameListeners()
        appState = AppState.HOME
        Toast.makeText(this, "Connected (simulated)", Toast.LENGTH_SHORT).show()
    }

    private fun goHome() {
        currentUser?.let { loadGroups(it.uid) }
        appState = AppState.HOME
    }

    private fun isLiveWallpaperActive(): Boolean =
        WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName

    /** Badges only show what is really on screen. */
    private fun refreshWallpaperIds() {
        val live = isLiveWallpaperActive()
        homeRoomId = if (live) pairingPrefs.getWallpaperRoomId() else null
        lockRoomId = pairingPrefs.lockscreenRoomId ?: if (live && Build.VERSION.SDK_INT >= 34 &&
            WallpaperManager.getInstance(this).getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.packageName == packageName
        ) homeRoomId else null
    }

    private fun rooms(): List<CanvasRoom> = buildList {
        val uid = currentUser?.uid
        val p = partnerUid
        if (uid != null && p != null) {
            val rid = if (uid < p) "${uid}_$p" else "${p}_$uid"
            val defaultName = if (p == DEV_PARTNER_UID) "Dev canvas" else "Partner"
            add(CanvasRoom(rid, "couple", roomNames[rid] ?: defaultName))
        }
        groups.forEach { g ->
            add(CanvasRoom(g.roomId, "group", roomNames[g.roomId] ?: g.name, g.memberCount, g.joinCode, g.groupId))
        }
    }

    private fun syncRoomNameListeners() {
        val activeIds = buildSet {
            val uid = currentUser?.uid
            val p = partnerUid
            if (uid != null && p != null) add(if (uid < p) "${uid}_$p" else "${p}_$uid")
            groups.forEach { add(it.roomId) }
        }
        val stale = nameListeners.keys - activeIds
        for (id in stale) {
            nameListeners.remove(id)?.let { (ref, l) -> ref.removeEventListener(l) }
            roomNames.remove(id)
        }
        val db = FirebaseDatabase.getInstance().reference.child("canvas_sessions")
        for (id in activeIds) {
            if (nameListeners.containsKey(id)) continue
            val ref = db.child(id).child("name")
            val l = object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    roomNames[id] = s.getValue(String::class.java)?.trim()?.take(30)?.ifEmpty { null }
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            ref.addValueEventListener(l)
            nameListeners[id] = ref to l
        }
    }

    override fun onStart() {
        super.onStart()
        com.alancruse.wallpaper.live.LiveTracker.acquire(this)
        UpdateManager.isAppInForeground = true
        if (intent?.getBooleanExtra(UpdateManager.EXTRA_INSTALL_UPDATE, false) == true) {
            intent.removeExtra(UpdateManager.EXTRA_INSTALL_UPDATE)
            UpdateManager.installReadyIfAvailable(this)
        }
        lifecycleScope.launch { UpdateManager.checkOnStart(this@MainActivity) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateManager.EXTRA_INSTALL_UPDATE, false)) {
            intent.removeExtra(UpdateManager.EXTRA_INSTALL_UPDATE)
            UpdateManager.installReadyIfAvailable(this)
        }
    }

    override fun onStop() {
        UpdateManager.isAppInForeground = false
        com.alancruse.wallpaper.live.LiveTracker.release()
        super.onStop()
    }

    override fun onDestroy() {
        nameListeners.values.forEach { (ref, l) -> ref.removeEventListener(l) }
        nameListeners.clear()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Refresh groups when returning from canvas
        val user = currentUser
        thumbVersion++
        refreshWallpaperIds()
        if (user != null) {
            if (!AppPermissions.allGranted(this)) {
                if (appState != AppState.PERMISSIONS) {
                    if (appState != AppState.LOADING && appState != AppState.SIGNED_OUT) {
                        afterPermissions = appState
                    }
                    permissionsFromSettings = false
                    appState = AppState.PERMISSIONS
                } else if (permissionsFromSettings) {
                    afterPermissions = AppState.HOME
                    showSettings = true
                    permissionsFromSettings = false
                }
            } else {
                LiveTrackerService.start(this)
                if (appState == AppState.HOME) {
                    loadGroups(user.uid)
                }
            }
        }
    }

    private fun checkPairingAndLoadGroups(uid: String) {
        PairingManager(uid).checkExistingPairing { serverPartner ->
            val existingPartner = serverPartner ?: if (isDeveloper && pairingPrefs.developerPaired) DEV_PARTNER_UID else null
            if (existingPartner != null) {
                partnerUid = existingPartner
                pairingPrefs.savePairing(uid, existingPartner)
            }
            loadGroups(uid)
            syncRoomNameListeners()
            // Start lock screen service if a lockscreen room is set
            if (pairingPrefs.lockscreenRoomId != null) {
                com.alancruse.wallpaper.wallpaper.LockscreenWallpaperService.start(this)
            }
            // Go to home if paired or has groups, otherwise needs pairing
            val next = if (existingPartner != null || pairingPrefs.getGroupRoomIds().isNotEmpty()) AppState.HOME else AppState.NEEDS_PAIRING
            if (!AppPermissions.allGranted(this)) {
                permissionsFromSettings = false
                afterPermissions = next
                appState = AppState.PERMISSIONS
            } else {
                if (appState == AppState.PERMISSIONS) {
                    afterPermissions = next
                } else {
                    appState = next
                }
                LiveTrackerService.start(this)
            }
        }
    }

    private fun loadGroups(uid: String) {
        GroupManager(uid).getMyGroups { groupList ->
            groups = groupList
            syncRoomNameListeners()
        }
    }

    private fun openCanvas(roomId: String) {
        val intent = Intent(this, LiveLockscreenActivity::class.java).apply {
            putExtra("roomId", roomId)
            CanvasRoom.putAll(this, rooms())
        }
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun launchWallpaperPicker() {
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, LiveWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            try {
                val intent = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                startActivity(intent)
            } catch (e2: Exception) {
                Toast.makeText(this, "Could not open wallpaper picker", Toast.LENGTH_LONG).show()
            }
        }
    }

}

private const val DEVELOPER_EMAIL = "mdaraf26@gmail.com"
private const val DEV_PARTNER_UID = "dev-simulated-partner"
