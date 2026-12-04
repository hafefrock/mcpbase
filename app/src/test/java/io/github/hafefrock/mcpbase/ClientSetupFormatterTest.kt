package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.ui.ClientSetupFormatter
import io.github.hafefrock.mcpbase.ui.ClientSetupPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientSetupFormatterTest {
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun `formats Claude ChatGPT Gemini and generic JSON presets properly`() {
    val url = "https://abc123.lhr.life/"
    val token = "mb_testtoken9f3a"

    val claude = ClientSetupFormatter.format(ClientSetupPreset.CLAUDE, url, token)
    assertTrue(claude.contains("https://abc123.lhr.life/mcp"))
    assertTrue(claude.contains("Authorization: Bearer mb_testtoken9f3a"))

    val chatgpt = ClientSetupFormatter.format(ClientSetupPreset.CHATGPT, url, token)
    assertTrue(chatgpt.contains("https://abc123.lhr.life/mcp/mb_testtoken9f3a"))
    assertTrue(chatgpt.contains("No authentication"))

    val gemini = ClientSetupFormatter.format(ClientSetupPreset.GEMINI, url, token)
    assertTrue(gemini.contains("https://abc123.lhr.life/mcp/mb_testtoken9f3a"))
    assertTrue(gemini.contains("Gemini web, Connected Apps"))

    val genericJson = ClientSetupFormatter.format(ClientSetupPreset.GENERIC_JSON, url, token)
    val parsed = json.parseToJsonElement(genericJson).jsonObject
    val mcpbase = parsed["mcpServers"]!!.jsonObject["mcpbase"]!!.jsonObject
    assertEquals("https://abc123.lhr.life/mcp", mcpbase["url"]!!.jsonPrimitive.content)
    assertEquals(
      "Bearer mb_testtoken9f3a",
      mcpbase["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content,
    )
  }
}
