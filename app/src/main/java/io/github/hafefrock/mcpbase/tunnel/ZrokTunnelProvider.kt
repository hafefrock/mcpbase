package io.github.hafefrock.mcpbase.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// TODO: Implement ZrokTunnelProvider using zrok2 share public with a reserved name:
//  1. Require/store zrok2 account token and reserved share name (unique name).
//  2. Execute `zrok2 share public --backend-mode proxy --headless http://127.0.0.1:<localPort>`
//     referencing the pre-reserved zrok share name so the public URL remains stable.
//  3. Parse the public share URL from zrok2 output, transition TunnelState to Running(publicUrl),
//     and terminate the child process cleanly on stop().
class ZrokTunnelProvider : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Zrok Tunnel"
  override val state: StateFlow<TunnelState> = MutableStateFlow<TunnelState>(TunnelState.Idle).asStateFlow()

  override suspend fun start(localPort: Int) {
    TODO("zrok2 share public dengan nama reserved belum diimplementasikan")
  }

  override suspend fun stop() {
    TODO("zrok2 share public dengan nama reserved belum diimplementasikan")
  }

  companion object {
    const val ID = "zrok"
  }
}
