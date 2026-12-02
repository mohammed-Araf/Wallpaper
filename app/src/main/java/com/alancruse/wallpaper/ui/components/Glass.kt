package com.alancruse.wallpaper.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import com.alancruse.wallpaper.settings.AccentOption
import com.alancruse.wallpaper.settings.LocalAppSettings
import com.alancruse.wallpaper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Backdrop that glass panels on the current screen blur. Null = no live blur. */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

// ═════════════════════ Haptics ═════════════════════

@Composable
fun rememberHaptics(): (Int) -> Unit {
    val view = LocalView.current
    val settings = LocalAppSettings.current
    return remember(view, settings) {
        { type: Int -> if (settings.haptics) view.performHapticFeedback(type) }
    }
}

object Haptic {
    const val Tick = HapticFeedbackConstants.CLOCK_TICK
    const val Confirm = HapticFeedbackConstants.CONFIRM
    val Reject = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
}

// ═════════════════════ Glass modifier ═════════════════════

internal fun Modifier.glassShadowAndClip(
    shape: Shape,
    strong: Boolean,
    isDark: Boolean,
    shadowColor: Color = if (isDark) Color(0xFF1A0D05) else Color(0x99382416),
): Modifier {
    return this
        .shadow(
            elevation = if (strong) 12.dp else 8.dp,
            shape = shape,
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor,
        )
        .clip(shape)
}

internal fun Modifier.glassRim(shape: Shape, c: WallpaperColors): Modifier = this
    .background(Brush.verticalGradient(listOf(c.glassHighlight.copy(alpha = c.glassHighlight.alpha * 0.2f), Color.Transparent), endY = 120f))
    .border(
        1.dp,
        Brush.linearGradient(
            listOf(
                c.glassHighlight,
                c.glassBorder,
                c.glassBorder.copy(alpha = c.glassBorder.alpha * 0.55f),
                c.glassBorder.copy(alpha = c.glassBorder.alpha * 0.35f),
            ),
            start = Offset.Zero,
            end = Offset.Infinite,
        ),
        shape
    )

/**
 * Glass surface fallback: soft outer shadow, live backdrop blur (API 31+, when a HazeState is provided),
 * translucent theme tint, light darkening layer, subtle sheen and gradient rim hairline edge.
 */
fun Modifier.glass(shape: Shape, strong: Boolean = false, tint: Color? = null): Modifier = composed {
    val c = LocalWallpaperColors.current
    val settings = LocalAppSettings.current
    val haze = LocalHazeState.current
    val fill = tint ?: if (strong) c.glassFillStrong else c.glassFill
    val useBlur = haze != null && settings.glassBlur && Build.VERSION.SDK_INT >= 31
    val fallbackFill = c.glassFallback
    val base = this.glassShadowAndClip(shape, strong, c.isDark, c.glassShadow)
    val blurred = if (useBlur) base.hazeChild(
        state = haze!!,
        style = HazeStyle(
            backgroundColor = c.background,
            tint = HazeTint(fill),
            blurRadius = if (strong) 26.dp else 24.dp,
            noiseFactor = 0.04f,
            fallbackTint = HazeTint(fallbackFill),
        )
    ) else base.background(
        when {
            tint != null -> tint
            strong && haze != null -> fallbackFill
            else -> fill
        }
    )
    blurred
        .background(Color.Black.copy(alpha = 0.08f))
        .glassRim(shape, c)
}

/** Configures a Compose [Dialog] window with cross-window blur-behind (API 31+) and a light 10% dim. */
@Composable
fun ConfigureGlassDialogWindow() {
    val view = LocalView.current
    val density = LocalDensity.current
    val settings = LocalAppSettings.current
    val blurPx = with(density) { 20.dp.roundToPx() }
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setBackgroundDrawableResource(android.R.color.transparent)
        val blurEnabled = settings.glassBlur &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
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
        lp.dimAmount = 0.10f
        window.attributes = lp
    }
}

// ═════════════════════ Background ═════════════════════

/** Screen background with soft ambient color fields (pure black in OLED). */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier) {
    val c = LocalWallpaperColors.current
    val motion = LocalAppSettings.current.ambientMotion
    val t = if (motion && c.ambient.isNotEmpty()) {
        val inf = rememberInfiniteTransition(label = "amb")
        inf.animateFloat(0f, 1f, infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Reverse), label = "t").value
    } else 0.5f
    Canvas(modifier.fillMaxSize().background(c.background)) {
        if (c.ambient.isEmpty()) return@Canvas
        val w = size.width; val h = size.height
        val spots = listOf(
            Offset(w * (0.15f + 0.2f * t), h * (0.12f + 0.06f * t)) to w * 0.85f,
            Offset(w * (0.95f - 0.15f * t), h * (0.45f + 0.1f * t)) to w * 0.75f,
            Offset(w * (0.3f + 0.25f * t), h * (0.92f - 0.08f * t)) to w * 0.8f,
        )
        spots.forEachIndexed { i, (center, r) ->
            val col = c.ambient.getOrNull(i) ?: return@forEachIndexed
            drawCircle(Brush.radialGradient(listOf(col, Color.Transparent), center, r), r, center)
        }
    }
}

// ═════════════════════ Buttons ═════════════════════

@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.92f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (isPressed) pressed else 1f, spring(0.5f, 700f), label = "ps")
    return this.scale(s)
}

private fun glassForegroundFor(tintColor: Color, c: WallpaperColors, isMono: Boolean): Color {
    val lum = 0.2126f * tintColor.red + 0.7152f * tintColor.green + 0.0722f * tintColor.blue
    return if (!c.isDark && (isMono || lum > 0.72f)) Color.Black else Color.White
}

@Composable
fun GlassIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    active: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    strong: Boolean = false,
    contentDescription: String? = null,
    liquid: Boolean = true,
    danger: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    val haptic = rememberHaptics()
    val c = LocalWallpaperColors.current
    val settings = LocalAppSettings.current
    val isMono = settings.accent == AccentOption.MONO
    val defaultTint = (if (strong) c.glassFillStrong else c.glassFill).let {
        it.copy(alpha = if (strong) (if (c.isDark) 0.42f else 0.45f) else (if (c.isDark) 0.28f else 0.34f))
    }
    val targetGlassTint = when {
        danger -> ErrorRed.copy(alpha = 0.30f)
        active -> if (isMono) Color.White.copy(alpha = 0.25f) else c.accent.copy(alpha = 0.35f)
        else -> defaultTint
    }
    val glassTint by animateColorAsState(targetGlassTint, tween(180), label = "bg")
    val resolvedTint = if (active || danger) glassTint else null
    val dangerFg = if (c.isDark) Color(0xFFFF7A72) else Color(0xFFD70015)
    val fg by animateColorAsState(
        when {
            danger -> tint ?: dangerFg
            active -> glassForegroundFor(c.accent, c, isMono)
            else -> tint ?: c.textPrimary
        },
        tween(180),
        label = "fg",
    )
    Box(
        modifier
            .pressScale(src)
            .size(size)
            .then(
                if (liquid) Modifier.liquidGlass(CircleShape, size / 2, strong = strong, tint = resolvedTint)
                else Modifier.glass(CircleShape, strong, tint = resolvedTint)
            )
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(src, null, enabled = enabled) { haptic(Haptic.Tick); onClick() },
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription, tint = fg, modifier = Modifier.size(size * 0.46f)) }
}

/** Plain icon (no outer glass) for use inside a glass container. */
@Composable
fun BareIconButton(
    icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 44.dp, active: Boolean = false, enabled: Boolean = true, tint: Color? = null,
    contentDescription: String? = null,
) {
    val src = remember { MutableInteractionSource() }
    val haptic = rememberHaptics()
    val c = LocalWallpaperColors.current
    val settings = LocalAppSettings.current
    val isMono = settings.accent == AccentOption.MONO
    val activeBg = if (isMono) Color.White.copy(alpha = 0.25f) else c.accent.copy(alpha = 0.35f)
    val bg by animateColorAsState(if (active) activeBg else Color.Transparent, tween(180), label = "bg")
    val fg by animateColorAsState(
        if (active) glassForegroundFor(c.accent, c, isMono) else tint ?: c.textPrimary,
        tween(180),
        label = "fg",
    )
    val pop by animateFloatAsState(if (active) 1f else 0.96f, Motion.bouncy(), label = "pop")
    Box(
        modifier.pressScale(src).scale(pop).size(size).clip(CircleShape)
            .background(bg)
            .then(if (active) Modifier.border(0.75.dp, c.glassBorder, CircleShape) else Modifier)
            .alpha(if (enabled) 1f else 0.3f)
            .clickable(src, null, enabled = enabled) { haptic(Haptic.Tick); onClick() },
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription, tint = fg, modifier = Modifier.size(size * 0.48f)) }
}

@Composable
fun AccentButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    color: Color? = null,
    height: Dp = 54.dp,
    clickableWhenDisabled: Boolean = false,
    danger: Boolean = false,
    secondary: Boolean = false,
) {
    val src = remember { MutableInteractionSource() }
    val haptic = rememberHaptics()
    val c = LocalWallpaperColors.current
    val settings = LocalAppSettings.current
    val isMono = settings.accent == AccentOption.MONO
    val isSecondary = secondary || (color != null && color.alpha < 0.2f)
    val baseColor = color ?: c.accent
    val glassTint: Color? = when {
        danger -> ErrorRed.copy(alpha = 0.30f)
        !enabled || isSecondary -> null
        else -> baseColor.copy(alpha = 0.35f)
    }
    val dangerFg = if (c.isDark) Color(0xFFFF7A72) else Color(0xFFD70015)
    val fg = when {
        danger -> dangerFg
        !enabled -> c.textMuted
        isSecondary -> c.textPrimary
        else -> glassForegroundFor(baseColor, c, color == null && isMono)
    }
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier
            .pressScale(src, 0.96f)
            .height(height)
            .liquidGlass(shape, height / 2, tint = glassTint)
            .alpha(if (enabled || danger || isSecondary) 1f else 0.65f)
            .clickable(src, null, enabled = (enabled || clickableWhenDisabled) && !loading) { haptic(Haptic.Confirm); onClick() }
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = fg, strokeWidth = 2.5.dp)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
            if (text != null) Text(text, color = fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ═════════════════════ Inputs ═════════════════════

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    textStyle: TextStyle = TextStyle(fontSize = 17.sp),
    trailing: @Composable (() -> Unit)? = null,
) {
    val c = LocalWallpaperColors.current
    Row(
        modifier.fillMaxWidth().height(58.dp).liquidGlass(RoundedCornerShape(20.dp), 20.dp).padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, tint = c.textMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = textStyle.copy(color = c.textMuted))
            BasicTextField(
                value, onValueChange, singleLine = true,
                textStyle = textStyle.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth()
            )
        }
        trailing?.invoke()
    }
}

// ═════════════════════ Segmented / Bar / Switch ═════════════════════

data class LiquidBarItem(
    val icon: ImageVector,
    val label: String? = null,
    val contentDescription: String? = label,
    val selectable: Boolean = true,
    val onClick: (() -> Unit)? = null,
)

/**
 * Continuous liquid-glass capsule bar with white icons and a springing liquid-glass selection
 * bubble that stretches horizontally while moving and refracts the icons it passes over.
 */
@Composable
fun LiquidGlassBar(
    items: List<LiquidBarItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    cornerRadius: Dp = 100.dp,
    strong: Boolean = true,
    equalWidth: Boolean = false,
    itemSize: Dp = 48.dp,
    height: Dp? = null,
    innerPadding: Dp = 5.dp,
    itemSpacing: Dp = 2.dp,
    iconSize: Dp = if (equalWidth) 17.dp else 22.dp,
) {
    val c = LocalWallpaperColors.current
    val settings = LocalAppSettings.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = rememberHaptics()
    val animatorEnabled = rememberAnimatorEnabled(context)
    val isMono = settings.accent == AccentOption.MONO
    val barBackdrop = rememberLiquidBackdropState()
    val itemRects = remember(items.size) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val sources = remember(items.size) { List(items.size) { MutableInteractionSource() } }

    val bubbleCorner = if (shape == CircleShape) 100.dp else (cornerRadius - 3.dp).coerceAtLeast(8.dp)
    val bubbleShape = if (shape == CircleShape) CircleShape else RoundedCornerShape(bubbleCorner)
    val bubbleTint = if (isMono) Color.White.copy(alpha = 0.25f) else c.accent.copy(alpha = 0.35f)
    val iconColor = if (c.isDark) Color.White else c.textPrimary
    val selectedIconColor = glassForegroundFor(c.accent, c, isMono)

    val xAnim = remember { Animatable(0f) }
    val wAnim = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }
    val targetRect = if (selected in items.indices) itemRects[selected] else null

    LaunchedEffect(selected, targetRect, animatorEnabled) {
        val rect = targetRect ?: return@LaunchedEffect
        if (!initialized || !animatorEnabled) {
            xAnim.snapTo(rect.first)
            wAnim.snapTo(rect.second)
            initialized = true
        } else {
            val spec = spring<Float>(dampingRatio = 0.6f, stiffness = 420f)
            coroutineScope {
                launch { xAnim.animateTo(rect.first, spec) }
                launch { wAnim.animateTo(rect.second, spec) }
            }
        }
    }

    val stretch = if (animatorEnabled) {
        1f + (abs(xAnim.velocity) / 2800f).coerceIn(0f, 0.22f)
    } else {
        1f
    }
    val settleAlpha = if (targetRect == null || !animatorEnabled) {
        1f
    } else {
        val dist = abs(xAnim.value - targetRect.first)
        val threshold = (targetRect.second * 0.35f).coerceAtLeast(12f)
        (1f - (dist / threshold)).coerceIn(0f, 1f)
    }

    @Composable
    fun BarItemContent(item: LiquidBarItem, fg: Color) {
        Icon(item.icon, item.contentDescription, tint = fg, modifier = Modifier.size(iconSize))
        if (item.label != null) {
            Spacer(Modifier.width(5.dp))
            Text(item.label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }

    Box(
        modifier
            .then(if (equalWidth) Modifier.fillMaxWidth() else Modifier)
            .then(if (height != null) Modifier.height(height) else Modifier)
            .liquidGlass(shape, cornerRadius, strong = strong)
            .padding(innerPadding)
    ) {
        // Layer 1: icons recorded into barBackdrop so the moving bubble refracts them.
        Row(
            Modifier
                .then(if (equalWidth) Modifier.fillMaxSize() else Modifier)
                .liquidBackdrop(barBackdrop),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, item ->
                val itemMod = if (equalWidth) {
                    Modifier.weight(1f).fillMaxHeight()
                } else {
                    Modifier.height(itemSize).widthIn(min = itemSize)
                }
                Row(
                    itemMod
                        .pressScale(sources[i], 0.9f)
                        .onGloballyPositioned { coords ->
                            itemRects[i] = coords.positionInParent().x to coords.size.width.toFloat()
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BarItemContent(item, iconColor)
                }
            }
        }

        // Layer 2: sliding liquid-glass selection bubble refracting barBackdrop.
        if (selected in items.indices && wAnim.value > 0f) {
            CompositionLocalProvider(LocalLiquidBackdrop provides barBackdrop) {
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier
                            .offset { IntOffset(xAnim.value.roundToInt(), 0) }
                            .width(with(density) { wAnim.value.toDp() })
                            .then(if (height != null) Modifier.fillMaxHeight() else Modifier.height(itemSize))
                            .graphicsLayer {
                                scaleX = stretch
                                scaleY = 1f - (stretch - 1f) * 0.25f
                            }
                            .liquidGlass(
                                shape = bubbleShape,
                                cornerRadius = bubbleCorner,
                                strong = false,
                                tint = bubbleTint,
                                bevel = 10.dp,
                                refraction = 14.dp,
                                aberration = 1.5.dp,
                                frost = false,
                            )
                    )
                }
            }
        }

        // Layer 3: touch targets + crisp selected item once bubble settles.
        Row(
            Modifier.then(if (equalWidth) Modifier.fillMaxSize() else Modifier),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, item ->
                val itemMod = if (equalWidth) {
                    Modifier.weight(1f).fillMaxHeight()
                } else {
                    Modifier.height(itemSize).widthIn(min = itemSize)
                }
                Row(
                    itemMod
                        .pressScale(sources[i], 0.9f)
                        .clip(bubbleShape)
                        .clickable(sources[i], null) {
                            haptic(Haptic.Tick)
                            if (item.selectable) onSelect(i)
                            item.onClick?.invoke()
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.alpha(if (i == selected) settleAlpha else 0f),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BarItemContent(item, selectedIconColor)
                    }
                }
            }
        }
    }
}

@Composable
fun GlassSegmented(
    options: List<Pair<ImageVector, String?>>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LiquidGlassBar(
        items = options.map { (icon, label) -> LiquidBarItem(icon = icon, label = label) },
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        cornerRadius = 14.dp,
        strong = false,
        equalWidth = true,
        height = 44.dp,
        innerPadding = 3.dp,
        itemSpacing = 0.dp,
        iconSize = 17.dp,
    )
}

@Composable
fun GlassSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = LocalWallpaperColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val animatorEnabled = rememberAnimatorEnabled(context)
    val trackBackdrop = rememberLiquidBackdropState()

    val anim = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(checked, animatorEnabled) {
        val target = if (checked) 1f else 0f
        if (!animatorEnabled) {
            anim.snapTo(target)
        } else {
            anim.animateTo(target, spring(dampingRatio = 0.55f, stiffness = 500f))
        }
    }

    val stretch = if (animatorEnabled) {
        1f + (abs(anim.velocity) * 0.025f).coerceIn(0f, 0.16f)
    } else {
        1f
    }
    val plainTrackTint = c.glassFill.copy(alpha = if (c.isDark) 0.28f else 0.34f)
    val trackTint by animateColorAsState(
        if (checked) c.accent.copy(alpha = 0.45f) else plainTrackTint,
        tween(220),
        label = "tr",
    )
    val maxTravelPx = with(density) { 20.dp.toPx() }
    val useLiquidKnob = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        LocalAppSettings.current.glassBlur &&
        animatorEnabled

    Box(
        Modifier
            .pressScale(src, 0.95f)
            .size(51.dp, 31.dp)
            .clickable(src, null) { haptic(Haptic.Tick); onCheckedChange(!checked) }
    ) {
        // Track capsule: refracts screen backdrop and records itself for the knob.
        Box(
            Modifier
                .fillMaxSize()
                .liquidBackdrop(trackBackdrop)
                .liquidGlass(CircleShape, 16.dp, tint = trackTint)
        )
        // Knob: liquid-glass droplet refracting the track.
        CompositionLocalProvider(LocalLiquidBackdrop provides trackBackdrop) {
            Box(
                Modifier
                    .padding(2.dp)
                    .graphicsLayer {
                        translationX = anim.value * maxTravelPx
                        scaleX = stretch
                        scaleY = 1f - (stretch - 1f) * 0.3f
                    }
                    .size(27.dp)
                    .liquidGlass(
                        shape = CircleShape,
                        cornerRadius = 14.dp,
                        bevel = 8.dp,
                        refraction = 10.dp,
                        aberration = 1.dp,
                        frost = false,
                        tint = Color.White.copy(alpha = if (useLiquidKnob) 0.46f else 0.88f),
                    )
                    .border(0.75.dp, Color.White.copy(alpha = 0.78f), CircleShape)
            )
        }
    }
}

// ═════════════════════ Settings rows ═════════════════════

@Composable
fun GlassGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp), 24.dp).animateContentSize(Motion.gentle()).padding(vertical = 4.dp),
        content = content,
    )
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 32.dp) {
    val isMono = LocalAppSettings.current.accent == AccentOption.MONO
    val resolved = if (isMono && (color == Tints.Purple || color == Tints.Indigo)) Tints.Gray else color
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(resolved),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.58f)) }
}

@Composable
fun SettingRow(
    icon: ImageVector,
    color: Color,
    title: String,
    onClick: (() -> Unit)? = null,
    titleColor: Color? = null,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = { if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = LocalWallpaperColors.current.textMuted) },
) {
    val c = LocalWallpaperColors.current
    val haptic = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val hl by animateColorAsState(if (pressed) c.textPrimary.copy(alpha = 0.07f) else Color.Transparent, tween(140), label = "hl")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).pressScale(src, 0.98f).background(hl)
            .then(if (onClick != null) Modifier.clickable(src, null) { haptic(Haptic.Tick); onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = if (subtitle != null) 10.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, color)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = titleColor ?: c.textPrimary, fontSize = 16.sp)
            if (subtitle != null) {
                Text(subtitle, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(), color = LocalWallpaperColors.current.textMuted, fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 18.dp, top = 22.dp, bottom = 8.dp)
    )
}

// ═════════════════════ Header & Edge Fades ═════════════════════

/**
 * Top and bottom vertical edge gradients from [color] (theme background — pure black in OLED)
 * to transparent. Draw above scrolling content and below floating controls so scrolling items
 * emerge from / recede into the void without covering controls.
 */
@Composable
fun EdgeFades(
    modifier: Modifier = Modifier,
    topExtra: Dp = 24.dp,
    bottomExtra: Dp = 32.dp,
    topAlpha: Float = 1f,
    bottomAlpha: Float = 1f,
    topSolidExtra: Dp? = null,
    color: Color = LocalWallpaperColors.current.background,
) {
    val density = LocalDensity.current
    val sysBars = WindowInsets.systemBars.asPaddingValues()
    val topBarInset = sysBars.calculateTopPadding()
    val bottomBarInset = sysBars.calculateBottomPadding()
    val topHeight = topBarInset + topExtra
    val bottomHeight = bottomBarInset + bottomExtra

    Box(modifier.fillMaxSize()) {
        if (topAlpha > 0f && topHeight > 0.dp) {
            val topH = with(density) { topHeight.toPx() }.coerceAtLeast(1f)
            val barH = with(density) { topBarInset.toPx() }
            val solidStop = when {
                topSolidExtra != null -> {
                    val solidH = with(density) { (topBarInset + topSolidExtra).toPx() }
                    (solidH / topH).coerceIn(0f, 1f)
                }
                topExtra > 28.dp -> ((topH - with(density) { 28.dp.toPx() }) / topH).coerceIn(0f, 0.85f)
                else -> (barH * 0.4f / topH).coerceIn(0f, 0.5f)
            }
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topHeight)
                    .background(
                        Brush.verticalGradient(
                            0f to color.copy(alpha = topAlpha),
                            solidStop to color.copy(alpha = topAlpha),
                            1f to Color.Transparent,
                        )
                    )
            )
        }
        if (bottomAlpha > 0f && bottomHeight > 0.dp) {
            val botH = with(density) { bottomHeight.toPx() }.coerceAtLeast(1f)
            val navH = with(density) { bottomBarInset.toPx() }
            val solidStop = (1f - (navH * 0.4f / botH)).coerceIn(0.5f, 1f)
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(bottomHeight)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            solidStop to color.copy(alpha = bottomAlpha),
                            1f to color.copy(alpha = bottomAlpha),
                        )
                    )
            )
        }
    }
}

@Composable
fun GlassTopBar(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    liquid: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, onBack, contentDescription = "Back", liquid = liquid)
        if (title != null) Text(
            title, color = LocalWallpaperColors.current.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp, modifier = Modifier.padding(start = if (onBack != null) 14.dp else 4.dp)
        )
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = actions)
    }
}

// ═════════════════════ Bottom sheet ═════════════════════

/** Glass bottom sheet rendered inside the current screen (place last in a full-size Box). */
@Composable
fun GlassSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    /** Fade the sheet and scrim out while keeping it alive (e.g. while dragging something out of it). */
    faded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalWallpaperColors.current
    if (visible) BackHandler(onBack = onDismiss)
    val fade by animateFloatAsState(if (faded) 0f else 1f, tween(180), label = "sheetFade")
    val sheetTransformVersion = remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade }) {
        AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.10f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(
            visible, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(0.72f, 380f)) { it } + fadeIn() + scaleIn(spring(0.7f, 380f), 0.94f),
            exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(220)),
        ) {
            CompositionLocalProvider(LocalLiquidTransformVersion provides sheetTransformVersion) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp)
                        .dragToDismiss(onDismiss) { sheetTransformVersion.intValue++ }
                        .liquidGlass(RoundedCornerShape(32.dp), 32.dp, strong = true)
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(Modifier.padding(bottom = 10.dp).size(36.dp, 5.dp).clip(CircleShape).background(c.textMuted.copy(alpha = 0.5f)))
                    content()
                }
            }
        }
    }
}

/** Large icon + short label tile used inside sheets. */
@Composable
fun SheetAction(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    color: Color? = null, active: Boolean = false,
) {
    val c = LocalWallpaperColors.current
    val haptic = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val isDanger = color == ErrorRed || color == WarmRose
    val bg = when {
        isDanger -> (color ?: ErrorRed).copy(alpha = 0.22f)
        active -> c.accent.copy(alpha = 0.22f)
        else -> c.textPrimary.copy(alpha = 0.06f)
    }
    Column(
        modifier.pressScale(src, 0.95f).clip(RoundedCornerShape(22.dp))
            .background(bg)
            .clickable(src, null) { haptic(Haptic.Confirm); onClick() }
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = color ?: if (active) c.accent else c.textPrimary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = color ?: c.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
