package com.mxxjid.telegramdrive.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp

/**
 * Shared spring physics and transition tokens for tactile 120fps motion across the app.
 */
object DriveMotion {
    val SnappySpring = spring<Float>(
        dampingRatio = 0.65f,
        stiffness = 500f,
    )

    val GentleSpring = spring<Float>(
        dampingRatio = 0.82f,
        stiffness = 320f,
    )

    val TabIndicatorSpring = spring<Dp>(
        dampingRatio = 0.78f,
        stiffness = 420f,
    )

    const val TAB_CROSSFADE_MS = 180

    fun layoutSwitchTransform(): ContentTransform =
        (fadeIn(tween(180)) + scaleIn(initialScale = 0.97f, animationSpec = tween(180)))
            .togetherWith(fadeOut(tween(130)))

    fun statusFadeTransform(): ContentTransform =
        (fadeIn(tween(220)) + scaleIn(initialScale = 0.98f, animationSpec = tween(220)))
            .togetherWith(fadeOut(tween(160)))
}

/**
 * Physical spring depression modifier that observes pointer down/up on [PointerEventPass.Initial]
 * without consuming events, so it composes seamlessly with clickable, combinedClickable, Button,
 * IconButton, and FloatingActionButton inside LazyColumn/LazyVerticalGrid.
 *
 * Uses [graphicsLayer] so the scale animation executes on the RenderThread without relayout.
 */
fun Modifier.pressScale(
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
    hapticOnPress: Boolean = false,
): Modifier = composed {
    if (!enabled) return@composed this

    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = DriveMotion.SnappySpring,
        label = "press-scale",
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled, hapticOnPress) {
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial,
                )
                pressed = true
                if (hapticOnPress) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val pointer = event.changes.firstOrNull { it.id == down.id }
                        if (pointer == null || !pointer.pressed || pointer.changedToUpIgnoreConsumed()) {
                            break
                        }
                        // Cancel depression cleanly if the parent scroll container takes over.
                        if (pointer.isConsumed) {
                            break
                        }
                    }
                } finally {
                    pressed = false
                }
            }
        }
}

/**
 * Press-scale overload driven directly by a shared [InteractionSource].
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
): Modifier = composed {
    if (!enabled) return@composed this
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = DriveMotion.SnappySpring,
        label = "press-scale-src",
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
