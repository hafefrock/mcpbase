package io.github.hafefrock.mcpbase.tunnel

import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ManualTunnelProvider(
  private val prefsStore: TunnelPreferencesStore,
) : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Manual URL"

  private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
  override val state: StateFlow<TunnelState> = _state.asStateFlow()

  val manualUrlFlow: Flow<String> = prefsStore.manualUrlFlow

  @Volatile private var active: Boolean = false

  suspend fun setManualUrl(url: String) {
    val normalized = url.trim()
    prefsStore.setManualUrl(normalized)
    if (active) {
      _state.value = stateForUrl(normalized)
    }
  }

  override suspend fun start(localPort: Int) {
    active = true
    val savedUrl = prefsStore.getManualUrl().trim()
    _state.value = stateForUrl(savedUrl)
  }

  override suspend fun stop() {
    active = false
    _state.value = TunnelState.Idle
  }

  private fun stateForUrl(url: String): TunnelState {
    if (url.isEmpty()) return TunnelState.Error("URL publik manual belum diisi")
    val parsed = runCatching { URI(url) }.getOrNull()
    if (parsed?.scheme != "https" || parsed.host.isNullOrBlank()) {
      return TunnelState.Error("URL tunnel manual harus memakai HTTPS")
    }
    return TunnelState.Running(url)
  }

  companion object {
    const val ID = "manual"
  }
}
