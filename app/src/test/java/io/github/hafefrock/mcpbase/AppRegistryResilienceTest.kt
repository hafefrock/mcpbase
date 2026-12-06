package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.InvalidToolArgumentsException
import io.github.hafefrock.mcpbase.apps.McpApp
import io.github.hafefrock.mcpbase.apps.McpAppUnavailableException
import io.github.hafefrock.mcpbase.apps.McpToolContent
import io.github.hafefrock.mcpbase.apps.McpToolDefinition
import io.github.hafefrock.mcpbase.apps.McpToolResult
import io.github.hafefrock.mcpbase.apps.ToolDispatchErrorCode
import io.github.hafefrock.mcpbase.apps.ToolDispatchResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRegistryResilienceTest {
  private class TestApp(
    override val id: String = "test",
    override var isActive: Boolean = true,
    private val action: suspend (String, JsonObject?) -> McpToolResult = { _, _ ->
      McpToolResult(listOf(McpToolContent(text = "ok")))
    },
  ) : McpApp {
    override val name: String = "Test"
    override var isExternal: Boolean = false
    override var packageName: String? = null
    override var versionName: String? = null
    override var signerSha256: String? = null
    override var capabilities: Set<String> = emptySet()
    override var connectionStatus: String? = null
    override var connectionReason: String? = null
    override var isTrusted: Boolean = true
    private var currentTools: List<McpToolDefinition> =
      listOf(
        McpToolDefinition(
          name = "run",
          description = "Run test action",
          inputSchema = buildJsonObject { put("type", "object") },
        )
      )
    var failWhenReadingTools: Boolean = false
    override var tools: List<McpToolDefinition>
      get() {
        check(!failWhenReadingTools) { "descriptor failure detail" }
        return currentTools
      }
      set(value) {
        currentTools = value
      }

    override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
      return action(toolName, arguments)
    }
  }

  @Test
  fun `tool exception is isolated and internal details are not returned`() = runBlocking {
    val app = TestApp(action = { _, _ -> throw IllegalStateException("secret stack detail") })
    val registry = AppRegistry(listOf(app))

    val result = registry.callTool("test_run", null)

    assertEquals(ToolDispatchResult.Error(ToolDispatchErrorCode.APP_EXCEPTION), result)
    assertEquals("Aplikasi gagal menjalankan tool.", ToolDispatchErrorCode.APP_EXCEPTION.userMessage)
    assertFalse(ToolDispatchErrorCode.APP_EXCEPTION.userMessage.contains("secret"))
  }

  @Test
  fun `global timeout returns a distinct safe dispatch error`() = runBlocking {
    val app = TestApp(action = { _, _ -> delay(1_000L); McpToolResult(emptyList()) })
    val registry = AppRegistry(listOf(app), defaultToolTimeoutMs = 25L)

    val result = registry.callTool("test_run", null)

    assertEquals(ToolDispatchResult.Error(ToolDispatchErrorCode.TIMEOUT), result)
  }

  @Test
  fun `request cancellation is propagated rather than converted to a dispatch error`() = runBlocking {
    val started = CompletableDeferred<Unit>()
    val app = TestApp(action = { _, _ -> started.complete(Unit); awaitCancellation() })
    val registry = AppRegistry(listOf(app), defaultToolTimeoutMs = 5_000L)
    val job = launch { registry.callTool("test_run", null) }

    started.await()
    job.cancelAndJoin()

    assertTrue(job.isCancelled)
  }

  @Test
  fun `missing app tool inactive and typed app errors map distinctly`() = runBlocking {
    val inactive = TestApp(id = "off", isActive = false)
    val unavailable = TestApp(action = { _, _ -> throw McpAppUnavailableException() })
    val invalid = TestApp(id = "bad", action = { _, _ -> throw InvalidToolArgumentsException() })
    val registry = AppRegistry(listOf(inactive, unavailable, invalid))

    assertEquals(
      ToolDispatchResult.Error(ToolDispatchErrorCode.APP_NOT_FOUND),
      registry.callTool("missing_run", null),
    )
    assertEquals(
      ToolDispatchResult.Error(ToolDispatchErrorCode.APP_INACTIVE),
      registry.callTool("off_run", null),
    )
    assertEquals(
      ToolDispatchResult.Error(ToolDispatchErrorCode.TOOL_NOT_FOUND),
      registry.callTool("bad_missing", null),
    )
    assertEquals(
      ToolDispatchResult.Error(ToolDispatchErrorCode.APP_UNAVAILABLE),
      registry.callTool("test_run", null),
    )
    assertEquals(
      ToolDispatchResult.Error(ToolDispatchErrorCode.INVALID_ARGUMENTS),
      registry.callTool("bad_run", null),
    )
  }

  @Test
  fun `one failed tool does not affect parallel successful requests`() = runBlocking {
    val registry =
      AppRegistry(
        listOf(
          TestApp(id = "good", action = { _, _ -> delay(10L); McpToolResult(listOf(McpToolContent(text = "ok"))) }),
          TestApp(id = "bad", action = { _, _ -> delay(10L); throw IllegalStateException("failure") }),
        )
      )

    val results =
      coroutineScope {
        (0 until 25)
          .map { index ->
            async {
              val tool = if (index == 12) "bad_run" else "good_run"
              registry.callTool(tool, null)
            }
          }
          .awaitAll()
      }

    assertEquals(25, results.size)
    assertEquals(24, results.count { it is ToolDispatchResult.Success })
    assertEquals(
      1,
      results.count { it == ToolDispatchResult.Error(ToolDispatchErrorCode.APP_EXCEPTION) },
    )
  }

  @Test
  fun `unregister removes app summary and tools and returns false when absent`() {
    val registry = AppRegistry(listOf(TestApp()))
    val initialRevision = registry.toolsRevision.value

    assertTrue(registry.unregister("test"))
    assertFalse(registry.unregister("test"))
    assertTrue(registry.appsState.value.isEmpty())
    assertTrue(registry.listActiveTools().isEmpty())
    assertEquals(initialRevision + 1L, registry.toolsRevision.value)
  }

  @Test
  fun `refresh republishes changed descriptors without toggling app state`() {
    val app = TestApp()
    val registry = AppRegistry(listOf(app))
    val initialRevision = registry.toolsRevision.value
    val updatedTool =
      McpToolDefinition(
        name = "inspect",
        description = "Inspect updated resource",
        inputSchema = buildJsonObject { put("type", "object") },
      )
    app.tools = listOf(updatedTool)

    assertTrue(registry.refreshApp("test"))

    assertTrue(registry.appsState.value.single().isActive)
    assertEquals(listOf("test_inspect"), registry.appsState.value.single().tools)
    assertEquals(listOf(updatedTool.copy(name = "test_inspect")), registry.listActiveTools())
    assertEquals(initialRevision + 1L, registry.toolsRevision.value)
  }

  @Test
  fun `refresh of unknown app does not alter revision or published snapshots`() {
    val registry = AppRegistry(listOf(TestApp()))
    val revision = registry.toolsRevision.value
    val apps = registry.appsState.value
    val tools = registry.listActiveTools()

    assertFalse(registry.notifyAppChanged("unknown"))

    assertEquals(revision, registry.toolsRevision.value)
    assertEquals(apps, registry.appsState.value)
    assertEquals(tools, registry.listActiveTools())
  }

  @Test
  fun `refresh contains descriptor errors and keeps prior snapshot`() {
    val app = TestApp()
    val registry = AppRegistry(listOf(app))
    val revision = registry.toolsRevision.value
    val apps = registry.appsState.value
    val tools = registry.listActiveTools()
    app.failWhenReadingTools = true

    assertFalse(registry.refreshApp("test"))

    assertEquals(revision, registry.toolsRevision.value)
    assertEquals(apps, registry.appsState.value)
    assertEquals(tools, registry.listActiveTools())
  }

  @Test
  fun `refresh publishes external app metadata to summary`() {
    val app = TestApp()
    val registry = AppRegistry(listOf(app))
    app.isExternal = true
    app.packageName = "example.external"
    app.versionName = "2.1"
    app.signerSha256 = "abc123"
    app.capabilities = setOf("read", "write")
    app.connectionStatus = "connected"
    app.connectionReason = "approved"
    app.isTrusted = false

    assertTrue(registry.refreshApp("test"))

    val summary = registry.appsState.value.single()
    assertTrue(summary.isExternal)
    assertEquals("example.external", summary.packageName)
    assertEquals("2.1", summary.versionName)
    assertEquals("abc123", summary.signerSha256)
    assertEquals(setOf("read", "write"), summary.capabilities)
    assertEquals("connected", summary.connectionStatus)
    assertEquals("approved", summary.connectionReason)
    assertFalse(summary.isTrusted)
  }
}
