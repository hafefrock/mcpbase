package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import io.github.hafefrock.mcpbase.ui.theme.InMemoryThemePreferencesStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePreferencesTest {
  @Test
  fun appThemeFromIdDefaultsGracefullyAndMatchesThemes() {
    assertEquals(AppTheme.DEFAULT, AppTheme.fromId(null))
    assertEquals(AppTheme.DEFAULT, AppTheme.fromId(""))
    assertEquals(AppTheme.DEFAULT, AppTheme.fromId("unknown"))
    assertEquals(AppTheme.DEFAULT, AppTheme.fromId("default"))
    assertEquals(AppTheme.CYBERPUNK, AppTheme.fromId("cyberpunk"))
    assertEquals(AppTheme.HACKER, AppTheme.fromId("hacker"))
    assertEquals("Default", AppTheme.DEFAULT.displayName)
    assertEquals("Cyberpunk", AppTheme.CYBERPUNK.displayName)
    assertEquals("Hacker", AppTheme.HACKER.displayName)
  }

  @Test
  fun themePreferencesStoreDefaultsToDefaultAndUpdatesThemes() = runBlocking {
    val store = InMemoryThemePreferencesStore()
    assertEquals(AppTheme.DEFAULT, store.getSelectedTheme())
    assertEquals(AppTheme.DEFAULT, store.selectedThemeFlow.first())

    store.setSelectedTheme(AppTheme.CYBERPUNK)
    assertEquals(AppTheme.CYBERPUNK, store.getSelectedTheme())
    assertEquals(AppTheme.CYBERPUNK, store.selectedThemeFlow.first())

    store.setSelectedTheme(AppTheme.HACKER)
    assertEquals(AppTheme.HACKER, store.getSelectedTheme())
    assertEquals(AppTheme.HACKER, store.selectedThemeFlow.first())

    store.setSelectedTheme(AppTheme.DEFAULT)
    assertEquals(AppTheme.DEFAULT, store.getSelectedTheme())
  }
}
