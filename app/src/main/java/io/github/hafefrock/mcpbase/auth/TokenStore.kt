package io.github.hafefrock.mcpbase.auth

import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface TokenStore {
  val tokenState: StateFlow<String?>

  fun getToken(): String?

  fun getOrCreateToken(): String

  fun regenerateToken(): String

  fun clearToken()

  fun consumeRecoveryNotice(): Boolean = false
}

object TokenGenerator {
  const val TOKEN_PREFIX = "mb_"
  private const val TOKEN_BYTE_LENGTH = 32
  private val secureRandom = SecureRandom()

  fun generate(): String {
    val bytes = ByteArray(TOKEN_BYTE_LENGTH)
    secureRandom.nextBytes(bytes)
    val hex = buildString(TOKEN_BYTE_LENGTH * 2) {
      for (byte in bytes) {
        append("%02x".format(byte))
      }
    }
    return "$TOKEN_PREFIX$hex"
  }

  fun maskToken(token: String?): String {
    if (token.isNullOrBlank()) return "(empty)"
    return when {
      token.startsWith(TOKEN_PREFIX) && token.length > TOKEN_PREFIX.length + 4 ->
        "$TOKEN_PREFIX••••${token.takeLast(4)}"
      token.length > 4 -> "••••${token.takeLast(4)}"
      else -> "••••"
    }
  }

  fun maskPath(rawPath: String): String {
    val pathOnly = rawPath.substringBefore('?')
    if (!pathOnly.startsWith("/mcp/")) return pathOnly
    val remainder = pathOnly.removePrefix("/mcp/")
    if (remainder.isEmpty()) return "/mcp/"
    val slashIdx = remainder.indexOf('/')
    return if (slashIdx == -1) {
      "/mcp/${maskToken(remainder)}"
    } else {
      val tokenSegment = remainder.substring(0, slashIdx)
      val tail = remainder.substring(slashIdx)
      "/mcp/${maskToken(tokenSegment)}$tail"
    }
  }
}

class InMemoryTokenStore(initialToken: String? = null) : TokenStore {
  private val lock = Any()
  private val _tokenState = MutableStateFlow(initialToken)
  override val tokenState: StateFlow<String?> = _tokenState.asStateFlow()

  override fun getToken(): String? = synchronized(lock) { _tokenState.value }

  override fun getOrCreateToken(): String = synchronized(lock) {
    val current = _tokenState.value
    if (!current.isNullOrEmpty()) {
      current
    } else {
      val created = TokenGenerator.generate()
      _tokenState.value = created
      created
    }
  }

  override fun regenerateToken(): String = synchronized(lock) {
    val next = TokenGenerator.generate()
    _tokenState.value = next
    next
  }

  override fun clearToken() {
    synchronized(lock) { _tokenState.value = null }
  }
}
