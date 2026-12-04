package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.service.InMemoryServicePreferencesStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServicePreferencesTest {
  @Test
  fun servicePreferencesStoreDefaultsToFalseAndTogglesWakeLock() = runBlocking {
    val store = InMemoryServicePreferencesStore()
    assertFalse(store.isWakeLockEnabled())
    assertFalse(store.wakeLockEnabledFlow.first())

    store.setWakeLockEnabled(true)
    assertTrue(store.isWakeLockEnabled())
    assertEquals(true, store.wakeLockEnabledFlow.first())

    store.setWakeLockEnabled(false)
    assertFalse(store.isWakeLockEnabled())
    assertFalse(store.wakeLockEnabledFlow.first())
  }
}
