package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = MidarEmeraldPrimaryDark,
    onPrimary = MidarOnPrimaryDark,
    primaryContainer = MidarPrimaryContainerDark,
    onPrimaryContainer = MidarOnPrimaryContainerDark,
    secondary = MidarNavySecondaryDark,
    onSecondary = MidarOnSecondaryDark,
    secondaryContainer = MidarSecondaryContainerDark,
    onSecondaryContainer = MidarOnSecondaryContainerDark,
    tertiary = MidarGoldTertiaryDark,
    onTertiary = MidarOnTertiaryDark,
    tertiaryContainer = MidarTertiaryContainerDark,
    onTertiaryContainer = MidarOnTertiaryContainerDark,
    background = MidarDarkBackground,
    onBackground = MidarDarkOnSurface,
    surface = MidarDarkSurface,
    onSurface = MidarDarkOnSurface,
    surfaceVariant = MidarDarkSurfaceVariant,
    onSurfaceVariant = MidarDarkOnSurfaceVariant,
    outline = MidarDarkOutline,
    outlineVariant = MidarDarkOutlineVariant,
    error = MidarErrorDark,
    onError = MidarOnErrorDark,
    errorContainer = MidarErrorContainerDark,
    onErrorContainer = MidarOnErrorContainerDark
)

private val LightColorScheme = lightColorScheme(
    primary = MidarEmeraldPrimary,
    onPrimary = MidarOnPrimary,
    primaryContainer = MidarPrimaryContainer,
    onPrimaryContainer = MidarOnPrimaryContainer,
    secondary = MidarNavySecondary,
    onSecondary = MidarOnSecondary,
    secondaryContainer = MidarSecondaryContainer,
    onSecondaryContainer = MidarOnSecondaryContainer,
    tertiary = MidarGoldTertiary,
    onTertiary = MidarOnTertiary,
    tertiaryContainer = MidarTertiaryContainer,
    onTertiaryContainer = MidarOnTertiaryContainer,
    background = MidarLightBackground,
    onBackground = MidarLightOnSurface,
    surface = MidarLightSurface,
    onSurface = MidarLightOnSurface,
    surfaceVariant = MidarLightSurfaceVariant,
    onSurfaceVariant = MidarLightOnSurfaceVariant,
    outline = MidarLightOutline,
    outlineVariant = MidarLightOutlineVariant,
    error = MidarError,
    onError = MidarOnError,
    errorContainer = MidarErrorContainer,
    onErrorContainer = MidarOnErrorContainer
)

val MidarShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = MidarShapes,
        content = content
    )
}
