package com.mxxjid.telegramdrive.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * Subtle native haptic feedback wrapper backed by [View.performHapticFeedback].
 *
 * Respects both the in-app `hapticsEnabled` preference and the device's system
 * vibration settings without requiring extra `VIBRATE` permission.
 */
@Immutable
class AppHaptics(
    private val view: View?,
    val enabled: Boolean = true,
) {
    /** Micro-pulse for nav tabs, sort/filter pills, toggles, keypad digits, and layout switch. */
    fun tick() {
        perform(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** Crisp click for FAB, action tiles, bottom sheet rows, and primary buttons. */
    fun tap() {
        perform(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    /** Satisfying confirmation for completed actions (file moved, PIN unlocked, cache cleared). */
    fun confirm() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        perform(code)
    }

    /** Distinct rejection buzz for errors or invalid PIN entry. */
    fun reject() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        perform(code)
    }

    /** Standard long-press pulse for file cards and context menus. */
    fun longPress() {
        perform(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun perform(feedbackConstant: Int) {
        if (!enabled) return
        view?.performHapticFeedback(feedbackConstant)
    }
}

val LocalAppHaptics = staticCompositionLocalOf { AppHaptics(view = null, enabled = false) }

@Composable
fun ProvideAppHaptics(
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val haptics = remember(view, enabled) { AppHaptics(view = view, enabled = enabled) }
    CompositionLocalProvider(LocalAppHaptics provides haptics, content = content)
}
