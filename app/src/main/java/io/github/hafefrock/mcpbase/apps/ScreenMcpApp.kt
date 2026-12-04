package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class ScreenMcpApp(
  private val bridge: ScreenControlBridge,
  initialActive: Boolean = false,
) : McpApp {
  override val id: String = ID
  override val name: String = "Layar & UI"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "read",
        description =
          "Reads the currently visible UI hierarchy (foreground package, text labels, buttons, inputs, and screen bounds).",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("max_nodes") {
                put("type", "integer")
                put("description", "Maximum number of UI nodes to return (default 120).")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "tap",
        description =
          "Taps a visible UI element by text/contentDescription/viewId, or taps explicit screen coordinates (x, y).",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("target") {
                put("type", "string")
                put("description", "Visible text, content description, or view ID to tap.")
              }
              putJsonObject("x") {
                put("type", "number")
                put("description", "Optional screen X coordinate in pixels.")
              }
              putJsonObject("y") {
                put("type", "number")
                put("description", "Optional screen Y coordinate in pixels.")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "input",
        description = "Types text into a focused or target editable text field on the screen.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("text") {
                put("type", "string")
                put("description", "Text to enter into the input field.")
              }
              putJsonObject("target") {
                put("type", "string")
                put("description", "Optional hint/label/viewId of the input field.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("text")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "scroll",
        description = "Scrolls the active screen or scrollable container.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("direction") {
                put("type", "string")
                put("description", "Scroll direction: up, down, left, or right.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("direction")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "global",
        description = "Performs a global Android navigation action.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("action") {
                put("type", "string")
                put("description", "One of: back, home, recents, notifications, quick_settings.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("action")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "open_app",
        description = "Launches an installed Android app by display name or package name.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("app") {
                put("type", "string")
                put("description", "App name (e.g. 'Facebook', 'WhatsApp') or package name.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("app")) })
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "read" -> handleRead(arguments)
      "tap" -> handleTap(arguments)
      "input" -> handleInput(arguments)
      "scroll" -> handleScroll(arguments)
      "global" -> handleGlobal(arguments)
      "open_app" -> handleOpenApp(arguments)
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private suspend fun handleRead(arguments: JsonObject?): McpToolResult {
    val maxNodes =
      ((arguments?.get("max_nodes") as? JsonPrimitive)?.intOrNull ?: 120).coerceIn(1, 300)
    return when (val res = bridge.readScreen(maxNodes)) {
      is ScreenReadResult.Ok -> {
        val payload =
          buildJsonObject {
            put("packageName", res.dump.packageName)
            put("truncated", res.dump.truncated)
            put(
              "nodes",
              buildJsonArray {
                for (node in res.dump.nodes) {
                  add(
                    buildJsonObject {
                      put("index", node.index)
                      put("className", node.className)
                      node.text?.let { put("text", it) }
                      node.contentDescription?.let { put("contentDescription", it) }
                      node.viewId?.let { put("viewId", it) }
                      put(
                        "bounds",
                        JsonArray(node.bounds.map { JsonPrimitive(it) }),
                      )
                      put("clickable", node.isClickable)
                      put("editable", node.isEditable)
                      put("scrollable", node.isScrollable)
                    }
                  )
                }
              },
            )
          }.toString()
        McpToolResult(listOf(McpToolContent(text = payload)))
      }
      is ScreenReadResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  private suspend fun handleTap(arguments: JsonObject?): McpToolResult {
    val target = (arguments?.get("target") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val x = (arguments?.get("x") as? JsonPrimitive)?.floatOrNull
    val y = (arguments?.get("y") as? JsonPrimitive)?.floatOrNull
    if (target.isNullOrBlank() && (x == null || y == null)) {
      return McpToolResult(
        listOf(McpToolContent(text = "Provide either 'target' or numeric 'x' and 'y'.")),
        isError = true,
      )
    }
    return toToolResult(bridge.tap(target = target, x = x, y = y))
  }

  private suspend fun handleInput(arguments: JsonObject?): McpToolResult {
    val text = (arguments?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (text == null) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'text'.")),
        isError = true,
      )
    }
    val target = (arguments["target"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return toToolResult(bridge.inputText(text = text, target = target))
  }

  private suspend fun handleScroll(arguments: JsonObject?): McpToolResult {
    val direction = (arguments?.get("direction") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (direction.isNullOrBlank()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'direction'.")),
        isError = true,
      )
    }
    return toToolResult(bridge.scroll(direction))
  }

  private suspend fun handleGlobal(arguments: JsonObject?): McpToolResult {
    val action = (arguments?.get("action") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (action.isNullOrBlank()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'action'.")),
        isError = true,
      )
    }
    return toToolResult(bridge.globalAction(action))
  }

  private suspend fun handleOpenApp(arguments: JsonObject?): McpToolResult {
    val app = (arguments?.get("app") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (app.isNullOrBlank()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'app'.")),
        isError = true,
      )
    }
    return toToolResult(bridge.openApp(app))
  }

  private fun toToolResult(res: ScreenActionResult): McpToolResult {
    return when (res) {
      is ScreenActionResult.Ok -> McpToolResult(listOf(McpToolContent(text = res.message)))
      is ScreenActionResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  companion object {
    const val ID = "screen"
  }
}
