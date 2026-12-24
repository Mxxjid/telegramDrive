package com.mxxjid.telegramdrive.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.mxxjid.telegramdrive.core.preferences.ThemeMode

@Immutable
data class DriveColors(
    val background: Color,
    val card: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val accent: Color,
    val onAccent: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val isLight: Boolean,
)

val ObsidianDriveColors = DriveColors(
    background = ObsidianBase,
    card = ElevatedCard,
    surface = InteractiveSurface,
    surfaceElevated = ElevatedSurfaceDark,
    border = HairlineBorder,
    accent = ElectricCyan,
    onAccent = ObsidianBase,
    success = EmeraldSuccess,
    warning = AmberWarning,
    error = RoseError,
    textPrimary = TextPrimary,
    textSecondary = TextSecondary,
    textMuted = TextMuted,
    isLight = false,
)

val LightDriveColors = DriveColors(
    background = LightBase,
    card = LightCard,
    surface = LightSurface,
    surfaceElevated = ElevatedSurfaceLight,
    border = LightBorder,
    accent = LightAccent,
    onAccent = Color.White,
    success = LightSuccess,
    warning = LightWarning,
    error = LightError,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textMuted = LightTextMuted,
    isLight = true,
)

val LocalDriveColors = staticCompositionLocalOf { ObsidianDriveColors }

object DriveTheme {
    val colors: DriveColors
        @Composable
        @ReadOnlyComposable
        get() = LocalDriveColors.current
}

private val ObsidianColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianBase,
    secondary = EmeraldSuccess,
    onSecondary = ObsidianBase,
    tertiary = AmberWarning,
    onTertiary = ObsidianBase,
    background = ObsidianBase,
    onBackground = TextPrimary,
    surface = ElevatedCard,
    onSurface = TextPrimary,
    surfaceVariant = InteractiveSurface,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    error = RoseError,
    onError = ObsidianBase,
)

private val CrispLightColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color.White,
    secondary = LightSuccess,
    onSecondary = Color.White,
    tertiary = LightWarning,
    onTertiary = Color.White,
    background = LightBase,
    onBackground = LightTextPrimary,
    surface = LightCard,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurface,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    error = LightError,
    onError = Color.White,
)

@Composable
fun TelegramDriveTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val driveColors = if (useDark) ObsidianDriveColors else LightDriveColors
    val colorScheme = if (useDark) ObsidianColorScheme else CrispLightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
    }

    CompositionLocalProvider(LocalDriveColors provides driveColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ObsidianTypography,
            content = content,
        )
    }
}
