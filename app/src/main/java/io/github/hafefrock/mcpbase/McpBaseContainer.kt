package io.github.hafefrock.mcpbase

import android.content.Context
import io.github.hafefrock.mcpbase.apps.AndroidDeviceSystemBridge
import io.github.hafefrock.mcpbase.apps.AndroidExternalStorageBridge
import io.github.hafefrock.mcpbase.apps.AndroidInstalledAppsBridge
import io.github.hafefrock.mcpbase.apps.AndroidSafFolderStorage
import io.github.hafefrock.mcpbase.apps.AndroidScreenControlBridge
import io.github.hafefrock.mcpbase.apps.AndroidTermuxBridge
import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.DemoMcpApp
import io.github.hafefrock.mcpbase.apps.DeviceMcpApp
import io.github.hafefrock.mcpbase.apps.FilesMcpApp
import io.github.hafefrock.mcpbase.apps.InstalledAppsMcpApp
import io.github.hafefrock.mcpbase.apps.JsonFileNotesRepository
import io.github.hafefrock.mcpbase.apps.NotesMcpApp
import io.github.hafefrock.mcpbase.apps.ScreenMcpApp
import io.github.hafefrock.mcpbase.apps.TermuxMcpApp
import io.github.hafefrock.mcpbase.auth.AuthGate
import io.github.hafefrock.mcpbase.auth.BearerAndPathAuthGate
import io.github.hafefrock.mcpbase.auth.EncryptedTokenStore
import io.github.hafefrock.mcpbase.auth.TokenStore
import io.github.hafefrock.mcpbase.connector.DataStoreExternalConnectorApprovalStore
import io.github.hafefrock.mcpbase.connector.DataStoreExternalConnectorDiscoverySnapshotStore
import io.github.hafefrock.mcpbase.connector.DataStoreExternalConnectorToolCacheStore
import io.github.hafefrock.mcpbase.connector.ExternalConnectorManager
import io.github.hafefrock.mcpbase.server.McpHttpServer
import io.github.hafefrock.mcpbase.server.McpProtocol
import io.github.hafefrock.mcpbase.server.RequestLogBuffer
import io.github.hafefrock.mcpbase.service.DataStoreServicePreferencesStore
import io.github.hafefrock.mcpbase.service.ServicePreferencesStore
import io.github.hafefrock.mcpbase.tunnel.CloudflareTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.DataStoreTunnelPreferencesStore
import io.github.hafefrock.mcpbase.tunnel.EncryptedZrokCredentialStore
import io.github.hafefrock.mcpbase.tunnel.ManualTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.SshTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.SshjLocalhostRunConnector
import io.github.hafefrock.mcpbase.tunnel.TunnelPreferencesStore
import io.github.hafefrock.mcpbase.tunnel.TunnelRegistry
import io.github.hafefrock.mcpbase.tunnel.ZrokCredentialStore
import io.github.hafefrock.mcpbase.tunnel.ZrokTunnelProvider
import io.github.hafefrock.mcpbase.ui.theme.DataStoreThemePreferencesStore
import io.github.hafefrock.mcpbase.ui.theme.ThemePreferencesStore
import java.io.File

class McpBaseContainer(
  context: Context,
  serverPort: Int = McpProtocol.DEFAULT_PORT,
) {
  private val appContext = context.applicationContext

  init {
    require(serverPort in 1..65_535) { "serverPort must be between 1 and 65535" }
  }

  val tokenStore: TokenStore = EncryptedTokenStore(appContext)
  val authGate: AuthGate = BearerAndPathAuthGate(tokenStore)
  val safFolderStorage = AndroidSafFolderStorage(appContext)
  val externalStorageBridge = AndroidExternalStorageBridge()
  val deviceSystemBridge = AndroidDeviceSystemBridge(appContext)
  val screenControlBridge = AndroidScreenControlBridge(appContext)
  val termuxBridge = AndroidTermuxBridge(appContext)
  val installedAppsBridge = AndroidInstalledAppsBridge(appContext)
  val notesRepository = JsonFileNotesRepository(File(appContext.filesDir, "mcp_notes.json"))
  val appRegistry: AppRegistry =
    AppRegistry(
      initialApps =
        listOf(
          DemoMcpApp(),
          NotesMcpApp(notesRepository),
          DeviceMcpApp(deviceSystemBridge),
          FilesMcpApp(
            storage = safFolderStorage,
            initialActive = safFolderStorage.hasFolder() || externalStorageBridge.hasAllFilesAccess(),
            externalStorage = externalStorageBridge,
          ),
          ScreenMcpApp(
            bridge = screenControlBridge,
            initialActive = screenControlBridge.isServiceConnected(),
          ),
          TermuxMcpApp(
            bridge = termuxBridge,
            initialActive = termuxBridge.getStatus().let { it.installed && it.permissionGranted },
          ),
          InstalledAppsMcpApp(installedAppsBridge),
        )
    )
  val externalConnectorApprovalStore = DataStoreExternalConnectorApprovalStore(appContext)
  val externalConnectorDiscoverySnapshotStore = DataStoreExternalConnectorDiscoverySnapshotStore(appContext)
  val externalConnectorToolCacheStore = DataStoreExternalConnectorToolCacheStore(appContext)
  val externalConnectorManager =
    ExternalConnectorManager(
      context = appContext,
      appRegistry = appRegistry,
      approvalStore = externalConnectorApprovalStore,
      discoverySnapshotStore = externalConnectorDiscoverySnapshotStore,
      toolCacheStore = externalConnectorToolCacheStore,
    )
  val logBuffer: RequestLogBuffer = RequestLogBuffer()
  val mcpHttpServer: McpHttpServer =
    McpHttpServer(
      authGate = authGate,
      appRegistry = appRegistry,
      logBuffer = logBuffer,
      port = serverPort,
    )

  val tunnelPreferencesStore: TunnelPreferencesStore = DataStoreTunnelPreferencesStore(appContext)
  val manualTunnelProvider = ManualTunnelProvider(tunnelPreferencesStore)
  val sshTunnelProvider =
    SshTunnelProvider(connector = SshjLocalhostRunConnector(prefsStore = tunnelPreferencesStore))
  val cloudflareTunnelProvider =
    CloudflareTunnelProvider(
      binaryPath = {
        File(appContext.applicationInfo.nativeLibraryDir, CloudflareTunnelProvider.BINARY_NAME)
          .absolutePath
      },
      workDir = { File(appContext.filesDir, "cloudflared") },
    )
  val zrokCredentialStore: ZrokCredentialStore = EncryptedZrokCredentialStore(appContext)
  val zrokTunnelProvider =
    ZrokTunnelProvider(
      credentials = zrokCredentialStore,
      binaryPath = {
        File(appContext.applicationInfo.nativeLibraryDir, ZrokTunnelProvider.BINARY_NAME)
          .absolutePath
      },
      workDir = { File(appContext.filesDir, "zrok2") },
    )
  val tunnelRegistry =
    TunnelRegistry(
      providers =
        listOf(
          manualTunnelProvider,
          sshTunnelProvider,
          cloudflareTunnelProvider,
          zrokTunnelProvider,
        ),
      prefsStore = tunnelPreferencesStore,
    )

  val themePreferencesStore: ThemePreferencesStore = DataStoreThemePreferencesStore(appContext)
  val servicePreferencesStore: ServicePreferencesStore =
    DataStoreServicePreferencesStore(appContext)

  init {
    tokenStore.getOrCreateToken()
    externalConnectorManager.refreshInBackground()
  }
}
