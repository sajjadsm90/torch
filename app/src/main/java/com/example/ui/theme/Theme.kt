package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TorchColorScheme = darkColorScheme(
  primary = GlowYellow,
  secondary = NeonCyan,
  tertiary = NeonPurple,
  background = DarkBg,
  surface = DarkSurface,
  onPrimary = DarkBg,
  onSecondary = DarkBg,
  onTertiary = LightWhite,
  onBackground = LightWhite,
  onSurface = LightWhite
)

@Composable
fun MyApplicationTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(colorScheme = TorchColorScheme, typography = Typography, content = content)
}
