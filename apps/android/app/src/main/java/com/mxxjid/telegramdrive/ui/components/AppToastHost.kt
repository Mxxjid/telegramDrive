package com.mxxjid.telegramdrive.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

@Immutable
enum class ToastType(val defaultDurationMs: Long) {
    Info(2600L),
    Success(2600L),
    Error(4000L),
}

@Immutable
data class AppToast(
    val id: Long,
    val message: String,
    val type: ToastType = ToastType.Info,
    val durationMs: Long = type.defaultDurationMs,
)

class ToastController {
    private val nextId = AtomicLong(1L)
    private val _current = MutableStateFlow<AppToast?>(null)
    val current: StateFlow<AppToast?> = _current.asStateFlow()

    fun show(
        message: String,
        type: ToastType = inferToastType(message),
        durationMs: Long = type.defaultDurationMs,
    ) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return
        _current.value = AppToast(
            id = nextId.getAndIncrement(),
            message = trimmed,
            type = type,
            durationMs = durationMs,
        )
    }

    fun dismiss() {
        _current.value = null
    }

    companion object {
        fun inferToastType(message: String): ToastType {
            val lower = message.lowercase()
            return when {
                "fail" in lower || "error" in lower || "invalid" in lower ||
                    "could not" in lower || "unable" in lower || "denied" in lower -> ToastType.Error
                "moved" in lower || "created" in lower || "saved" in lower ||
                    "cleared" in lower || "updated" in lower || "unlocked" in lower ||
                    "enabled" in lower || "completed" in lower || "copied" in lower -> ToastType.Success
                else -> ToastType.Info
            }
        }
    }
}

val LocalToastController = compositionLocalOf<ToastController> {
    error("LocalToastController not provided")
}

/**
 * Global floating auto-dismiss toast capsule anchored below the status bar.
 *
 * New toasts immediately replace prior ones and reset the timer. Users can tap
 * or swipe up to dismiss early; no manual close 'X' button is ever needed.
 */
@Composable
fun AppToastHost(
    controller: ToastController,
    modifier: Modifier = Modifier,
) {
    val toast by controller.current.collectAsStateWithLifecycle()
    val colors = DriveTheme.colors

    LaunchedEffect(toast?.id) {
        val active = toast ?: return@LaunchedEffect
        delay(active.durationMs)
        if (controller.current.value?.id == active.id) {
            controller.dismiss()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 10.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = toast != null,
            enter = slideInVertically(tween(220)) { -it - 24 } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { -it - 24 } + fadeOut(tween(140)),
        ) {
            val item = toast ?: return@AnimatedVisibility
            val tint = when (item.type) {
                ToastType.Info -> colors.accent
                ToastType.Success -> colors.success
                ToastType.Error -> colors.error
            }
            val icon = when (item.type) {
                ToastType.Info -> Icons.Rounded.Info
                ToastType.Success -> Icons.Rounded.CheckCircle
                ToastType.Error -> Icons.Rounded.ErrorOutline
            }
            val shadowColor = if (colors.isLight) Color(0xFF0F172A).copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.65f)

            Row(
                modifier = Modifier
                    .shadow(elevation = 10.dp, shape = CircleShape, ambientColor = shadowColor, spotColor = shadowColor)
                    .clip(CircleShape)
                    .background(colors.surfaceElevated.copy(alpha = 0.97f))
                    .border(1.dp, tint.copy(alpha = if (colors.isLight) 0.35f else 0.45f), CircleShape)
                    .pointerInput(item.id) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (dragAmount < -12f) {
                                controller.dismiss()
                            }
                        }
                    }
                    .clickable { controller.dismiss() }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
