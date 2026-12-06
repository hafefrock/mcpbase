package io.github.hafefrock.mcpbase.connector

import io.github.hafefrock.mcpbase.apps.McpToolDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Strict v1 descriptor parser; unsupported or structurally invalid schemas fail closed. */
internal object ExternalConnectorToolDescriptorParser {
  private val json = Json { ignoreUnknownKeys = true }
  private val schemaKeywords = setOf(
    "\$schema", "\$id", "title", "description", "type", "properties", "required",
    "additionalProperties", "items", "enum", "const", "default", "minimum", "maximum",
    "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minLength", "maxLength", "pattern",
    "format", "minItems", "maxItems", "uniqueItems", "minProperties", "maxProperties",
    "allOf", "anyOf", "oneOf", "not",
  )
  private val types = setOf("object", "array", "string", "number", "integer", "boolean", "null")

  fun parse(descriptor: String, connectorId: String): List<McpToolDefinition> {
    McpConnectorContract.requireWithinUtf8Limit(
      descriptor,
      McpConnectorContract.MAX_TOOL_LIST_UTF8_BYTES,
      "listTools()",
    )
    McpConnectorContract.requireJsonNestingWithinLimit(descriptor)
    val root = json.parseToJsonElement(descriptor).jsonObject
    val version = root["contractVersion"] as? JsonPrimitive
    require(version != null && !version.isString && version.content == McpConnectorContract.CONTRACT_VERSION.toString()) {
      "Versi descriptor tidak cocok dengan kontrak v1."
    }
    val tools = root["tools"]?.jsonArray ?: throw IllegalArgumentException("Descriptor tidak memiliki array tools.")
    require(tools.size <= McpConnectorContract.MAX_TOOL_COUNT) { "Jumlah tool melebihi batas kontrak." }
    val raw = tools.map { element ->
      val tool = element.jsonObject
      val name = tool["name"]?.jsonPrimitive?.contentOrNull
        ?: throw IllegalArgumentException("Descriptor tool tidak memiliki name.")
      val description = tool["description"]?.jsonPrimitive?.contentOrNull
        ?: throw IllegalArgumentException("Descriptor tool tidak memiliki description.")
      val schema = tool["inputSchema"] as? JsonObject
        ?: throw IllegalArgumentException("inputSchema harus berupa JSON object.")
      validateSchema(schema, rootSchema = true)
      Triple(name, description, schema)
    }
    val names = McpConnectorContract.publicToolNames(connectorId, raw.map { it.first })
      .map { it.substringAfter('_') }
    return raw.mapIndexed { index, item -> McpToolDefinition(names[index], item.second, item.third) }
  }

  private fun validateSchema(schema: JsonObject, rootSchema: Boolean = false, depth: Int = 0) {
    require(depth <= MAX_SCHEMA_DEPTH) { "inputSchema terlalu bertingkat." }
    require(schema.keys.all { it in schemaKeywords }) { "inputSchema memuat keyword yang belum didukung." }
    val declaredTypes = when (val type = schema["type"]) {
      null -> emptySet()
      is JsonPrimitive -> {
        require(type.isString) { "Keyword type harus berupa string atau array string." }
        setOf(type.content)
      }
      is JsonArray -> type.map { item ->
        val primitive = item as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
          throw IllegalArgumentException("Keyword type hanya boleh berisi string.")
        }
        primitive.content
      }.toSet()
      else -> throw IllegalArgumentException("Keyword type harus berupa string atau array string.")
    }
    require(declaredTypes.all { it in types }) { "inputSchema memiliki type yang tidak dikenal." }
    if (rootSchema) require(declaredTypes == setOf("object")) { "Root inputSchema harus memiliki type object." }

    schema["properties"]?.let { value ->
      val properties = value as? JsonObject ?: throw IllegalArgumentException("properties harus berupa object.")
      properties.values.forEach { child ->
        validateSchema(
          child as? JsonObject ?: throw IllegalArgumentException("Schema property harus berupa object."),
          depth = depth + 1,
        )
      }
    }
    schema["required"]?.let { value ->
      val required = value as? JsonArray ?: throw IllegalArgumentException("required harus berupa array.")
      val names = required.map { item ->
        val primitive = item as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
          throw IllegalArgumentException("required hanya boleh berisi string.")
        }
        primitive.content
      }
      require(names.distinct().size == names.size) { "required tidak boleh memuat nama berulang." }
    }
    schema["additionalProperties"]?.let { value ->
      when (value) {
        is JsonPrimitive -> require(!value.isString && (value.content == "true" || value.content == "false")) {
          "additionalProperties harus berupa boolean atau schema object."
        }
        is JsonObject -> validateSchema(value, depth = depth + 1)
        else -> throw IllegalArgumentException("additionalProperties harus boolean atau schema object.")
      }
    }
    schema["items"]?.let { value ->
      validateSchema(
        value as? JsonObject ?: throw IllegalArgumentException("items harus berupa schema object."),
        depth = depth + 1,
      )
    }
    for (keyword in listOf("allOf", "anyOf", "oneOf")) {
      schema[keyword]?.let { value ->
        val children = value as? JsonArray ?: throw IllegalArgumentException("$keyword harus berupa array schema.")
        require(children.isNotEmpty()) { "$keyword tidak boleh kosong." }
        children.forEach { child ->
          validateSchema(
            child as? JsonObject ?: throw IllegalArgumentException("Schema komposisi harus berupa object."),
            depth = depth + 1,
          )
        }
      }
    }
    schema["not"]?.let {
      validateSchema(
        it as? JsonObject ?: throw IllegalArgumentException("not harus berupa schema object."),
        depth = depth + 1,
      )
    }

    for (keyword in listOf("minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf")) {
      schema[keyword]?.let { value ->
        val primitive = value as? JsonPrimitive
        val number = primitive?.takeIf { !it.isString }?.content?.toDoubleOrNull()
        require(number != null && number.isFinite()) { "$keyword harus berupa bilangan terbatas." }
        if (keyword == "multipleOf") require(number > 0) { "multipleOf harus lebih besar dari nol." }
      }
    }
    for (keyword in listOf("minLength", "maxLength", "minItems", "maxItems", "minProperties", "maxProperties")) {
      schema[keyword]?.let { value ->
        val primitive = value as? JsonPrimitive
        val number = primitive?.takeIf { !it.isString }?.content?.toLongOrNull()
        require(number != null && number >= 0) { "$keyword harus berupa bilangan bulat non-negatif." }
      }
    }
    schema["uniqueItems"]?.let { value ->
      val primitive = value as? JsonPrimitive
      require(primitive != null && !primitive.isString && (primitive.content == "true" || primitive.content == "false")) {
        "uniqueItems harus boolean."
      }
    }
    for (keyword in listOf("title", "description", "format", "\$schema", "\$id")) {
      schema[keyword]?.let { value -> require((value as? JsonPrimitive)?.isString == true) { "$keyword harus berupa string." } }
    }
    schema["pattern"]?.let { value ->
      val primitive = value as? JsonPrimitive
      if (primitive == null || !primitive.isString) {
        throw IllegalArgumentException("pattern harus berupa string.")
      }
      require(primitive.content.length <= MAX_PATTERN_CHARS) { "pattern melebihi batas panjang." }
      runCatching { Regex(primitive.content) }.getOrElse { throw IllegalArgumentException("pattern tidak valid.") }
    }
    schema["enum"]?.let { value -> require(value is JsonArray && value.isNotEmpty()) { "enum harus berupa array tidak kosong." } }
  }

  private const val MAX_SCHEMA_DEPTH = 32
  private const val MAX_PATTERN_CHARS = 1_024
}
