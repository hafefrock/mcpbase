package io.github.hafefrock.mcpbase.connector

import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.RemoteException
import io.github.hafefrock.mcpbase.apps.McpAppUnavailableException
import io.github.hafefrock.mcpbase.apps.McpToolContent
import io.github.hafefrock.mcpbase.apps.McpToolDefinition
import io.github.hafefrock.mcpbase.apps.McpToolResult
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Owns one explicit Android service binding and translates the v1 AIDL JSON envelope to McpApp. */
class ExternalConnectorServiceClient(
  context: Context,
  private val candidate: ExternalConnectorCandidate,
  private val onToolsChanged: (List<McpToolDefinition>) -> Unit,
  private val onDescriptorValidated: (String, Int) -> Unit,
  private val onConnectionLost: () -> Unit,
  private val onDescriptorError: () -> Unit,
) {
  private val appContext = context.applicationContext
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val json = Json { ignoreUnknownKeys = true }
  private val lock = Any()
  private var service: IMcpConnector? = null
  private var serviceBinder: IBinder? = null
  private var serviceConnection: ServiceConnection? = null
  private var bound = false
  private var closed = false
  private val lossDelivered = AtomicBoolean(false)
  private data class PendingRequest(
    val continuation: CancellableContinuation<McpToolResult>,
    val delivered: AtomicBoolean = AtomicBoolean(false),
  )
  private val pendingRequests = ConcurrentHashMap<String, PendingRequest>()

  private val toolListListener =
    object : IMcpToolListListener.Stub() {
      override fun onToolListChanged() {
        scope.launch {
          val activeService = synchronized(lock) { service } ?: return@launch
          runCatching { loadTools(activeService) }
            .onSuccess(onToolsChanged)
            .onFailure { onDescriptorError() }
        }
      }
    }

  private val deathRecipient = IBinder.DeathRecipient { notifyConnectionLost() }

  suspend fun connectAndLoadTools(): List<McpToolDefinition> = withTimeout(CONNECT_TIMEOUT_MS) {
    val connectedService = bind()
    try {
      verifyCurrentInstalledIdentity()
      val version = withContext(Dispatchers.IO) { connectedService.contractVersion }
      if (version != McpConnectorContract.CONTRACT_VERSION || version != candidate.contractVersion) {
        throw IllegalArgumentException("Versi kontrak yang dijalankan tidak cocok dengan metadata.")
      }
      val tools = withContext(Dispatchers.IO) { loadTools(connectedService) }
      if ("tool-list-changed" in candidate.capabilities) {
        runCatching { withContext(Dispatchers.IO) { connectedService.registerToolListListener(toolListListener) } }
          .onFailure { onDescriptorError() }
      }
      tools
    } catch (failure: Exception) {
      disconnect()
      throw failure
    }
  }

  private fun verifyCurrentInstalledIdentity() {
    val current = ExternalConnectorDiscovery(appContext.packageManager).discover().candidates.singleOrNull {
      it.componentName == candidate.componentName &&
        it.packageName == candidate.packageName &&
        it.connectorId == candidate.connectorId &&
        it.signerSha256 == candidate.signerSha256 &&
        it.contractVersion == candidate.contractVersion
    }
    if (current == null) {
      throw SecurityException("Identitas package connector berubah setelah binding.")
    }
  }

  suspend fun callTool(
    toolName: String,
    arguments: JsonObject?,
  ): McpToolResult {
    val activeService = synchronized(lock) { service }
      ?: throw McpAppUnavailableException()
    val argumentsJson = arguments?.toString() ?: "{}"
    McpConnectorContract.requireWithinUtf8Limit(
      argumentsJson,
      McpConnectorContract.MAX_ARGUMENTS_UTF8_BYTES,
      "argumentsJson",
    )
    val requestId = UUID.randomUUID().toString()
    return suspendCancellableCoroutine { continuation ->
      val pending = PendingRequest(continuation)
      pendingRequests[requestId] = pending
      val callback =
        object : IMcpToolResultCallback.Stub() {
          override fun onToolResult(returnedRequestId: String?, resultJson: String?) {
            if (returnedRequestId != requestId || resultJson == null || !pending.delivered.compareAndSet(false, true)) {
              return
            }
            pendingRequests.remove(requestId, pending)
            try {
              val result = parseResult(resultJson)
              if (continuation.isActive) continuation.resume(result)
            } catch (failure: Exception) {
              if (continuation.isActive) continuation.resumeWithException(failure)
            }
          }
        }

      continuation.invokeOnCancellation {
        pendingRequests.remove(requestId, pending)
        pending.delivered.compareAndSet(false, true)
        scope.launch {
          runCatching { activeService.cancelTool(requestId) }
        }
      }
      scope.launch {
        if (!continuation.isActive) return@launch
        try {
          activeService.callTool(requestId, toolName, argumentsJson, callback)
        } catch (failure: Exception) {
          pendingRequests.remove(requestId, pending)
          if (continuation.isActive && pending.delivered.compareAndSet(false, true)) {
            continuation.resumeWithException(McpAppUnavailableException(failure))
          }
        }
      }
    }
  }

  fun disconnect() {
    failPendingRequests()
    val activeService: IMcpConnector?
    val activeBinder: IBinder?
    synchronized(lock) {
      if (closed && !bound) return
      closed = true
      activeService = service
      activeBinder = serviceBinder
      service = null
      serviceBinder = null
    }
    scope.launch {
      if ("tool-list-changed" in candidate.capabilities) {
        runCatching { activeService?.unregisterToolListListener(toolListListener) }
      }
      runCatching { activeBinder?.unlinkToDeath(deathRecipient, 0) }
      unbindCurrent()
      scope.cancel()
    }
  }

  private suspend fun bind(): IMcpConnector = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
      val connection =
        object : ServiceConnection {
          override fun onServiceConnected(name: android.content.ComponentName?, binder: IBinder?) {
            val api = binder?.let { IMcpConnector.Stub.asInterface(it) }
            if (api == null) {
              failBind(continuation, "Binder connector tidak valid.")
              return
            }
            try {
              binder.linkToDeath(deathRecipient, 0)
            } catch (failure: RemoteException) {
              failBind(continuation, "Binder connector sudah berhenti.", failure)
              return
            }
            val accepted = synchronized(lock) {
              if (closed) {
                false
              } else {
                service = api
                serviceBinder = binder
                true
              }
            }
            if (!accepted) {
              runCatching { binder.unlinkToDeath(deathRecipient, 0) }
              unbindCurrent()
              return
            }
            if (continuation.isActive) continuation.resume(api)
          }

          override fun onServiceDisconnected(name: android.content.ComponentName?) {
            synchronized(lock) {
              service = null
              serviceBinder = null
            }
            if (!synchronized(lock) { closed }) notifyConnectionLost()
          }

          override fun onBindingDied(name: android.content.ComponentName?) {
            synchronized(lock) {
              service = null
              serviceBinder = null
            }
            if (!synchronized(lock) { closed }) notifyConnectionLost()
            unbindCurrent()
          }

          override fun onNullBinding(name: android.content.ComponentName?) {
            failBind(continuation, "Service connector mengembalikan binding kosong.")
          }
        }

      synchronized(lock) {
        if (closed) {
          continuation.resumeWithException(McpAppUnavailableException())
          return@suspendCancellableCoroutine
        }
        serviceConnection = connection
      }
      val intent = Intent(McpConnectorContract.ACTION).setComponent(candidate.componentName)
      val didBind =
        try {
          appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (failure: SecurityException) {
          failBind(continuation, "Android menolak binding ke service connector.", failure)
          false
        }
      if (!didBind) {
        failBind(continuation, "Service connector tidak dapat dibind.")
      } else {
        synchronized(lock) { bound = true }
        continuation.invokeOnCancellation { unbindCurrent() }
      }
    }
  }

  private fun failBind(
    continuation: CancellableContinuation<IMcpConnector>,
    safeMessage: String,
    cause: Throwable? = null,
  ) {
    if (continuation.isActive) {
      continuation.resumeWithException(McpAppUnavailableException(cause ?: IllegalStateException(safeMessage)))
    }
    unbindCurrent()
  }

  private fun unbindCurrent() {
    val connection = synchronized(lock) {
      if (!bound) return
      bound = false
      serviceConnection.also { serviceConnection = null }
    } ?: return
    runCatching { appContext.unbindService(connection) }
  }

  private fun notifyConnectionLost() {
    failPendingRequests()
    if (lossDelivered.compareAndSet(false, true)) onConnectionLost()
  }

  private fun failPendingRequests() {
    for ((requestId, pending) in pendingRequests.entries) {
      if (pending.delivered.compareAndSet(false, true)) {
        pendingRequests.remove(requestId, pending)
        if (pending.continuation.isActive) {
          pending.continuation.resumeWithException(McpAppUnavailableException())
        }
      }
    }
  }

  private fun loadTools(activeService: IMcpConnector): List<McpToolDefinition> {
    val descriptor = activeService.listTools()
    val tools = ExternalConnectorToolDescriptorParser.parse(descriptor, candidate.connectorId)
    onDescriptorValidated(descriptor, tools.size)
    return tools
  }

  private fun parseResult(resultJson: String): McpToolResult {
    McpConnectorContract.requireWithinUtf8Limit(
      resultJson,
      McpConnectorContract.MAX_RESULT_UTF8_BYTES,
      "resultJson",
    )
    McpConnectorContract.requireJsonNestingWithinLimit(resultJson)
    val envelope = json.parseToJsonElement(resultJson).jsonObject
    val content = envelope["content"] as? JsonArray
      ?: throw IllegalArgumentException("Hasil connector tidak memiliki content array.")
    val isError = envelope["isError"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
      ?: throw IllegalArgumentException("Hasil connector tidak memiliki isError boolean.")
    val parsedContent = content.map { element ->
      val block = element.jsonObject
      when (val type = block["type"]?.jsonPrimitive?.contentOrNull) {
        "text" -> {
          val text = block["text"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalArgumentException("Content text tidak memiliki text string.")
          McpToolContent(type = type, text = text)
        }
        "resource_link" -> {
          val uriText = block["uri"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalArgumentException("resource_link tidak memiliki URI.")
          val name = block["name"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalArgumentException("resource_link tidak memiliki name.")
          require(isSafeResourceUri(uriText) && name.isNotBlank()) { "resource_link tidak aman atau tidak valid." }
          val size = block["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
          require(block["size"] == null || size != null && size >= 0L) { "Ukuran resource_link tidak valid." }
          McpToolContent(
            type = type,
            uri = uriText,
            name = name,
            mimeType = block["mimeType"]?.jsonPrimitive?.contentOrNull,
            description = block["description"]?.jsonPrimitive?.contentOrNull,
            sizeBytes = size,
          )
        }
        else -> throw IllegalArgumentException("Tipe content connector tidak didukung.")
      }
    }
    val structuredContent = envelope["structuredContent"]?.let { element ->
      element as? JsonObject ?: throw IllegalArgumentException("structuredContent harus berupa object.")
    }
    return McpToolResult(parsedContent, isError, structuredContent)
  }

  private fun isSafeResourceUri(value: String): Boolean {
    return runCatching {
      val uri = URI(value)
      uri.scheme.equals("content", ignoreCase = true) &&
        !uri.rawAuthority.isNullOrBlank() &&
        uri.rawUserInfo == null &&
        Uri.parse(value).scheme == "content"
    }.getOrDefault(false)
  }

  companion object {
    private const val CONNECT_TIMEOUT_MS = 10_000L
  }
}
