package com.example.connector.mcp

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import io.github.hafefrock.mcpbase.connector.IMcpConnector
import io.github.hafefrock.mcpbase.connector.IMcpToolListListener
import io.github.hafefrock.mcpbase.connector.IMcpToolResultCallback
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import org.json.JSONObject

/**
 * Minimal v1 service base. Copy this file into the connector app and replace
 * toolDescriptors()/executeTool(); do not expose internal exceptions over Binder.
 */
abstract class McpBoundService : Service() {
  private val executor: ExecutorService = Executors.newCachedThreadPool()
  private val jobs = ConcurrentHashMap<String, Future<*>>()
  private val listeners = CopyOnWriteArraySet<IMcpToolListListener>()

  protected abstract val connectorId: String
  protected open val appVersion: String = "1.0"

  protected abstract fun toolDescriptors(): JSONObject
  protected abstract fun executeTool(toolName: String, arguments: JSONObject): JSONObject

  private val binder = object : IMcpConnector.Stub() {
    override fun getContractVersion(): Int = 1

    override fun listTools(): String = toolDescriptors().put("contractVersion", 1).toString()

    override fun getStatus(): String =
      JSONObject()
        .put("available", true)
        .put("appVersion", appVersion)
        .put("contractVersion", 1)
        .toString()

    override fun callTool(
      requestId: String,
      toolName: String,
      argumentsJson: String,
      callback: IMcpToolResultCallback,
    ) {
      require(requestId.isNotBlank()) { "requestId wajib diisi" }
      require(argumentsJson.toByteArray(Charsets.UTF_8).size <= 64 * 1024) {
        "argumentsJson terlalu besar"
      }
      val job = executor.submit {
        val result = try {
          val arguments = JSONObject(argumentsJson)
          executeTool(toolName, arguments)
        } catch (_: IllegalArgumentException) {
          errorResult("INVALID_ARGUMENTS", "Argumen tool tidak valid.")
        } catch (_: Exception) {
          errorResult("APP_EXCEPTION", "Aplikasi gagal menjalankan tool.")
        }
        try {
          callback.onToolResult(requestId, result.toString())
        } finally {
          jobs.remove(requestId)
        }
      }
      jobs.put(requestId, job)?.cancel(true)
    }

    override fun cancelTool(requestId: String): Boolean = jobs.remove(requestId)?.cancel(true) == true

    override fun registerToolListListener(listener: IMcpToolListListener) { listeners += listener }

    override fun unregisterToolListListener(listener: IMcpToolListListener) { listeners -= listener }
  }

  override fun onBind(intent: Intent): IBinder = binder

  override fun onDestroy() {
    jobs.values.forEach { it.cancel(true) }
    jobs.clear()
    listeners.clear()
    executor.shutdownNow()
    super.onDestroy()
  }

  protected fun notifyToolListChanged() {
    listeners.forEach { listener -> runCatching { listener.onToolListChanged() } }
  }

  protected fun successResult(text: String): JSONObject =
    JSONObject().put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", text))).put("isError", false)

  protected fun errorResult(code: String, message: String): JSONObject =
    JSONObject()
      .put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", message)))
      .put("isError", true)
      .put("error", JSONObject().put("code", code).put("message", message))
}
