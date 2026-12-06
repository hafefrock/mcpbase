package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.tunnel.CloudflareUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareUrlParserTest {
  @Test
  fun extractsQuickTunnelUrlFromBanner() {
    val line = "2026-12-05T11:54:23Z INF |  https://mating-postings-goat-tournaments.trycloudflare.com  |"
    assertEquals(
      "https://mating-postings-goat-tournaments.trycloudflare.com",
      CloudflareUrlParser.extractUrl(line),
    )
  }

  @Test
  fun ignoresApiHostFromErrorMessages() {
    val line = "failed to request quick Tunnel: Post \"https://api.trycloudflare.com/tunnel\": dial tcp"
    assertNull(CloudflareUrlParser.extractUrl(line))
  }

  @Test
  fun ignoresOtherDomains() {
    assertNull(CloudflareUrlParser.extractUrl("https://example.com and http://x.trycloudflare.com"))
  }

  @Test
  fun detectsRegistrationLines() {
    assertTrue(
      CloudflareUrlParser.isRegistered(
        "INF Registered tunnel connection connIndex=0 location=cgk01 protocol=http2"
      )
    )
    assertFalse(
      CloudflareUrlParser.isRegistered("INF Unregistered tunnel connection connIndex=0")
    )
    assertTrue(CloudflareUrlParser.isUnregistered("INF Unregistered tunnel connection connIndex=0"))
  }
}
