package io.github.hafefrock.mcpbase.tunnel

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface TunnelPreferencesStore {
  val selectedProviderIdFlow: Flow<String>
  val manualUrlFlow: Flow<String>

  suspend fun getSelectedProviderId(): String

  suspend fun setSelectedProviderId(providerId: String)

  suspend fun getManualUrl(): String

  suspend fun setManualUrl(url: String)

  suspend fun getSshHostKeyFingerprint(hostPortKey: String): String?

  suspend fun setSshHostKeyFingerprint(hostPortKey: String, fingerprint: String)

  suspend fun clearSshHostKeyFingerprint(hostPortKey: String)
}

private val Context.tunnelDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_tunnel_prefs")

class DataStoreTunnelPreferencesStore(
  context: Context,
  private val defaultProviderId: String = DEFAULT_PROVIDER_ID,
) : TunnelPreferencesStore {
  private val dataStore = context.applicationContext.tunnelDataStore

  override val selectedProviderIdFlow: Flow<String> =
    dataStore.data.map { prefs -> prefs[KEY_SELECTED_PROVIDER_ID] ?: defaultProviderId }

  override val manualUrlFlow: Flow<String> =
    dataStore.data.map { prefs -> prefs[KEY_MANUAL_URL] ?: "" }

  override suspend fun getSelectedProviderId(): String = selectedProviderIdFlow.first()

  override suspend fun setSelectedProviderId(providerId: String) {
    dataStore.edit { prefs -> prefs[KEY_SELECTED_PROVIDER_ID] = providerId }
  }

  override suspend fun getManualUrl(): String = manualUrlFlow.first()

  override suspend fun setManualUrl(url: String) {
    dataStore.edit { prefs -> prefs[KEY_MANUAL_URL] = url }
  }

  override suspend fun getSshHostKeyFingerprint(hostPortKey: String): String? {
    val key = stringPreferencesKey(hostPortKey)
    return dataStore.data.map { prefs -> prefs[key] }.first()
  }

  override suspend fun setSshHostKeyFingerprint(hostPortKey: String, fingerprint: String) {
    val key = stringPreferencesKey(hostPortKey)
    dataStore.edit { prefs -> prefs[key] = fingerprint }
  }

  override suspend fun clearSshHostKeyFingerprint(hostPortKey: String) {
    val key = stringPreferencesKey(hostPortKey)
    dataStore.edit { prefs -> prefs.remove(key) }
  }

  companion object {
    const val DEFAULT_PROVIDER_ID = "manual"
    private val KEY_SELECTED_PROVIDER_ID = stringPreferencesKey("selected_tunnel_provider_id")
    private val KEY_MANUAL_URL = stringPreferencesKey("manual_tunnel_public_url")
  }
}

class InMemoryTunnelPreferencesStore(
  initialProviderId: String = DataStoreTunnelPreferencesStore.DEFAULT_PROVIDER_ID,
  initialManualUrl: String = "",
) : TunnelPreferencesStore {
  private val _selectedProviderId = MutableStateFlow(initialProviderId)
  private val _manualUrl = MutableStateFlow(initialManualUrl)
  private val hostKeyFingerprints = ConcurrentHashMap<String, String>()

  override val selectedProviderIdFlow: Flow<String> = _selectedProviderId.asStateFlow()
  override val manualUrlFlow: Flow<String> = _manualUrl.asStateFlow()

  override suspend fun getSelectedProviderId(): String = _selectedProviderId.value

  override suspend fun setSelectedProviderId(providerId: String) {
    _selectedProviderId.value = providerId
  }

  override suspend fun getManualUrl(): String = _manualUrl.value

  override suspend fun setManualUrl(url: String) {
    _manualUrl.value = url
  }

  override suspend fun getSshHostKeyFingerprint(hostPortKey: String): String? {
    return hostKeyFingerprints[hostPortKey]
  }

  override suspend fun setSshHostKeyFingerprint(hostPortKey: String, fingerprint: String) {
    hostKeyFingerprints[hostPortKey] = fingerprint
  }

  override suspend fun clearSshHostKeyFingerprint(hostPortKey: String) {
    hostKeyFingerprints.remove(hostPortKey)
  }
}
