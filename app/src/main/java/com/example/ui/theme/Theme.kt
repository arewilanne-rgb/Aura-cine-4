package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AuraDarkColorScheme = darkColorScheme(
    primary = CinemaAmber,
    onPrimary = CinemaOnAmber,
    primaryContainer = CinemaAmberDim,
    onPrimaryContainer = CinemaAmberBright,
    secondary = AcousticBlue,
    onSecondary = AcousticOnBlue,
    secondaryContainer = AcousticBlueDim,
    onSecondaryContainer = AcousticBlue,
    tertiary = SignalEmerald,
    onTertiary = ObsidianBackground,
    tertiaryContainer = SignalEmeraldDim,
    onTertiaryContainer = SignalEmerald,
    error = SignalRose,
    onError = ObsidianBackground,
    errorContainer = SignalRoseDim,
    onErrorContainer = SignalRose,
    background = ObsidianBackground,
    onBackground = AlabasterText,
    surface = TheaterSurface,
    onSurface = AlabasterText,
    surfaceVariant = TheaterSurfaceHigh,
    onSurfaceVariant = SilverMutedText,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = TheaterSurface,
    surfaceContainer = TheaterSurfaceHigh,
    surfaceContainerHigh = TheaterSurfaceHighest,
    surfaceContainerHighest = TheaterSurfaceHighest,
    outline = TheaterOutline,
    outlineVariant = TheaterOutlineSubtle,
)

private val AuraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AuraCineTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AuraDarkColorScheme,
        typography = AuraTypography,
        shapes = AuraShapes,
        content = content
    )
}
