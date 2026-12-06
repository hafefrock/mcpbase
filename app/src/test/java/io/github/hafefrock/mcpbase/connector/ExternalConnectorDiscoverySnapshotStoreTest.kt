package io.github.hafefrock.mcpbase.connector

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExternalConnectorDiscoverySnapshotStoreTest {
  @Test
  fun `history preserves first seen and updates last seen for the same identity`() = runBlocking {
    val store = InMemoryExternalConnectorDiscoverySnapshotStore()
    val candidate = candidate("history-example", "com.example.history", "a")

    store.record(candidate, 1_700_000_000_000L)
    store.record(candidate.copy(versionName = "2.0", versionCode = 2L), 1_800_000_000_000L)

    val snapshot = store.all().single()
    assertEquals("history-example", snapshot.connectorId)
    assertEquals("2.0", snapshot.versionName)
    assertEquals(1_700_000_000_000L, snapshot.firstSeenEpochMillis)
    assertEquals(1_800_000_000_000L, snapshot.lastSeenEpochMillis)
  }

  @Test
  fun `changed signer is stored as a separate historical identity`() = runBlocking {
    val store = InMemoryExternalConnectorDiscoverySnapshotStore()
    val original = candidate("history-signer", "com.example.signer", "a")
    store.record(original, 1_700_000_000_000L)
    store.record(original.copy(signerSha256 = "b".repeat(64)), 1_800_000_000_000L)

    val snapshots = store.all()
    assertEquals(2, snapshots.size)
    assertTrue(snapshots.any { it.signerSha256 == "a".repeat(64) })
    assertTrue(snapshots.any { it.signerSha256 == "b".repeat(64) })
  }

  @Test
  fun `datastore round trips a discovered connector snapshot`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = DataStoreExternalConnectorDiscoverySnapshotStore(context)
    val suffix = System.currentTimeMillis().toString()
    val candidate = candidate("history-$suffix", "com.example.history$suffix", "c")
    val changedSigner = candidate.copy(signerSha256 = "c".repeat(16) + "d".repeat(48))

    store.record(candidate, 1_850_000_000_000L)
    store.record(changedSigner, 1_850_000_000_001L)

    val snapshots = store.all().filter { it.connectorId == candidate.connectorId }
    assertEquals(2, snapshots.size)
    val snapshot = snapshots.single { it.signerSha256 == candidate.signerSha256 }
    assertEquals(candidate.packageName, snapshot.packageName)
    assertEquals(candidate.signerSha256, snapshot.signerSha256)
    assertEquals(candidate.componentName.className, snapshot.serviceClassName)
    assertEquals(1_850_000_000_000L, snapshot.firstSeenEpochMillis)
    assertEquals(1_850_000_000_000L, snapshot.lastSeenEpochMillis)
    assertTrue(snapshots.any { it.signerSha256 == changedSigner.signerSha256 })
  }

  private fun candidate(
    connectorId: String,
    packageName: String,
    signerSeed: String,
  ) =
    ExternalConnectorCandidate(
      componentName = ComponentName(packageName, "$packageName.ConnectorService"),
      packageName = packageName,
      connectorId = connectorId,
      appName = "Example App",
      displayName = "Example Connector",
      contractVersion = 1,
      capabilities = setOf("tools"),
      requiresApproval = true,
      versionName = "1.0",
      versionCode = 1L,
      signerSha256 = signerSeed.repeat(64),
    )
}
