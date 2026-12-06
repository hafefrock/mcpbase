package io.github.hafefrock.mcpbase.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.tunnel.ManualTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import io.github.hafefrock.mcpbase.tunnel.ZrokTunnelProvider
import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import io.github.hafefrock.mcpbase.ui.theme.CyberShapes
import io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily
import io.github.hafefrock.mcpbase.ui.theme.LocalAppTheme
import io.github.hafefrock.mcpbase.ui.theme.themeAtmosphereBackground
import io.github.hafefrock.mcpbase.ui.theme.themeCardAccents

@Composable
fun PengaturanScreen(
  uiState: McpBaseUiState,
  onSelectTheme: (AppTheme) -> Unit,
  onToggleWakeLock: (Boolean) -> Unit,
  onSelectTunnelProvider: (String) -> Unit,
  onSaveManualUrl: (String) -> Unit,
  onResetSshHostKey: () -> Unit,
  onCopyToken: () -> Unit,
  onRegenerateToken: () -> Unit,
  onOpenRequestLogs: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenAllFilesSettings: () -> Unit,
  onOpenUsageStatsSettings: () -> Unit,
  onOpenWriteSettings: () -> Unit,
  onRequestTermuxPermission: () -> Unit,
  onOpenBatteryOptimizationSettings: () -> Unit,
  onSaveZrokCredentials: (token: String, name: String) -> Unit = { _, _ -> },
) {
  val colorScheme = MaterialTheme.colorScheme
  val theme = LocalAppTheme.current
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker
  var themeMenuExpanded by remember { mutableStateOf(false) }
  var providerMenuExpanded by remember { mutableStateOf(false) }
  var showRegenerateDialog by remember { mutableStateOf(false) }
  var showManualUrlDialog by remember { mutableStateOf(false) }
  var showResetSshKeyDialog by remember { mutableStateOf(false) }
  var showZrokDialog by remember { mutableStateOf(false) }

  val (tunnelStatusText, tunnelStatusColor) =
    when (uiState.tunnelState) {
      is TunnelState.Running ->
        stringResource(R.string.pengaturan_status_connected) to colorScheme.primary
      TunnelState.Starting ->
        stringResource(R.string.pengaturan_status_connecting) to colorScheme.onSurfaceVariant
      TunnelState.Idle ->
        stringResource(R.string.pengaturan_status_idle) to colorScheme.onSurfaceVariant
      is TunnelState.Error ->
        stringResource(R.string.pengaturan_status_error) to colorScheme.error
    }

  Box(
    modifier = Modifier.fillMaxSize().themeAtmosphereBackground(theme = theme, colorScheme = colorScheme),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(modifier = Modifier.fillMaxSize().widthIn(max = 600.dp)) {
      Box(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
      ) {
        val headerTitle = stringResource(R.string.pengaturan_title)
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
      }

      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {

        item(key = "section_appearance") {
          SettingsSection(title = stringResource(R.string.pengaturan_section_appearance)) {
            Box {
              SettingsRow(
                title = stringResource(R.string.pengaturan_theme_label),
                trailingText = uiState.selectedTheme.displayName,
                trailingColor = colorScheme.primary,
                tag = "settings_theme_row",
                onClick = { themeMenuExpanded = true },
              )
              DropdownMenu(
                expanded = themeMenuExpanded,
                onDismissRequest = { themeMenuExpanded = false },
                modifier = Modifier.background(colorScheme.surfaceContainerHigh),
              ) {
                AppTheme.entries.forEach { option ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = option.displayName,
                        color =
                          if (option == uiState.selectedTheme) {
                            colorScheme.primary
                          } else {
                            colorScheme.onSurface
                          },
                      )
                    },
                    onClick = {
                      themeMenuExpanded = false
                      onSelectTheme(option)
                    },
                    modifier = Modifier.testTag("theme_option_${option.id}"),
                  )
                }
              }
            }
          }
        }

        item(key = "section_tunnel") {
          SettingsSection(title = stringResource(R.string.pengaturan_section_tunnel)) {
            Box {
              SettingsRow(
                title = stringResource(R.string.pengaturan_provider_label),
                trailingText = uiState.selectedTunnelDisplayName,
                tag = "settings_tunnel_provider_row",
                onClick = { providerMenuExpanded = true },
              )
              DropdownMenu(
                expanded = providerMenuExpanded,
                onDismissRequest = { providerMenuExpanded = false },
                modifier = Modifier.background(colorScheme.surfaceContainerHigh),
              ) {
                uiState.tunnelProviders.forEach { option ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = option.displayName,
                        color =
                          if (option.id == uiState.selectedTunnelId) {
                            colorScheme.primary
                          } else {
                            colorScheme.onSurface
                          },
                      )
                    },
                    onClick = {
                      providerMenuExpanded = false
                      onSelectTunnelProvider(option.id)
                    },
                    modifier = Modifier.testTag("tunnel_option_${option.id}"),
                  )
                }
              }
            }

            if (uiState.selectedTunnelId == ManualTunnelProvider.ID) {
              HorizontalDivider(
                color = colorScheme.outline,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
              SettingsRow(
                title = stringResource(R.string.pengaturan_manual_url_label),
                trailingText =
                  uiState.manualTunnelUrl.ifBlank {
                    stringResource(R.string.pengaturan_manual_url_unset)
                  },
                tag = "settings_manual_url_row",
                onClick = { showManualUrlDialog = true },
              )
            }

            if (uiState.selectedTunnelId == ZrokTunnelProvider.ID) {
              HorizontalDivider(
                color = colorScheme.outline,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
              val zrokNameText =
                uiState.zrokName.ifBlank { stringResource(R.string.pengaturan_zrok_unset) }
              SettingsRow(
                title = stringResource(R.string.pengaturan_zrok_account_label),
                trailingText =
                  stringResource(
                    if (uiState.zrokHasToken) {
                      R.string.pengaturan_zrok_summary_saved
                    } else {
                      R.string.pengaturan_zrok_summary_missing
                    },
                    zrokNameText,
                  ),
                trailingColor =
                  if (uiState.zrokHasToken) colorScheme.primary else colorScheme.onSurfaceVariant,
                tag = "settings_zrok_account_row",
                onClick = { showZrokDialog = true },
              )
            }

            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_status_label),
              trailingText = tunnelStatusText,
              trailingColor = tunnelStatusColor,
              tag = "settings_tunnel_status_row",
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_reset_ssh_key),
              tag = "settings_reset_ssh_key_row",
              onClick = { showResetSshKeyDialog = true },
            )
          }
        }

        item(key = "section_security") {
          SettingsSection(title = stringResource(R.string.pengaturan_section_security)) {
            SettingsRow(
              title = stringResource(R.string.pengaturan_token_label),
              trailingText =
                stringResource(R.string.pengaturan_token_copy_format, uiState.maskedToken),
              trailingMonospace = true,
              tag = "settings_token_copy_row",
              onClick = onCopyToken,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_regenerate_token),
              tag = "settings_regenerate_token_row",
              onClick = { showRegenerateDialog = true },
            )
          }
        }

        item(key = "section_system_access") {
          val perms = uiState.specialPermissions
          val activeLabel = stringResource(R.string.pengaturan_perm_granted)
          val missingLabel = stringResource(R.string.pengaturan_perm_missing)
          SettingsSection(title = stringResource(R.string.pengaturan_section_system)) {
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_accessibility),
              trailingText = if (perms.accessibilityEnabled) activeLabel else missingLabel,
              trailingColor =
                if (perms.accessibilityEnabled) colorScheme.primary else colorScheme.onSurfaceVariant,
              tag = "settings_perm_accessibility_row",
              onClick = onOpenAccessibilitySettings,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_all_files),
              trailingText = if (perms.allFilesGranted) activeLabel else missingLabel,
              trailingColor =
                if (perms.allFilesGranted) colorScheme.primary else colorScheme.onSurfaceVariant,
              tag = "settings_perm_all_files_row",
              onClick = onOpenAllFilesSettings,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_usage_stats),
              trailingText = if (perms.usageStatsGranted) activeLabel else missingLabel,
              trailingColor =
                if (perms.usageStatsGranted) colorScheme.primary else colorScheme.onSurfaceVariant,
              tag = "settings_perm_usage_stats_row",
              onClick = onOpenUsageStatsSettings,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_write_settings),
              trailingText = if (perms.writeSettingsGranted) activeLabel else missingLabel,
              trailingColor =
                if (perms.writeSettingsGranted) colorScheme.primary else colorScheme.onSurfaceVariant,
              tag = "settings_perm_write_settings_row",
              onClick = onOpenWriteSettings,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            val notInstalledLabel = stringResource(R.string.pengaturan_perm_not_installed)
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_termux),
              trailingText =
                when {
                  !perms.termuxInstalled -> notInstalledLabel
                  perms.termuxPermissionGranted -> activeLabel
                  else -> missingLabel
                },
              trailingColor =
                if (perms.termuxInstalled && perms.termuxPermissionGranted) {
                  colorScheme.primary
                } else {
                  colorScheme.onSurfaceVariant
                },
              tag = "settings_perm_termux_row",
              onClick = onRequestTermuxPermission,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            val batteryOptimizedLabel = stringResource(R.string.pengaturan_perm_battery_optimized)
            SettingsRow(
              title = stringResource(R.string.pengaturan_perm_battery_unrestricted),
              trailingText = if (perms.batteryUnrestricted) activeLabel else batteryOptimizedLabel,
              trailingColor =
                if (perms.batteryUnrestricted) colorScheme.primary else colorScheme.onSurfaceVariant,
              tag = "settings_perm_battery_row",
              onClick = onOpenBatteryOptimizationSettings,
            )
          }
        }

        item(key = "section_advanced") {
          SettingsSection(title = stringResource(R.string.pengaturan_section_advanced)) {
            SettingsSwitchRow(
              title = stringResource(R.string.pengaturan_wakelock_title),
              subtitle = stringResource(R.string.pengaturan_wakelock_subtitle),
              checked = uiState.wakeLockEnabled,
              onCheckedChange = onToggleWakeLock,
              tag = "settings_wakelock_switch",
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_request_log),
              trailingText = stringResource(R.string.pengaturan_view_action),
              tag = "settings_request_log_row",
              onClick = onOpenRequestLogs,
            )
            HorizontalDivider(
              color = colorScheme.outline,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsRow(
              title = stringResource(R.string.pengaturan_server_port),
              trailingText = uiState.serverState.port.toString(),
              trailingMonospace = true,
              tag = "settings_server_port_row",
            )
          }
        }
      }
    }
  }

  if (showRegenerateDialog) {
    AlertDialog(
      onDismissRequest = { showRegenerateDialog = false },
      containerColor = colorScheme.surface,
      titleContentColor = colorScheme.onSurface,
      textContentColor = colorScheme.onSurfaceVariant,
      title = { Text(stringResource(R.string.dialog_regenerate_title)) },
      text = { Text(stringResource(R.string.dialog_regenerate_body)) },
      dismissButton = {
        TextButton(
          onClick = { showRegenerateDialog = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.dialog_cancel), color = colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            showRegenerateDialog = false
            onRegenerateToken()
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_regenerate_token_button"),
        ) {
          Text(stringResource(R.string.dialog_regenerate_confirm), color = colorScheme.error)
        }
      },
    )
  }

  if (showManualUrlDialog) {
    var draft by remember(uiState.manualTunnelUrl) { mutableStateOf(uiState.manualTunnelUrl) }
    AlertDialog(
      onDismissRequest = { showManualUrlDialog = false },
      containerColor = colorScheme.surface,
      titleContentColor = colorScheme.onSurface,
      title = { Text(stringResource(R.string.dialog_manual_url_title)) },
      text = {
        OutlinedTextField(
          value = draft,
          onValueChange = { draft = it },
          placeholder = { Text(stringResource(R.string.manual_tunnel_url_placeholder)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("manual_url_dialog_input"),
        )
      },
      dismissButton = {
        TextButton(
          onClick = { showManualUrlDialog = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.dialog_cancel), color = colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            showManualUrlDialog = false
            onSaveManualUrl(draft)
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("save_manual_url_dialog_button"),
        ) {
          Text(stringResource(R.string.save_manual_url_button), color = colorScheme.primary)
        }
      },
    )
  }

  if (showZrokDialog) {
    var tokenDraft by remember { mutableStateOf("") }
    var nameDraft by remember(uiState.zrokName) { mutableStateOf(uiState.zrokName) }
    var nameInvalid by remember { mutableStateOf(false) }
    AlertDialog(
      onDismissRequest = { showZrokDialog = false },
      containerColor = colorScheme.surface,
      titleContentColor = colorScheme.onSurface,
      title = { Text(stringResource(R.string.dialog_zrok_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedTextField(
            value = tokenDraft,
            onValueChange = { tokenDraft = it },
            label = { Text(stringResource(R.string.pengaturan_zrok_token_label)) },
            placeholder = {
              Text(
                if (uiState.zrokHasToken) {
                  stringResource(R.string.zrok_token_keep_placeholder)
                } else {
                  stringResource(R.string.zrok_token_placeholder)
                }
              )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().testTag("zrok_token_dialog_input"),
          )
          OutlinedTextField(
            value = nameDraft,
            onValueChange = {
              nameDraft = it
              nameInvalid = false
            },
            label = { Text(stringResource(R.string.pengaturan_zrok_name_label)) },
            placeholder = { Text(stringResource(R.string.zrok_name_placeholder)) },
            isError = nameInvalid,
            supportingText =
              if (nameInvalid) {
                { Text(stringResource(R.string.zrok_invalid_name_snackbar)) }
              } else {
                null
              },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("zrok_name_dialog_input"),
          )
        }
      },
      dismissButton = {
        TextButton(
          onClick = { showZrokDialog = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.dialog_cancel), color = colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            // Nama diperiksa di sini supaya dialog (dan token yang sudah ditempel) tidak hilang
            // ketika nama tidak valid.
            if (ZrokTunnelProvider.isValidName(nameDraft.trim().lowercase())) {
              showZrokDialog = false
              onSaveZrokCredentials(tokenDraft, nameDraft)
            } else {
              nameInvalid = true
            }
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("save_zrok_dialog_button"),
        ) {
          Text(stringResource(R.string.zrok_save_button), color = colorScheme.primary)
        }
      },
    )
  }

  if (showResetSshKeyDialog) {
    AlertDialog(
      onDismissRequest = { showResetSshKeyDialog = false },
      containerColor = colorScheme.surface,
      titleContentColor = colorScheme.onSurface,
      textContentColor = colorScheme.onSurfaceVariant,
      title = { Text(stringResource(R.string.dialog_reset_ssh_key_title)) },
      text = { Text(stringResource(R.string.dialog_reset_ssh_key_body)) },
      dismissButton = {
        TextButton(
          onClick = { showResetSshKeyDialog = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.dialog_cancel), color = colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            showResetSshKeyDialog = false
            onResetSshHostKey()
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_reset_ssh_key_button"),
        ) {
          Text(stringResource(R.string.dialog_reset_confirm), color = colorScheme.error)
        }
      },
    )
  }
}

@Composable
private fun SettingsSection(
  title: String,
  content: @Composable () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val theme = LocalAppTheme.current
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text =
        when (theme) {
          AppTheme.DEFAULT -> title
          AppTheme.CYBERPUNK -> "[ $title ]"
          AppTheme.HACKER -> "# ./${title.lowercase().replace(' ', '_')}"
        },
      style =
        if (isStylized) {
          MaterialTheme.typography.labelMedium.copy(
            fontFamily = JetBrainsMonoFontFamily,
            letterSpacing = if (isCyberpunk) 1.2.sp else 0.6.sp,
          )
        } else {
          MaterialTheme.typography.labelMedium
        },
      color =
        when (theme) {
          AppTheme.DEFAULT -> colorScheme.onSurfaceVariant
          AppTheme.CYBERPUNK -> colorScheme.secondary
          AppTheme.HACKER -> colorScheme.primary
        },
      modifier = Modifier.padding(horizontal = 4.dp),
    )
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
      Column { content() }
    }
  }
}

@Composable
private fun SettingsRow(
  title: String,
  trailingText: String? = null,
  trailingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  trailingMonospace: Boolean = false,
  tag: String,
  onClick: (() -> Unit)? = null,
) {
  val colorScheme = MaterialTheme.colorScheme
  val isHacker = LocalAppTheme.current == AppTheme.HACKER
  val baseModifier =
    Modifier.fillMaxWidth()
      .heightIn(min = 56.dp)
      .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod }
      .padding(horizontal = 16.dp, vertical = 14.dp)
      .testTag(tag)

  Row(
    modifier = baseModifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = title,
      style =
        if (isHacker) {
          MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
        } else {
          MaterialTheme.typography.bodyLarge
        },
      color = colorScheme.onSurface,
      modifier = Modifier.padding(end = 16.dp),
    )
    if (trailingText != null) {
      Text(
        text = trailingText,
        style =
          MaterialTheme.typography.bodyMedium.copy(
            fontFamily =
              if (trailingMonospace || isHacker) {
                JetBrainsMonoFontFamily
              } else {
                MaterialTheme.typography.bodyMedium.fontFamily
              },
          ),
        color = trailingColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun SettingsSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  val colorScheme = MaterialTheme.colorScheme
  val isHacker = LocalAppTheme.current == AppTheme.HACKER
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 64.dp)
        .clickable { onCheckedChange(!checked) }
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
      Text(
        text = title,
        style =
          if (isHacker) {
            MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
          } else {
            MaterialTheme.typography.bodyLarge
          },
        color = colorScheme.onSurface,
      )
      Text(
        text = subtitle,
        style =
          if (isHacker) {
            MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
          } else {
            MaterialTheme.typography.bodySmall
          },
        color = colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = colorScheme.background,
          checkedTrackColor = colorScheme.primary,
          checkedBorderColor = Color.Transparent,
          uncheckedThumbColor = colorScheme.onSurfaceVariant,
          uncheckedTrackColor = colorScheme.surfaceContainerHighest,
          uncheckedBorderColor = Color.Transparent,
        ),
      modifier = Modifier.minimumInteractiveComponentSize().testTag(tag),
    )
  }
}
