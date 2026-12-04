package io.github.hafefrock.mcpbase.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalAppTheme = staticCompositionLocalOf { AppTheme.DEFAULT }

private val McpDefaultColorScheme =
  darkColorScheme(
    primary = McpAccent,
    onPrimary = McpOnAccent,
    primaryContainer = McpAccentTint,
    onPrimaryContainer = McpAccent,
    secondary = McpTextMuted,
    onSecondary = McpBackground,
    secondaryContainer = McpSurfaceElevated,
    onSecondaryContainer = McpTextPrimary,
    background = McpBackground,
    onBackground = McpTextPrimary,
    surface = McpSurface,
    onSurface = McpTextPrimary,
    surfaceVariant = McpSurfaceElevated,
    onSurfaceVariant = McpTextMuted,
    surfaceContainer = McpSurface,
    surfaceContainerLow = McpSurface,
    surfaceContainerHigh = McpSurfaceElevated,
    surfaceContainerHighest = McpSwitchUncheckedTrack,
    outline = McpDivider,
    outlineVariant = McpDivider,
    error = McpDanger,
    onError = McpOnDanger,
  )

private val McpCyberpunkColorScheme =
  darkColorScheme(
    primary = CyberAccent,
    onPrimary = CyberOnAccent,
    primaryContainer = CyberAccentTint,
    onPrimaryContainer = CyberAccent,
    secondary = CyberSecondaryAccent,
    onSecondary = CyberBackground,
    secondaryContainer = CyberSurfaceElevated,
    onSecondaryContainer = CyberTextPrimary,
    background = CyberBackground,
    onBackground = CyberTextPrimary,
    surface = CyberSurface,
    onSurface = CyberTextPrimary,
    surfaceVariant = CyberSurfaceElevated,
    onSurfaceVariant = CyberTextMuted,
    surfaceContainer = CyberSurface,
    surfaceContainerLow = CyberSurface,
    surfaceContainerHigh = CyberSurfaceElevated,
    surfaceContainerHighest = CyberSwitchUncheckedTrack,
    outline = CyberDivider,
    outlineVariant = CyberDivider,
    error = CyberDanger,
    onError = CyberOnDanger,
  )

private val McpHackerColorScheme =
  darkColorScheme(
    primary = HackerAccent,
    onPrimary = HackerOnAccent,
    primaryContainer = HackerAccentTint,
    onPrimaryContainer = HackerAccent,
    secondary = HackerSecondaryAccent,
    onSecondary = HackerBackground,
    secondaryContainer = HackerSurfaceElevated,
    onSecondaryContainer = HackerTextPrimary,
    background = HackerBackground,
    onBackground = HackerTextPrimary,
    surface = HackerSurface,
    onSurface = HackerTextPrimary,
    surfaceVariant = HackerSurfaceElevated,
    onSurfaceVariant = HackerTextMuted,
    surfaceContainer = HackerSurface,
    surfaceContainerLow = HackerSurface,
    surfaceContainerHigh = HackerSurfaceElevated,
    surfaceContainerHighest = HackerSwitchUncheckedTrack,
    outline = HackerDivider,
    outlineVariant = HackerDivider,
    error = HackerDanger,
    onError = HackerOnDanger,
  )

@Composable
fun McpBaseTheme(
  appTheme: AppTheme = AppTheme.DEFAULT,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when (appTheme) {
      AppTheme.DEFAULT -> McpDefaultColorScheme
      AppTheme.CYBERPUNK -> McpCyberpunkColorScheme
      AppTheme.HACKER -> McpHackerColorScheme
    }
  val shapes =
    when (appTheme) {
      AppTheme.DEFAULT -> DefaultAppShapes
      AppTheme.CYBERPUNK -> CyberpunkAppShapes
      AppTheme.HACKER -> HackerAppShapes
    }
  CompositionLocalProvider(LocalAppTheme provides appTheme) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = McpTypography,
      shapes = shapes,
      content = content,
    )
  }
}

