package com.mxxjid.telegramdrive.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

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

@Composable
fun TelegramDriveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianColorScheme,
        typography = ObsidianTypography,
        content = content,
    )
}
