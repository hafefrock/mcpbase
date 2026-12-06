package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.tunnel.CloudflareTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.InMemoryTunnelPreferencesStore
import io.github.hafefrock.mcpbase.tunnel.LhrLifeUrlParser
import io.github.hafefrock.mcpbase.tunnel.ManualTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.SshHostKeyMismatchException
import io.github.hafefrock.mcpbase.tunnel.SshSessionHandle
import io.github.hafefrock.mcpbase.tunnel.SshTunnelConnector
import io.github.hafefrock.mcpbase.tunnel.SshTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.TofuHostKeyVerifier
import io.github.hafefrock.mcpbase.tunnel.TunnelRegistry
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import java.io.IOException
import java.security.KeyPairGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelTest {

  @Test
  fun `LhrLifeUrlParser extracts url from localhost_run banner with ansi codes`() {
    val bannerWithAnsi =
      "\u001B[32m===============================================================================\u001B[0m\n" +
        "a1b2c3d4e5.lhr.life tunneled with tls termination, \u001B[1mhttps://a1b2c3d4e5.lhr.life\u001B[0m\n" +
        "create an account to keep your domain"

    assertEquals("https://a1b2c3d4e5.lhr.life", LhrLifeUrlParser.extractUrl(bannerWithAnsi))
    assertEquals(
      "https://sub-12.example.lhr.life",
      LhrLifeUrlParser.extractUrl("Forwarding ready at https://sub-12.example.lhr.life."),
    )
    assertNull(LhrLifeUrlParser.extractUrl("Welcome to localhost.run without url yet"))
    assertNull(LhrLifeUrlParser.extractUrl("http://insecure.lhr.life"))
    assertNull(LhrLifeUrlParser.extractUrl("https://evil-lhr.life.attacker.com"))
  }

  @Test
  fun `SshTunnelProvider transitions through Starting Running disconnect backoff and updates url`() =
    runBlocking {
      val observedStates = mutableListOf<TunnelState>()
      val recordedDelays = mutableListOf<Long>()
      var attempt = 0

      val firstDisconnect = CompletableDeferred<Unit>()
      val secondConnected = CompletableDeferred<Unit>()
      val secondDisconnect = CompletableDeferred<Unit>()

      val fakeConnector =
        object : SshTunnelConnector {
          override suspend fun connectAndForward(
            localPort: Int,
            onBannerText: (String) -> Unit,
          ): SshSessionHandle {
            assertEquals(8765, localPort)
            attempt += 1
            return when (attempt) {
              1 -> {
                onBannerText("tunneled with tls: https://first111.lhr.life")
                object : SshSessionHandle {
                  override suspend fun awaitDisconnect() {
                    firstDisconnect.await()
                  }

                  override fun close() {}
                }
              }
              2 -> throw IOException("Network dropped")
              else -> {
                onBannerText("\u001B[36mhttps://second222.lhr.life\u001B[0m")
                secondConnected.complete(Unit)
                object : SshSessionHandle {
                  override suspend fun awaitDisconnect() {
                    secondDisconnect.await()
                  }

                  override fun close() {
                    secondDisconnect.complete(Unit)
                  }
                }
              }
            }
          }
        }

      val provider =
        SshTunnelProvider(
          connector = fakeConnector,
          ioDispatcher = Dispatchers.Default,
          initialBackoffMs = 100L,
          maxBackoffMs = 400L,
          delayFn = { ms -> recordedDelays.add(ms) },
        )

      val collectorJob =
        kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch {
          provider.state.collect { state ->
            if (observedStates.lastOrNull() != state) observedStates.add(state)
          }
        }

      try {
        assertEquals(TunnelState.Idle, provider.state.value)
        provider.start(8765)

        withTimeout(2_000L) {
          provider.state.first { it == TunnelState.Running("https://first111.lhr.life") }
        }

        // Trigger first disconnect -> fails once (attempt 2) -> reconnects with new URL (attempt 3)
        firstDisconnect.complete(Unit)

        withTimeout(2_000L) {
          secondConnected.await()
          provider.state.first { it == TunnelState.Running("https://second222.lhr.life") }
        }

        assertTrue(observedStates.any { it is TunnelState.Starting })
        assertTrue(observedStates.any { it is TunnelState.Error })
        assertEquals(listOf(100L, 100L), recordedDelays)

        provider.stop()
        assertEquals(TunnelState.Idle, provider.state.value)
      } finally {
        collectorJob.cancel()
      }
    }

  @Test
  fun `SshTunnelProvider applies exponential backoff up to maxBackoffMs on repeated failures`() =
    runBlocking {
      val delays = mutableListOf<Long>()
      val fourthDelayReached = CompletableDeferred<Unit>()

      val failingConnector =
        object : SshTunnelConnector {
          override suspend fun connectAndForward(
            localPort: Int,
            onBannerText: (String) -> Unit,
          ): SshSessionHandle {
            throw IOException("Connection refused")
          }
        }

      val provider =
        SshTunnelProvider(
          connector = failingConnector,
          ioDispatcher = Dispatchers.Default,
          initialBackoffMs = 100L,
          maxBackoffMs = 350L,
          delayFn = { ms ->
            delays.add(ms)
            if (delays.size >= 4) {
              fourthDelayReached.complete(Unit)
            }
          },
        )

      provider.start(8765)
      withTimeout(2_000L) { fourthDelayReached.await() }
      provider.stop()

      assertEquals(listOf(100L, 200L, 350L, 350L), delays.take(4))
      assertEquals(TunnelState.Idle, provider.state.value)
    }

  @Test
  fun `ManualTunnelProvider validates empty url and transitions to Running when url is saved`() =
    runBlocking {
      val prefs = InMemoryTunnelPreferencesStore(initialManualUrl = "")
      val manual = ManualTunnelProvider(prefs)

      assertEquals(TunnelState.Idle, manual.state.value)

      manual.start(8765)
      assertTrue(manual.state.value is TunnelState.Error)

      manual.setManualUrl("  https://termux-demo.trycloudflare.com  ")
      assertEquals(TunnelState.Running("https://termux-demo.trycloudflare.com"), manual.state.value)
      assertEquals("https://termux-demo.trycloudflare.com", prefs.getManualUrl())

      manual.stop()
      assertEquals(TunnelState.Idle, manual.state.value)

      manual.start(8765)
      assertEquals(TunnelState.Running("https://termux-demo.trycloudflare.com"), manual.state.value)
    }

  @Test
  fun `ManualTunnelProvider rejects insecure or malformed public urls`() = runBlocking {
    val prefs = InMemoryTunnelPreferencesStore()
    val manual = ManualTunnelProvider(prefs)

    manual.setManualUrl("http://insecure.example.com")
    manual.start(8765)
    assertEquals(
      TunnelState.Error("URL tunnel manual harus memakai HTTPS"),
      manual.state.value,
    )

    manual.setManualUrl("not-a-url")
    assertEquals(
      TunnelState.Error("URL tunnel manual harus memakai HTTPS"),
      manual.state.value,
    )
  }

  @Test
  fun `CloudflareTunnelProvider without configuration throws NotImplementedError`() = runBlocking {
    val cloudflare = CloudflareTunnelProvider()

    val cfStartThrew =
      try {
        cloudflare.start(8765)
        false
      } catch (_: NotImplementedError) {
        true
      }
    assertTrue(cfStartThrew)

    val cfStopThrew =
      try {
        cloudflare.stop()
        false
      } catch (_: NotImplementedError) {
        true
      }
    assertTrue(cfStopThrew)
  }

  @Test
  fun `TunnelRegistry selects provider by id and persists selection in preferences`() =
    runBlocking {
      val prefs = InMemoryTunnelPreferencesStore(initialProviderId = ManualTunnelProvider.ID)
      val manual = ManualTunnelProvider(prefs)
      val ssh =
        SshTunnelProvider(
          connector =
            object : SshTunnelConnector {
              override suspend fun connectAndForward(
                localPort: Int,
                onBannerText: (String) -> Unit,
              ): SshSessionHandle {
                onBannerText("https://reg999.lhr.life")
                return object : SshSessionHandle {
                  override suspend fun awaitDisconnect() {
                    kotlinx.coroutines.awaitCancellation()
                  }

                  override fun close() {}
                }
              }
            },
          ioDispatcher = Dispatchers.Default,
        )

      val registry1 = TunnelRegistry(listOf(manual, ssh), prefs, Dispatchers.Unconfined)
      registry1.restoreSelection()
      assertEquals(ManualTunnelProvider.ID, registry1.selectedProviderId.value)

      manual.setManualUrl("https://manual.example.com")
      registry1.startSelected(8765)
      assertEquals(TunnelState.Running("https://manual.example.com"), manual.state.value)

      registry1.selectProvider(SshTunnelProvider.ID)
      assertEquals(TunnelState.Idle, manual.state.value)
      assertEquals(SshTunnelProvider.ID, prefs.getSelectedProviderId())
      assertEquals(SshTunnelProvider.ID, registry1.selectedProviderId.value)

      val registry2 = TunnelRegistry(listOf(manual, ssh), prefs, Dispatchers.Unconfined)
      registry2.restoreSelection()
      assertEquals(SshTunnelProvider.ID, registry2.selectedProviderId.value)
    }

  @Test
  fun `TofuHostKeyVerifier stores on first use accepts same key rejects changed key and clears on reset`() =
    runBlocking {
      val keyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
      val keyA = keyGen.generateKeyPair().public
      val keyB = keyGen.generateKeyPair().public

      val prefs = InMemoryTunnelPreferencesStore()
      val verifier = TofuHostKeyVerifier(prefs)

      // 1. First connection saves SHA-256 fingerprint under "host:port"
      assertTrue(verifier.verify("localhost.run", 22, keyA))
      assertTrue(!verifier.hasMismatch())
      val saved = prefs.getSshHostKeyFingerprint("localhost.run:22")
      assertEquals(TofuHostKeyVerifier.computeSha256Fingerprint(keyA), saved)

      // 2. Second connection with same key succeeds
      assertTrue(verifier.verify("localhost.run", 22, keyA))
      assertTrue(!verifier.hasMismatch())

      // 3. Different key is rejected and mismatch flag is set
      assertTrue(!verifier.verify("localhost.run", 22, keyB))
      assertTrue(verifier.hasMismatch())

      // 4. Reset clears fingerprint and allows trusting new key
      prefs.clearSshHostKeyFingerprint("localhost.run:22")
      assertNull(prefs.getSshHostKeyFingerprint("localhost.run:22"))

      val verifierAfterReset = TofuHostKeyVerifier(prefs)
      assertTrue(verifierAfterReset.verify("localhost.run", 22, keyB))
      assertEquals(
        TofuHostKeyVerifier.computeSha256Fingerprint(keyB),
        prefs.getSshHostKeyFingerprint("localhost.run:22"),
      )
    }

  @Test
  fun `SshTunnelProvider stops reconnect loop immediately on SshHostKeyMismatchException`() =
    runBlocking {
      var attempts = 0
      var delayCount = 0
      val mismatchConnector =
        object : SshTunnelConnector {
          override suspend fun connectAndForward(
            localPort: Int,
            onBannerText: (String) -> Unit,
          ): SshSessionHandle {
            attempts += 1
            throw SshHostKeyMismatchException()
          }
        }

      val provider =
        SshTunnelProvider(
          connector = mismatchConnector,
          ioDispatcher = Dispatchers.Default,
          initialBackoffMs = 50L,
          maxBackoffMs = 200L,
          delayFn = { delayCount += 1 },
        )

      provider.start(8765)
      withTimeout(2_000L) {
        provider.state.first { it is TunnelState.Error }
      }

      assertEquals(
        TunnelState.Error(SshHostKeyMismatchException.HOST_KEY_MISMATCH_MESSAGE),
        provider.state.value,
      )
      assertEquals(1, attempts)
      assertEquals(0, delayCount)
    }
}
