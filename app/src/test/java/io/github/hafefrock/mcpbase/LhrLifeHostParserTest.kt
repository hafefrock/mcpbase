package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.tunnel.LhrLifeUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LhrLifeHostParserTest {
  @Test
  fun hostWithoutSchemeIsAcceptedAndGetsHttps() {
    assertEquals(
      "https://5e4bdee3d7bfd8.app.lhr.life",
      LhrLifeUrlParser.extractUrl("5e4bdee3d7bfd8.app.lhr.life tunneled with tls termination"),
    )
  }

  @Test
  fun explicitHttpsUrlStillWinsOverHostOnly() {
    assertEquals(
      "https://a1b2c3.lhr.life",
      LhrLifeUrlParser.extractUrl("a1b2c3.lhr.life tunneled, https://a1b2c3.lhr.life"),
    )
  }

  @Test
  fun lookAlikeHostsAreRejected() {
    assertNull(LhrLifeUrlParser.extractUrl("http://insecure.lhr.life"))
    assertNull(LhrLifeUrlParser.extractUrl("https://evil-lhr.life.attacker.com"))
    assertNull(LhrLifeUrlParser.extractUrl("x a1b2.lhr.life.attacker.com y"))
    assertNull(LhrLifeUrlParser.extractUrl("Welcome to localhost.run without url yet"))
  }
}
