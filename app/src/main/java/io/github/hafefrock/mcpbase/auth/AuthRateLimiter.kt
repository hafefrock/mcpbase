package io.github.hafefrock.mcpbase.auth

import java.security.MessageDigest
import java.util.LinkedHashMap

/**
 * Bounded, in-memory limiter for failed credentials. Raw tokens are never retained.
 * The limiter is deliberately process-local: restarting the app clears temporary blocks,
 * while token rotation remains the mechanism for revoking a leaked URL.
 */
class AuthRateLimiter(
  private val nowMs: () -> Long = { System.currentTimeMillis() },
  private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
  private val maxBlockMs: Long = DEFAULT_MAX_BLOCK_MS,
) {
  init {
    require(maxEntries > 0) { "maxEntries harus lebih besar dari nol" }
    require(maxBlockMs > 0) { "maxBlockMs harus lebih besar dari nol" }
  }

  private data class FailureState(
    var failures: Int,
    var blockedUntilMs: Long,
  )

  private val lock = Any()
  private val failures =
    object : LinkedHashMap<String, FailureState>(maxEntries, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FailureState>?): Boolean =
        size > maxEntries
    }

  /** Returns true while the credential fingerprint is temporarily blocked. */
  fun isBlocked(fingerprint: String): Boolean = synchronized(lock) {
    val state = failures[fingerprint] ?: return@synchronized false
    val now = nowMs()
    if (state.blockedUntilMs <= now) {
      state.blockedUntilMs = 0L
      false
    } else {
      true
    }
  }

  /** Records a failed attempt and applies exponential backoff after three failures. */
  fun recordFailure(fingerprint: String) = synchronized(lock) {
    val now = nowMs()
    val state = failures.getOrPut(fingerprint) { FailureState(0, 0L) }
    state.failures = (state.failures + 1).coerceAtMost(30)
    if (state.failures >= BACKOFF_AFTER_FAILURES) {
      val exponent = (state.failures - BACKOFF_AFTER_FAILURES).coerceIn(0, 16)
      val blockMs = (INITIAL_BLOCK_MS shl exponent).coerceAtMost(maxBlockMs)
      state.blockedUntilMs = maxOf(state.blockedUntilMs, now + blockMs)
    }
  }

  /** Successful authentication clears the corresponding temporary failure history. */
  fun recordSuccess(fingerprint: String) {
    synchronized(lock) { failures.remove(fingerprint) }
  }

  companion object {
    const val DEFAULT_MAX_ENTRIES = 256
    const val DEFAULT_MAX_BLOCK_MS = 30_000L
    private const val BACKOFF_AFTER_FAILURES = 3
    private const val INITIAL_BLOCK_MS = 250L

    fun fingerprint(value: String): String {
      val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
      return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
  }
}
