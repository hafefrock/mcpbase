package io.github.hafefrock.mcpbase.server

import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.auth.AuthGate
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ServerStatus {
  STOPPED,
  STARTING,
  RUNNING,
  ERROR,
}

data class ServerState(
  val status: ServerStatus = ServerStatus.STOPPED,
  val host: String = McpProtocol.DEFAULT_HOST,
  val port: Int = McpProtocol.DEFAULT_PORT,
  val errorMessage: String? = null,
)

class McpHttpServer(
  private val authGate: AuthGate,
  private val appRegistry: AppRegistry,
  private val logBuffer: RequestLogBuffer,
  val host: String = McpProtocol.DEFAULT_HOST,
  val port: Int = McpProtocol.DEFAULT_PORT,
) {
  init {
    require(host == McpProtocol.DEFAULT_HOST) {
      "McpHttpServer must bind strictly to ${McpProtocol.DEFAULT_HOST}"
    }
  }

  private val lock = Any()
  private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? =
    null
  private val _state = MutableStateFlow(ServerState(ServerStatus.STOPPED, host, port))
  val state: StateFlow<ServerState> = _state.asStateFlow()

  fun start() {
    synchronized(lock) {
      if (engine != null) return
      _state.value = ServerState(ServerStatus.STARTING, host, port)
      try {
        val rootConfig =
          serverConfig {
            watchPaths = emptyList()
            developmentMode = false
            module { configureMcpModule(authGate, appRegistry, logBuffer) }
          }
        val created =
          embeddedServer(
            factory = CIO,
            rootConfig = rootConfig,
            configure = {
              connector {
                this.host = this@McpHttpServer.host
                this.port = this@McpHttpServer.port
              }
            },
          )
        created.start(wait = false)
        engine = created
        _state.value = ServerState(ServerStatus.RUNNING, host, port)
      } catch (t: Throwable) {
        engine = null
        _state.value =
          ServerState(
            status = ServerStatus.ERROR,
            host = host,
            port = port,
            errorMessage = t.message ?: t::class.java.simpleName,
          )
      }
    }
  }

  fun stop() {
    synchronized(lock) {
      val running = engine
      engine = null
      try {
        running?.stop(gracePeriodMillis = 250L, timeoutMillis = 1000L)
      } finally {
        _state.value = ServerState(ServerStatus.STOPPED, host, port)
      }
    }
  }
}
