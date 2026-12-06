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
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.util.AttributeKey
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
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
      call.response.header(HttpHeaders.Allow, "POST")
      call.respondText(
        text = jsonError("Method Not Allowed. Use POST."),
        contentType = ContentType.Application.Json,
        status = HttpStatusCode.MethodNotAllowed,
      )
    }

    get("/mcp/{token}") {
      call.response.header(HttpHeaders.Allow, "POST")
      call.respondText(
        text = jsonError("Method Not Allowed. Use POST."),
        contentType = ContentType.Application.Json,
        status = HttpStatusCode.MethodNotAllowed,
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
