package io.github.hafefrock.mcpbase.server

object McpProtocol {
  const val SERVER_NAME = "mcpbase"
  const val SERVER_VERSION = "1.0.0"
  const val DEFAULT_HOST = "127.0.0.1"
  const val DEFAULT_PORT = 8765
  const val MAX_BODY_BYTES = 1_048_576 // 1 MB

  val SUPPORTED_PROTOCOL_VERSIONS: List<String> =
    listOf(
      "2024-11-05",
      "2025-03-26",
      "2025-06-18",
      "2025-11-25",
    )

  fun negotiateProtocolVersion(clientVersion: String?): String {
    return if (clientVersion != null && clientVersion in SUPPORTED_PROTOCOL_VERSIONS) {
      clientVersion
    } else {
      SUPPORTED_PROTOCOL_VERSIONS.last()
    }
  }
}
