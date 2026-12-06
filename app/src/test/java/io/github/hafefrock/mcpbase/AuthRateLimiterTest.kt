package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.auth.AuthRateLimiter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRateLimiterTest {
  @Test
  fun blocksAfterThirdFailureAndExpiresWithFakeClock() {
    var now = 1_000L
    val limiter = AuthRateLimiter(nowMs = { now }, maxBlockMs = 2_000L)
    val fingerprint = AuthRateLimiter.fingerprint("bad-token")

    limiter.recordFailure(fingerprint)
    limiter.recordFailure(fingerprint)
    assertFalse(limiter.isBlocked(fingerprint))
    limiter.recordFailure(fingerprint)
    assertTrue(limiter.isBlocked(fingerprint))

    now += 250L
    assertFalse(limiter.isBlocked(fingerprint))
  }

  @Test
  fun successClearsFailureState() {
    val limiter = AuthRateLimiter(nowMs = { 1_000L })
    val fingerprint = AuthRateLimiter.fingerprint("bad-token")
    repeat(3) { limiter.recordFailure(fingerprint) }
    assertTrue(limiter.isBlocked(fingerprint))
    limiter.recordSuccess(fingerprint)
    assertFalse(limiter.isBlocked(fingerprint))
  }

  @Test
  fun fingerprintDoesNotEqualOrExposeRawCredential() {
    val raw = "super-secret-token"
    val fingerprint = AuthRateLimiter.fingerprint(raw)
    assertNotEquals(raw, fingerprint)
    assertFalse(fingerprint.contains(raw))
    assertTrue(fingerprint.matches(Regex("[0-9a-f]{64}")))
  }
}
