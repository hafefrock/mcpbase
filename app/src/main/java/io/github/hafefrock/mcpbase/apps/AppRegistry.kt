package io.github.hafefrock.mcpbase.apps

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

sealed class ToolDispatchResult {
  data class Success(val result: McpToolResult) : ToolDispatchResult()

  data class NotFound(val message: String) : ToolDispatchResult()

  data class AppInactive(val message: String) : ToolDispatchResult()
}

class AppRegistry(initialApps: List<McpApp> = emptyList()) {
  private val lock = Any()
  private val appsById = LinkedHashMap<String, McpApp>()
  private val _appsState = MutableStateFlow<List<McpAppSummary>>(emptyList())
  val appsState: StateFlow<List<McpAppSummary>> = _appsState.asStateFlow()

  init {
    initialApps.forEach { registerInternal(it) }
    publishSnapshotLocked()
  }

  fun register(app: McpApp) {
    synchronized(lock) {
      registerInternal(app)
      publishSnapshotLocked()
    }
  }

  private fun registerInternal(app: McpApp) {
    require(app.id.isNotBlank() && !app.id.contains('_')) {
      "App id must be non-blank and must not contain '_': '${app.id}'"
    }
    appsById[app.id] = app
  }

  fun setAppActive(appId: String, active: Boolean): Boolean {
    return synchronized(lock) {
      val app = appsById[appId] ?: return@synchronized false
      app.isActive = active
      publishSnapshotLocked()
      true
    }
  }

  fun listActiveTools(): List<McpToolDefinition> {
    val activeApps = synchronized(lock) { appsById.values.filter { it.isActive } }
    return activeApps.flatMap { app ->
      app.tools.map { tool -> tool.copy(name = "${app.id}_${tool.name}") }
    }
  }

  suspend fun callTool(prefixedToolName: String, arguments: JsonObject?): ToolDispatchResult {
    val separatorIndex = prefixedToolName.indexOf('_')
    if (separatorIndex <= 0 || separatorIndex == prefixedToolName.lastIndex) {
      return ToolDispatchResult.NotFound("Invalid or unknown tool name: $prefixedToolName")
    }
    val appId = prefixedToolName.substring(0, separatorIndex)
    val toolName = prefixedToolName.substring(separatorIndex + 1)

    val (app, isActive) =
      synchronized(lock) {
        val found = appsById[appId]
        found to (found?.isActive == true)
      }

    if (app == null) {
      return ToolDispatchResult.NotFound("Unknown app for tool: $prefixedToolName")
    }
    if (!isActive) {
      return ToolDispatchResult.AppInactive("App '$appId' is inactive")
    }
    if (app.tools.none { it.name == toolName }) {
      return ToolDispatchResult.NotFound("Unknown tool '$toolName' on app '$appId'")
    }
    return ToolDispatchResult.Success(app.callTool(toolName, arguments))
  }

  private fun publishSnapshotLocked() {
    _appsState.value =
      appsById.values.map { app ->
        McpAppSummary(
          id = app.id,
          name = app.name,
          isActive = app.isActive,
          tools = app.tools.map { "${app.id}_${it.name}" },
        )
      }
  }
}
