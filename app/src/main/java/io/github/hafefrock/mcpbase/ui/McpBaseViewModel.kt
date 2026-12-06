package io.github.hafefrock.mcpbase.ui

import android.app.Application
import android.net.Uri
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.hafefrock.mcpbase.McpBaseApplication
import io.github.hafefrock.mcpbase.apps.FilesMcpApp
import io.github.hafefrock.mcpbase.apps.McpAppSummary
import io.github.hafefrock.mcpbase.apps.ScreenMcpApp
import io.github.hafefrock.mcpbase.apps.TermuxMcpApp
import io.github.hafefrock.mcpbase.auth.TokenGenerator
import io.github.hafefrock.mcpbase.connector.ExternalConnectorCandidate
import io.github.hafefrock.mcpbase.connector.ExternalConnectorDiscoveryUiState
import io.github.hafefrock.mcpbase.server.RequestLogEntry
import io.github.hafefrock.mcpbase.server.ServerState
import io.github.hafefrock.mcpbase.server.ServerStatus
import io.github.hafefrock.mcpbase.service.McpForegroundService
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import io.github.hafefrock.mcpbase.tunnel.ZrokCredentialsInfo
import io.github.hafefrock.mcpbase.tunnel.ZrokTunnelProvider
import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

data class TunnelProviderOption(
  val id: String,
  val displayName: String,
)

sealed class ConnectionTestResult {
  data object Testing : ConnectionTestResult()

  data class Success(val toolCount: Int) : ConnectionTestResult()

  data class Failure(val message: String) : ConnectionTestResult()
}

data class SpecialPermissionsState(
  val accessibilityEnabled: Boolean = false,
  val allFilesGranted: Boolean = false,
  val usageStatsGranted: Boolean = false,
  val writeSettingsGranted: Boolean = false,
  val termuxInstalled: Boolean = false,
  val termuxPermissionGranted: Boolean = false,
  val batteryUnrestricted: Boolean = false,
)

data class McpBaseUiState(
  val serverState: ServerState = ServerState(),
  val maskedToken: String = "",
  val apps: List<McpAppSummary> = emptyList(),
  val selectedSafFolderName: String? = null,
  val specialPermissions: SpecialPermissionsState = SpecialPermissionsState(),
  val notificationPermissionDenied: Boolean = false,
  val tunnelProviders: List<TunnelProviderOption> = emptyList(),
  val selectedTunnelId: String = "",
  val selectedTunnelDisplayName: String = "",
  val tunnelState: TunnelState = TunnelState.Idle,
  val manualTunnelUrl: String = "",
  val zrokHasToken: Boolean = false,
  val zrokName: String = "",
  val requestLogs: List<RequestLogEntry> = emptyList(),
  val connectionTestResult: ConnectionTestResult? = null,
  val selectedTheme: AppTheme = AppTheme.DEFAULT,
  val wakeLockEnabled: Boolean = false,
  val externalConnectorDiscoveryUiState: ExternalConnectorDiscoveryUiState = ExternalConnectorDiscoveryUiState(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class McpBaseViewModel(application: Application) : AndroidViewModel(application) {
  private val container = (application as McpBaseApplication).container
  private val notificationDenied = MutableStateFlow(false)
  private val connectionTestState = MutableStateFlow<ConnectionTestResult?>(null)
  private val specialPermissionsState = MutableStateFlow(readSpecialPermissions())
  private var prevAccessibility = specialPermissionsState.value.accessibilityEnabled
  private var prevAllFiles = specialPermissionsState.value.allFilesGranted
  private var prevTermuxGranted = specialPermissionsState.value.termuxPermissionGranted
  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  private val json = Json { ignoreUnknownKeys = true }

  init {
    viewModelScope.launch {
      container.screenControlBridge.isConnected.collect { connected ->
        if (connected && !prevAccessibility) {
          container.appRegistry.setAppActive(ScreenMcpApp.ID, true)
        }
        prevAccessibility = connected
        specialPermissionsState.value = readSpecialPermissions()
      }
    }
  }

  private val providerOptions =
    container.tunnelRegistry.providers.map { provider ->
      TunnelProviderOption(id = provider.id, displayName = provider.displayName)
    }

  private val activeTunnelStateFlow =
    container.tunnelRegistry.selectedProvider.flatMapLatest { it.state }

  private val coreStateFlow =
    combine(
      container.mcpHttpServer.state,
      container.tokenStore.tokenState,
      container.appRegistry.appsState,
      container.safFolderStorage.selectedFolderName,
      notificationDenied,
    ) { serverState, rawToken, apps, safFolderName, permDenied ->
      CoreUiSlice(serverState, TokenGenerator.maskToken(rawToken), apps, safFolderName, permDenied)
    }

  private val tunnelSliceFlow =
    combine(
      container.tunnelRegistry.selectedProvider,
      activeTunnelStateFlow,
      container.manualTunnelProvider.manualUrlFlow,
      container.zrokCredentialStore.info,
    ) { provider, tunnelState, manualUrl, zrokInfo ->
      TunnelUiSlice(provider.id, provider.displayName, tunnelState, manualUrl, zrokInfo)
    }

  private val miscUiSliceFlow =
    combine(
      container.logBuffer.entriesFlow,
      connectionTestState,
      specialPermissionsState,
      container.themePreferencesStore.selectedThemeFlow,
      container.servicePreferencesStore.wakeLockEnabledFlow,
    ) { logs, testResult, permissions, selectedTheme, wakeLockEnabled ->
      MiscUiSlice(logs.asReversed(), testResult, permissions, selectedTheme, wakeLockEnabled)
    }

  val uiState: StateFlow<McpBaseUiState> =
    combine(
      coreStateFlow,
      tunnelSliceFlow,
      miscUiSliceFlow,
      container.externalConnectorManager.discoveryState,
    ) { core, tunnel, misc, externalConnectorDiscoveryUiState ->
      McpBaseUiState(
        serverState = core.serverState,
        maskedToken = core.maskedToken,
        apps = core.apps,
        selectedSafFolderName = core.selectedSafFolderName,
        specialPermissions = misc.specialPermissions,
        notificationPermissionDenied = core.notificationPermissionDenied,
        tunnelProviders = providerOptions,
        selectedTunnelId = tunnel.selectedId,
        selectedTunnelDisplayName = tunnel.selectedDisplayName,
        tunnelState = tunnel.tunnelState,
        manualTunnelUrl = tunnel.manualUrl,
        zrokHasToken = tunnel.zrokInfo.hasToken,
        zrokName = tunnel.zrokInfo.name,
        requestLogs = misc.requestLogs,
        connectionTestResult = misc.connectionTestResult,
        selectedTheme = misc.selectedTheme,
        wakeLockEnabled = misc.wakeLockEnabled,
        externalConnectorDiscoveryUiState = externalConnectorDiscoveryUiState,
      )
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue =
        McpBaseUiState(
          serverState = container.mcpHttpServer.state.value,
          maskedToken = TokenGenerator.maskToken(container.tokenStore.getToken()),
          apps = container.appRegistry.appsState.value,
          selectedSafFolderName = container.safFolderStorage.selectedFolderName.value,
          specialPermissions = specialPermissionsState.value,
          tunnelProviders = providerOptions,
          selectedTunnelId = container.tunnelRegistry.selectedProvider.value.id,
          selectedTunnelDisplayName = container.tunnelRegistry.selectedProvider.value.displayName,
          tunnelState = container.tunnelRegistry.selectedProvider.value.state.value,
          zrokHasToken = container.zrokCredentialStore.info.value.hasToken,
          zrokName = container.zrokCredentialStore.info.value.name,
          externalConnectorDiscoveryUiState = container.externalConnectorManager.discoveryState.value,
        ),
    )

  fun setServerRunning(enabled: Boolean) {
    val context = getApplication<Application>()
    connectionTestState.value = null
    if (enabled) {
      McpForegroundService.start(context)
    } else {
      McpForegroundService.stop(context)
    }
  }

  fun getRawTokenForCopy(): String = container.tokenStore.getOrCreateToken()

  fun activePublicUrlOrLocal(): String {
    val tunnel = uiState.value.tunnelState
    return if (tunnel is TunnelState.Running) {
      tunnel.publicUrl
    } else {
      val server = uiState.value.serverState
      "http://${server.host}:${server.port}"
    }
  }

  fun formatClientPreset(preset: ClientSetupPreset): String {
    return ClientSetupFormatter.format(
      preset = preset,
      publicUrl = activePublicUrlOrLocal(),
      token = getRawTokenForCopy(),
    )
  }

  fun testSelfConnection() {
    val serverState = uiState.value.serverState
    if (serverState.status != ServerStatus.RUNNING) {
      connectionTestState.value = ConnectionTestResult.Failure("Server belum berjalan")
      return
    }
    connectionTestState.value = ConnectionTestResult.Testing
    viewModelScope.launch {
      val result =
        withContext(Dispatchers.IO) {
          runCatching {
            val token = container.tokenStore.getOrCreateToken()
            val url = URL("http://${serverState.host}:${serverState.port}/mcp")
            val conn = (url.openConnection() as HttpURLConnection).apply {
              requestMethod = "POST"
              connectTimeout = 3_000
              readTimeout = 3_000
              doOutput = true
              setRequestProperty("Authorization", "Bearer $token")
              setRequestProperty("Content-Type", "application/json")
            }
            try {
              val payload = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
              conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
              val code = conn.responseCode
              val body =
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                  ?.bufferedReader(Charsets.UTF_8)
                  ?.use { it.readText() }
                  .orEmpty()
              if (code != 200) {
                error("HTTP $code")
              }
              val toolsArray =
                json.parseToJsonElement(body).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
              ConnectionTestResult.Success(toolsArray.size)
            } finally {
              conn.disconnect()
            }
          }
        }
      connectionTestState.value =
        result.fold(
          onSuccess = { it },
          onFailure = { ConnectionTestResult.Failure(it.message ?: "Gagal menghubungi server") },
        )
    }
  }

  fun regenerateToken() {
    container.tokenStore.regenerateToken()
  }

  fun setAppActive(appId: String, active: Boolean) {
    container.appRegistry.setAppActive(appId, active)
  }

  fun scanExternalConnectors() {
    viewModelScope.launch {
      runCatching { container.externalConnectorManager.refresh() }
        .onFailure { _events.tryEmit(it.message ?: "Gagal memindai connector eksternal.") }
    }
  }

  fun approveExternalConnector(candidate: ExternalConnectorCandidate) {
    viewModelScope.launch {
      val approved =
        runCatching { container.externalConnectorManager.approveAndEnable(candidate) }
          .getOrElse {
            _events.tryEmit(it.message ?: "Gagal menyetujui connector eksternal.")
            return@launch
          }
      if (!approved) _events.tryEmit("Connector tidak dapat diaktifkan. Pindai ulang dan periksa identitasnya.")
    }
  }

  fun rejectExternalConnector(connectorId: String) {
    viewModelScope.launch {
      runCatching { container.externalConnectorManager.reject(connectorId) }
        .onFailure { _events.tryEmit(it.message ?: "Gagal menolak connector eksternal.") }
    }
  }

  fun revokeExternalConnector(connectorId: String) {
    viewModelScope.launch {
      runCatching { container.externalConnectorManager.revoke(connectorId) }
        .onFailure { _events.tryEmit(it.message ?: "Gagal mencabut persetujuan connector.") }
    }
  }

  fun setExternalConnectorEnabled(connectorId: String, enabled: Boolean) {
    viewModelScope.launch {
      val updated =
        runCatching { container.externalConnectorManager.setEnabled(connectorId, enabled) }
          .getOrElse {
            _events.tryEmit(it.message ?: "Gagal mengubah status connector eksternal.")
            return@launch
          }
      if (!updated) _events.tryEmit("Connector tidak dapat diubah; persetujuan dan identitas perlu diperiksa.")
    }
  }

  fun onSafFolderSelected(uri: Uri, successMessage: (String) -> String) {
    val folderName = container.safFolderStorage.setSelectedTreeUri(uri) ?: "Folder"
    container.appRegistry.setAppActive(FilesMcpApp.ID, true)
    _events.tryEmit(successMessage(folderName))
  }

  fun selectTunnelProvider(id: String) {
    viewModelScope.launch {
      val activePort =
        if (container.mcpHttpServer.state.value.status == ServerStatus.RUNNING) {
          container.mcpHttpServer.port
        } else {
          null
        }
      try {
        container.tunnelRegistry.selectProvider(id, activeLocalPort = activePort)
      } catch (e: NotImplementedError) {
        _events.tryEmit(e.message ?: "Provider tunnel belum diimplementasikan")
      }
    }
  }

  fun saveManualTunnelUrl(url: String) {
    viewModelScope.launch {
      container.manualTunnelProvider.setManualUrl(url)
    }
  }

  /**
   * Menyimpan token akun zrok dan nama reserved. Token kosong berarti token tersimpan dipertahankan.
   * Jika tunnel zrok sedang aktif, tunnel dijalankan ulang dengan data baru.
   */
  fun saveZrokCredentials(
    token: String,
    name: String,
    savedMessage: String,
    invalidNameMessage: String,
  ) {
    val cleanName = name.trim().lowercase()
    if (!ZrokTunnelProvider.isValidName(cleanName)) {
      _events.tryEmit(invalidNameMessage)
      return
    }
    viewModelScope.launch {
      val saved =
        withContext(Dispatchers.IO) {
          runCatching { container.zrokCredentialStore.save(token, cleanName) }
        }
      if (saved.isFailure) {
        _events.tryEmit(saved.exceptionOrNull()?.message ?: "Gagal menyimpan akun zrok")
        return@launch
      }
      _events.tryEmit(savedMessage)
      val serverRunning = container.mcpHttpServer.state.value.status == ServerStatus.RUNNING
      if (serverRunning && container.tunnelRegistry.selectedProvider.value.id == ZrokTunnelProvider.ID) {
        runCatching { container.zrokTunnelProvider.start(container.mcpHttpServer.port) }
      }
    }
  }

  fun selectTheme(theme: AppTheme) {
    viewModelScope.launch {
      container.themePreferencesStore.setSelectedTheme(theme)
    }
  }

  fun setWakeLockEnabled(enabled: Boolean) {
    viewModelScope.launch {
      container.servicePreferencesStore.setWakeLockEnabled(enabled)
    }
  }

  fun resetSshHostKey(successMessage: String) {
    viewModelScope.launch {
      val hostPortKey =
        "${io.github.hafefrock.mcpbase.tunnel.SshjLocalhostRunConnector.LOCALHOST_RUN_HOST}:${io.github.hafefrock.mcpbase.tunnel.SshjLocalhostRunConnector.DEFAULT_SSH_PORT}"
      container.tunnelPreferencesStore.clearSshHostKeyFingerprint(hostPortKey)
      _events.tryEmit(successMessage)
    }
  }

  fun consumeTokenRecoveryNotice(): Boolean = container.tokenStore.consumeRecoveryNotice()

  fun onNotificationPermissionResult(granted: Boolean) {
    notificationDenied.value = !granted
  }

  fun onTermuxPermissionResult(granted: Boolean, grantedMessage: String) {
    refreshSpecialPermissions()
    if (granted) {
      _events.tryEmit(grantedMessage)
    }
  }

  fun refreshSpecialPermissions() {
    val updated = readSpecialPermissions()
    if (updated.accessibilityEnabled && !prevAccessibility) {
      container.appRegistry.setAppActive(ScreenMcpApp.ID, true)
    }
    if (updated.allFilesGranted && !prevAllFiles) {
      container.appRegistry.setAppActive(FilesMcpApp.ID, true)
    }
    if (updated.termuxPermissionGranted && !prevTermuxGranted) {
      container.appRegistry.setAppActive(TermuxMcpApp.ID, true)
    }
    prevAccessibility = updated.accessibilityEnabled
    prevAllFiles = updated.allFilesGranted
    prevTermuxGranted = updated.termuxPermissionGranted
    specialPermissionsState.value = updated
  }

  private fun readSpecialPermissions(): SpecialPermissionsState {
    val app = getApplication<Application>()
    val powerManager = app.getSystemService(PowerManager::class.java)
    val batteryUnrestricted =
      runCatching { powerManager?.isIgnoringBatteryOptimizations(app.packageName) ?: false }
        .getOrDefault(false)
    val termuxStatus = container.termuxBridge.getStatus()
    return SpecialPermissionsState(
      accessibilityEnabled = container.screenControlBridge.isServiceConnected(),
      allFilesGranted = container.externalStorageBridge.hasAllFilesAccess(),
      usageStatsGranted = container.deviceSystemBridge.hasUsageStatsAccess(),
      writeSettingsGranted = container.deviceSystemBridge.hasWriteSettingsAccess(),
      termuxInstalled = termuxStatus.installed,
      termuxPermissionGranted = termuxStatus.permissionGranted,
      batteryUnrestricted = batteryUnrestricted,
    )
  }

  private data class CoreUiSlice(
    val serverState: ServerState,
    val maskedToken: String,
    val apps: List<McpAppSummary>,
    val selectedSafFolderName: String?,
    val notificationPermissionDenied: Boolean,
  )

  private data class TunnelUiSlice(
    val selectedId: String,
    val selectedDisplayName: String,
    val tunnelState: TunnelState,
    val manualUrl: String,
    val zrokInfo: ZrokCredentialsInfo,
  )

  private data class MiscUiSlice(
    val requestLogs: List<RequestLogEntry>,
    val connectionTestResult: ConnectionTestResult?,
    val specialPermissions: SpecialPermissionsState,
    val selectedTheme: AppTheme,
    val wakeLockEnabled: Boolean,
  )
}
