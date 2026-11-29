package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val VehicleMapperDarkColorScheme = darkColorScheme(
    primary = SignalAmber,
    onPrimary = CarbonBlack,
    primaryContainer = SignalAmberContainer,
    onPrimaryContainer = SignalAmber,
    secondary = SignalCyan,
    onSecondary = CarbonBlack,
    secondaryContainer = SignalCyanContainer,
    onSecondaryContainer = SignalCyan,
    tertiary = SignalEmerald,
    onTertiary = CarbonBlack,
    tertiaryContainer = SignalEmeraldContainer,
    onTertiaryContainer = SignalEmerald,
    error = SignalCrimson,
    onError = TextPrimary,
    errorContainer = SignalCrimsonContainer,
    onErrorContainer = SignalCrimson,
    background = CarbonBlack,
    onBackground = TextPrimary,
    surface = TacticalSlate,
    onSurface = TextPrimary,
    surfaceVariant = TacticalSurface,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = CarbonBlack,
    surfaceContainerLow = TacticalSlate,
    surfaceContainer = TacticalSurface,
    surfaceContainerHigh = TacticalElevated,
    surfaceContainerHighest = TacticalElevated,
    outline = TacticalBorder,
    outlineVariant = TacticalElevated,
)

private val VehicleMapperShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun VehicleMapperTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VehicleMapperDarkColorScheme,
        typography = AppTypography,
        shapes = VehicleMapperShapes,
        content = content
    )
}
