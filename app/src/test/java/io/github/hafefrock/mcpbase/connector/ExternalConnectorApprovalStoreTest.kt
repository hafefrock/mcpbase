package io.github.hafefrock.mcpbase.connector

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalConnectorApprovalStoreTest {
  private val packageName = "com.example.connector"
  private val connectorId = "example-connector"
  private val signer = "a".repeat(64)

  @Test
  fun `approval is scoped to exact package connector and signer`() = runBlocking {
    val store = InMemoryExternalConnectorApprovalStore()
    store.approve(packageName, connectorId, signer, enabled = false)

    assertTrue(store.setEnabled(packageName, connectorId, signer, enabled = true))
    assertFalse(store.setEnabled(packageName, connectorId, "b".repeat(64), enabled = true))
    assertEquals(
      setOf(ExternalConnectorApproval(packageName, connectorId, signer, enabled = true)),
      store.current(),
    )
  }

  @Test
  fun `reapproving changed identity replaces prior approval and revoke removes it`() = runBlocking {
    val store = InMemoryExternalConnectorApprovalStore()
    store.approve(packageName, connectorId, signer, enabled = true)
    val updatedSigner = "c".repeat(64)
    store.approve(packageName, connectorId, updatedSigner, enabled = false)

    assertEquals(
      setOf(ExternalConnectorApproval(packageName, connectorId, updatedSigner, enabled = false)),
      store.current(),
    )
    store.revoke(connectorId)
    assertTrue(store.current().isEmpty())
  }
}
