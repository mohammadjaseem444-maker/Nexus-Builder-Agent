package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NexusDarkColorScheme = darkColorScheme(
    primary = NexusCyan,
    onPrimary = NexusOnCyan,
    primaryContainer = NexusCyanContainer,
    onPrimaryContainer = NexusOnCyanContainer,
    secondary = NexusViolet,
    onSecondary = NexusOnViolet,
    secondaryContainer = NexusVioletContainer,
    onSecondaryContainer = NexusOnVioletContainer,
    tertiary = NexusEmerald,
    onTertiary = NexusOnEmerald,
    tertiaryContainer = NexusEmeraldContainer,
    onTertiaryContainer = NexusOnEmeraldContainer,
    background = NexusObsidianBg,
    onBackground = NexusTextPrimary,
    surface = NexusSurfaceBase,
    onSurface = NexusTextPrimary,
    surfaceVariant = NexusSurfaceCard,
    onSurfaceVariant = NexusTextSecondary,
    surfaceContainerLow = NexusSurfaceBase,
    surfaceContainer = NexusSurfaceCard,
    surfaceContainerHigh = NexusSurfaceElevated,
    surfaceContainerHighest = NexusSurfaceHighest,
    outline = NexusBorderSubtle,
    outlineVariant = NexusTextMuted,
    error = NexusCoral,
    onError = NexusOnCoralContainer,
    errorContainer = NexusCoralContainer,
    onErrorContainer = NexusOnCoralContainer
)

private val NexusLightColorScheme = lightColorScheme(
    primary = NexusLightCyan,
    onPrimary = NexusLightSurface,
    primaryContainer = NexusOnCyanContainer,
    onPrimaryContainer = NexusOnCyan,
    secondary = NexusLightViolet,
    onSecondary = NexusLightSurface,
    secondaryContainer = NexusOnVioletContainer,
    onSecondaryContainer = NexusOnViolet,
    tertiary = NexusLightEmerald,
    onTertiary = NexusLightSurface,
    tertiaryContainer = NexusOnEmeraldContainer,
    onTertiaryContainer = NexusOnEmerald,
    background = NexusLightBg,
    onBackground = NexusLightText,
    surface = NexusLightSurface,
    onSurface = NexusLightText,
    surfaceVariant = NexusLightCard,
    onSurfaceVariant = NexusLightTextSecondary,
    outline = NexusTextMuted
)

val NexusShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun NexusBuilderTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NexusDarkColorScheme else NexusLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = NexusTypography,
        shapes = NexusShapes,
        content = content
    )
}
