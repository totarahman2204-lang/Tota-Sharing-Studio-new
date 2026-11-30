package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme =
  darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianBg,
    primaryContainer = DeepCyan,
    onPrimaryContainer = IceCyan,
    secondary = EmeraldSignal,
    onSecondary = Color(0xFF031A12),
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = AmberPulse,
    onTertiary = Color(0xFF1F1200),
    background = ObsidianBg,
    onBackground = SlateText,
    surface = StudioSurface,
    onSurface = SlateText,
    surfaceVariant = StudioSurfaceVariant,
    onSurfaceVariant = SlateMuted,
    surfaceContainerHigh = StudioSurfaceHigh,
    outline = SlateOutline,
    error = CoralError,
  )

private val StudioLightColorScheme =
  lightColorScheme(
    primary = CobaltCyan,
    onPrimary = Color.White,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = Color(0xFF062C42),
    secondary = DeepEmerald,
    onSecondary = Color.White,
    secondaryContainer = LightEmeraldContainer,
    onSecondaryContainer = Color(0xFF033322),
    tertiary = AmberPulse,
    onTertiary = Color.White,
    background = IceBg,
    onBackground = DarkInk,
    surface = PureSurface,
    onSurface = DarkInk,
    surfaceVariant = SoftSlateSurface,
    onSurfaceVariant = MutedInk,
    outline = LightOutline,
    error = Color(0xFFDC2626),
  )

private val StudioShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

@Composable
fun TotaSharingTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme
  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    shapes = StudioShapes,
    content = content,
  )
}
