package io.github.hafefrock.mcpbase.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface ServicePreferencesStore {
  val wakeLockEnabledFlow: Flow<Boolean>

  suspend fun isWakeLockEnabled(): Boolean

  suspend fun setWakeLockEnabled(enabled: Boolean)
}

private val Context.servicePrefsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_service_prefs")

class DataStoreServicePreferencesStore(
  context: Context,
) : ServicePreferencesStore {
  private val dataStore = context.applicationContext.servicePrefsDataStore

  override val wakeLockEnabledFlow: Flow<Boolean> =
    dataStore.data.map { prefs -> prefs[KEY_WAKE_LOCK_ENABLED] ?: false }

  override suspend fun isWakeLockEnabled(): Boolean = wakeLockEnabledFlow.first()

  override suspend fun setWakeLockEnabled(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_WAKE_LOCK_ENABLED] = enabled }
  }

  companion object {
    private val KEY_WAKE_LOCK_ENABLED = booleanPreferencesKey("wake_lock_enabled")
  }
}

class InMemoryServicePreferencesStore(
  initialWakeLockEnabled: Boolean = false,
) : ServicePreferencesStore {
  private val _wakeLockEnabled = MutableStateFlow(initialWakeLockEnabled)
  override val wakeLockEnabledFlow: Flow<Boolean> = _wakeLockEnabled.asStateFlow()

  override suspend fun isWakeLockEnabled(): Boolean = _wakeLockEnabled.value

  override suspend fun setWakeLockEnabled(enabled: Boolean) {
    _wakeLockEnabled.value = enabled
  }
}
