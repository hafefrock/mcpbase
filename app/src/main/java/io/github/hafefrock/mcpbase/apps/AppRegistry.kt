package io.github.hafefrock.mcpbase.apps

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/**
 * A safe, stable error classification for tool dispatch. Internal exception details are never
 * exposed.
 */
enum class ToolDispatchErrorCode(
  val jsonRpcCode: Int,
  val userMessage: String,
) {
  TOOL_NOT_FOUND(-32602, "Tool tidak ditemukan."),
  APP_NOT_FOUND(-32602, "Aplikasi untuk tool tidak ditemukan."),
  APP_INACTIVE(-32602, "Aplikasi ini sedang nonaktif."),
  INVALID_ARGUMENTS(-32602, "Argumen tool tidak valid."),
  TIMEOUT(-32000, "Tool tidak merespons dalam batas waktu yang ditentukan."),
  APP_UNAVAILABLE(-32000, "Aplikasi tidak tersedia saat ini."),
  APP_EXCEPTION(-32000, "Aplikasi gagal menjalankan tool."),
  INTERNAL_ERROR(-32603, "Terjadi kesalahan internal saat menjalankan tool."),
}

sealed class ToolDispatchResult {
  data class Success(val result: McpToolResult) : ToolDispatchResult()

  data class Error(val code: ToolDispatchErrorCode) : ToolDispatchResult()
}

/** Thrown by an app adapter when its backing app or IPC endpoint is unavailable. */
class McpAppUnavailableException(cause: Throwable? = null) : RuntimeException(cause)

/** Thrown by an app when it can identify malformed tool arguments before performing work. */
class InvalidToolArgumentsException(cause: Throwable? = null) : IllegalArgumentException(cause)

class AppRegistry(
  initialApps: List<McpApp> = emptyList(),
  private val defaultToolTimeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS,
) {
  private val lock = Any()
  private val appsById = LinkedHashMap<String, McpApp>()
  private val toolDefinitionsByApp = LinkedHashMap<String, List<McpToolDefinition>>()
  private val _appsState = MutableStateFlow<List<McpAppSummary>>(emptyList())
  val appsState: StateFlow<List<McpAppSummary>> = _appsState.asStateFlow()
  private val _toolsRevision = MutableStateFlow(0L)

  /** Increments whenever the published active tool list or one of its descriptors changes. */
  val toolsRevision: StateFlow<Long> = _toolsRevision.asStateFlow()

  private var publishedTools: List<McpToolDefinition> = emptyList()

  init {
    require(defaultToolTimeoutMs > 0L) { "Tool timeout must be positive" }
    initialApps.forEach { registerInternal(it) }
    publishSnapshotLocked()
  }

  fun register(app: McpApp) {
    synchronized(lock) {
      registerInternal(app)
      publishSnapshotLocked()
    }
  }

  /** Removes an app and its cached tool descriptors. Returns false when the id is unknown. */
  fun unregister(appId: String): Boolean = synchronized(lock) {
    if (appsById.remove(appId) == null) return@synchronized false
    toolDefinitionsByApp.remove(appId)
    publishSnapshotLocked()
    true
  }

  /**
   * Re-reads an app's tool descriptors and republishes registry snapshots without changing its
   * active state. The app must call this after changing its exposed tool definitions. Returns
   * false for an unknown app or when reading/building the updated snapshot fails; the prior
   * published snapshot remains in place in that case.
   */
  fun refreshApp(appId: String): Boolean = synchronized(lock) {
    val app = appsById[appId] ?: return@synchronized false
    val refreshedTools =
      try {
        app.tools.toList()
      } catch (_: Exception) {
        return@synchronized false
      }

    val snapshot =
      try {
        createSnapshotLocked(mapOf(appId to refreshedTools))
      } catch (_: Exception) {
        return@synchronized false
      }

    toolDefinitionsByApp[appId] = refreshedTools
    publishSnapshotLocked(snapshot)
    true
  }

  /** Alias for integrations that report a descriptor change as an app-change notification. */
  fun notifyAppChanged(appId: String): Boolean = refreshApp(appId)

  private fun registerInternal(app: McpApp) {
    require(app.id.isNotBlank() && !app.id.contains('_')) {
      "App id must be non-blank and must not contain '_': '${app.id}'"
    }
    val tools = app.tools.toList()
    appsById[app.id] = app
    toolDefinitionsByApp[app.id] = tools
  }

  fun setAppActive(appId: String, active: Boolean): Boolean {
    return synchronized(lock) {
      val app = appsById[appId] ?: return@synchronized false
      if (app.isActive != active) {
        app.isActive = active
        publishSnapshotLocked()
      }
      true
    }
  }

  fun listActiveTools(): List<McpToolDefinition> = synchronized(lock) {
    appsById.values
      .asSequence()
      .filter { it.isActive }
      .flatMap { app ->
        toolDefinitionsByApp.getValue(app.id).asSequence().map { tool ->
          tool.copy(name = "${app.id}_${tool.name}")
        }
      }
      .toList()
  }

  suspend fun callTool(prefixedToolName: String, arguments: JsonObject?): ToolDispatchResult {
    val separatorIndex = prefixedToolName.indexOf('_')
    if (separatorIndex <= 0 || separatorIndex == prefixedToolName.lastIndex) {
      return ToolDispatchResult.Error(ToolDispatchErrorCode.TOOL_NOT_FOUND)
    }
    val appId = prefixedToolName.substring(0, separatorIndex)
    val toolName = prefixedToolName.substring(separatorIndex + 1)

    val (app, isActive) =
      synchronized(lock) {
        val found = appsById[appId]
        found to (found?.isActive == true)
      }

    if (app == null) {
      return ToolDispatchResult.Error(ToolDispatchErrorCode.APP_NOT_FOUND)
    }
    if (!isActive) {
      return ToolDispatchResult.Error(ToolDispatchErrorCode.APP_INACTIVE)
    }

    return try {
      val timeoutMs =
        app.toolTimeoutMs(toolName, arguments)
          ?.takeIf { it > 0L }
          ?: defaultToolTimeoutMs
      withTimeout(timeoutMs) {
        if (app.tools.none { it.name == toolName }) {
          ToolDispatchResult.Error(ToolDispatchErrorCode.TOOL_NOT_FOUND)
        } else {
          ToolDispatchResult.Success(app.callTool(toolName, arguments))
        }
      }
    } catch (_: TimeoutCancellationException) {
      ToolDispatchResult.Error(ToolDispatchErrorCode.TIMEOUT)
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (_: McpAppUnavailableException) {
      ToolDispatchResult.Error(ToolDispatchErrorCode.APP_UNAVAILABLE)
    } catch (_: InvalidToolArgumentsException) {
      ToolDispatchResult.Error(ToolDispatchErrorCode.INVALID_ARGUMENTS)
    } catch (_: Exception) {
      ToolDispatchResult.Error(ToolDispatchErrorCode.APP_EXCEPTION)
    }
  }

  private data class RegistrySnapshot(
    val apps: List<McpAppSummary>,
    val tools: List<McpToolDefinition>,
  )

  /** Must be called with [lock] held. Snapshot construction completes before any flow is updated. */
  private fun createSnapshotLocked(
    toolOverrides: Map<String, List<McpToolDefinition>> = emptyMap(),
  ): RegistrySnapshot {
    val summaries =
      appsById.values.map { app ->
        val tools = toolOverrides[app.id] ?: toolDefinitionsByApp.getValue(app.id)
        McpAppSummary(
          id = app.id,
          name = app.name,
          isActive = app.isActive,
          tools = tools.map { "${app.id}_${it.name}" },
          isExternal = app.isExternal,
          packageName = app.packageName,
          versionName = app.versionName,
          signerSha256 = app.signerSha256,
          capabilities = app.capabilities.toSet(),
          connectionStatus = app.connectionStatus,
          connectionReason = app.connectionReason,
          isTrusted = app.isTrusted,
        )
      }
    val activeTools =
      appsById.values
        .asSequence()
        .filter { it.isActive }
        .flatMap { app ->
          (toolOverrides[app.id] ?: toolDefinitionsByApp.getValue(app.id)).asSequence().map { tool ->
            tool.copy(name = "${app.id}_${tool.name}")
          }
        }
        .toList()
    return RegistrySnapshot(summaries, activeTools)
  }

  private fun publishSnapshotLocked(snapshot: RegistrySnapshot = createSnapshotLocked()) {
    _appsState.value = snapshot.apps
    if (snapshot.tools != publishedTools) {
      publishedTools = snapshot.tools
      _toolsRevision.value += 1L
    }
  }

  companion object {
    const val DEFAULT_TOOL_TIMEOUT_MS = 30_000L
  }
}
