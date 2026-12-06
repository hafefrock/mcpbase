package io.github.hafefrock.mcpbase.server

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.auth.AuthGate
import io.github.hafefrock.mcpbase.auth.AuthResult
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.contentLength
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.util.AttributeKey
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private sealed class BodyReadResult {
  data class Success(val text: String) : BodyReadResult()

  data object TooLarge : BodyReadResult()
}

private val RequestLogOutcomeKey = AttributeKey<RequestOutcome>("McpRequestLogOutcome")

fun Application.configureMcpModule(
  authGate: AuthGate,
  appRegistry: AppRegistry,
  logBuffer: RequestLogBuffer,
) {
  val jsonRpcHandler = McpJsonRpcHandler(appRegistry)
  val eventStreamSlots = Semaphore(MAX_CONCURRENT_EVENT_STREAMS)

  intercept(ApplicationCallPipeline.Monitoring) {
    val startNanos = System.nanoTime()
    var recordedStatus = 500
    var recordedOutcome = RequestOutcome.ERROR
    try {
      proceed()
      recordedStatus = call.response.status()?.value ?: 404
      recordedOutcome =
        call.attributes.getOrNull(RequestLogOutcomeKey)
          ?: if (recordedStatus in 200..299) RequestOutcome.SUCCESS else RequestOutcome.ERROR
    } finally {
      val durationMs = (System.nanoTime() - startNanos) / 1_000_000L
      logBuffer.record(
        method = call.request.httpMethod.value,
        rawPath = call.request.path(),
        status = recordedStatus,
        durationMs = durationMs,
        outcome = recordedOutcome,
      )
    }
  }

  routing {
    get("/health") {
      call.respondText(
        text = """{"ok":true,"name":"mcpbase"}""",
        contentType = ContentType.Application.Json,
        status = HttpStatusCode.OK,
      )
    }

    get("/mcp") {
      handleMcpEventStream(
        call,
        pathToken = null,
        authGate = authGate,
        appRegistry = appRegistry,
        eventStreamSlots = eventStreamSlots,
      )
    }

    get("/mcp/{token}") {
      val pathToken = call.parameters["token"] ?: ""
      handleMcpEventStream(
        call,
        pathToken = pathToken,
        authGate = authGate,
        appRegistry = appRegistry,
        eventStreamSlots = eventStreamSlots,
      )
    }

    post("/mcp") {
      handleMcpPost(
        call = call,
        pathToken = null,
        authGate = authGate,
        jsonRpcHandler = jsonRpcHandler,
      )
    }

    post("/mcp/{token}") {
      val pathToken = call.parameters["token"] ?: ""
      handleMcpPost(
        call = call,
        pathToken = pathToken,
        authGate = authGate,
        jsonRpcHandler = jsonRpcHandler,
      )
    }
  }
}

private suspend fun handleMcpEventStream(
  call: ApplicationCall,
  pathToken: String?,
  authGate: AuthGate,
  appRegistry: AppRegistry,
  eventStreamSlots: Semaphore,
) {
  if (!call.request.acceptsEventStream()) {
    call.response.header(HttpHeaders.Allow, "POST")
    call.respondText(
      text = jsonError("Method Not Allowed. Use POST or request an authenticated text/event-stream."),
      contentType = ContentType.Application.Json,
      status = HttpStatusCode.MethodNotAllowed,
    )
    return
  }

  val queryMap = call.request.queryParameters.entries().associate { entry -> entry.key to entry.value }
  val authResult =
    authGate.authenticate(
      authorizationHeader = call.request.headers[HttpHeaders.Authorization],
      pathToken = pathToken,
      queryParameters = queryMap,
    )
  if (authResult is AuthResult.Unauthorized) {
    if (authResult.includeWwwAuthenticate) {
      call.response.header(HttpHeaders.WWWAuthenticate, """Bearer realm="McpBase""")
    }
    call.respondText(
      text = jsonError(authResult.reason),
      contentType = ContentType.Application.Json,
      status = HttpStatusCode.Unauthorized,
    )
    return
  }

  if (!eventStreamSlots.tryAcquire()) {
    call.respondText(
      text = jsonError("Jumlah stream notifikasi MCP bersamaan sudah mencapai batas."),
      contentType = ContentType.Application.Json,
      status = HttpStatusCode.ServiceUnavailable,
    )
    return
  }

  call.response.header(HttpHeaders.CacheControl, "no-cache")
  call.response.header("X-Accel-Buffering", "no")
  try {
    call.respondTextWriter(
      contentType = ContentType.parse("text/event-stream; charset=utf-8"),
      status = HttpStatusCode.OK,
    ) {
      var lastRevision = appRegistry.toolsRevision.value
      write(": McpBase event stream ready\n\n")
      flush()
      while (true) {
        val updatedRevision =
          withTimeoutOrNull(SSE_KEEPALIVE_INTERVAL_MS) {
            appRegistry.toolsRevision.first { it != lastRevision }
          }
        if (updatedRevision == null) {
          write(": keep-alive\n\n")
        } else {
          lastRevision = updatedRevision
          write("event: message\ndata: $TOOLS_LIST_CHANGED_NOTIFICATION\n\n")
        }
        flush()
      }
    }
  } finally {
    eventStreamSlots.release()
  }
}

private fun io.ktor.server.request.ApplicationRequest.acceptsEventStream(): Boolean =
  headers.getAll(HttpHeaders.Accept).orEmpty()
    .flatMap { it.split(',') }
    .any { it.substringBefore(';').trim().equals("text/event-stream", ignoreCase = true) }

private suspend fun handleMcpPost(
  call: ApplicationCall,
  pathToken: String?,
  authGate: AuthGate,
  jsonRpcHandler: McpJsonRpcHandler,
) {
  val queryMap =
    call.request.queryParameters.entries().associate { entry -> entry.key to entry.value }
  val authResult =
    authGate.authenticate(
      authorizationHeader = call.request.headers[HttpHeaders.Authorization],
      pathToken = pathToken,
      queryParameters = queryMap,
    )

  if (authResult is AuthResult.Unauthorized) {
    if (authResult.includeWwwAuthenticate) {
      call.response.header(HttpHeaders.WWWAuthenticate, """Bearer realm="McpBase"""")
    }
    call.respondText(
      text = jsonError(authResult.reason),
      contentType = ContentType.Application.Json,
      status = HttpStatusCode.Unauthorized,
    )
    return
  }

  when (val bodyResult = readBodyWithLimit(call, McpProtocol.MAX_BODY_BYTES)) {
    BodyReadResult.TooLarge -> {
      call.respondText(
        text =
          jsonError(
            "Request body too large. Maximum allowed size is 1 MB (${McpProtocol.MAX_BODY_BYTES} bytes)."
          ),
        contentType = ContentType.Application.Json,
        status = HttpStatusCode.PayloadTooLarge,
      )
    }
    is BodyReadResult.Success -> {
      when (val reply = jsonRpcHandler.handle(bodyResult.text)) {
        McpHttpReply.Accepted -> call.respond(HttpStatusCode.Accepted)
        is McpHttpReply.JsonReply -> {
          call.attributes.put(RequestLogOutcomeKey, reply.outcome)
          call.respondText(
            text = reply.body,
            contentType = ContentType.Application.Json,
            status = HttpStatusCode.fromValue(reply.statusCode),
          )
        }
      }
    }
  }
}

private suspend fun readBodyWithLimit(call: ApplicationCall, maxBytes: Int): BodyReadResult {
  val declaredLength = call.request.contentLength()
  if (declaredLength != null && declaredLength > maxBytes) {
    return BodyReadResult.TooLarge
  }

  val channel = call.receiveChannel()
  val buffer = ByteArray(8192)
  val output = ByteArrayOutputStream()
  var total = 0

  while (!channel.isClosedForRead) {
    val bytesRead = channel.readAvailable(buffer, 0, buffer.size)
    if (bytesRead < 0) break
    if (bytesRead == 0) continue
    total += bytesRead
    if (total > maxBytes) {
      return BodyReadResult.TooLarge
    }
    output.write(buffer, 0, bytesRead)
  }

  return BodyReadResult.Success(output.toString(Charsets.UTF_8.name()))
}

private fun jsonError(message: String): String {
  return buildJsonObject { put("error", message) }.toString()
}

private const val SSE_KEEPALIVE_INTERVAL_MS = 15_000L
private const val MAX_CONCURRENT_EVENT_STREAMS = 8
private const val TOOLS_LIST_CHANGED_NOTIFICATION =
  "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}"
