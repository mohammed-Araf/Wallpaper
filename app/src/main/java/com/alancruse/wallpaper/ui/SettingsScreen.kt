package com.alancruse.wallpaper.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.alancruse.wallpaper.settings.AccentOption
import com.alancruse.wallpaper.settings.LocalAppSettings
import com.alancruse.wallpaper.settings.ThemeMode
import com.alancruse.wallpaper.ui.components.*
import com.alancruse.wallpaper.ui.theme.*
import com.alancruse.wallpaper.update.UpdateManager
import com.alancruse.wallpaper.update.UpdateStatus
import com.alancruse.wallpaper.wallpaper.CanvasRenderer
import com.google.firebase.auth.FirebaseUser
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

@Composable
fun SettingsScreen(
    currentUser: FirebaseUser,
    isPaired: Boolean,
    onPair: () -> Unit,
    onUnpair: () -> Unit,
    onSignOut: () -> Unit,
    onSchedule: () -> Unit,
    onPermissions: () -> Unit,
    onBack: () -> Unit,
    inPanel: Boolean = false,
    onPreviewsCleared: () -> Unit = {},
) {
    val context = LocalContext.current
    val s = LocalAppSettings.current
    val c = LocalWallpaperColors.current
    val scope = rememberCoroutineScope()
    val haze = remember { HazeState() }
    var confirmUnpair by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var legal by remember { mutableStateOf<String?>(null) }

    @Composable
    fun SettingsContent(showBg: Boolean) {
        // GlassTopBar height below statusBarsPadding: 8.dp top + 46.dp GlassIconButton + 8.dp bottom.
        val topBarHeight = 62.dp
        Box(Modifier.fillMaxSize()) {
            Box(if (!showBg) Modifier.fillMaxSize() else Modifier.fillMaxSize().haze(haze)) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .statusBarsPadding().padding(top = topBarHeight + 12.dp).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 32.dp)
                ) {
                    // Account
                    Row(
                        Modifier.fillMaxWidth().enterAnim(0).liquidGlass(RoundedCornerShape(26.dp), 26.dp).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(56.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                            Text((currentUser.displayName?.firstOrNull() ?: 'U').uppercase(), color = c.onAccent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(currentUser.displayName ?: "You", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(currentUser.email ?: "", color = c.textMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        GlassIconButton(Icons.AutoMirrored.Rounded.Logout, { confirmSignOut = true }, size = 42.dp, tint = ErrorRed, danger = true, contentDescription = "Sign out")
                    }

                    // Appearance
                    SectionLabel("Appearance")
                    GlassGroup(Modifier.enterAnim(1)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            val modes = listOf(
                                ThemeMode.SYSTEM to (Icons.Rounded.BrightnessAuto to "Auto"),
                                ThemeMode.LIGHT to (Icons.Rounded.LightMode to "Light"),
                                ThemeMode.DARK to (Icons.Rounded.DarkMode to "Dark"),
                                ThemeMode.OLED to (Icons.Rounded.Contrast to "OLED"),
                            )
                            GlassSegmented(modes.map { it.second.first to it.second.second }, modes.indexOfFirst { it.first == s.themeMode }, onSelect = { s.themeMode = modes[it].first })
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                AccentOption.entries.forEach { a ->
                                    val sel = a == s.accent
                                    val sw by androidx.compose.animation.core.animateFloatAsState(if (sel) 1.12f else 1f, Motion.bouncy(), label = "sw")
                                    Box(
                                        Modifier.size(38.dp).graphicsLayer { scaleX = sw; scaleY = sw }.clip(CircleShape).background(a.color)
                                            .border(
                                                if (sel) 3.dp else if (a == AccentOption.MONO) 1.dp else 0.dp,
                                                if (sel) c.textPrimary else c.glassBorder,
                                                CircleShape
                                            )
                                            .clickable { s.accent = a },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        androidx.compose.animation.AnimatedVisibility(
                                            sel,
                                            enter = androidx.compose.animation.scaleIn(Motion.bouncy()) + androidx.compose.animation.fadeIn(),
                                            exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut()
                                        ) {
                                            Icon(
                                                Icons.Rounded.Check,
                                                null,
                                                tint = if (a == AccentOption.MONO) Color.Black else Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        SettingRow(Icons.Rounded.BlurOn, Tints.Teal, "Glass blur", trailing = { GlassSwitch(s.glassBlur) { s.glassBlur = it } })
                        SettingRow(Icons.Rounded.Animation, Tints.Purple, "Ambient motion", trailing = { GlassSwitch(s.ambientMotion) { s.ambientMotion = it } })
                    }

                    // Canvas
                    SectionLabel("Canvas")
                    GlassGroup(Modifier.enterAnim(2)) {
                        SettingRow(Icons.Rounded.Gesture, Tints.Blue, "Smooth strokes", trailing = { GlassSwitch(s.smoothStrokes) { s.smoothStrokes = it } })
                        SettingRow(Icons.Rounded.Category, Tints.Pink, "Hold to perfect shapes", trailing = { GlassSwitch(s.shapeSnap) { s.shapeSnap = it } })
                        SettingRow(Icons.Rounded.Vibration, Tints.Orange, "Haptics", trailing = { GlassSwitch(s.haptics) { s.haptics = it } })
                        SettingRow(Icons.Rounded.StayCurrentPortrait, Tints.Green, "Keep screen on", trailing = { GlassSwitch(s.keepScreenOn) { s.keepScreenOn = it } })
                    }

                    // Gestures
                    SectionLabel("Gestures")
                    GlassGroup(Modifier.enterAnim(3)) {
                        SettingRow(Icons.Rounded.Pinch, Tints.Indigo, "Pinch to zoom", trailing = { GlassSwitch(s.pinchZoom) { s.pinchZoom = it } })
                        SettingRow(Icons.Rounded.TouchApp, Tints.Blue, "2-finger tap · Undo", trailing = { GlassSwitch(s.twoFingerUndo) { s.twoFingerUndo = it } })
                        SettingRow(Icons.Rounded.TouchApp, Tints.Teal, "3-finger tap · Redo", trailing = { GlassSwitch(s.threeFingerRedo) { s.threeFingerRedo = it } })
                        SettingRow(Icons.Rounded.SwipeVertical, Tints.Purple, "3-finger swipe · Focus", trailing = { GlassSwitch(s.threeFingerFocus) { s.threeFingerFocus = it } })
                    }

                    // Wallpaper
                    SectionLabel("Wallpaper")
                    GlassGroup(Modifier.enterAnim(4)) {
                        SettingRow(Icons.Rounded.Schedule, Tints.Teal, "Schedule", onSchedule)
                    }

                    // Partner
                    SectionLabel("Partner")
                    GlassGroup(Modifier.enterAnim(5)) {
                        if (isPaired) SettingRow(Icons.Rounded.LinkOff, Tints.Pink, "Unpair", { confirmUnpair = true }, titleColor = ErrorRed)
                        else SettingRow(Icons.Rounded.Favorite, Tints.Pink, "Pair with partner", onPair)
                    }

                    // System
                    SectionLabel("System")
                    GlassGroup(Modifier.enterAnim(6)) {
                        SettingRow(Icons.Rounded.Notifications, Tints.Red, "Permissions", onClick = onPermissions)
                        val updateStatus = UpdateManager.status
                        val updateSubtitle = when (updateStatus) {
                            is UpdateStatus.Checking -> "Checking… · v${com.alancruse.wallpaper.BuildConfig.VERSION_NAME}"
                            is UpdateStatus.Downloading -> "Downloading ${updateStatus.release.versionName}…"
                            is UpdateStatus.Installing -> "Installing ${updateStatus.release.versionName}…"
                            is UpdateStatus.Ready -> "Update ${updateStatus.release.versionName} ready · Tap to install"
                            is UpdateStatus.UpToDate -> "Up to date · v${com.alancruse.wallpaper.BuildConfig.VERSION_NAME}"
                            is UpdateStatus.Failed -> "${updateStatus.message} · v${com.alancruse.wallpaper.BuildConfig.VERSION_NAME}"
                            UpdateStatus.Idle -> "v${com.alancruse.wallpaper.BuildConfig.VERSION_NAME}"
                        }
                        SettingRow(
                            icon = Icons.Rounded.SystemUpdate,
                            color = Tints.Blue,
                            title = "Check for updates",
                            subtitle = updateSubtitle,
                            onClick = {
                                when (updateStatus) {
                                    is UpdateStatus.Ready -> UpdateManager.installReadyIfAvailable(context)
                                    is UpdateStatus.Checking, is UpdateStatus.Downloading, is UpdateStatus.Installing -> Unit
                                    else -> scope.launch { UpdateManager.manualCheckAndInstall(context) }
                                }
                            },
                        )
                        var cleared by remember { mutableStateOf(false) }
                        SettingRow(Icons.Rounded.CleaningServices, Tints.Gray, "Clear previews", onClick = {
                            CanvasRenderer.thumbFile(context, "x").parentFile?.listFiles()?.forEach { it.delete() }
                            onPreviewsCleared()
                            cleared = true
                        }, trailing = {
                            Crossfade(cleared, label = "cl") { done ->
                                if (done) Icon(Icons.Rounded.CheckCircle, null, tint = SuccessGreen)
                                else Icon(Icons.Rounded.ChevronRight, null, tint = c.textMuted)
                            }
                        })
                        SettingRow(Icons.Rounded.PrivacyTip, Tints.Blue, "Privacy", onClick = { legal = "privacy" })
                        SettingRow(Icons.Rounded.Gavel, Tints.Gray, "Terms", onClick = { legal = "terms" })
                    }

                    Text(
                        "WallPaper ${com.alancruse.wallpaper.BuildConfig.VERSION_NAME}", color = c.textMuted, fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(top = 24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }

            // Above scrolling rows, below top bar controls so scrolled content never overlaps the title.
            EdgeFades(topExtra = topBarHeight + 24.dp, bottomExtra = 32.dp, topSolidExtra = topBarHeight)

            @Composable
            fun SettingsChrome() {
                GlassTopBar("Settings", onBack, liquid = true)
                GlassSheet(legal != null, { legal = null }) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                        Text(
                            if (legal == "privacy") PRIVACY_POLICY_TEXT else TERMS_AND_CONDITIONS_TEXT,
                            color = c.textSecondary, fontSize = 14.sp, lineHeight = 20.sp
                        )
                    }
                }
            }

            if (inPanel) {
                SettingsChrome()
            } else {
                CompositionLocalProvider(LocalHazeState provides haze) {
                    SettingsChrome()
                }
            }

            if (confirmSignOut) TimedConfirmDialog(
                "Sign out?", "", "Sign out", ErrorRed, 3,
                onConfirm = { confirmSignOut = false; onSignOut() }, onDismiss = { confirmSignOut = false }
            )
            if (confirmUnpair) TimedConfirmDialog(
                "Unpair?", "", "Unpair", ErrorRed, 5,
                onConfirm = { confirmUnpair = false; onUnpair() }, onDismiss = { confirmUnpair = false }
            )
        }
    }

    if (inPanel) {
        SettingsContent(showBg = false)
    } else {
        LiquidScreen {
            SettingsContent(showBg = true)
        }
    }
}

/**
 * Full-width right-edge slide-over container for [SettingsScreen] over Home's liquid backdrop.
 * Slides in with spring overshoot via [graphicsLayer] translationX (zero per-frame recompositions),
 * always refracts the live backdrop (including while sliding), and hosts in-window overlays.
 */
@Composable
fun SettingsSlideOverPanel(
    visible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val c = LocalWallpaperColors.current
    val scope = rememberCoroutineScope()

    if (visible) BackHandler(onBack = onDismiss)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelWidthDp = maxWidth
        val panelWidthPx = with(density) { panelWidthDp.toPx() }.coerceAtLeast(1f)
        val overshootPad = 48.dp
        val overshootPadPx = with(density) { overshootPad.toPx() }

        var mounted by remember { mutableStateOf(visible) }
        val offsetX = remember { Animatable(if (visible) 0f else panelWidthPx) }
        val slideTransformVersion = remember { mutableIntStateOf(0) }
        val panelBackdrop = rememberLiquidBackdropState()
        val overlayBackdrop = rememberLiquidBackdropState()
        val overlaySlot = remember { mutableStateOf<Pair<Any, @Composable () -> Unit>?>(null) }

        LaunchedEffect(offsetX) {
            snapshotFlow { offsetX.value }.collect {
                slideTransformVersion.intValue++
            }
        }

        LaunchedEffect(visible, panelWidthPx) {
            if (visible) {
                mounted = true
                if (offsetX.value != 0f) {
                    offsetX.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 380f))
                }
            } else if (mounted) {
                offsetX.animateTo(panelWidthPx, spring(dampingRatio = 0.88f, stiffness = 420f))
                mounted = false
            }
        }

        if (!visible && !mounted) return@BoxWithConstraints

        val panelShape = RoundedCornerShape(0.dp)
        val panelTint = c.glassFillStrong.copy(alpha = 0.55f)

        Box(Modifier.fillMaxSize().liquidBackdrop(overlayBackdrop, enabled = overlaySlot.value != null)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = (1f - (offsetX.value / panelWidthPx)).coerceIn(0f, 1f) }
                    .background(Color.Black.copy(alpha = 0.10f))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
            )

            CompositionLocalProvider(
                LocalLiquidTransformVersion provides slideTransformVersion,
                LocalGlassOverlayHost provides overlaySlot,
            ) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxHeight()
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .width(panelWidthDp + overshootPad)
                        .graphicsLayer { translationX = offsetX.value }
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = rememberDraggableState { delta ->
                                scope.launch {
                                    val cur = offsetX.value
                                    val k = if (cur + delta < 0f) 0.25f else 1f
                                    offsetX.snapTo((cur + delta * k).coerceAtLeast(-overshootPadPx))
                                }
                            },
                            onDragStopped = { velocity ->
                                if (offsetX.value > panelWidthPx * 0.32f || velocity > 1400f) {
                                    onDismiss()
                                } else {
                                    scope.launch {
                                        offsetX.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 380f))
                                    }
                                }
                            }
                        )
                        .clickable(remember { MutableInteractionSource() }, null) {}
                ) {
                    // Panel surface refracts Home's backdrop and records itself for cards inside.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .liquidBackdrop(panelBackdrop)
                            .liquidGlass(panelShape, 0.dp, strong = true, tint = panelTint)
                    )
                    CompositionLocalProvider(LocalLiquidBackdrop provides panelBackdrop) {
                        Box(Modifier.fillMaxSize().padding(end = overshootPad)) {
                            content()
                        }
                    }
                }
            }
        }

        val activeOverlay = overlaySlot.value
        if (activeOverlay != null) {
            CompositionLocalProvider(
                LocalLiquidBackdrop provides overlayBackdrop,
                LocalHazeState provides null,
            ) {
                Box(Modifier.fillMaxSize()) {
                    activeOverlay.second()
                }
            }
        }
    }
}

// ── Document String Constants ──

private val PRIVACY_POLICY_TEXT = """
At WallPaper, we respect your privacy. This privacy policy explains how we collect, use, and share information when you use our collaborative wallpaper drawing application.

1. Information We Collect
- Account Info: When you sign in with Google, we collect your Google UID, display name, email, and profile photo URL. This is used solely to identify your account and personalize your profile.
- Canvas Drawing Data: We store lines (points, strokes, colors), stickers, and text elements in Firebase Realtime Database. This data is required to sync canvases across your paired partner's device or group member devices.

2. How We Share Information
- With Partners/Groups: Your drawing data is shared only with your paired partner or the members of groups you choose to join.
- No Third-Party Sharing: We do not sell, rent, or share your personal data or drawing content with third-party advertisers or data brokers.

3. Data Retention
- We retain your canvas data as long as your rooms or groups exist. If a group is left by its last member, the group's canvas is permanently deleted.

4. Your Choices
- You can clear your canvas, unpair from your partner, or leave groups at any time, which deletes your access and associated database keys.
- You can sign out at any time.
""".trimIndent()

private val TERMS_AND_CONDITIONS_TEXT = """
Please read these Terms and Conditions carefully before using the WallPaper collaborative application.

1. Acceptance of Terms
- By creating an account or using the app, you agree to comply with these terms. If you do not agree, please do not use the app.

2. User Conduct & Responsibilities
- You are solely responsible for the content you draw, type, or place on the canvas.
- You agree not to create, share, or display any content that is abusive, offensive, defamatory, harassing, or violates any laws.
- Remember: Your canvas drawings sync instantly to your partner's home screen and lock screen. Please respect your partner's space.

3. Service Availability
- WallPaper is provided "as is" and "as available". We make no warranties regarding service uptime, reliability, or that the application will be completely error-free.

4. Limitation of Liability
- In no event shall the developers of WallPaper be liable for any indirect, incidental, or consequential damages arising out of your use or inability to use the application.
""".trimIndent()
