package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.service.NetworkRestartPolicy
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRestartPolicyTest {
  private val running = TunnelState.Running("https://mcp-test.share.zrok.io")

  @Test
  fun `first network does not restart a healthy tunnel`() {
    val policy = NetworkRestartPolicy()

    assertFalse(policy.onAvailable(1L, TunnelState.Starting))
    assertFalse(policy.onAvailable(1L, running))
  }

  @Test
  fun `network returning after loss restarts the tunnel once`() {
    val policy = NetworkRestartPolicy()
    policy.onAvailable(1L, running)

    policy.onLost(1L)

    assertTrue(policy.onAvailable(1L, running))
    assertFalse(policy.onAvailable(1L, running))
  }

  @Test
  fun `switching to another network restarts and ignores the old network being lost`() {
    val policy = NetworkRestartPolicy()
    policy.onAvailable(1L, running)

    assertTrue(policy.onAvailable(2L, running))
    policy.onLost(1L)

    assertFalse(policy.onAvailable(2L, running))
  }

  @Test
  fun `old network lost before the new one is available still restarts`() {
    val policy = NetworkRestartPolicy()
    policy.onAvailable(1L, running)

    policy.onLost(1L)

    assertTrue(policy.onAvailable(2L, running))
  }

  @Test
  fun `available network restarts a tunnel that is in Error`() {
    val policy = NetworkRestartPolicy()

    assertTrue(policy.onAvailable(1L, TunnelState.Error("zrok2 enable tidak selesai")))
  }
}
