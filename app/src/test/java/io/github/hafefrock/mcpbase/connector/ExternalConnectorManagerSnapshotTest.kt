package io.github.hafefrock.mcpbase.connector

import android.app.Application
import android.content.ComponentName
import androidx.test.core.app.ApplicationProvider
import io.github.hafefrock.mcpbase.apps.AppRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExternalConnectorManagerSnapshotTest {
  @Test
  fun `live discovery records history but does not activate snapshot tools`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val candidate =
      ExternalConnectorCandidate(
        componentName = ComponentName("com.example.history", "com.example.history.ConnectorService"),
        packageName = "com.example.history",
        connectorId = "history-example",
        appName = "Example App",
        displayName = "Example Connector",
        contractVersion = 1,
        capabilities = setOf("tools"),
        requiresApproval = true,
        versionName = "1.0",
        versionCode = 1L,
        signerSha256 = "a".repeat(64),
      )
    val registry = AppRegistry()
    val snapshots = InMemoryExternalConnectorDiscoverySnapshotStore()
    val manager =
      ExternalConnectorManager(
        context = context,
        appRegistry = registry,
        approvalStore = InMemoryExternalConnectorApprovalStore(),
        connectorSource = ExternalConnectorSource {
          ExternalConnectorDiscoveryResult(candidates = listOf(candidate), issues = emptyList())
        },
        discoverySnapshotStore = snapshots,
        toolCacheStore = InMemoryExternalConnectorToolCacheStore(),
      )

    try {
      val result = manager.refresh()

      assertEquals(listOf(candidate), result.candidates)
      assertEquals("history-example", snapshots.all().single().connectorId)
      assertTrue(registry.listActiveTools().isEmpty())
    } finally {
      manager.close()
    }
  }
}
