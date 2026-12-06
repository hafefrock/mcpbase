package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.DemoMcpApp
import io.github.hafefrock.mcpbase.apps.McpApp
import io.github.hafefrock.mcpbase.apps.McpToolContent
import io.github.hafefrock.mcpbase.apps.McpToolDefinition
import io.github.hafefrock.mcpbase.apps.McpToolResult
import io.github.hafefrock.mcpbase.apps.ToolDispatchErrorCode
import io.github.hafefrock.mcpbase.auth.BearerAndPathAuthGate
import io.github.hafefrock.mcpbase.auth.InMemoryTokenStore
import io.github.hafefrock.mcpbase.auth.TokenGenerator
import io.github.hafefrock.mcpbase.server.McpHttpServer
import io.github.hafefrock.mcpbase.server.McpProtocol
import io.github.hafefrock.mcpbase.server.RequestLogBuffer
import io.github.hafefrock.mcpbase.server.RequestOutcome
import io.github.hafefrock.mcpbase.server.ServerStatus
import io.github.hafefrock.mcpbase.server.configureMcpModule
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.readUTF8Line
import java.net.ServerSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpServerTest {
  private val json = Json { ignoreUnknownKeys = true }

  private class InactiveNotesApp : McpApp {
    override val id: String = "notes"
    override val name: String = "Notes"
    override var isActive: Boolean = false
    override val tools: List<McpToolDefinition> =
      listOf(
        McpToolDefinition(
          name = "list",
          description = "List notes",
          inputSchema = buildJsonObject { put("type", "object") },
        )
      )

    override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
      return McpToolResult(listOf(McpToolContent(text = "secret-note")))
    }
  }

  private fun createEnv(initialToken: String? = TokenGenerator.generate()): TestEnv {
    val tokenStore = InMemoryTokenStore(initialToken)
    val authGate = BearerAndPathAuthGate(tokenStore)
    val demoApp = DemoMcpApp(initialActive = true)
    val notesApp = InactiveNotesApp()
    val registry = AppRegistry(listOf(demoApp, notesApp))
    val logBuffer = RequestLogBuffer(capacity = 200)
    return TestEnv(tokenStore, authGate, registry, logBuffer)
  }

  private data class TestEnv(
    val tokenStore: InMemoryTokenStore,
    val authGate: BearerAndPathAuthGate,
    val registry: AppRegistry,
    val logBuffer: RequestLogBuffer,
  )

  @Test
  fun `initialize negotiates supported and unsupported protocolVersion`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val supportedResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(
          """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}"""
        )
      }
    assertEquals(HttpStatusCode.OK, supportedResp.status)
    assertEquals(ContentType.Application.Json, supportedResp.contentType()?.withoutParameters())
    assertNull(supportedResp.headers[HttpHeaders.AccessControlAllowOrigin])

    val supportedJson = json.parseToJsonElement(supportedResp.bodyAsText()).jsonObject
    assertEquals(
      "2025-03-26",
      supportedJson["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
    )
    assertTrue(
      supportedJson["result"]!!.jsonObject["capabilities"]!!.jsonObject["tools"]!!
        .jsonObject["listChanged"]!!.jsonPrimitive.boolean,
    )

    val unsupportedResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(
          """{"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"2020-01-01"}}"""
        )
      }
    assertEquals(HttpStatusCode.OK, unsupportedResp.status)
    val unsupportedJson = json.parseToJsonElement(unsupportedResp.bodyAsText()).jsonObject
    assertEquals(
      McpProtocol.SUPPORTED_PROTOCOL_VERSIONS.last(),
      unsupportedJson["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
    )
  }

  @Test
  fun `notifications initialized returns 202 and ping returns 200`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val notifResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
      }
    assertEquals(HttpStatusCode.Accepted, notifResp.status)

    val pingResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":"p1","method":"ping"}""")
      }
    assertEquals(HttpStatusCode.OK, pingResp.status)
    val pingJson = json.parseToJsonElement(pingResp.bodyAsText()).jsonObject
    assertEquals("p1", pingJson["id"]!!.jsonPrimitive.content)
    assertEquals(0, pingJson["result"]!!.jsonObject.size)
  }

  @Test
  fun `notifications cancelled returns 202 with or without id and unknown method returns -32601`() =
    testApplication {
      val env = createEnv()
      val token = env.tokenStore.getToken()!!
      application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

      val cancelledNoId =
        client.post("/mcp") {
          header(HttpHeaders.Authorization, "Bearer $token")
          contentType(ContentType.Application.Json)
          setBody(
            """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":1,"reason":"User cancelled"}}"""
          )
        }
      assertEquals(HttpStatusCode.Accepted, cancelledNoId.status)
      assertEquals("", cancelledNoId.bodyAsText())

      val cancelledWithId =
        client.post("/mcp") {
          header(HttpHeaders.Authorization, "Bearer $token")
          contentType(ContentType.Application.Json)
          setBody("""{"jsonrpc":"2.0","id":77,"method":"notifications/cancelled"}""")
        }
      assertEquals(HttpStatusCode.Accepted, cancelledWithId.status)
      assertEquals("", cancelledWithId.bodyAsText())

      val unknownMethod =
        client.post("/mcp") {
          header(HttpHeaders.Authorization, "Bearer $token")
          contentType(ContentType.Application.Json)
          setBody("""{"jsonrpc":"2.0","id":78,"method":"resources/list"}""")
        }
      assertEquals(HttpStatusCode.OK, unknownMethod.status)
      val errorObj =
        json.parseToJsonElement(unknownMethod.bodyAsText()).jsonObject["error"]!!.jsonObject
      assertEquals(-32601, errorObj["code"]!!.jsonPrimitive.content.toInt())
    }

  @Test
  fun `tools list excludes inactive apps and updates dynamically`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val resp1 =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":10,"method":"tools/list"}""")
      }
    assertEquals(HttpStatusCode.OK, resp1.status)
    val tools1 =
      json.parseToJsonElement(resp1.bodyAsText())
        .jsonObject["result"]!!
        .jsonObject["tools"]!!
        .jsonArray
        .map { it.jsonObject["name"]!!.jsonPrimitive.content }
    assertEquals(listOf("demo_ping", "demo_echo"), tools1)

    env.registry.setAppActive("demo", false)

    val resp2 =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":11,"method":"tools/list"}""")
      }
    assertEquals(HttpStatusCode.OK, resp2.status)
    val tools2 =
      json.parseToJsonElement(resp2.bodyAsText())
        .jsonObject["result"]!!
        .jsonObject["tools"]!!
        .jsonArray
    assertTrue(tools2.isEmpty())
  }

  @Test
  fun `authenticated event stream emits tools list changed when registry revision advances`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    client.prepareGet("/mcp") {
      header(HttpHeaders.Authorization, "Bearer $token")
      header(HttpHeaders.Accept, "text/event-stream")
    }.execute { response ->
      assertEquals(HttpStatusCode.OK, response.status)
      assertTrue(response.headers[HttpHeaders.CacheControl]!!.contains("no-cache"))
      assertTrue(response.headers["X-Accel-Buffering"] == "no")

      val channel = response.bodyAsChannel()
      val initialLine = withTimeout(2_000L) { channel.readUTF8Line() }
      assertTrue(initialLine.orEmpty().contains("event stream ready"))

      env.registry.setAppActive("demo", false)
      val eventLines = mutableListOf<String>()
      while (eventLines.none { it.contains("notifications/tools/list_changed") }) {
        val line = withTimeout(2_000L) { channel.readUTF8Line() } ?: break
        eventLines += line
      }
      assertTrue(eventLines.contains("event: message"))
      assertTrue(eventLines.any { it.contains("\"method\":\"notifications/tools/list_changed\"") })
    }
  }

  @Test
  fun `tools call dispatches demo ping and echo and rejects inactive app`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val pingCall =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":20,"method":"tools/call","params":{"name":"demo_ping"}}""")
      }
    assertEquals(HttpStatusCode.OK, pingCall.status)
    val pingResult = json.parseToJsonElement(pingCall.bodyAsText()).jsonObject["result"]!!.jsonObject
    assertFalse(pingResult["isError"]!!.jsonPrimitive.boolean)
    assertEquals(
      "pong",
      pingResult["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
    )

    val echoCall =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(
          """{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"demo_echo","arguments":{"text":"Halo McpBase"}}}"""
        )
      }
    assertEquals(HttpStatusCode.OK, echoCall.status)
    val echoResult = json.parseToJsonElement(echoCall.bodyAsText()).jsonObject["result"]!!.jsonObject
    assertFalse(echoResult["isError"]!!.jsonPrimitive.boolean)
    assertEquals(
      "Halo McpBase",
      echoResult["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
    )

    val inactiveCall =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(
          """{"jsonrpc":"2.0","id":22,"method":"tools/call","params":{"name":"notes_list"}}"""
        )
      }
    assertEquals(HttpStatusCode.OK, inactiveCall.status)
    val errorObj = json.parseToJsonElement(inactiveCall.bodyAsText()).jsonObject["error"]!!.jsonObject
    assertEquals(-32602, errorObj["code"]!!.jsonPrimitive.content.toInt())
  }

  @Test
  fun `tool exception and timeout return safe JSON-RPC errors and are logged`() = testApplication {
    val token = TokenGenerator.generate()
    val tokenStore = InMemoryTokenStore(token)
    val authGate = BearerAndPathAuthGate(tokenStore)
    val logBuffer = RequestLogBuffer()
    val testTool = McpToolDefinition("run", "Test tool", buildJsonObject { put("type", "object") })
    val throwingApp =
      object : McpApp {
        override val id = "throwing"
        override val name = "Throwing"
        override val tools = listOf(testTool)
        override var isActive = true
        override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
          throw IllegalStateException("sensitive internal detail")
        }
      }
    val slowApp =
      object : McpApp {
        override val id = "slow"
        override val name = "Slow"
        override val tools = listOf(testTool)
        override var isActive = true
        override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
          delay(1_000L)
          return McpToolResult(listOf(McpToolContent(text = "late")))
        }
      }
    val registry = AppRegistry(listOf(throwingApp, slowApp), defaultToolTimeoutMs = 25L)
    application { configureMcpModule(authGate, registry, logBuffer) }

    val exceptionResponse =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":61,"method":"tools/call","params":{"name":"throwing_run"}}""")
      }
    assertEquals(HttpStatusCode.OK, exceptionResponse.status)
    val exceptionBodyText = exceptionResponse.bodyAsText()
    val exceptionBody = json.parseToJsonElement(exceptionBodyText).jsonObject
    val exception = exceptionBody["error"]!!.jsonObject
    assertEquals(61, exceptionBody["id"]!!.jsonPrimitive.content.toInt())
    assertEquals(-32000, exception["code"]!!.jsonPrimitive.content.toInt())
    assertEquals(ToolDispatchErrorCode.APP_EXCEPTION.userMessage, exception["message"]!!.jsonPrimitive.content)
    assertFalse(exceptionBodyText.contains("sensitive internal detail"))

    val timeoutResponse =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":62,"method":"tools/call","params":{"name":"slow_run"}}""")
      }
    assertEquals(HttpStatusCode.OK, timeoutResponse.status)
    val timeoutBody = json.parseToJsonElement(timeoutResponse.bodyAsText()).jsonObject
    val timeoutError = timeoutBody["error"]!!.jsonObject
    assertEquals(-32000, timeoutError["code"]!!.jsonPrimitive.content.toInt())
    assertEquals(ToolDispatchErrorCode.TIMEOUT.userMessage, timeoutError["message"]!!.jsonPrimitive.content)
    assertEquals(RequestOutcome.TIMEOUT, logBuffer.entries().last().outcome)

    val pingResponse =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":63,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.OK, pingResponse.status)
    assertTrue(json.parseToJsonElement(pingResponse.bodyAsText()).jsonObject.containsKey("result"))
  }

  @Test
  fun `malformed JSON and batch JSON-RPC are explicitly rejected`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val malformedResponse =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("{")
      }
    assertEquals(HttpStatusCode.BadRequest, malformedResponse.status)
    val malformedError = json.parseToJsonElement(malformedResponse.bodyAsText()).jsonObject["error"]!!.jsonObject
    assertEquals(-32700, malformedError["code"]!!.jsonPrimitive.content.toInt())
    assertEquals("JSON tidak valid.", malformedError["message"]!!.jsonPrimitive.content)

    val batchBodies =
      listOf(
        "[]",
        "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]",
        "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"unknown\"}]",
      )
    for (body in batchBodies) {
      val response =
        client.post("/mcp") {
          header(HttpHeaders.Authorization, "Bearer $token")
          contentType(ContentType.Application.Json)
          setBody(body)
        }
      assertEquals(HttpStatusCode.BadRequest, response.status)
      val error = json.parseToJsonElement(response.bodyAsText()).jsonObject["error"]!!.jsonObject
      assertEquals(-32600, error["code"]!!.jsonPrimitive.content.toInt())
      assertTrue(error["message"]!!.jsonPrimitive.content.contains("Batch JSON-RPC tidak didukung"))
    }
  }

  @Test
  fun `invalid tool arguments use stable Indonesian JSON-RPC error`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val response =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":64,"method":"tools/call","params":{"name":"demo_ping","arguments":[]}}""")
      }
    assertEquals(HttpStatusCode.OK, response.status)
    val error = json.parseToJsonElement(response.bodyAsText()).jsonObject["error"]!!.jsonObject
    assertEquals(ToolDispatchErrorCode.INVALID_ARGUMENTS.jsonRpcCode, error["code"]!!.jsonPrimitive.content.toInt())
    assertEquals(ToolDispatchErrorCode.INVALID_ARGUMENTS.userMessage, error["message"]!!.jsonPrimitive.content)
  }

  @Test
  fun `tool result maps structured JSON and resource links into MCP response`() = testApplication {
    val token = TokenGenerator.generate()
    val authGate = BearerAndPathAuthGate(InMemoryTokenStore(token))
    val logBuffer = RequestLogBuffer()
    val connectorApp =
      object : McpApp {
        override val id = "connector"
        override val name = "Connector"
        override var isActive = true
        override val tools =
          listOf(
            McpToolDefinition(
              name = "report",
              description = "Create a report link",
              inputSchema = buildJsonObject { put("type", "object") },
            )
          )

        override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
          return McpToolResult(
            content =
              listOf(
                McpToolContent(
                  type = "resource_link",
                  uri = "content://com.example.connector/reports/opaque-id",
                  name = "report.pdf",
                  mimeType = "application/pdf",
                  sizeBytes = 1_024L,
                )
              ),
            structuredContent = buildJsonObject { put("count", 1) },
          )
        }
      }
    application {
      configureMcpModule(
        authGate,
        AppRegistry(listOf(connectorApp)),
        logBuffer,
      )
    }

    val response =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":65,"method":"tools/call","params":{"name":"connector_report"}}""")
      }
    assertEquals(HttpStatusCode.OK, response.status)
    val result = json.parseToJsonElement(response.bodyAsText()).jsonObject["result"]!!.jsonObject
    val resourceLink = result["content"]!!.jsonArray.single().jsonObject
    assertEquals("resource_link", resourceLink["type"]!!.jsonPrimitive.content)
    assertEquals("content://com.example.connector/reports/opaque-id", resourceLink["uri"]!!.jsonPrimitive.content)
    assertEquals("report.pdf", resourceLink["name"]!!.jsonPrimitive.content)
    assertEquals("application/pdf", resourceLink["mimeType"]!!.jsonPrimitive.content)
    assertEquals(1_024, resourceLink["size"]!!.jsonPrimitive.content.toInt())
    assertFalse(resourceLink.containsKey("text"))
    assertEquals(1, result["structuredContent"]!!.jsonObject["count"]!!.jsonPrimitive.content.toInt())
  }

  @Test
  fun `auth header valid and invalid returns 200 or 401 with WWW-Authenticate`() = testApplication {
    val env = createEnv()
    val validToken = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val okResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $validToken")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.OK, okResp.status)

    val missingResp =
      client.post("/mcp") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, missingResp.status)
    assertNotNull(missingResp.headers[HttpHeaders.WWWAuthenticate])

    val wrongResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer mb_wrongtoken1234")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, wrongResp.status)
    assertNotNull(wrongResp.headers[HttpHeaders.WWWAuthenticate])
  }

  @Test
  fun `auth path valid and invalid and token regeneration invalidates old token`() = testApplication {
    val env = createEnv()
    val oldToken = env.tokenStore.getToken()!!
    assertTrue(oldToken.startsWith("mb_"))
    assertEquals(3 + 64, oldToken.length)
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val okResp =
      client.post("/mcp/$oldToken") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.OK, okResp.status)

    val wrongResp =
      client.post("/mcp/mb_invalid_path_token") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, wrongResp.status)

    val newToken = env.tokenStore.regenerateToken()
    assertNotEquals(oldToken, newToken)

    val oldHeaderResp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $oldToken")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, oldHeaderResp.status)

    val oldPathResp =
      client.post("/mcp/$oldToken") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":4,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, oldPathResp.status)

    val newPathResp =
      client.post("/mcp/$newToken") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":5,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.OK, newPathResp.status)
  }

  @Test
  fun `query string token is strictly rejected even if valid`() = testApplication {
    val env = createEnv()
    val validToken = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val resp1 =
      client.post("/mcp?token=$validToken") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, resp1.status)

    val resp2 =
      client.post("/mcp?access_token=$validToken") {
        header(HttpHeaders.Authorization, "Bearer $validToken")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, resp2.status)

    val resp3 =
      client.post("/mcp/$validToken?token=$validToken") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, resp3.status)
  }

  @Test
  fun `empty stored token rejects all requests`() = testApplication {
    val env = createEnv(initialToken = "")
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val respHeader =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer ")
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, respHeader.status)

    val respPath =
      client.post("/mcp/anything") {
        contentType(ContentType.Application.Json)
        setBody("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
      }
    assertEquals(HttpStatusCode.Unauthorized, respPath.status)
  }

  @Test
  fun `body larger than 1 MB returns 413 with clear error message`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val oversizedPadding = "a".repeat(McpProtocol.MAX_BODY_BYTES + 128)
    val oversizedJson = """{"jsonrpc":"2.0","id":1,"method":"ping","extra":"$oversizedPadding"}"""

    val resp =
      client.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(oversizedJson)
      }
    assertEquals(HttpStatusCode.PayloadTooLarge, resp.status)
    val body = resp.bodyAsText()
    assertTrue(body.contains("1 MB"))
  }

  @Test
  fun `health returns exact json without auth and GET mcp returns 405`() = testApplication {
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    application { configureMcpModule(env.authGate, env.registry, env.logBuffer) }

    val healthResp = client.get("/health")
    assertEquals(HttpStatusCode.OK, healthResp.status)
    assertEquals("""{"ok":true,"name":"mcpbase"}""", healthResp.bodyAsText())
    assertNull(healthResp.headers[HttpHeaders.AccessControlAllowOrigin])

    val getMcpResp = client.get("/mcp")
    assertEquals(HttpStatusCode.MethodNotAllowed, getMcpResp.status)

    val getMcpTokenResp = client.get("/mcp/$token")
    assertEquals(HttpStatusCode.MethodNotAllowed, getMcpTokenResp.status)

    val logged = env.logBuffer.entries()
    assertTrue(logged.none { it.maskedPath.contains(token) })
    assertTrue(logged.any { it.maskedPath == "/mcp/${TokenGenerator.maskToken(token)}" })
  }

  @Test
  fun `request log ring buffer keeps at most 200 masked entries`() {
    val buffer = RequestLogBuffer(capacity = 200)
    val secretToken = "mb_0123456789abcdef0123456789abcdef0123456789abcdef0123456789ab9f3a"
    repeat(205) { idx ->
      buffer.record("POST", "/mcp/$secretToken?token=$secretToken", 200, idx.toLong())
    }
    val entries = buffer.entries()
    assertEquals(200, entries.size)
    assertEquals(5L, entries.first().durationMs)
    assertEquals(204L, entries.last().durationMs)
    assertEquals("/mcp/mb_••••9f3a", entries.last().maskedPath)
    assertFalse(entries.any { it.maskedPath.contains(secretToken) })
  }

  @Test
  fun `cio server binds to 127_0_0_1 and serves health and mcp end to end`() {
    val freePort = ServerSocket(0).use { it.localPort }
    val env = createEnv()
    val token = env.tokenStore.getToken()!!
    val server =
      McpHttpServer(
        authGate = env.authGate,
        appRegistry = env.registry,
        logBuffer = env.logBuffer,
        host = "127.0.0.1",
        port = freePort,
      )
    try {
      server.start()
      assertEquals(ServerStatus.RUNNING, server.state.value.status)

      val client = OkHttpClient()
      val healthReq = Request.Builder().url("http://127.0.0.1:$freePort/health").get().build()
      client.newCall(healthReq).execute().use { resp ->
        assertEquals(200, resp.code)
        assertEquals("""{"ok":true,"name":"mcpbase"}""", resp.body?.string())
      }

      val mcpReq =
        Request.Builder()
          .url("http://127.0.0.1:$freePort/mcp")
          .addHeader("Authorization", "Bearer $token")
          .post(
            """{"jsonrpc":"2.0","id":99,"method":"tools/call","params":{"name":"demo_ping"}}"""
              .toRequestBody("application/json".toMediaType())
          )
          .build()
      client.newCall(mcpReq).execute().use { resp ->
        assertEquals(200, resp.code)
        val body = resp.body?.string().orEmpty()
        assertTrue(body.contains("pong"))
      }
    } finally {
      server.stop()
      assertEquals(ServerStatus.STOPPED, server.state.value.status)
    }
  }

  @Test
  fun `cio server disables watchPaths so WatchService is never initialized across start and stop`() {
    val freePort = ServerSocket(0).use { it.localPort }
    val env = createEnv()
    val server =
      McpHttpServer(
        authGate = env.authGate,
        appRegistry = env.registry,
        logBuffer = env.logBuffer,
        host = "127.0.0.1",
        port = freePort,
      )

    server.start()
    val engineField = McpHttpServer::class.java.getDeclaredField("engine").apply { isAccessible = true }
    val embedded = engineField.get(server)!!
    val watchPatternsField =
      embedded::class.java.getDeclaredField("watchPatterns").apply { isAccessible = true }
    val watcherDelegateField =
      embedded::class.java.getDeclaredField("watcher\$delegate").apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    val watchPatterns = watchPatternsField.get(embedded) as List<String>
    val watcherDelegate = watcherDelegateField.get(embedded) as Lazy<*>

    assertTrue(watchPatterns.isEmpty())
    assertFalse(watcherDelegate.isInitialized())

    server.stop()
    assertEquals(ServerStatus.STOPPED, server.state.value.status)
    assertFalse(watcherDelegate.isInitialized())
  }
}
