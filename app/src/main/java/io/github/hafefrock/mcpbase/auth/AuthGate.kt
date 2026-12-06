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
  private val rateLimiter: AuthRateLimiter = AuthRateLimiter(),
) : AuthGate {

  override fun authenticate(
    authorizationHeader: String?,
    pathToken: String?,
    queryParameters: Map<String, List<String>>,
  ): AuthResult {
    val headerMode = pathToken == null
    val credentialFingerprint = credentialFingerprint(authorizationHeader, pathToken, queryParameters)

    if (rateLimiter.isBlocked(credentialFingerprint)) {
      return AuthResult.Unauthorized(
        reason = "Autentikasi ditolak sementara. Coba lagi nanti.",
        includeWwwAuthenticate = headerMode,
      )
    }

    if (hasQueryToken(queryParameters)) {
      return unauthorized(
        reason = "Token in query string is not allowed.",
        includeWwwAuthenticate = headerMode,
        credentialFingerprint = credentialFingerprint,
      )
    }

    val expectedToken = tokenStore.getToken()
    if (expectedToken.isNullOrEmpty()) {
      return unauthorized(
        reason = "Server token is not configured.",
        includeWwwAuthenticate = headerMode,
        credentialFingerprint = credentialFingerprint,
      )
    }

    val parsedBearer =
      if (authorizationHeader != null) {
        parseBearerToken(authorizationHeader)
      } else {
        null
      }

    if (authorizationHeader != null && parsedBearer == null) {
      return unauthorized(
        reason = "Invalid Authorization header format.",
        includeWwwAuthenticate = headerMode,
        credentialFingerprint = credentialFingerprint,
      )
    }

    if (pathToken != null) {
      if (pathToken.isEmpty() || !constantTimeEquals(expectedToken, pathToken)) {
        return unauthorized(
          reason = "Invalid path token.",
          includeWwwAuthenticate = false,
          credentialFingerprint = credentialFingerprint,
        )
      }
      if (parsedBearer != null && !constantTimeEquals(expectedToken, parsedBearer)) {
        return unauthorized(
          reason = "Invalid Bearer token.",
          includeWwwAuthenticate = false,
          credentialFingerprint = credentialFingerprint,
        )
      }
      rateLimiter.recordSuccess(credentialFingerprint)
      return AuthResult.Authorized
    }

    if (parsedBearer == null || !constantTimeEquals(expectedToken, parsedBearer)) {
      return unauthorized(
        reason = "Missing or invalid Bearer token.",
        includeWwwAuthenticate = true,
        credentialFingerprint = credentialFingerprint,
      )
    }

    rateLimiter.recordSuccess(credentialFingerprint)
    return AuthResult.Authorized
  }

  private fun unauthorized(
    reason: String,
    includeWwwAuthenticate: Boolean,
    credentialFingerprint: String,
  ): AuthResult.Unauthorized {
    rateLimiter.recordFailure(credentialFingerprint)
    return AuthResult.Unauthorized(reason, includeWwwAuthenticate)
  }

  private fun credentialFingerprint(
    authorizationHeader: String?,
    pathToken: String?,
    queryParameters: Map<String, List<String>>,
  ): String {
    val material = buildString {
      append(pathToken?.take(MAX_CREDENTIAL_COMPONENT_LENGTH).orEmpty())
      append('|')
      append(authorizationHeader?.take(MAX_CREDENTIAL_COMPONENT_LENGTH).orEmpty())
      append('|')
      queryParameters.entries
        .sortedBy { it.key }
        .take(MAX_QUERY_KEYS_FOR_FINGERPRINT)
        .forEach { (key, values) ->
          append(key.take(MAX_CREDENTIAL_COMPONENT_LENGTH))
          values.take(MAX_QUERY_VALUES_FOR_FINGERPRINT).forEach { value ->
            append('=').append(value.take(MAX_CREDENTIAL_COMPONENT_LENGTH))
          }
          append(';')
        }
    }
    return AuthRateLimiter.fingerprint(material)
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
    private const val MAX_CREDENTIAL_COMPONENT_LENGTH = 512
    private const val MAX_QUERY_KEYS_FOR_FINGERPRINT = 16
    private const val MAX_QUERY_VALUES_FOR_FINGERPRINT = 4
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
