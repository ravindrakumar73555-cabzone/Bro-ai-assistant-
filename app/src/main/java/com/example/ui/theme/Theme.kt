package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BroDarkColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = ObsidianBase,
    primaryContainer = CyanContainer,
    onPrimaryContainer = OnCyanContainer,
    secondary = SaffronSecondary,
    onSecondary = ObsidianBase,
    secondaryContainer = SaffronContainer,
    onSecondaryContainer = OnSaffronContainer,
    tertiary = EmeraldTertiary,
    onTertiary = ObsidianBase,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = TextPrimary,
    background = ObsidianBase,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBase,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    outline = HairlineBorderBright,
    outlineVariant = HairlineBorder,
    error = RoseError,
    onError = ObsidianBase,
    errorContainer = RoseContainer,
    onErrorContainer = TextPrimary,
)

private val BroShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun BroTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BroDarkColorScheme,
        typography = BroTypography,
        shapes = BroShapes,
        content = content
    )
}
