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
    onPrimary = Color(0xFF091526),
    primaryContainer = DeepCyan,
    onPrimaryContainer = IceCyan,
    secondary = EmeraldSignal,
    onSecondary = Color(0xFF032016),
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = AmberPulse,
    onTertiary = Color(0xFF231600),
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
    onPrimaryContainer = Color(0xFF0A2463),
    secondary = DeepEmerald,
    onSecondary = Color.White,
    secondaryContainer = LightEmeraldContainer,
    onSecondaryContainer = Color(0xFF022C22),
    tertiary = AmberPulse,
    onTertiary = Color.White,
    background = IceBg,
    onBackground = DarkInk,
    surface = PureSurface,
    onSurface = DarkInk,
    surfaceVariant = SoftSlateSurface,
    onSurfaceVariant = MutedInk,
    surfaceContainerHigh = SoftSlateSurface,
    outline = LightOutline,
    error = Color(0xFFDC2626),
  )

private val StudioShapes =
  Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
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
