package io.github.hafefrock.mcpbase.connector

import java.util.Locale
import java.util.ArrayDeque

/** Public constants and deterministic validation rules for external MCP connectors. */
object McpConnectorContract {
  const val ACTION = "com.hafefrock.mcpbase.MCP_TOOL_SERVICE"
  const val CONTRACT_VERSION = 1

  const val META_DATA_CONNECTOR_ID = "com.hafefrock.mcpbase.connector.ID"
  const val META_DATA_APP_NAME = "com.hafefrock.mcpbase.connector.APP_NAME"
  const val META_DATA_CONTRACT_VERSION = "com.hafefrock.mcpbase.connector.CONTRACT_VERSION"
  const val META_DATA_DISPLAY_NAME = "com.hafefrock.mcpbase.connector.DISPLAY_NAME"
  const val META_DATA_CAPABILITIES = "com.hafefrock.mcpbase.connector.CAPABILITIES"
  const val META_DATA_REQUIRES_APPROVAL = "com.hafefrock.mcpbase.connector.REQUIRES_APPROVAL"

  const val MAX_CONNECTOR_ID_CHARS = 48
  const val MAX_TOOL_NAME_CHARS = 64
  const val MAX_TOOL_COUNT = 128
  const val MAX_APP_NAME_UTF8_BYTES = 128
  const val MAX_DISPLAY_NAME_UTF8_BYTES = 256
  const val MAX_TOOL_LIST_UTF8_BYTES = 64 * 1024
  const val MAX_ARGUMENTS_UTF8_BYTES = 64 * 1024
  const val MAX_RESULT_UTF8_BYTES = 256 * 1024
  const val MAX_STATUS_UTF8_BYTES = 8 * 1024

  private val connectorIdPattern = Regex("^[a-z][a-z0-9-]{0,47}$")
  private val toolNamePattern = Regex("^[a-z][a-z0-9_-]{0,63}$")
  private val androidPackagePattern = Regex("^[a-z][a-z0-9]*(?:\\.[a-z][a-z0-9_]*)+$")
  private val sha256FingerprintPattern = Regex("^[0-9a-f]{64}$")

  fun isSupportedContractVersion(version: Int): Boolean = version == CONTRACT_VERSION

  fun isValidAndroidPackageName(packageName: String): Boolean {
    return androidPackagePattern.matches(packageName)
  }

  fun isValidConnectorId(connectorId: String): Boolean {
    return connectorId.length <= MAX_CONNECTOR_ID_CHARS && connectorIdPattern.matches(connectorId)
  }

  fun isValidSha256Fingerprint(fingerprint: String): Boolean {
    return sha256FingerprintPattern.matches(fingerprint)
  }

  fun normalizeToolName(connectorId: String, externalName: String): String {
    require(isValidConnectorId(connectorId)) {
      "ID connector tidak valid; gunakan huruf kecil, angka, dan tanda hubung tanpa '_'"
    }
    val normalized = externalName.trim().lowercase(Locale.ROOT)
    require(normalized.length <= MAX_TOOL_NAME_CHARS && toolNamePattern.matches(normalized)) {
      "Nama tool harus 1..$MAX_TOOL_NAME_CHARS karakter: huruf kecil, angka, '_' atau '-'"
    }
    require(!normalized.startsWith("${connectorId}_")) {
      "Nama tool harus lokal tanpa prefix '$connectorId'; McpBase menambahkan prefix publik"
    }
    return normalized
  }

  fun publicToolName(connectorId: String, externalName: String): String {
    return "${connectorId}_${normalizeToolName(connectorId, externalName)}"
  }

  /** Normalizes local names, qualifies them once, and rejects collisions after normalization. */
  fun publicToolNames(connectorId: String, externalNames: List<String>): List<String> {
    require(isValidConnectorId(connectorId)) {
      "ID connector tidak valid; gunakan huruf kecil, angka, dan tanda hubung tanpa '_'"
    }
    require(externalNames.size <= MAX_TOOL_COUNT) {
      "Jumlah tool melebihi batas $MAX_TOOL_COUNT"
    }
    val normalizedNames = externalNames.map { normalizeToolName(connectorId, it) }
    require(normalizedNames.distinct().size == normalizedNames.size) {
      "Nama tool bertabrakan setelah normalisasi"
    }
    return normalizedNames.map { "${connectorId}_$it" }
  }

  fun utf8ByteSize(value: String): Int = value.toByteArray(Charsets.UTF_8).size

  fun requireWithinUtf8Limit(value: String, maxBytes: Int, fieldName: String) {
    require(maxBytes > 0) { "Batas UTF-8 harus lebih besar dari nol" }
    require(utf8ByteSize(value) <= maxBytes) {
      "$fieldName melebihi batas $maxBytes byte UTF-8"
    }
  }

  /** Rejects malformed or excessively nested JSON before handing it to a recursive parser. */
  fun requireJsonNestingWithinLimit(value: String, maxDepth: Int = MAX_JSON_NESTING) {
    require(maxDepth > 0) { "Batas kedalaman JSON harus lebih besar dari nol." }
    val brackets = ArrayDeque<Char>()
    var inString = false
    var escaped = false
    for (char in value) {
      if (inString) {
        if (escaped) escaped = false
        else if (char == '\\') escaped = true
        else if (char == '"') inString = false
      } else {
        when (char) {
          '"' -> inString = true
          '{', '[' -> {
            brackets.push(char)
            require(brackets.size <= maxDepth) { "Descriptor JSON terlalu bertingkat." }
          }
          '}', ']' -> {
            require(brackets.isNotEmpty()) { "Struktur JSON tidak seimbang." }
            val opening = brackets.pop()
            require((opening == '{' && char == '}') || (opening == '[' && char == ']')) {
              "Struktur JSON tidak seimbang."
            }
          }
        }
      }
    }
    require(brackets.isEmpty() && !inString) { "Struktur JSON tidak seimbang." }
  }

  private const val MAX_JSON_NESTING = 64
}
