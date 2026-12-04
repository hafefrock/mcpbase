package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class FilesMcpApp(
  private val storage: SafFolderStorage,
  initialActive: Boolean = false,
  private val externalStorage: ExternalStorageBridge? = null,
) : McpApp {
  override val id: String = ID
  override val name: String = "Files"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "list",
        description =
          "Lists files and folders inside the selected SAF folder or device storage (when All Files Access is granted).",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("path") {
                put("type", "string")
                put("description", "Optional relative subpath from root (e.g. 'Download').")
              }
              putJsonObject("scope") {
                put("type", "string")
                put("description", "Optional root: 'auto' (default), 'saf', or 'storage'.")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "read",
        description =
          "Reads UTF-8 text content of a file inside the selected SAF folder or device storage.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("path") {
                put("type", "string")
                put("description", "Relative file path inside the active storage root.")
              }
              putJsonObject("scope") {
                put("type", "string")
                put("description", "Optional root: 'auto' (default), 'saf', or 'storage'.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("path")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "write",
        description =
          "Writes UTF-8 text content to a file inside the selected SAF folder or device storage.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("path") {
                put("type", "string")
                put("description", "Relative file path inside the active storage root.")
              }
              putJsonObject("content") {
                put("type", "string")
                put("description", "UTF-8 text content to write.")
              }
              putJsonObject("overwrite") {
                put("type", "boolean")
                put("description", "Whether to overwrite an existing file (default true).")
              }
              putJsonObject("scope") {
                put("type", "string")
                put("description", "Optional root: 'auto' (default), 'saf', or 'storage'.")
              }
            }
            put(
              "required",
              buildJsonArray {
                add(JsonPrimitive("path"))
                add(JsonPrimitive("content"))
              },
            )
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "list" -> handleList(arguments)
      "read" -> handleRead(arguments)
      "write" -> handleWrite(arguments)
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private fun useExternalStorage(scopeArg: String?): Pair<Boolean, String?> {
    val scope = scopeArg?.trim()?.lowercase() ?: "auto"
    return when (scope) {
      "saf" -> false to null
      "storage" ->
        if (externalStorage == null) {
          false to AndroidExternalStorageBridge.NO_PERMISSION_MESSAGE
        } else {
          true to null
        }
      "auto" ->
        when {
          storage.hasFolder() -> false to null
          externalStorage?.hasAllFilesAccess() == true -> true to null
          else -> false to null
        }
      else -> false to "Parameter 'scope' tidak valid. Gunakan 'auto', 'saf', atau 'storage'."
    }
  }

  private suspend fun handleList(arguments: JsonObject?): McpToolResult {
    val pathArg = (arguments?.get("path") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    val scopeArg = (arguments?.get("scope") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val (useExt, scopeErr) = useExternalStorage(scopeArg)
    if (scopeErr != null) {
      return McpToolResult(listOf(McpToolContent(text = scopeErr)), isError = true)
    }
    val res =
      if (useExt) {
        externalStorage!!.listEntries(pathArg)
      } else {
        storage.listEntries(pathArg)
      }
    return when (res) {
      is SafOperationResult.Ok -> {
        val json =
          buildJsonObject {
            put("scope", if (useExt) "storage" else "saf")
            put("path", pathArg.ifEmpty { "/" })
            put(
              "entries",
              buildJsonArray {
                for (entry in res.value) {
                  add(
                    buildJsonObject {
                      put("name", entry.name)
                      put("isDirectory", entry.isDirectory)
                      put("sizeBytes", entry.sizeBytes)
                    }
                  )
                }
              },
            )
          }.toString()
        McpToolResult(listOf(McpToolContent(text = json)))
      }
      is SafOperationResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  private suspend fun handleRead(arguments: JsonObject?): McpToolResult {
    val pathArg = (arguments?.get("path") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (pathArg.isNullOrBlank()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'path'.")),
        isError = true,
      )
    }
    val scopeArg = (arguments["scope"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val (useExt, scopeErr) = useExternalStorage(scopeArg)
    if (scopeErr != null) {
      return McpToolResult(listOf(McpToolContent(text = scopeErr)), isError = true)
    }
    val res =
      if (useExt) {
        externalStorage!!.readText(pathArg)
      } else {
        storage.readText(pathArg)
      }
    return when (res) {
      is SafOperationResult.Ok -> McpToolResult(listOf(McpToolContent(text = res.value)))
      is SafOperationResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  private suspend fun handleWrite(arguments: JsonObject?): McpToolResult {
    val pathArg = (arguments?.get("path") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val contentArg = (arguments?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (pathArg.isNullOrBlank() || contentArg == null) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameters 'path' and 'content'.")),
        isError = true,
      )
    }
    val scopeArg = (arguments["scope"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val (useExt, scopeErr) = useExternalStorage(scopeArg)
    if (scopeErr != null) {
      return McpToolResult(listOf(McpToolContent(text = scopeErr)), isError = true)
    }
    val overwrite = (arguments["overwrite"] as? JsonPrimitive)?.booleanOrNull ?: true
    val res =
      if (useExt) {
        externalStorage!!.writeText(pathArg, contentArg, overwrite)
      } else {
        storage.writeText(pathArg, contentArg, overwrite)
      }
    return when (res) {
      is SafOperationResult.Ok -> McpToolResult(listOf(McpToolContent(text = res.value)))
      is SafOperationResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  companion object {
    const val ID = "files"
  }
}
