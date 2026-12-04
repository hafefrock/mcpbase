package io.github.hafefrock.mcpbase.server

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.ToolDispatchResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed class McpHttpReply {
  data object Accepted : McpHttpReply()

  data class JsonReply(val statusCode: Int, val body: String) : McpHttpReply()
}

class McpJsonRpcHandler(
  private val appRegistry: AppRegistry,
) {
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun handle(rawBody: String): McpHttpReply {
    val root =
      try {
        json.parseToJsonElement(rawBody) as? JsonObject
      } catch (_: Exception) {
        null
      } ?: return McpHttpReply.JsonReply(
        statusCode = 400,
        body = errorJson(JsonNull, -32700, "Parse error: expected JSON object"),
      )

    val jsonRpcVersion = (root["jsonrpc"] as? JsonPrimitive)?.contentOrNull
    val idElement = root["id"]
    if (jsonRpcVersion != "2.0") {
      return McpHttpReply.JsonReply(
        statusCode = 400,
        body = errorJson(idElement ?: JsonNull, -32600, "Invalid Request: jsonrpc must be '2.0'"),
      )
    }

    val method = (root["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (method.isNullOrBlank()) {
      return McpHttpReply.JsonReply(
        statusCode = 400,
        body = errorJson(idElement ?: JsonNull, -32600, "Invalid Request: missing method"),
      )
    }

    val paramsElement = root["params"]
    if (paramsElement != null && paramsElement !is JsonNull && paramsElement !is JsonObject) {
      return McpHttpReply.JsonReply(
        statusCode = 400,
        body = errorJson(idElement ?: JsonNull, -32602, "Invalid params: expected JSON object"),
      )
    }
    val params = paramsElement as? JsonObject

    return when {
      method == "initialize" -> handleInitialize(idElement ?: JsonNull, params)
      method.startsWith("notifications/") -> McpHttpReply.Accepted
      method == "ping" ->
        McpHttpReply.JsonReply(200, resultJson(idElement ?: JsonNull, buildJsonObject {}))
      method == "tools/list" -> handleToolsList(idElement ?: JsonNull)
      method == "tools/call" -> handleToolsCall(idElement ?: JsonNull, params)
      else ->
        McpHttpReply.JsonReply(
          statusCode = 200,
          body = errorJson(idElement ?: JsonNull, -32601, "Method not found: $method"),
        )
    }
  }

  private fun handleInitialize(id: JsonElement, params: JsonObject?): McpHttpReply.JsonReply {
    val clientVersion =
      (params?.get("protocolVersion") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val negotiatedVersion = McpProtocol.negotiateProtocolVersion(clientVersion)

    val result =
      buildJsonObject {
        put("protocolVersion", negotiatedVersion)
        putJsonObject("capabilities") {
          putJsonObject("tools") { put("listChanged", false) }
        }
        putJsonObject("serverInfo") {
          put("name", McpProtocol.SERVER_NAME)
          put("version", McpProtocol.SERVER_VERSION)
        }
      }
    return McpHttpReply.JsonReply(200, resultJson(id, result))
  }

  private fun handleToolsList(id: JsonElement): McpHttpReply.JsonReply {
    val tools = appRegistry.listActiveTools()
    val result =
      buildJsonObject {
        put(
          "tools",
          buildJsonArray {
            for (tool in tools) {
              add(
                buildJsonObject {
                  put("name", tool.name)
                  put("description", tool.description)
                  put("inputSchema", tool.inputSchema)
                }
              )
            }
          },
        )
      }
    return McpHttpReply.JsonReply(200, resultJson(id, result))
  }

  private suspend fun handleToolsCall(
    id: JsonElement,
    params: JsonObject?,
  ): McpHttpReply.JsonReply {
    val toolName = (params?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (toolName.isNullOrBlank()) {
      return McpHttpReply.JsonReply(
        statusCode = 200,
        body = errorJson(id, -32602, "Invalid params: missing tool 'name'"),
      )
    }

    val rawArgs = params["arguments"]
    if (rawArgs != null && rawArgs !is JsonNull && rawArgs !is JsonObject) {
      return McpHttpReply.JsonReply(
        statusCode = 200,
        body = errorJson(id, -32602, "Invalid params: 'arguments' must be a JSON object"),
      )
    }

    return when (val dispatch = appRegistry.callTool(toolName, rawArgs as? JsonObject)) {
      is ToolDispatchResult.Success -> {
        val resultObj =
          buildJsonObject {
            put(
              "content",
              buildJsonArray {
                for (item in dispatch.result.content) {
                  add(
                    buildJsonObject {
                      put("type", item.type)
                      put("text", item.text)
                    }
                  )
                }
              },
            )
            put("isError", dispatch.result.isError)
          }
        McpHttpReply.JsonReply(200, resultJson(id, resultObj))
      }
      is ToolDispatchResult.AppInactive ->
        McpHttpReply.JsonReply(200, errorJson(id, -32602, dispatch.message))
      is ToolDispatchResult.NotFound ->
        McpHttpReply.JsonReply(200, errorJson(id, -32602, dispatch.message))
    }
  }

  private fun resultJson(id: JsonElement, result: JsonObject): String {
    return buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      put("result", result)
    }.toString()
  }

  private fun errorJson(id: JsonElement, code: Int, message: String): String {
    return buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      putJsonObject("error") {
        put("code", code)
        put("message", message)
      }
    }.toString()
  }
}
