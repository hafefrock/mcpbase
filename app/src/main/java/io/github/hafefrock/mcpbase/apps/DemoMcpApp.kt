package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class DemoMcpApp(initialActive: Boolean = true) : McpApp {
  override val id: String = "demo"
  override val name: String = "Demo"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "ping",
        description = "Responds with pong to confirm the demo app is active.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "echo",
        description = "Echoes back the provided text string.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("text") {
                put("type", "string")
                put("description", "Text to echo back")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("text")) })
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "ping" -> McpToolResult(content = listOf(McpToolContent(text = "pong")))
      "echo" -> {
        val textElement = arguments?.get("text") as? JsonPrimitive
        if (textElement == null || !textElement.isString) {
          McpToolResult(
            content = listOf(McpToolContent(text = "Missing or invalid string argument 'text'.")),
            isError = true,
          )
        } else {
          McpToolResult(content = listOf(McpToolContent(text = textElement.content)))
        }
      }
      else ->
        McpToolResult(
          content = listOf(McpToolContent(text = "Unknown tool: $toolName")),
          isError = true,
        )
    }
  }
}
