package io.github.hafefrock.mcpbase.auth

import java.security.MessageDigest

sealed class AuthResult {
  data object Authorized : AuthResult()

  data class Unauthorized(
    val reason: String,
    val includeWwwAuthenticate: Boolean,
  ) : AuthResult()
}

interface AuthGate {
  fun authenticate(
    authorizationHeader: String?,
    pathToken: String?,
    queryParameters: Map<String, List<String>>,
  ): AuthResult
}

class BearerAndPathAuthGate(
  private val tokenStore: TokenStore,
) : AuthGate {

  override fun authenticate(
    authorizationHeader: String?,
    pathToken: String?,
    queryParameters: Map<String, List<String>>,
  ): AuthResult {
    val headerMode = pathToken == null

    if (hasQueryToken(queryParameters)) {
      return AuthResult.Unauthorized(
        reason = "Token in query string is not allowed.",
        includeWwwAuthenticate = headerMode,
      )
    }

    val expectedToken = tokenStore.getToken()
    if (expectedToken.isNullOrEmpty()) {
      return AuthResult.Unauthorized(
        reason = "Server token is not configured.",
        includeWwwAuthenticate = headerMode,
      )
    }

    val parsedBearer =
      if (authorizationHeader != null) {
        parseBearerToken(authorizationHeader)
      } else {
        null
      }

    if (authorizationHeader != null && parsedBearer == null) {
      return AuthResult.Unauthorized(
        reason = "Invalid Authorization header format.",
        includeWwwAuthenticate = headerMode,
      )
    }

    if (pathToken != null) {
      if (pathToken.isEmpty() || !constantTimeEquals(expectedToken, pathToken)) {
        return AuthResult.Unauthorized(
          reason = "Invalid path token.",
          includeWwwAuthenticate = false,
        )
      }
      if (parsedBearer != null && !constantTimeEquals(expectedToken, parsedBearer)) {
        return AuthResult.Unauthorized(
          reason = "Invalid Bearer token.",
          includeWwwAuthenticate = false,
        )
      }
      return AuthResult.Authorized
    }

    if (parsedBearer == null || !constantTimeEquals(expectedToken, parsedBearer)) {
      return AuthResult.Unauthorized(
        reason = "Missing or invalid Bearer token.",
        includeWwwAuthenticate = true,
      )
    }

    return AuthResult.Authorized
  }

  private fun hasQueryToken(queryParameters: Map<String, List<String>>): Boolean {
    for ((key, values) in queryParameters) {
      if (key.lowercase() in FORBIDDEN_QUERY_PARAM_KEYS) {
        return true
      }
      if (values.any { it.startsWith(TokenGenerator.TOKEN_PREFIX) }) {
        return true
      }
    }
    return false
  }

  private fun parseBearerToken(header: String): String? {
    val trimmed = header.trim()
    val spaceIndex = trimmed.indexOf(' ')
    if (spaceIndex <= 0) return null
    val scheme = trimmed.substring(0, spaceIndex)
    if (!scheme.equals("Bearer", ignoreCase = true)) return null
    val token = trimmed.substring(spaceIndex + 1).trim()
    return token.takeIf { it.isNotEmpty() }
  }

  private fun constantTimeEquals(expected: String, actual: String): Boolean {
    val expectedBytes = expected.toByteArray(Charsets.UTF_8)
    val actualBytes = actual.toByteArray(Charsets.UTF_8)
    return MessageDigest.isEqual(expectedBytes, actualBytes)
  }

  companion object {
    private val FORBIDDEN_QUERY_PARAM_KEYS =
      setOf(
        "token",
        "access_token",
        "auth",
        "authorization",
        "bearer",
        "key",
        "api_key",
        "apikey",
        "secret",
      )
  }
}
