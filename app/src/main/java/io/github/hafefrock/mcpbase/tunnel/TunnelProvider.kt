package io.github.hafefrock.mcpbase.tunnel

import kotlinx.coroutines.flow.StateFlow

sealed class TunnelState {
  data object Idle : TunnelState()

  data object Starting : TunnelState()

  data class Running(val publicUrl: String) : TunnelState()

  data class Error(val message: String) : TunnelState()
}

interface TunnelProvider {
  val id: String
  val displayName: String
  val state: StateFlow<TunnelState>

  suspend fun start(localPort: Int)

  suspend fun stop()
}
