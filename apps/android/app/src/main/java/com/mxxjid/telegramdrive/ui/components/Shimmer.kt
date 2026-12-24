package com.mxxjid.telegramdrive.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.mxxjid.telegramdrive.ui.theme.DriveTheme

/**
 * Low-GPU-cost horizontal shimmer brush adapting smoothly to Light and Obsidian Dark themes.
 */
@Composable
fun shimmerBrush(): Brush {
    val isLight = DriveTheme.colors.isLight
    val base = if (isLight) Color(0xFFE8EBF2) else Color(0xFF14141A)
    val highlight = if (isLight) Color(0xFFF6F7FB) else Color(0xFF22222C)

    val transition = rememberInfiniteTransition(label = "shimmer-transition")
    val offset by transition.animateFloat(
        initialValue = -320f,
        targetValue = 960f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-offset",
    )

    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x = offset, y = 0f),
        end = Offset(x = offset + 320f, y = 80f),
    )
}
