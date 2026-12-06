package io.github.hafefrock.mcpbase.connector

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExternalConnectorToolCacheStoreTest {
  private val descriptor =
    """{"contractVersion":1,"tools":[{"name":"list-notes","description":"Daftar catatan","inputSchema":{"type":"object"}}]}"""

  @Test
  fun `snapshot metadata is stored replaced and removed by connector id`() = runBlocking {
    val store = InMemoryExternalConnectorToolCacheStore()
    val first = snapshot(versionName = "1.0", versionCode = 1L, fetchedAt = 1_700_000_000_000L)
    store.save(first)

    assertEquals(listOf(first), store.all())
    assertEquals("1.0", store.all().single().toMetadata().versionName)
    assertEquals(1_700_000_000_000L, store.all().single().fetchedAtEpochMillis)
    assertEquals(1, store.all().single().toolCount)

    val refreshed = snapshot(versionName = "2.0", versionCode = 2L, fetchedAt = 1_800_000_000_000L)
    store.save(refreshed)
    assertEquals(listOf(refreshed), store.all())

    store.remove("example-connector")
    assertTrue(store.all().isEmpty())
  }

  @Test
  fun `datastore round trips a validated snapshot`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = DataStoreExternalConnectorToolCacheStore(context)
    val expected = snapshot(versionName = "3.1.4", versionCode = 314L, fetchedAt = 1_850_000_000_000L)
    store.remove(expected.connectorId)

    store.save(expected)

    assertEquals(expected, store.all().single { it.connectorId == expected.connectorId })
    store.remove(expected.connectorId)
  }

  private fun snapshot(
    versionName: String,
    versionCode: Long,
    fetchedAt: Long,
  ) =
    ExternalConnectorToolCacheEntry(
      connectorId = "example-connector",
      packageName = "com.example.connector",
      signerSha256 = "a".repeat(64),
      contractVersion = 1,
      versionName = versionName,
      versionCode = versionCode,
      fetchedAtEpochMillis = fetchedAt,
      toolCount = 1,
      descriptorJson = descriptor,
    )
}
