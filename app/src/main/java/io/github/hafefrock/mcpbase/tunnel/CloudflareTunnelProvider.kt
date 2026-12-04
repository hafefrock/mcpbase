package io.github.hafefrock.mcpbase.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// TODO: Implement CloudflareTunnelProvider using cloudflared quick tunnel:
//  1. Bundle or locate the cloudflared binary for Android ABI.
//  2. Launch `cloudflared tunnel --url http://127.0.0.1:<localPort>` as a child process.
//  3. Parse the assigned `https://*.trycloudflare.com` URL from cloudflared stderr/stdout.
//  4. Transition TunnelState to Running(publicUrl), monitor process exit, and destroy on stop().
class CloudflareTunnelProvider : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Cloudflare Tunnel"
  override val state: StateFlow<TunnelState> = MutableStateFlow<TunnelState>(TunnelState.Idle).asStateFlow()

  override suspend fun start(localPort: Int) {
    TODO("cloudflared quick tunnel belum diimplementasikan")
  }

  override suspend fun stop() {
    TODO("cloudflared quick tunnel belum diimplementasikan")
  }

  companion object {
    const val ID = "cloudflare"
  }
}
