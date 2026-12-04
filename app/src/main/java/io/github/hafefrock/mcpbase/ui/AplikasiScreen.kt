package io.github.hafefrock.mcpbase.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.apps.FilesMcpApp
import io.github.hafefrock.mcpbase.apps.McpAppSummary
import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import io.github.hafefrock.mcpbase.ui.theme.CyberShapes
import io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily
import io.github.hafefrock.mcpbase.ui.theme.LocalAppTheme
import io.github.hafefrock.mcpbase.ui.theme.themeAtmosphereBackground
import io.github.hafefrock.mcpbase.ui.theme.themeCardAccents

@Composable
fun AplikasiScreen(
  apps: List<McpAppSummary>,
  selectedSafFolderName: String?,
  allFilesGranted: Boolean,
  onToggleApp: (String, Boolean) -> Unit,
  onPickSafFolder: () -> Unit,
  onAddAppClick: () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val theme = LocalAppTheme.current
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker

  Box(
    modifier = Modifier.fillMaxSize().themeAtmosphereBackground(theme = theme, colorScheme = colorScheme),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(modifier = Modifier.fillMaxSize().widthIn(max = 600.dp)) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
      ) {
        val headerTitle = stringResource(R.string.aplikasi_title)
        Text(
          text =
            when (theme) {
              AppTheme.DEFAULT -> headerTitle
              AppTheme.CYBERPUNK -> "// ${headerTitle.uppercase()}"
              AppTheme.HACKER -> "# ${headerTitle.lowercase()}"
            },
          style =
            if (isStylized) {
              MaterialTheme.typography.headlineMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                letterSpacing = if (isCyberpunk) 1.4.sp else 0.8.sp,
              )
            } else {
              MaterialTheme.typography.headlineMedium
            },
          color = if (isStylized) colorScheme.primary else colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        val subtitle = stringResource(R.string.aplikasi_subtitle)
        Text(
          text =
            when (theme) {
              AppTheme.DEFAULT -> subtitle
              AppTheme.CYBERPUNK -> "> $subtitle"
              AppTheme.HACKER -> "$ $subtitle"
            },
          style =
            if (isHacker) {
              MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
            } else {
              MaterialTheme.typography.bodyMedium
            },
          color = colorScheme.onSurfaceVariant,
        )
      }

      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {

        item(key = "apps_group") {
          if (apps.isEmpty()) {
            Text(
              text = stringResource(R.string.apps_empty_message),
              style =
                if (isHacker) {
                  MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                } else {
                  MaterialTheme.typography.bodyMedium
                },
              color = colorScheme.onSurfaceVariant,
            )
          } else {
            Surface(
              color = colorScheme.surface,
              shape = CyberShapes.card(theme),
              border = BorderStroke(1.dp, colorScheme.outline),
              modifier =
                Modifier.fillMaxWidth().themeCardAccents(
                  theme = theme,
                  primaryAccent = colorScheme.primary,
                  secondaryAccent = colorScheme.secondary,
                ),
            ) {
              Column {
                apps.forEachIndexed { index, app ->
                  val isFilesApp = app.id == FilesMcpApp.ID
                  AppRow(
                    app = app,
                    theme = theme,
                    selectedSafFolderName = if (isFilesApp) selectedSafFolderName else null,
                    allFilesGranted = if (isFilesApp) allFilesGranted else false,
                    onRowClick = if (isFilesApp) onPickSafFolder else null,
                    onToggleActive = { active ->
                      if (isFilesApp && active && selectedSafFolderName == null && !allFilesGranted) {
                        onPickSafFolder()
                      } else {
                        onToggleApp(app.id, active)
                      }
                    },
                  )
                  if (index < apps.lastIndex) {
                    HorizontalDivider(
                      color = colorScheme.outline,
                      modifier = Modifier.padding(horizontal = 16.dp),
                    )
                  }
                }
              }
            }
          }
        }

        item(key = "add_button") {
          val addLabel = stringResource(R.string.aplikasi_add_button)
          OutlinedButton(
            onClick = onAddAppClick,
            shape = CyberShapes.button(theme),
            border =
              BorderStroke(
                1.dp,
                when (theme) {
                  AppTheme.DEFAULT -> colorScheme.outline
                  AppTheme.CYBERPUNK -> colorScheme.secondary.copy(alpha = 0.7f)
                  AppTheme.HACKER -> colorScheme.primary.copy(alpha = 0.7f)
                },
              ),
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("add_app_button"),
          ) {
            Text(
              text =
                when (theme) {
                  AppTheme.DEFAULT -> addLabel
                  AppTheme.CYBERPUNK -> "[ + ${addLabel.uppercase()} ]"
                  AppTheme.HACKER -> "[ ./${addLabel.lowercase().replace(' ', '_')} ]"
                },
              style =
                if (isStylized) {
                  MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    letterSpacing = 0.8.sp,
                  )
                } else {
                  MaterialTheme.typography.labelLarge
                },
              color =
                when (theme) {
                  AppTheme.DEFAULT -> colorScheme.onSurface
                  AppTheme.CYBERPUNK -> colorScheme.secondary
                  AppTheme.HACKER -> colorScheme.primary
                },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AppRow(
  app: McpAppSummary,
  theme: AppTheme,
  selectedSafFolderName: String?,
  allFilesGranted: Boolean,
  onRowClick: (() -> Unit)?,
  onToggleActive: (Boolean) -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker
  val isFilesApp = app.id == FilesMcpApp.ID
  val subtitle =
    when {
      isFilesApp && app.isActive && selectedSafFolderName != null ->
        stringResource(
          R.string.aplikasi_tools_folder_format,
          app.tools.size,
          app.id,
          selectedSafFolderName,
        )
      isFilesApp && app.isActive && allFilesGranted ->
        stringResource(R.string.aplikasi_tools_all_files_format, app.tools.size, app.id)
      isFilesApp && !app.isActive && selectedSafFolderName == null && !allFilesGranted ->
        stringResource(R.string.aplikasi_pick_folder_hint, app.id)
      app.isActive -> stringResource(R.string.aplikasi_tools_format, app.tools.size, app.id)
      else -> stringResource(R.string.aplikasi_inactive_format, app.id)
    }

  val rowModifier =
    Modifier.fillMaxWidth()
      .let { base -> if (onRowClick != null) base.clickable(onClick = onRowClick) else base }
      .heightIn(min = 68.dp)
      .padding(horizontal = 16.dp, vertical = 12.dp)
      .testTag("app_row_${app.id}")

  Row(
    modifier = rowModifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    if (isStylized) {
      Box(
        modifier =
          Modifier.width(3.dp)
            .height(34.dp)
            .background(if (app.isActive) colorScheme.primary else colorScheme.outline),
      )
      Spacer(modifier = Modifier.width(12.dp))
    }

    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text =
            when (theme) {
              AppTheme.DEFAULT -> app.name
              AppTheme.CYBERPUNK -> app.name.uppercase()
              AppTheme.HACKER -> "> ${app.name.lowercase()}"
            },
          style =
            if (isStylized) {
              MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                letterSpacing = 0.5.sp,
              )
            } else {
              MaterialTheme.typography.titleMedium
            },
          color = colorScheme.onSurface,
        )
        if (isStylized) {
          Text(
            text =
              when {
                isHacker && app.isActive -> "[OK]"
                isHacker -> "[--]"
                app.isActive -> "[ON]"
                else -> "[OFF]"
              },
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = if (app.isActive) colorScheme.primary else colorScheme.onSurfaceVariant,
          )
        }
      }
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style =
          if (isStylized) {
            MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
          } else {
            MaterialTheme.typography.bodySmall
          },
        color = colorScheme.onSurfaceVariant,
      )
    }

    Switch(
      checked = app.isActive,
      onCheckedChange = onToggleActive,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = colorScheme.background,
          checkedTrackColor = colorScheme.primary,
          checkedBorderColor = Color.Transparent,
          uncheckedThumbColor = colorScheme.onSurfaceVariant,
          uncheckedTrackColor = colorScheme.surfaceContainerHighest,
          uncheckedBorderColor = Color.Transparent,
        ),
      modifier = Modifier.minimumInteractiveComponentSize().testTag("app_toggle_${app.id}"),
    )
  }
}
