package com.mxxjid.telegramdrive.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Full-screen Light/Dark adaptive numeric PIN keypad supporting both App Lock gate
 * and PIN setup/confirmation flows with tactile spring buttons and haptics.
 */
@Composable
fun AppLockScreen(
    title: String,
    subtitle: String,
    errorMessage: String? = null,
    errorNonce: Int = 0,
    minDigits: Int = AppLockManager.MIN_PIN_LENGTH,
    maxDigits: Int = AppLockManager.MAX_PIN_LENGTH,
    showSubmitButton: Boolean = false,
    biometricEnabled: Boolean = false,
    onBiometricClick: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    onPinComplete: (String) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val scope = rememberCoroutineScope()
    var pin by remember(title, errorNonce) { mutableStateOf("") }
    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled && onBiometricClick != null) {
            onBiometricClick()
        }
    }

    LaunchedEffect(errorNonce) {
        if (errorNonce > 0) {
            haptics.reject()
            pin = ""
            shakeOffset.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 360
                    -18f at 45
                    18f at 110
                    -12f at 180
                    12f at 240
                    -6f at 300
                    0f at 360
                },
            )
        }
    }

    val submitIfReady = { value: String ->
        if (!showSubmitButton && value.length == maxDigits) {
            onPinComplete(value)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.accent.copy(alpha = if (colors.isLight) 0.09f else 0.12f),
                        Color.Transparent,
                    ),
                    radius = 780f,
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (onDismiss != null) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .pressScale(pressedScale = 0.88f),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = colors.textSecondary)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.15f))
                        .border(1.dp, colors.accent.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )

                Spacer(modifier = Modifier.height(30.dp))

                // Spring-popping PIN indicator dots.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.offset { IntOffset(shakeOffset.value.roundToInt(), 0) },
                ) {
                    repeat(maxDigits) { idx ->
                        val filled = idx < pin.length
                        val dotSize by animateDpAsState(
                            targetValue = if (filled) 16.dp else 11.dp,
                            animationSpec = DriveMotion.TabIndicatorSpring,
                            label = "pin-dot-size",
                        )
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                errorMessage != null && pin.isEmpty() -> colors.error
                                filled -> colors.accent
                                else -> colors.border
                            },
                            label = "pin-dot-color",
                        )
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = errorMessage ?: " ",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 20.dp),
            ) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                )
                rows.forEach { row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        row.forEach { digit ->
                            PinKeyButton(
                                label = digit,
                                onClick = {
                                    if (pin.length < maxDigits) {
                                        val next = pin + digit
                                        pin = next
                                        if (!showSubmitButton && next.length >= minDigits && next.length == maxDigits) {
                                            scope.launch { submitIfReady(next) }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(74.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            pin.length >= minDigits -> {
                                TextButton(
                                    onClick = { onPinComplete(pin) },
                                    modifier = Modifier.pressScale(pressedScale = 0.90f, hapticOnPress = true),
                                ) {
                                    Text(
                                        text = "OK",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = colors.accent,
                                    )
                                }
                            }
                            biometricEnabled && onBiometricClick != null -> {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                                        .clip(CircleShape)
                                        .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.16f))
                                        .clickable(onClick = onBiometricClick),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Fingerprint,
                                        contentDescription = "Unlock with biometrics",
                                        tint = colors.accent,
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                            }
                        }
                    }
                    PinKeyButton(
                        label = "0",
                        onClick = {
                            if (pin.length < maxDigits) {
                                val next = pin + "0"
                                pin = next
                                if (!showSubmitButton && next.length == maxDigits) {
                                    onPinComplete(next)
                                }
                            }
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(74.dp)
                            .pressScale(enabled = pin.isNotEmpty(), pressedScale = 0.88f, hapticOnPress = true)
                            .clip(CircleShape)
                            .clickable(enabled = pin.isNotEmpty()) {
                                pin = pin.dropLast(1)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "Backspace",
                            tint = if (pin.isEmpty()) colors.textMuted else colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinKeyButton(
    label: String,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Box(
        modifier = Modifier
            .size(74.dp)
            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.headlineSmall.merge(TabularNumStyle).copy(
                fontWeight = FontWeight.Medium,
            ),
            color = colors.textPrimary,
        )
    }
}
