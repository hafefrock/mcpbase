package io.github.hafefrock.mcpbase.connector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ExternalConnectorToolDescriptorParserTest {
  @Test
  fun `valid descriptor normalizes local names and retains schema`() {
    val tools = ExternalConnectorToolDescriptorParser.parse(
      """{"contractVersion":1,"tools":[{"name":"List-Notes","description":"Daftar catatan","inputSchema":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}}]}""",
      "notes",
    )

    assertEquals(1, tools.size)
    assertEquals("list-notes", tools.single().name)
    assertEquals("object", tools.single().inputSchema["type"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
  }

  @Test
  fun `invalid or colliding descriptors are rejected as a whole`() {
    val invalidSchema = """{"contractVersion":1,"tools":[{"name":"run","description":"Run","inputSchema":{"type":"object","required":[1]}}]}"""
    val collision = """{"contractVersion":1,"tools":[{"name":"Run","description":"A","inputSchema":{"type":"object"}},{"name":"run","description":"B","inputSchema":{"type":"object"}}]}"""
    val invalidRootType = """{"contractVersion":1,"tools":[{"name":"run","description":"Run","inputSchema":{"type":["object","string"]}}]}"""

    assertThrows(IllegalArgumentException::class.java) {
      ExternalConnectorToolDescriptorParser.parse(invalidSchema, "notes")
    }
    assertThrows(IllegalArgumentException::class.java) {
      ExternalConnectorToolDescriptorParser.parse(collision, "notes")
    }
    assertThrows(IllegalArgumentException::class.java) {
      ExternalConnectorToolDescriptorParser.parse(invalidRootType, "notes")
    }
  }

  @Test
  fun `descriptor with excessive JSON nesting is rejected`() {
    val nested = "[".repeat(65) + "0" + "]".repeat(65)
    val descriptor = """{"contractVersion":1,"tools":[],"extra":$nested}"""

    assertThrows(IllegalArgumentException::class.java) {
      ExternalConnectorToolDescriptorParser.parse(descriptor, "notes")
    }
  }
}
