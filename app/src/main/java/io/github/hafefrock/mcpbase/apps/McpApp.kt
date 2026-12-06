package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonObject

data class McpToolDefinition(
  val name: String,
  val description: String,
  val inputSchema: JsonObject,
)

data class McpToolContent(
  val type: String = "text",
  val text: String = "",
  val uri: String? = null,
  val name: String? = null,
  val mimeType: String? = null,
  val description: String? = null,
  val sizeBytes: Long? = null,
)

data class McpToolResult(
  val content: List<McpToolContent>,
  val isError: Boolean = false,
  val structuredContent: JsonObject? = null,
)

data class McpAppSummary(
  val id: String,
  val name: String,
  val isActive: Boolean,
  val tools: List<String>,
)

interface McpApp {
  val id: String
  val name: String
  val tools: List<McpToolDefinition>
  var isActive: Boolean

  /** Optional per-tool deadline; null uses the registry-wide default. */
  fun toolTimeoutMs(toolName: String, arguments: JsonObject?): Long? = null

  suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult
}
