package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.tunnel.InMemoryNamedTunnelSettingsStore
import io.github.hafefrock.mcpbase.tunnel.NamedTunnelHostname
import io.github.hafefrock.mcpbase.tunnel.NamedTunnelSettings
import io.github.hafefrock.mcpbase.tunnel.NamedTunnelToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamedTunnelSettingsTest {
  @Test
  fun hostnameIsNormalized() {
    assertEquals("mcp.contoh.com", NamedTunnelHostname.normalize("mcp.contoh.com"))
    assertEquals("mcp.contoh.com", NamedTunnelHostname.normalize("  HTTPS://MCP.contoh.com/mcp  "))
    assertEquals("mcp.contoh.com", NamedTunnelHostname.normalize("http://mcp.contoh.com./"))
  }

  @Test
  fun invalidHostnamesAreRejected() {
    assertNull(NamedTunnelHostname.normalize(""))
    assertNull(NamedTunnelHostname.normalize("localhost"))
    assertNull(NamedTunnelHostname.normalize("bukan host.com"))
    assertNull(NamedTunnelHostname.normalize("-awal.contoh.com"))
  }

  @Test
  fun tokenIsExtractedFromPastedCommand() {
    assertEquals("eyJabc123", NamedTunnelToken.normalize("eyJabc123"))
    assertEquals("eyJabc123", NamedTunnelToken.normalize("  cloudflared service install eyJabc123  "))
    assertEquals("eyJabc123", NamedTunnelToken.normalize("\"eyJabc123\""))
  }

  @Test
  fun settingsAreCompleteOnlyWithTokenAndValidHost() {
    assertFalse(NamedTunnelSettings(token = "", hostname = "mcp.contoh.com").isComplete)
    assertFalse(NamedTunnelSettings(token = "eyJ", hostname = "tanpa-titik").isComplete)
    assertTrue(NamedTunnelSettings(token = "eyJ", hostname = "mcp.contoh.com").isComplete)
    assertEquals(
      "https://mcp.contoh.com",
      NamedTunnelSettings(token = "eyJ", hostname = "mcp.contoh.com").publicUrl,
    )
  }

  @Test
  fun storeKeepsExistingTokenWhenNullIsSaved() {
    val store = InMemoryNamedTunnelSettingsStore()
    store.save("eyJtoken", "mcp.contoh.com")
    store.save(null, "baru.contoh.com")
    assertEquals("eyJtoken", store.settings.value.token)
    assertEquals("baru.contoh.com", store.settings.value.hostname)
    store.clear()
    assertEquals(NamedTunnelSettings(), store.settings.value)
  }
}
