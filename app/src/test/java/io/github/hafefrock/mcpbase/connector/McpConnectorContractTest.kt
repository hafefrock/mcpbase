package io.github.hafefrock.mcpbase.connector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpConnectorContractTest {
  @Test
  fun `contract action version and package identity are stable`() {
    assertEquals("com.hafefrock.mcpbase.MCP_TOOL_SERVICE", McpConnectorContract.ACTION)
    assertEquals(1, McpConnectorContract.CONTRACT_VERSION)
    assertTrue(McpConnectorContract.isSupportedContractVersion(1))
    assertFalse(McpConnectorContract.isSupportedContractVersion(2))
    assertTrue(McpConnectorContract.isValidAndroidPackageName("com.example.notes_connector"))
    assertFalse(McpConnectorContract.isValidAndroidPackageName("Notes.connector"))
    assertFalse(McpConnectorContract.isValidAndroidPackageName("com"))
  }

  @Test
  fun `connector ids reject reserved separator and invalid formats`() {
    assertTrue(McpConnectorContract.isValidConnectorId("notes-vault"))
    assertFalse(McpConnectorContract.isValidConnectorId("Notes"))
    assertFalse(McpConnectorContract.isValidConnectorId("notes_vault"))
    assertFalse(McpConnectorContract.isValidConnectorId("-notes"))
  }

  @Test
  fun `tool names normalize and receive exactly one public prefix`() {
    assertEquals("notes_read-notes", McpConnectorContract.publicToolName("notes", " Read-Notes "))
    assertEquals(
      listOf("notes_list", "notes_get_by_id"),
      McpConnectorContract.publicToolNames("notes", listOf("List", "Get_By_Id")),
    )
  }

  @Test
  fun `already prefixed names and normalized collisions are rejected`() {
    assertIllegalArgument { McpConnectorContract.publicToolName("notes", "notes_list") }
    assertIllegalArgument { McpConnectorContract.publicToolNames("notes", listOf("Read", "read")) }
    assertIllegalArgument { McpConnectorContract.publicToolNames("notes_id", emptyList()) }
    assertIllegalArgument { McpConnectorContract.publicToolNames("notes", listOf("a".repeat(129))) }
  }

  @Test
  fun `signing fingerprint requires normalized sha256 hex`() {
    assertTrue(McpConnectorContract.isValidSha256Fingerprint("a".repeat(64)))
    assertFalse(McpConnectorContract.isValidSha256Fingerprint("A".repeat(64)))
    assertFalse(McpConnectorContract.isValidSha256Fingerprint(":".repeat(32)))
  }

  @Test
  fun `payload size is counted in UTF8 bytes`() {
    assertEquals(2, McpConnectorContract.utf8ByteSize("é"))
    McpConnectorContract.requireWithinUtf8Limit("é", 2, "payload")
    assertIllegalArgument { McpConnectorContract.requireWithinUtf8Limit("é", 1, "payload") }
  }

  private fun assertIllegalArgument(block: () -> Unit) {
    try {
      block()
      throw AssertionError("Expected IllegalArgumentException")
    } catch (_: IllegalArgumentException) {
      // Expected.
    }
  }
}
