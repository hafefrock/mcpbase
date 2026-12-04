package io.github.hafefrock.mcpbase.ui.theme

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AppTheme(
  val id: String,
  val displayName: String,
) {
  DEFAULT(id = "default", displayName = "Default"),
  CYBERPUNK(id = "cyberpunk", displayName = "Cyberpunk"),
  HACKER(id = "hacker", displayName = "Hacker"),
  ;

  companion object {
    fun fromId(id: String?): AppTheme {
      return entries.firstOrNull { it.id == id } ?: DEFAULT
    }
  }
}

interface ThemePreferencesStore {
  val selectedThemeFlow: Flow<AppTheme>

  suspend fun getSelectedTheme(): AppTheme

  suspend fun setSelectedTheme(theme: AppTheme)
}

private val Context.uiThemeDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_ui_prefs")

class DataStoreThemePreferencesStore(
  context: Context,
) : ThemePreferencesStore {
  private val dataStore = context.applicationContext.uiThemeDataStore

  override val selectedThemeFlow: Flow<AppTheme> =
    dataStore.data.map { prefs -> AppTheme.fromId(prefs[KEY_SELECTED_THEME]) }

  override suspend fun getSelectedTheme(): AppTheme = selectedThemeFlow.first()

  override suspend fun setSelectedTheme(theme: AppTheme) {
    dataStore.edit { prefs -> prefs[KEY_SELECTED_THEME] = theme.id }
  }

  companion object {
    private val KEY_SELECTED_THEME = stringPreferencesKey("selected_app_theme")
  }
}

class InMemoryThemePreferencesStore(
  initialTheme: AppTheme = AppTheme.DEFAULT,
) : ThemePreferencesStore {
  private val _selectedTheme = MutableStateFlow(initialTheme)
  override val selectedThemeFlow: Flow<AppTheme> = _selectedTheme.asStateFlow()

  override suspend fun getSelectedTheme(): AppTheme = _selectedTheme.value

  override suspend fun setSelectedTheme(theme: AppTheme) {
    _selectedTheme.value = theme
  }
}
