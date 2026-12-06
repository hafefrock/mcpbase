package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.tunnel.InMemoryZrokCredentialStore
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import io.github.hafefrock.mcpbase.tunnel.ZrokProcessStarter
import io.github.hafefrock.mcpbase.tunnel.ZrokTunnelProvider
import io.github.hafefrock.mcpbase.tunnel.ZrokUrlParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZrokTunnelTest {

  /** Proses palsu: keluaran tetap terbuka sampai destroy() jika blockUntilDestroyed = true. */
  private class FakeProcess(
    text: String,
    private val exitCode: Int,
    private val blockUntilDestroyed: Boolean,
  ) : Process() {
    private val latch = CountDownLatch(1)
    private val data = ByteArrayInputStream(text.toByteArray())
    private val input =
      object : InputStream() {
        override fun read(): Int {
          val b = data.read()
          if (b >= 0) return b
          if (blockUntilDestroyed) latch.await()
          return -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
          if (data.available() > 0) return data.read(b, off, len)
          if (blockUntilDestroyed) latch.await()
          return -1
        }
      }

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = input

    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun waitFor(): Int {
      if (blockUntilDestroyed) latch.await()
      return exitCode
    }

    override fun exitValue(): Int = exitCode

    override fun destroy() {
      latch.countDown()
    }
  }

  private fun newProvider(
    credentials: InMemoryZrokCredentialStore,
    starter: ZrokProcessStarter,
  ): ZrokTunnelProvider {
    val binary = File.createTempFile("libzrok2", ".so").apply { deleteOnExit() }
    val dir = Files.createTempDirectory("zrok2-test").toFile().apply { deleteOnExit() }
    return ZrokTunnelProvider(
      credentials = credentials,
      binaryPath = { binary.absolutePath },
      workDir = { dir },
      processStarter = starter,
      ioDispatcher = Dispatchers.Default,
      initialBackoffMs = 50L,
      maxBackoffMs = 100L,
    )
  }

  @Test
  fun `ZrokUrlParser extracts reserved name url and ignores other urls`() {
    assertEquals(
      "https://mcp-hafe.share.zrok.io",
      ZrokUrlParser.extractUrl(
        "\u001B[32mshare ready: https://mcp-hafe.share.zrok.io\u001B[0m",
        "mcp-hafe",
      ),
    )
    assertEquals(
      "https://mcp-hafe.share.zrok.io",
      ZrokUrlParser.extractUrl("Forwarding https://mcp-hafe.share.zrok.io.", "mcp-hafe"),
    )
    assertNull(ZrokUrlParser.extractUrl("https://api.zrok.io/health", "mcp-hafe"))
    assertNull(ZrokUrlParser.extractUrl("belum ada url", "mcp-hafe"))
  }

  @Test
  fun `ZrokUrlParser accepts host without https and normalizes it`() {
    assertEquals(
      "https://hafefrock.shares.zrok.io",
      ZrokUrlParser.extractUrl(
        "{\"msg\":\"access your zrok share at the following endpoints:\\n hafefrock.shares.zrok.io\"}",
        "hafefrock",
      ),
    )
    assertEquals(
      "https://hafefrock.shares.zrok.io",
      ZrokUrlParser.extractUrl(
        "{\"msg\":\"access your zrok share at the following endpoints:\\nhafefrock.shares.zrok.io\"}",
        "hafefrock",
      ),
    )
    assertEquals(
      "https://mcp-hafe.share.zrok.io",
      ZrokUrlParser.extractUrl("mcp-hafe.share.zrok.io", "mcp-hafe"),
    )
    // Nama yang hanya bagian dari host lain tidak boleh cocok.
    assertNull(ZrokUrlParser.extractUrl("https://api-v2.zrok.io/health", "zrok"))
    assertNull(ZrokUrlParser.extractUrl("sub.mcp-hafe.share.zrok.io", "mcp-hafe"))
  }

  @Test
  fun `ZrokTunnelProvider isValidName accepts lowercase digits and hyphen only`() {
    assertTrue(ZrokTunnelProvider.isValidName("mcpbase-hafe"))
    assertTrue(ZrokTunnelProvider.isValidName("a1"))
    assertFalse(ZrokTunnelProvider.isValidName(""))
    assertFalse(ZrokTunnelProvider.isValidName("-awal"))
    assertFalse(ZrokTunnelProvider.isValidName("Huruf_Besar"))
    assertFalse(ZrokTunnelProvider.isValidName("a".repeat(64)))
  }

  @Test
  fun `ZrokTunnelProvider reports Error when token or name is missing and starts no process`() =
    runBlocking {
      val provider =
        newProvider(
          InMemoryZrokCredentialStore(),
          ZrokProcessStarter { _, _ -> error("tidak boleh menjalankan proses") },
        )

      provider.start(8765)
      withTimeout(2_000L) { provider.state.first { it is TunnelState.Error } }
      provider.stop()
      assertEquals(TunnelState.Idle, provider.state.value)
    }

  @Test
  fun `ZrokTunnelProvider runs enable create name and share then skips setup on restart`() =
    runBlocking {
      val commands = CopyOnWriteArrayList<List<String>>()
      val starter =
        ZrokProcessStarter { command, _ ->
          commands.add(command)
          when (command[1]) {
            "enable" -> FakeProcess("environment enabled\n", 0, false)
            "create" -> FakeProcess("name created\n", 0, false)
            else -> FakeProcess("starting share\nhttps://mcp-test.share.zrok.io\n", 0, true)
          }
        }
      val credentials = InMemoryZrokCredentialStore(initialToken = "tok-123", initialName = "mcp-test")
      val provider = newProvider(credentials, starter)
      val expectedUrl = TunnelState.Running("https://mcp-test.share.zrok.io")

      provider.start(8765)
      withTimeout(3_000L) { provider.state.first { it == expectedUrl } }

      assertEquals(3, commands.size)
      val bin = commands[0][0]
      assertEquals(listOf(bin, "enable", "tok-123"), commands[0])
      assertEquals(listOf(bin, "create", "name", "-n", "public", "mcp-test"), commands[1])
      assertEquals(
        listOf(
          bin,
          "share",
          "public",
          "--headless",
          "-b",
          "proxy",
          "http://127.0.0.1:8765",
          "-n",
          "public:mcp-test",
        ),
        commands[2],
      )

      provider.stop()
      assertEquals(TunnelState.Idle, provider.state.value)

      provider.start(8765)
      withTimeout(3_000L) { provider.state.first { it == expectedUrl } }
      assertEquals(4, commands.size)
      assertEquals("share", commands[3][1])

      provider.stop()
      assertEquals(TunnelState.Idle, provider.state.value)
    }

  @Test
  fun `ZrokTunnelProvider shows Error without leaking token when enable fails`() = runBlocking {
    val starter =
      ZrokProcessStarter { command, _ ->
        when (command[1]) {
          "enable" -> FakeProcess("invalid token tok-123\n", 1, false)
          else -> error("tidak boleh sampai ke langkah ini")
        }
      }
    val provider =
      newProvider(InMemoryZrokCredentialStore(initialToken = "tok-123", initialName = "mcp-test"), starter)

    provider.start(8765)
    val error = withTimeout(2_000L) { provider.state.first { it is TunnelState.Error } }
    val message = (error as TunnelState.Error).message

    assertTrue(message.contains("zrok2 enable gagal"))
    assertFalse(message.contains("tok-123"))
    provider.stop()
  }
}
