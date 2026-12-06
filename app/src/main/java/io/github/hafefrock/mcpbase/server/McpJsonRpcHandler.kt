package io.github.hafefrock.mcpbase.server

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.ToolDispatchErrorCode
import io.github.hafefrock.mcpbase.apps.ToolDispatchResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed class McpHttpReply {
  data object Accepted : McpHttpReply()

  data class JsonReply(
    val statusCode: Int,
    val body: String,
    val outcome: RequestOutcome = RequestOutcome.SUCCESS,
  ) : McpHttpReply()
}

class McpJsonRpcHandler(
  private val appRegistry: AppRegistry,
) {
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun handle(rawBody: String): McpHttpReply {
    val parsed =
      try {
        json.parseToJsonElement(rawBody)
      } catch (_: Exception) {
        return errorReply(JsonNull, -32700, "JSON tidak valid.", statusCode = 400)
      }

    val root =
      when (parsed) {
        is JsonObject -> parsed
        is JsonArray ->
          return errorReply(
            JsonNull,
            -32600,
            "Batch JSON-RPC tidak didukung; kirim satu objek per permintaan.",
            statusCode = 400,
          )
        else ->
          return errorReply(
            JsonNull,
            -32600,
            "Permintaan tidak valid: JSON-RPC harus berupa objek.",
            statusCode = 400,
          )
      }

    val jsonRpcVersion = (root["jsonrpc"] as? JsonPrimitive)?.contentOrNull
    val idElement = root["id"]
    if (jsonRpcVersion != "2.0") {
      return errorReply(
        idElement ?: JsonNull,
        -32600,
        "Permintaan tidak valid: nilai 'jsonrpc' harus '2.0'.",
        statusCode = 400,
      )
    }

    val method = (root["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (method.isNullOrBlank()) {
      return errorReply(
        idElement ?: JsonNull,
        -32600,
        "Permintaan tidak valid: metode wajib diisi.",
        statusCode = 400,
      )
    }

    val paramsElement = root["params"]
    if (paramsElement != null && paramsElement !is JsonNull && paramsElement !is JsonObject) {
      return errorReply(
        idElement ?: JsonNull,
        ToolDispatchErrorCode.INVALID_ARGUMENTS.jsonRpcCode,
        "Parameter tidak valid: 'params' harus berupa objek JSON.",
        statusCode = 400,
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
      else -> errorReply(idElement ?: JsonNull, -32601, "Metode JSON-RPC tidak ditemukan.")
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
      return dispatchErrorReply(id, ToolDispatchErrorCode.INVALID_ARGUMENTS)
    }

    val rawArgs = params["arguments"]
    if (rawArgs != null && rawArgs !is JsonNull && rawArgs !is JsonObject) {
      return dispatchErrorReply(id, ToolDispatchErrorCode.INVALID_ARGUMENTS)
    }

    val dispatch =
      try {
        appRegistry.callTool(toolName, rawArgs as? JsonObject)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (_: Exception) {
        ToolDispatchResult.Error(ToolDispatchErrorCode.INTERNAL_ERROR)
      }

    return when (dispatch) {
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
                      if (item.type == "resource_link") {
                        item.uri?.let { put("uri", it) }
                        item.name?.let { put("name", it) }
                        item.mimeType?.let { put("mimeType", it) }
                        item.description?.let { put("description", it) }
                        item.sizeBytes?.let { put("size", it) }
                      } else {
                        put("text", item.text)
                      }
                    }
                  )
                }
              },
            )
            dispatch.result.structuredContent?.let { put("structuredContent", it) }
            put("isError", dispatch.result.isError)
          }
        McpHttpReply.JsonReply(
          statusCode = 200,
          body = resultJson(id, resultObj),
          outcome = if (dispatch.result.isError) RequestOutcome.ERROR else RequestOutcome.SUCCESS,
        )
      }
      is ToolDispatchResult.Error -> dispatchErrorReply(id, dispatch.code)
    }
  }

  private fun dispatchErrorReply(
    id: JsonElement,
    code: ToolDispatchErrorCode,
  ): McpHttpReply.JsonReply {
    return errorReply(
      id = id,
      code = code.jsonRpcCode,
      message = code.userMessage,
      outcome = if (code == ToolDispatchErrorCode.TIMEOUT) RequestOutcome.TIMEOUT else RequestOutcome.ERROR,
    )
  }

  private fun errorReply(
    id: JsonElement,
    code: Int,
    message: String,
    statusCode: Int = 200,
    outcome: RequestOutcome = RequestOutcome.ERROR,
  ): McpHttpReply.JsonReply {
    return McpHttpReply.JsonReply(
      statusCode = statusCode,
      body = errorJson(id, code, message),
      outcome = outcome,
    )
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
