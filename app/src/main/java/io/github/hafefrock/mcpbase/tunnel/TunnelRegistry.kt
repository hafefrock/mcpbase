package io.github.hafefrock.mcpbase.tunnel

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TunnelRegistry(
  val providers: List<TunnelProvider>,
  private val prefsStore: TunnelPreferencesStore,
  ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  init {
    require(providers.isNotEmpty()) { "At least one TunnelProvider must be registered" }
  }

  private val providersById: Map<String, TunnelProvider> = providers.associateBy { it.id }
  private val mutex = Mutex()
  private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

  private val _selectedProvider = MutableStateFlow(providers.first())
  val selectedProvider: StateFlow<TunnelProvider> = _selectedProvider.asStateFlow()

  private val _selectedProviderId = MutableStateFlow(providers.first().id)
  val selectedProviderId: StateFlow<String> = _selectedProviderId.asStateFlow()

  init {
    scope.launch { restoreSelection() }
  }

  suspend fun restoreSelection() {
    mutex.withLock {
      val savedId = prefsStore.getSelectedProviderId()
      val matched = providersById[savedId] ?: providers.first()
      _selectedProviderId.value = matched.id
      _selectedProvider.value = matched
    }
  }

  fun findProvider(id: String): TunnelProvider? = providersById[id]

  suspend fun selectProvider(id: String, activeLocalPort: Int? = null) {
    val next =
      providersById[id]
        ?: throw IllegalArgumentException("Unknown tunnel provider id: '$id'")

    mutex.withLock {
      val previous = _selectedProvider.value
      if (previous.id != next.id) {
        runCatching { previous.stop() }
      }
      prefsStore.setSelectedProviderId(next.id)
      _selectedProviderId.value = next.id
      _selectedProvider.value = next

      if (activeLocalPort != null && previous.id != next.id) {
        next.start(activeLocalPort)
      }
    }
  }

  suspend fun startSelected(localPort: Int) {
    val provider = mutex.withLock {
      val savedId = prefsStore.getSelectedProviderId()
      val matched = providersById[savedId] ?: _selectedProvider.value
      _selectedProviderId.value = matched.id
      _selectedProvider.value = matched
      matched
    }
    provider.start(localPort)
  }

  suspend fun stopSelected() {
    val provider = mutex.withLock { _selectedProvider.value }
    runCatching { provider.stop() }
  }
}
