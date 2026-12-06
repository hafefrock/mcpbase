package io.github.hafefrock.mcpbase.connector

import android.content.Context
import io.github.hafefrock.mcpbase.apps.InvalidToolArgumentsException
import io.github.hafefrock.mcpbase.apps.McpApp
import io.github.hafefrock.mcpbase.apps.McpAppUnavailableException
import io.github.hafefrock.mcpbase.apps.McpToolDefinition
import io.github.hafefrock.mcpbase.apps.McpToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicLong

/** A single verified external connector exposed to AppRegistry through the ordinary McpApp API. */
class ExternalMcpApp(
  context: Context,
  candidate: ExternalConnectorCandidate,
  private val onChanged: (String) -> Unit,
  private val onConnectionLost: (String) -> Unit,
  private val onToolsValidated: (ExternalConnectorCandidate, String, Int) -> Unit,
) : McpApp {
  private val appContext = context.applicationContext
  private val connectionGeneration = AtomicLong(0L)
  @Volatile private var descriptor = candidate
  @Volatile private var client: ExternalConnectorServiceClient? = null
  @Volatile private var toolSnapshot: List<McpToolDefinition> = emptyList()
  @Volatile private var _connectionStatus: ExternalConnectorStatus = ExternalConnectorStatus.DISCOVERED
  @Volatile private var _connectionReason: String? = "Belum disetujui pengguna."
  @Volatile private var _isTrusted: Boolean = false

  override val id: String get() = descriptor.connectorId
  override val name: String get() = descriptor.displayName
  override val tools: List<McpToolDefinition> get() = toolSnapshot
  @Volatile override var isActive: Boolean = false
  override val isExternal: Boolean get() = true
  override val packageName: String get() = descriptor.packageName
  override val versionName: String get() = descriptor.versionName
  override val signerSha256: String get() = descriptor.signerSha256
  override val capabilities: Set<String> get() = descriptor.capabilities
  override val connectionStatus: String get() = _connectionStatus.name.lowercase()
  override val connectionReason: String? get() = _connectionReason
  override val isTrusted: Boolean get() = _isTrusted

  val candidate: ExternalConnectorCandidate get() = descriptor
  val status: ExternalConnectorStatus get() = _connectionStatus

  fun updateCandidate(updated: ExternalConnectorCandidate) {
    require(updated.connectorId == id) { "Connector ID tidak dapat diubah pada instance aktif." }
    val candidateChanged = updated != descriptor
    val signerChanged = updated.signerSha256 != descriptor.signerSha256
    if (candidateChanged) {
      connectionGeneration.incrementAndGet()
      client?.disconnect()
      client = null
      isActive = false
      clearTools()
    }
    descriptor = updated
    if (signerChanged) {
      _isTrusted = false
      _connectionStatus = ExternalConnectorStatus.TRUST_CHANGED
      _connectionReason = "Sertifikat penanda tangan berubah; persetujuan ulang diperlukan."
    }
    onChanged(id)
  }

  fun setTrusted(trusted: Boolean) {
    _isTrusted = trusted
    if (!trusted && _connectionStatus != ExternalConnectorStatus.TRUST_CHANGED) {
      _connectionStatus = ExternalConnectorStatus.APPROVAL_REQUIRED
      _connectionReason = "Connector harus disetujui sebelum dapat digunakan."
    } else if (trusted && _connectionStatus == ExternalConnectorStatus.APPROVAL_REQUIRED) {
      _connectionStatus = ExternalConnectorStatus.DISABLED
      _connectionReason = "Disetujui, tetapi sedang nonaktif."
    }
    onChanged(id)
  }

  fun markEnabled() {
    if (_connectionStatus == ExternalConnectorStatus.CONNECTED) {
      _connectionStatus = ExternalConnectorStatus.ENABLED
      _connectionReason = null
      onChanged(id)
    }
  }

  fun markTrustChanged() {
    connectionGeneration.incrementAndGet()
    client?.disconnect()
    client = null
    isActive = false
    clearTools()
    _isTrusted = false
    _connectionStatus = ExternalConnectorStatus.TRUST_CHANGED
    _connectionReason = "Signer berubah dari identitas yang disetujui; tinjau fingerprint dan setujui ulang."
    onChanged(id)
  }

  fun setFailure(reason: String) {
    connectionGeneration.incrementAndGet()
    isActive = false
    client?.disconnect()
    client = null
    clearTools()
    _connectionStatus = ExternalConnectorStatus.ERROR
    _connectionReason = reason
    onChanged(id)
  }

  fun disconnect(
    status: ExternalConnectorStatus = ExternalConnectorStatus.DISABLED,
    reason: String? = null,
    clearDescriptors: Boolean = false,
  ) {
    connectionGeneration.incrementAndGet()
    isActive = false
    client?.disconnect()
    client = null
    if (clearDescriptors) toolSnapshot = emptyList()
    _connectionStatus = status
    _connectionReason = reason
    onChanged(id)
  }

  suspend fun connect(): Boolean {
    if (!_isTrusted) {
      setFailure("Persetujuan pengguna dan verifikasi signer diperlukan sebelum binding.")
      return false
    }
    disconnect(
      status = ExternalConnectorStatus.CONNECTING,
      reason = "Menghubungkan service connector…",
      clearDescriptors = true,
    )
    val generation = connectionGeneration.incrementAndGet()
    lateinit var connectingClient: ExternalConnectorServiceClient
    connectingClient = ExternalConnectorServiceClient(
        context = appContext,
      candidate = descriptor,
      onToolsChanged = { updated ->
          if (isCurrent(generation, connectingClient)) {
            toolSnapshot = updated
            _connectionStatus = if (isActive) ExternalConnectorStatus.ENABLED else ExternalConnectorStatus.CONNECTED
            _connectionReason = null
            onChanged(id)
          }
        },
        onDescriptorValidated = { validatedDescriptor, toolCount ->
          if (isCurrent(generation, connectingClient)) {
            onToolsValidated(descriptor, validatedDescriptor, toolCount)
          }
        },
        onConnectionLost = { if (isCurrent(generation, connectingClient)) handleConnectionLost() },
        onDescriptorError = {
          if (isCurrent(generation, connectingClient)) {
            isActive = false
            toolSnapshot = emptyList()
            _connectionStatus = ExternalConnectorStatus.ERROR
            _connectionReason = "Daftar tool connector berubah tetapi tidak valid atau tidak dapat dibaca."
            onChanged(id)
          }
        },
      )
    client = connectingClient
    return try {
      val descriptors = connectingClient.connectAndLoadTools()
      if (client !== connectingClient || connectionGeneration.get() != generation) return false
      toolSnapshot = descriptors
      _connectionStatus = ExternalConnectorStatus.CONNECTED
      _connectionReason = null
      onChanged(id)
      true
    } catch (_: TimeoutCancellationException) {
      connectingClient.disconnect()
      if (client === connectingClient) client = null
      setFailure("Service connector tidak merespons dalam batas waktu binding.")
      false
    } catch (cancelled: CancellationException) {
      connectingClient.disconnect()
      if (client === connectingClient) client = null
      throw cancelled
    } catch (_: IllegalArgumentException) {
      connectingClient.disconnect()
      if (client === connectingClient) client = null
      toolSnapshot = emptyList()
      setFailure("Descriptor tool atau hasil handshake connector tidak valid.")
      false
    } catch (_: Exception) {
      connectingClient.disconnect()
      if (client === connectingClient) client = null
      setFailure("Service connector tidak tersedia atau Binder terputus.")
      false
    }
  }

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    val activeClient = client ?: throw McpAppUnavailableException()
    return try {
      activeClient.callTool(toolName, arguments)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: IllegalArgumentException) {
      throw InvalidToolArgumentsException(failure)
    }
  }

  private fun handleConnectionLost() {
    if (client == null) return
    val wasActive = isActive
    isActive = false
    toolSnapshot = emptyList()
    _connectionStatus = ExternalConnectorStatus.ERROR
    _connectionReason = "Service connector terputus; McpBase akan mencoba menyambungkan kembali."
    onChanged(id)
    if (wasActive || _isTrusted) onConnectionLost(id)
  }

  private fun isCurrent(
    generation: Long,
    candidateClient: ExternalConnectorServiceClient,
  ): Boolean = connectionGeneration.get() == generation && client === candidateClient

  private fun clearTools() {
    toolSnapshot = emptyList()
  }
}
