package com.example.connector.mcp

import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

class ExampleConnectorService : McpBoundService() {
  override val connectorId: String = "notes-example"

  override fun toolDescriptors(): JSONObject =
    JSONObject().put(
      "tools",
      JSONArray()
        .put(
          JSONObject()
            .put("name", "ping")
            .put("description", "Memeriksa connector aktif.")
            .put("inputSchema", JSONObject().put("type", "object").put("additionalProperties", false)),
        )
        .put(
          JSONObject()
            .put("name", "echo")
            .put("description", "Mengembalikan teks yang diberikan.")
            .put(
              "inputSchema",
              JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("text", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("text"))
                .put("additionalProperties", false),
            ),
        ),
    )

  override fun executeTool(toolName: String, arguments: JSONObject): JSONObject =
    when (toolName) {
      "ping" -> successResult("pong")
      "echo" -> {
        val text = arguments.optString("text", "")
        if (text.isBlank() || arguments.length() != 1) {
          errorResult("INVALID_ARGUMENTS", "Field text wajib diisi.")
        } else {
          successResult(text)
        }
      }
      else -> errorResult("TOOL_NOT_FOUND", "Tool tidak ditemukan.")
    }
}
