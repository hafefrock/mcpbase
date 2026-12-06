package io.github.hafefrock.mcpbase.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.apps.AndroidTermuxBridge
import io.github.hafefrock.mcpbase.ui.theme.McpBaseTheme
import kotlinx.coroutines.launch

private enum class McpTab {
  BERANDA,
  APLIKASI,
  PENGATURAN,
}

@Composable
fun McpBaseApp(
  viewModel: McpBaseViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val lifecycleOwner = LocalLifecycleOwner.current

  DisposableEffect(lifecycleOwner, viewModel) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshSpecialPermissions()
        viewModel.scanExternalConnectors()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  var currentTab by rememberSaveable { mutableStateOf(McpTab.BERANDA) }
  var showRequestLogs by rememberSaveable { mutableStateOf(false) }
  var showBootOverlay by rememberSaveable { mutableStateOf(true) }

  val tokenRecoveredMsg = stringResource(R.string.token_recovered_snackbar)
  val sshKeyResetMsg = stringResource(R.string.ssh_key_reset_snackbar)

  LaunchedEffect(viewModel) {
    if (viewModel.consumeTokenRecoveryNotice()) {
      snackbarHostState.showSnackbar(tokenRecoveredMsg)
    }
    viewModel.events.collect { message -> snackbarHostState.showSnackbar(message) }
  }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
      viewModel.onNotificationPermissionResult(granted)
      viewModel.setServerRunning(true)
    }

  val termuxNotInstalledMsg = stringResource(R.string.termux_not_installed_snackbar)
  val termuxGrantedMsg = stringResource(R.string.termux_permission_granted_snackbar)

  val termuxPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
      viewModel.onTermuxPermissionResult(granted, termuxGrantedMsg)
      if (!granted) {
        openSystemSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, withPackageUri = true)
      }
    }

  val safFolderPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
      if (uri != null) {
        viewModel.onSafFolderSelected(uri) { folderName ->
          context.getString(R.string.aplikasi_folder_selected_snackbar, folderName)
        }
      }
    }

  val onPowerToggle: (Boolean) -> Unit = { enable ->
    if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      if (granted) {
        viewModel.onNotificationPermissionResult(true)
        viewModel.setServerRunning(true)
      } else {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    } else {
      viewModel.setServerRunning(enable)
    }
  }

  val urlCopiedMsg = stringResource(R.string.tunnel_url_copied_snackbar)
  val tokenCopiedMsg = stringResource(R.string.token_copied_snackbar)
  val tokenRegeneratedMsg = stringResource(R.string.token_regenerated_snackbar)
  val manualUrlSavedMsg = stringResource(R.string.manual_url_saved_snackbar)
  val zrokSavedMsg = stringResource(R.string.zrok_saved_snackbar)
  val zrokInvalidNameMsg = stringResource(R.string.zrok_invalid_name_snackbar)
  McpBaseTheme(appTheme = uiState.selectedTheme) {
    Box(modifier = Modifier.fillMaxSize()) {
      if (showRequestLogs) {
        RequestLogScreen(
          logs = uiState.requestLogs,
          onBack = { showRequestLogs = false },
        )
      } else {
      val colorScheme = MaterialTheme.colorScheme
      val theme = uiState.selectedTheme
      val isCyberpunk = theme == io.github.hafefrock.mcpbase.ui.theme.AppTheme.CYBERPUNK
      val isHacker = theme == io.github.hafefrock.mcpbase.ui.theme.AppTheme.HACKER
      val isStylized = isCyberpunk || isHacker
      Scaffold(
        containerColor = colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
          Column {
            HorizontalDivider(
              color = if (isStylized) colorScheme.primary.copy(alpha = 0.55f) else colorScheme.outline,
              thickness = if (isStylized) 1.5.dp else 1.dp,
            )
            NavigationBar(
              containerColor = if (isStylized) colorScheme.surface else colorScheme.background,
              contentColor = colorScheme.onSurfaceVariant,
              tonalElevation = 0.dp,
            ) {
              val itemColors =
                NavigationBarItemDefaults.colors(
                  selectedIconColor = colorScheme.primary,
                  selectedTextColor = colorScheme.primary,
                  unselectedIconColor = colorScheme.onSurfaceVariant,
                  unselectedTextColor = colorScheme.onSurfaceVariant,
                  indicatorColor =
                    if (isCyberpunk) colorScheme.primaryContainer else Color.Transparent,
                )

              val navLabelStyle =
                if (isStylized) {
                  MaterialTheme.typography.labelSmall.copy(
                    fontFamily = io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily,
                  )
                } else {
                  MaterialTheme.typography.labelSmall
                }

              val topIndicator: (Boolean) -> Modifier = { selected ->
                if (isStylized && selected) {
                  Modifier.drawBehind {
                    drawLine(
                      color = colorScheme.primary,
                      start = Offset(12.dp.toPx(), 0f),
                      end = Offset(size.width - 12.dp.toPx(), 0f),
                      strokeWidth = 2.5.dp.toPx(),
                    )
                  }
                } else {
                  Modifier
                }
              }

              val formatTabLabel: (String, Boolean) -> String = { raw, selected ->
                when (theme) {
                  io.github.hafefrock.mcpbase.ui.theme.AppTheme.DEFAULT -> raw
                  io.github.hafefrock.mcpbase.ui.theme.AppTheme.CYBERPUNK -> raw.uppercase()
                  io.github.hafefrock.mcpbase.ui.theme.AppTheme.HACKER ->
                    if (selected) ">${raw.lowercase()}" else raw.lowercase()
                }
              }

              NavigationBarItem(
                selected = currentTab == McpTab.BERANDA,
                onClick = { currentTab = McpTab.BERANDA },
                colors = itemColors,
                icon = {
                  Icon(
                    imageVector =
                      if (currentTab == McpTab.BERANDA) Icons.Rounded.Home else Icons.Outlined.Home,
                    contentDescription = stringResource(R.string.cd_nav_beranda),
                  )
                },
                label = {
                  Text(
                    text =
                      formatTabLabel(
                        stringResource(R.string.nav_beranda),
                        currentTab == McpTab.BERANDA,
                      ),
                    style = navLabelStyle,
                  )
                },
                modifier = topIndicator(currentTab == McpTab.BERANDA).testTag("nav_tab_beranda"),
              )

              NavigationBarItem(
                selected = currentTab == McpTab.APLIKASI,
                onClick = { currentTab = McpTab.APLIKASI },
                colors = itemColors,
                icon = {
                  Icon(
                    imageVector =
                      if (currentTab == McpTab.APLIKASI) {
                        Icons.Rounded.GridView
                      } else {
                        Icons.Outlined.GridView
                      },
                    contentDescription = stringResource(R.string.cd_nav_aplikasi),
                  )
                },
                label = {
                  Text(
                    text =
                      formatTabLabel(
                        stringResource(R.string.nav_aplikasi),
                        currentTab == McpTab.APLIKASI,
                      ),
                    style = navLabelStyle,
                  )
                },
                modifier = topIndicator(currentTab == McpTab.APLIKASI).testTag("nav_tab_aplikasi"),
              )

              NavigationBarItem(
                selected = currentTab == McpTab.PENGATURAN,
                onClick = { currentTab = McpTab.PENGATURAN },
                colors = itemColors,
                icon = {
                  Icon(
                    imageVector =
                      if (currentTab == McpTab.PENGATURAN) {
                        Icons.Rounded.Settings
                      } else {
                        Icons.Outlined.Settings
                      },
                    contentDescription = stringResource(R.string.cd_nav_pengaturan),
                  )
                },
                label = {
                  Text(
                    text =
                      formatTabLabel(
                        stringResource(R.string.nav_pengaturan),
                        currentTab == McpTab.PENGATURAN,
                      ),
                    style = navLabelStyle,
                  )
                },
                modifier =
                  topIndicator(currentTab == McpTab.PENGATURAN).testTag("nav_tab_pengaturan"),
              )
            }
          }
        },
      ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          when (currentTab) {
            McpTab.BERANDA ->
              BerandaScreen(
                uiState = uiState,
                onTogglePower = onPowerToggle,
                onCopyPublicUrl = { url ->
                  SensitiveClipboard.copyPlain(context, "McpBase Public URL", url)
                  scope.launch { snackbarHostState.showSnackbar(urlCopiedMsg) }
                },
                onCopyPreset = { preset ->
                  val payload = viewModel.formatClientPreset(preset)
                  SensitiveClipboard.copySensitive(context, "McpBase ${preset.label}", payload)
                  val msg = context.getString(R.string.preset_copied_snackbar, preset.label)
                  scope.launch { snackbarHostState.showSnackbar(msg) }
                },
                onTestConnection = viewModel::testSelfConnection,
              )
            McpTab.APLIKASI ->
              AplikasiScreen(
                apps = uiState.apps,
                selectedSafFolderName = uiState.selectedSafFolderName,
                allFilesGranted = uiState.specialPermissions.allFilesGranted,
                externalConnectorDiscoveryUiState = uiState.externalConnectorDiscoveryUiState,
                onToggleApp = { app, active ->
                  if (app.isExternal) {
                    viewModel.setExternalConnectorEnabled(app.id, active)
                  } else {
                    viewModel.setAppActive(app.id, active)
                  }
                },
                onPickSafFolder = { safFolderPickerLauncher.launch(null) },
                onAddAppClick = viewModel::scanExternalConnectors,
                onApproveExternalConnector = viewModel::approveExternalConnector,
                onRejectExternalConnector = { candidate ->
                  viewModel.rejectExternalConnector(candidate.connectorId)
                },
                onRevokeExternalConnector = viewModel::revokeExternalConnector,
              )
            McpTab.PENGATURAN ->
              PengaturanScreen(
                uiState = uiState,
                onSelectTheme = viewModel::selectTheme,
                onToggleWakeLock = viewModel::setWakeLockEnabled,
                onSelectTunnelProvider = viewModel::selectTunnelProvider,
                onSaveManualUrl = { url ->
                  viewModel.saveManualTunnelUrl(url)
                  scope.launch { snackbarHostState.showSnackbar(manualUrlSavedMsg) }
                },
                onSaveZrokCredentials = { token, name ->
                  viewModel.saveZrokCredentials(token, name, zrokSavedMsg, zrokInvalidNameMsg)
                },
                onResetSshHostKey = { viewModel.resetSshHostKey(sshKeyResetMsg) },
            onCopyToken = {
              val raw = viewModel.getRawTokenForCopy()
              SensitiveClipboard.copySensitive(context, "McpBase Token", raw)
              scope.launch { snackbarHostState.showSnackbar(tokenCopiedMsg) }
            },
            onRegenerateToken = {
              viewModel.regenerateToken()
              scope.launch { snackbarHostState.showSnackbar(tokenRegeneratedMsg) }
            },
            onOpenRequestLogs = { showRequestLogs = true },
            onOpenAccessibilitySettings = {
              openSystemSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)
            },
            onOpenAllFilesSettings = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                openSystemSettings(
                  context,
                  Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                  withPackageUri = true,
                  fallbackAction = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                )
              } else {
                openSystemSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
              }
            },
            onOpenUsageStatsSettings = {
              openSystemSettings(
                context,
                Settings.ACTION_USAGE_ACCESS_SETTINGS,
                withPackageUri = true,
                fallbackAction = Settings.ACTION_USAGE_ACCESS_SETTINGS,
              )
            },
            onOpenWriteSettings = {
              openSystemSettings(
                context,
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                withPackageUri = true,
                fallbackAction = Settings.ACTION_MANAGE_WRITE_SETTINGS,
              )
            },
            onRequestTermuxPermission = {
              val perms = uiState.specialPermissions
              when {
                !perms.termuxInstalled -> {
                  scope.launch { snackbarHostState.showSnackbar(termuxNotInstalledMsg) }
                }
                perms.termuxPermissionGranted -> {
                  openSystemSettings(
                    context,
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    withPackageUri = true,
                  )
                }
                else -> {
                  termuxPermissionLauncher.launch(AndroidTermuxBridge.PERMISSION_RUN_COMMAND)
                }
              }
            },
            onOpenBatteryOptimizationSettings = {
              openSystemSettings(
                context,
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                withPackageUri = false,
                fallbackAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              )
            },
          )
          }
        }
      }
    }

      AnimatedVisibility(
        visible = showBootOverlay,
        exit = fadeOut(animationSpec = tween(durationMillis = 320)),
      ) {
        TerminalBootOverlay(
          port = uiState.serverState.port,
          onFinished = { showBootOverlay = false },
        )
      }
    }
  }
}

private fun openSystemSettings(
  context: Context,
  action: String,
  withPackageUri: Boolean = false,
  fallbackAction: String = Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
) {
  val pkgUri = Uri.fromParts("package", context.packageName, null)
  val primary =
    Intent(action).apply {
      if (withPackageUri) data = pkgUri
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  val launchedPrimary = runCatching { context.startActivity(primary) }.isSuccess
  if (!launchedPrimary) {
    val fallback =
      Intent(fallbackAction).apply {
        if (fallbackAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
          data = pkgUri
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(fallback) }
  }
}
