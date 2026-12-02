package com.alancruse.wallpaper.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.alancruse.wallpaper.settings.LocalAppSettings
import com.alancruse.wallpaper.ui.theme.LocalWallpaperColors

private const val BACKDROP_THROTTLE_MS = 33L

/**
 * Shared backdrop layer and root-space coordinates captured by [Modifier.liquidBackdrop]
 * and refracted by floating [Modifier.liquidGlass] surfaces.
 */
@Stable
class LiquidBackdropState internal constructor(
    val layer: GraphicsLayer,
) {
    var coordinates: LayoutCoordinates? = null
        internal set

    var positionInRoot: Offset by mutableStateOf(Offset.Zero)
        internal set

    /** Observed by [Modifier.liquidGlass] draw scopes so backdrop redraws refresh the lens. */
    var drawVersion: Int by mutableIntStateOf(0)
        internal set

    private var rawVersion = 0
    private var lastBumpMs = 0L
    private var pendingBump = false
    private val handler = Handler(Looper.getMainLooper())
    private val deferredBump = Runnable {
        pendingBump = false
        lastBumpMs = SystemClock.uptimeMillis()
        rawVersion++
        drawVersion = rawVersion
    }

    /**
     * Static backdrops bump immediately; continuous (> ~30 fps) invalidations (animated stickers,
     * ticking clocks) are throttled to at most once per [BACKDROP_THROTTLE_MS] with a trailing catch-up.
     */
    internal fun bumpVersion(active: Boolean) {
        if (!active) return
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastBumpMs
        if (elapsed >= BACKDROP_THROTTLE_MS) {
            handler.removeCallbacks(deferredBump)
            pendingBump = false
            lastBumpMs = now
            rawVersion++
            drawVersion = rawVersion
        } else if (!pendingBump) {
            pendingBump = true
            handler.postDelayed(deferredBump, BACKDROP_THROTTLE_MS - elapsed)
        }
    }

    internal fun cancelPending() {
        handler.removeCallbacks(deferredBump)
        pendingBump = false
    }
}

/** Backdrop that floating [Modifier.liquidGlass] controls refract. Null = fall back to [Modifier.glass]. */
val LocalLiquidBackdrop = staticCompositionLocalOf<LiquidBackdropState?> { null }

/**
 * Optional transform tick provided by containers animated purely via `graphicsLayer` (such as
 * [SettingsSlideOverPanel]) so live refraction updates as the container translates without
 * forcing layout or recomposition.
 */
val LocalLiquidTransformVersion = staticCompositionLocalOf<State<Int>?> { null }

/**
 * Host slot for in-window overlays (e.g. [TimedConfirmDialog]) so they render above the screen
 * and refract the real live backdrop instead of opening an isolated Dialog window.
 */
val LocalGlassOverlayHost = staticCompositionLocalOf<MutableState<Pair<Any, @Composable () -> Unit>?>?> { null }

/** Creates and remembers a [LiquidBackdropState] backed by a Compose [GraphicsLayer]. */
@Composable
fun rememberLiquidBackdropState(): LiquidBackdropState {
    val layer = rememberGraphicsLayer()
    val state = remember(layer) { LiquidBackdropState(layer) }
    DisposableEffect(state) {
        onDispose { state.cancelPending() }
    }
    return state
}

/**
 * Wraps a screen with an isolated [backdropContent] layer recorded into [LocalLiquidBackdrop]
 * and a sibling foreground [content] layer so floating glass surfaces refract the background
 * without self-recording. Also hosts in-window overlays so confirmation dialogs refract the
 * full live screen beneath them.
 */
@Composable
fun LiquidScreen(
    modifier: Modifier = Modifier,
    backdropContent: @Composable BoxScope.() -> Unit = { AmbientBackground() },
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = rememberLiquidBackdropState()
    val overlayBackdrop = rememberLiquidBackdropState()
    val overlaySlot = remember { mutableStateOf<Pair<Any, @Composable () -> Unit>?>(null) }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().liquidBackdrop(overlayBackdrop, enabled = overlaySlot.value != null)) {
            Box(Modifier.fillMaxSize().liquidBackdrop(backdrop), content = backdropContent)
            CompositionLocalProvider(
                LocalLiquidBackdrop provides backdrop,
                LocalGlassOverlayHost provides overlaySlot,
            ) {
                Box(Modifier.fillMaxSize(), content = content)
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

/**
 * Records the decorated content into [backdrop] whenever it draws and tracks its root position
 * so floating [Modifier.liquidGlass] surfaces can sample and refract what is behind them.
 * When [enabled] is false, passes content through without recording.
 */
fun Modifier.liquidBackdrop(
    backdrop: LiquidBackdropState,
    enabled: Boolean = true,
): Modifier = composed {
    if (!enabled) return@composed this
    val active = rememberGlassActive(LocalContext.current)
    this
        .onGloballyPositioned { coords ->
            backdrop.coordinates = coords
            if (coords.isAttached) {
                backdrop.positionInRoot = coords.positionInRoot()
            }
        }
        .drawWithContent {
            if (!active.value) {
                if (backdrop.layer.size.width > 0 && backdrop.layer.size.height > 0) {
                    drawLayer(backdrop.layer)
                } else {
                    drawContent()
                }
                return@drawWithContent
            }
            if (size.width > 0f && size.height > 0f) {
                backdrop.layer.record {
                    this@drawWithContent.drawContent()
                }
                backdrop.bumpVersion(active = true)
                drawLayer(backdrop.layer)
            } else {
                drawContent()
            }
        }
}

/**
 * Analytical GPU Snell's-law liquid-glass refraction lens over [LocalLiquidBackdrop] (API 33+ when
 * enabled), with chromatic aberration, theme-driven rim specular highlight, light frost blur,
 * modest saturation boost, darkening tint layers, and existing rim border + shadow.
 *
 * Always refracts the live backdrop (no frozen/stale frame fallback), gates work when the activity
 * is stopped or the screen is off, and reuses [GraphicsLayer], [RuntimeShader], and [RenderEffect]
 * across draws with zero per-frame allocations.
 *
 * Falls back to [Modifier.glass] on API < 33, when no backdrop is provided, when glass blur is
 * disabled, or when system animator duration scale is 0.
 */
fun Modifier.liquidGlass(
    shape: Shape,
    cornerRadius: Dp,
    strong: Boolean = false,
    tint: Color? = null,
    bevel: Dp = 20.dp,
    refraction: Dp = 28.dp,
    aberration: Dp = 2.5.dp,
    frost: Boolean = true,
): Modifier = composed {
    val backdrop = LocalLiquidBackdrop.current
    val settings = LocalAppSettings.current
    val context = LocalContext.current
    val animatorEnabled = rememberAnimatorEnabled(context)

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        backdrop == null ||
        !settings.glassBlur ||
        !animatorEnabled
    ) {
        return@composed this.glass(shape, strong, tint)
    }

    val c = LocalWallpaperColors.current
    val density = LocalDensity.current
    val transformVersion = LocalLiquidTransformVersion.current
    val activeState = rememberGlassActive(context)

    val innerLayer = rememberGraphicsLayer()
    val shader = remember { LiquidGlassApi33.createShader() }
    val uniformCache = remember { LiquidUniformCache() }
    val drawState = remember { LiquidDrawState() }
    val clipOutlinePath = remember { Path() }
    var myCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val radiusPx = if (cornerRadius == Dp.Infinity || cornerRadius.value >= 10_000f) {
        1e6f
    } else {
        with(density) { cornerRadius.toPx() }.coerceAtLeast(0f)
    }
    val bevelPx = with(density) { bevel.toPx() }.coerceAtLeast(0f)
    val scalePx = with(density) { refraction.toPx() }.coerceAtLeast(0f)
    val aberrationPx = with(density) { aberration.toPx() }.coerceAtLeast(0f)
    val frostPx = with(density) { 3.dp.toPx() }.coerceAtLeast(1f)
    val specR = c.glassSpecular.red
    val specG = c.glassSpecular.green
    val specB = c.glassSpecular.blue

    // Lower alpha than standard glass so the refracted backdrop remains clearly visible.
    val rawTint = tint ?: if (strong) c.glassFillStrong else c.glassFill
    val bodyTint = tint ?: rawTint.copy(
        alpha = if (strong) (if (c.isDark) 0.42f else 0.45f) else (if (c.isDark) 0.28f else 0.34f)
    )

    this
        .glassShadowAndClip(shape, strong, c.isDark, c.glassShadow)
        .onGloballyPositioned { myCoords = it }
        .drawWithContent {
            val w = size.width
            val h = size.height
            clipOutlinePath.reset()
            clipOutlinePath.addOutline(shape.createOutline(size, layoutDirection, this))

            clipPath(clipOutlinePath) {
                if (w > 0f && h > 0f) {
                    if (!activeState.value) {
                        if (drawState.hasRecorded) {
                            drawLayer(innerLayer)
                        }
                    } else {
                        val ver = backdrop.drawVersion
                        val tVer = transformVersion?.value ?: 0
                        val hasBackdrop = backdrop.layer.size.width > 0 && backdrop.layer.size.height > 0
                        val myPos = myCoords?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero
                        val bgPos = backdrop.coordinates?.takeIf { it.isAttached }?.positionInRoot()
                            ?: backdrop.positionInRoot

                        val tr: Float
                        val br: Float
                        val tl: Float
                        val bl: Float
                        if (shape is CornerBasedShape) {
                            val sTl = shape.topStart.toPx(size, this).coerceAtLeast(0f)
                            val sTr = shape.topEnd.toPx(size, this).coerceAtLeast(0f)
                            val sBr = shape.bottomEnd.toPx(size, this).coerceAtLeast(0f)
                            val sBl = shape.bottomStart.toPx(size, this).coerceAtLeast(0f)
                            if (layoutDirection == LayoutDirection.Ltr) {
                                tr = sTr; br = sBr; tl = sTl; bl = sBl
                            } else {
                                tr = sTl; br = sBl; tl = sTr; bl = sBr
                            }
                        } else {
                            tr = radiusPx; br = radiusPx; tl = radiusPx; bl = radiusPx
                        }

                        val uniformsDirty = uniformCache.needsUpdate(
                            w, h, tr, br, tl, bl, bevelPx, scalePx, aberrationPx,
                            frost, frostPx, specR, specG, specB
                        )
                        if (uniformsDirty || innerLayer.renderEffect == null) {
                            innerLayer.renderEffect = LiquidGlassApi33.updateEffect(
                                shader = shader,
                                cache = drawState,
                                width = w,
                                height = h,
                                tr = tr,
                                br = br,
                                tl = tl,
                                bl = bl,
                                bevel = bevelPx,
                                scale = scalePx,
                                aberration = aberrationPx,
                                frost = frost,
                                frostPx = frostPx,
                                specR = specR,
                                specG = specG,
                                specB = specB,
                            ).asComposeRenderEffect()
                        }

                        if (hasBackdrop) {
                            val needsRecord = !drawState.hasRecorded ||
                                uniformsDirty ||
                                drawState.lastVersion != ver ||
                                drawState.lastTransformVersion != tVer ||
                                drawState.lastMyPos != myPos ||
                                drawState.lastBgPos != bgPos
                            if (needsRecord) {
                                innerLayer.clip = true
                                innerLayer.record {
                                    translate(left = bgPos.x - myPos.x, top = bgPos.y - myPos.y) {
                                        drawLayer(backdrop.layer)
                                    }
                                }
                                drawState.hasRecorded = true
                                drawState.lastVersion = ver
                                drawState.lastTransformVersion = tVer
                                drawState.lastMyPos = myPos
                                drawState.lastBgPos = bgPos
                            }
                            drawLayer(innerLayer)
                        }
                    }
                }

                // Light black tint layer so all glass deepens rather than brightens.
                drawRect(Color.Black.copy(alpha = 0.08f))
                drawRect(bodyTint)
            }
            drawContent()
        }
        .glassRim(shape, c)
}

internal class LiquidDrawState {
    var hasRecorded = false
    var lastVersion = -1
    var lastTransformVersion = -1
    var lastMyPos = Offset.Unspecified
    var lastBgPos = Offset.Unspecified
    var cachedBlurPx = -1f
    var cachedBlurEffect: RenderEffect? = null
}

private class LiquidUniformCache {
    private var w = -1f
    private var h = -1f
    private var tr = -1f
    private var br = -1f
    private var tl = -1f
    private var bl = -1f
    private var bevel = -1f
    private var scale = -1f
    private var aberration = -1f
    private var frost = false
    private var frostPx = -1f
    private var specR = -1f
    private var specG = -1f
    private var specB = -1f
    private var initialized = false

    fun needsUpdate(
        w: Float,
        h: Float,
        tr: Float,
        br: Float,
        tl: Float,
        bl: Float,
        bevel: Float,
        scale: Float,
        aberration: Float,
        frost: Boolean,
        frostPx: Float,
        specR: Float,
        specG: Float,
        specB: Float,
    ): Boolean {
        if (initialized &&
            this.w == w &&
            this.h == h &&
            this.tr == tr &&
            this.br == br &&
            this.tl == tl &&
            this.bl == bl &&
            this.bevel == bevel &&
            this.scale == scale &&
            this.aberration == aberration &&
            this.frost == frost &&
            this.frostPx == frostPx &&
            this.specR == specR &&
            this.specG == specG &&
            this.specB == specB
        ) {
            return false
        }
        initialized = true
        this.w = w
        this.h = h
        this.tr = tr
        this.br = br
        this.tl = tl
        this.bl = bl
        this.bevel = bevel
        this.scale = scale
        this.aberration = aberration
        this.frost = frost
        this.frostPx = frostPx
        this.specR = specR
        this.specG = specG
        this.specB = specB
        return true
    }
}

private tailrec fun Context.findActivityOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findActivityOwner()
    else -> null
}

/**
 * Tracks whether the host activity is started AND the device screen is interactive.
 * When false (stopped / screen off), glass rendering performs zero work.
 */
@Composable
internal fun rememberGlassActive(context: Context): State<Boolean> {
    val owner = remember(context) { context.findActivityOwner() }
    val pm = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val active = remember(owner, pm) {
        val started = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false
        val screenOn = pm?.isInteractive != false
        mutableStateOf(started && screenOn)
    }
    DisposableEffect(owner, context, pm) {
        var started = owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false
        var screenOn = pm?.isInteractive != false
        fun sync() { active.value = started && screenOn }

        val lcObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    started = true
                    screenOn = pm?.isInteractive != false
                    sync()
                }
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                    started = false
                    sync()
                }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(lcObserver)

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; sync() }
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; sync() }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(screenReceiver, filter)
            }
        } catch (_: Throwable) {
        }

        onDispose {
            owner?.lifecycle?.removeObserver(lcObserver)
            try {
                context.unregisterReceiver(screenReceiver)
            } catch (_: Throwable) {
            }
        }
    }
    return active
}

@Composable
internal fun rememberAnimatorEnabled(context: Context): Boolean {
    var enabled by remember(context) { mutableStateOf(readAnimatorEnabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = readAnimatorEnabled(context)
            }
        }
        try {
            val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
            if (uri != null) {
                context.contentResolver.registerContentObserver(uri, false, observer)
            }
        } catch (_: Throwable) {
            // Ignore in restricted or test environments.
        }
        onDispose {
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (_: Throwable) {
            }
        }
    }
    return enabled
}

private fun readAnimatorEnabled(context: Context): Boolean = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) != 0f
} catch (_: Throwable) {
    true
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object LiquidGlassApi33 {
    fun createShader(): RuntimeShader = RuntimeShader(LIQUID_GLASS_AGSL)

    fun updateEffect(
        shader: RuntimeShader,
        width: Float,
        height: Float,
        tr: Float,
        br: Float,
        tl: Float,
        bl: Float,
        bevel: Float,
        scale: Float,
        aberration: Float,
        frost: Boolean,
        frostPx: Float,
        specR: Float,
        specG: Float,
        specB: Float,
    ): RenderEffect = updateEffect(
        shader = shader,
        cache = null,
        width = width,
        height = height,
        tr = tr,
        br = br,
        tl = tl,
        bl = bl,
        bevel = bevel,
        scale = scale,
        aberration = aberration,
        frost = frost,
        frostPx = frostPx,
        specR = specR,
        specG = specG,
        specB = specB,
    )

    internal fun updateEffect(
        shader: RuntimeShader,
        cache: LiquidDrawState?,
        width: Float,
        height: Float,
        tr: Float,
        br: Float,
        tl: Float,
        bl: Float,
        bevel: Float,
        scale: Float,
        aberration: Float,
        frost: Boolean,
        frostPx: Float,
        specR: Float,
        specG: Float,
        specB: Float,
    ): RenderEffect {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("origin", 0f, 0f)
        shader.setFloatUniform("cornerRadii", tr, br, tl, bl)
        shader.setFloatUniform("bevel", bevel)
        shader.setFloatUniform("scale", scale)
        shader.setFloatUniform("aberration", aberration)
        shader.setFloatUniform("saturation", 1.22f)
        shader.setFloatUniform("specColor", specR, specG, specB)
        val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
        return if (frost) {
            val blurEffect = if (cache != null) {
                if (cache.cachedBlurEffect == null || cache.cachedBlurPx != frostPx) {
                    cache.cachedBlurPx = frostPx
                    cache.cachedBlurEffect = RenderEffect.createBlurEffect(frostPx, frostPx, Shader.TileMode.CLAMP)
                }
                cache.cachedBlurEffect!!
            } else {
                RenderEffect.createBlurEffect(frostPx, frostPx, Shader.TileMode.CLAMP)
            }
            // Blur the backdrop first, then refract & clip cleanly inside the rounded box.
            RenderEffect.createChainEffect(shaderEffect, blurEffect)
        } else {
            shaderEffect
        }
    }
}

private const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float2 origin;
uniform float4 cornerRadii;
uniform float bevel;
uniform float scale;
uniform float aberration;
uniform float saturation;
uniform float3 specColor;

float sdRoundedBox(float2 p, float2 halfSize, float4 r) {
    float2 rr = (p.x > 0.0) ? r.xy : r.zw;
    float corner = (p.y > 0.0) ? rr.y : rr.x;
    float2 q = abs(p) - halfSize + corner;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - corner;
}

half4 main(float2 fragCoord) {
    if (size.x <= 0.0 || size.y <= 0.0) {
        return half4(0.0);
    }

    float2 halfSize = size * 0.5;
    float4 r = clamp(cornerRadii, float4(0.0), float4(min(halfSize.x, halfSize.y)));
    float2 p = (fragCoord - origin) - halfSize;
    float d = sdRoundedBox(p, halfSize, r);
    if (d > 0.0) {
        return half4(0.0);
    }

    const float eps = 0.5;
    float dx = sdRoundedBox(p + float2(eps, 0.0), halfSize, r)
             - sdRoundedBox(p - float2(eps, 0.0), halfSize, r);
    float dy = sdRoundedBox(p + float2(0.0, eps), halfSize, r)
             - sdRoundedBox(p - float2(0.0, eps), halfSize, r);
    float2 grad = float2(dx, dy);
    float gradLen = length(grad);
    float2 outNormal = gradLen > 1e-4 ? (grad / gradLen) : float2(0.0);
    float2 inNormal = -outNormal;

    float depth = -d;
    float dispMag = 0.0;
    float spec = 0.0;
    if (bevel > 0.0 && depth < bevel) {
        float x = clamp(depth / bevel, 0.0, 1.0);
        float u = 1.0 - x;
        float u2 = u * u;
        float u3 = u2 * u;
        float u4 = u2 * u2;
        float denom = pow(max(1.0 - u4, 1e-5), 0.75);
        float thetaI = atan(min(u3 / denom, 8.0));
        float sinI = sin(thetaI);
        float sinT = sinI / 1.5;
        float bend = sinT >= 1.0 ? sinI : sin(thetaI - asin(clamp(sinT, -1.0, 1.0)));
        dispMag = clamp(bend * 1.35, 0.0, 1.0);

        float2 light = normalize(float2(-0.55, -0.85));
        float ndl = dot(outNormal, light);
        float rim = 1.0 - min(1.0, depth / bevel);
        spec = (max(0.0, ndl) + max(0.0, -ndl) * 0.35) * rim;
    }

    float2 baseDisp = inNormal * dispMag;
    float2 minCoord = origin + float2(0.5);
    float2 maxCoord = origin + size - float2(0.5);
    float2 uvR = clamp(fragCoord + baseDisp * (scale + aberration), minCoord, maxCoord);
    float2 uvG = clamp(fragCoord + baseDisp * scale, minCoord, maxCoord);
    float2 uvB = clamp(fragCoord + baseDisp * max(0.0, scale - aberration), minCoord, maxCoord);

    half4 sampleG = content.eval(uvG);
    half alpha = sampleG.a;
    half3 rgb = half3(content.eval(uvR).r, sampleG.g, content.eval(uvB).b);
    if (alpha > half(0.001)) {
        rgb /= alpha;
    }

    half3 lumaCoeff = half3(0.2126, 0.7152, 0.0722);
    half luma = dot(rgb, lumaCoeff);
    rgb = mix(half3(luma), rgb, half(saturation));
    // Darken refracted backdrop by ~20% so glass always deepens, never brightens.
    rgb *= half(0.80);

    // Theme-driven specular rim highlight.
    rgb = clamp(rgb + half3(specColor) * half(spec * 0.40), half3(0.0), half3(1.0));

    return half4(rgb * alpha, alpha);
}
"""
