package com.alancruse.wallpaper.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.alancruse.wallpaper.ui.components.ConfigureGlassDialogWindow
import com.alancruse.wallpaper.ui.components.LocalGlassOverlayHost
import com.alancruse.wallpaper.ui.components.LocalHazeState
import com.alancruse.wallpaper.ui.components.LocalLiquidBackdrop
import com.alancruse.wallpaper.ui.components.Motion
import com.alancruse.wallpaper.ui.components.liquidGlass
import com.alancruse.wallpaper.ui.theme.*
import kotlinx.coroutines.delay

/**
 * Destructive confirmation; the confirm button unlocks after [waitSeconds].
 * Renders as an in-window overlay via [LocalGlassOverlayHost] when available so [Modifier.liquidGlass]
 * refracts the real live screen behind it, or falls back to a blur-behind [Dialog].
 */
@Composable
fun TimedConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "Confirm",
    accentColor: Color = ErrorRed,
    waitSeconds: Int = 3,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val host = LocalGlassOverlayHost.current
    if (host != null) {
        val currentOnConfirm by rememberUpdatedState(onConfirm)
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        val token = remember { Any() }
        DisposableEffect(title, message, confirmLabel, accentColor, waitSeconds) {
            host.value = token to {
                TimedConfirmOverlay(
                    title = title,
                    message = message,
                    confirmLabel = confirmLabel,
                    accentColor = accentColor,
                    waitSeconds = waitSeconds,
                    onConfirm = { currentOnConfirm() },
                    onDismiss = { currentOnDismiss() },
                )
            }
            onDispose {
                if (host.value?.first === token) {
                    host.value = null
                }
            }
        }
    } else {
        Dialog(onDismissRequest = onDismiss) {
            ConfigureGlassDialogWindow()
            CompositionLocalProvider(
                LocalLiquidBackdrop provides null,
                LocalHazeState provides null,
            ) {
                TimedConfirmCard(
                    title = title,
                    message = message,
                    confirmLabel = confirmLabel,
                    accentColor = accentColor,
                    waitSeconds = waitSeconds,
                    onConfirm = onConfirm,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun TimedConfirmOverlay(
    title: String,
    message: String,
    confirmLabel: String,
    accentColor: Color,
    waitSeconds: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val pop = remember { Animatable(0.85f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, Motion.bouncy()) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = ((pop.value - 0.85f) / 0.15f).coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.10f))
                .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
        )
        TimedConfirmCard(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            accentColor = accentColor,
            waitSeconds = waitSeconds,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .clickable(remember { MutableInteractionSource() }, null) {},
        )
    }
}

@Composable
private fun TimedConfirmCard(
    title: String,
    message: String,
    confirmLabel: String,
    accentColor: Color,
    waitSeconds: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalWallpaperColors.current
    var remaining by remember { mutableIntStateOf(waitSeconds) }
    LaunchedEffect(Unit) { while (remaining > 0) { delay(1000); remaining-- } }
    val progress by animateFloatAsState(
        if (remaining <= 0) 1f else (waitSeconds - remaining).toFloat() / waitSeconds, tween(900), label = "p"
    )
    val pop = remember { Animatable(0.85f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, Motion.bouncy()) }
    val dangerText = if (accentColor == ErrorRed || accentColor == WarmRose) {
        if (c.isDark) Color(0xFFFF7A72) else Color(0xFFD70015)
    } else {
        Color.White
    }

    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
                alpha = ((pop.value - 0.85f) / 0.15f).coerceIn(0f, 1f)
            }
            .liquidGlass(RoundedCornerShape(30.dp), 30.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(accentColor.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.WarningAmber, null, tint = accentColor, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, color = c.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = c.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 19.sp)
        }
        Spacer(Modifier.height(22.dp))
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .liquidGlass(RoundedCornerShape(26.dp), 26.dp, tint = accentColor.copy(alpha = 0.30f))
                .clickable(enabled = remaining <= 0) { onConfirm() },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).align(Alignment.CenterStart).background(accentColor.copy(alpha = 0.25f)))
            Text(
                if (remaining > 0) "$confirmLabel · $remaining" else confirmLabel,
                color = if (remaining > 0) dangerText.copy(alpha = 0.7f) else dangerText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) { Text("Cancel", color = c.textSecondary, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
    }
}
