package io.github.hafefrock.mcpbase.tunnel

import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.connection.channel.forwarded.RemotePortForwarder
import net.schmizz.sshj.connection.channel.forwarded.SocketForwardingConnectListener
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.method.AuthNone

object LhrLifeUrlParser {
  private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[A-Za-z]""")
  private val LHR_LIFE_URL_REGEX =
    Regex("""https://[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.lhr\.life""")

  // Cadangan untuk tampilan terminal localhost.run yang menulis nama host tanpa "https://".
  private val LHR_LIFE_HOST_REGEX =
    Regex(
      """(?<![A-Za-z0-9.:/-])[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.lhr\.life(?![A-Za-z0-9-]|\.[A-Za-z0-9])"""
    )

  fun stripAnsi(text: String): String = ANSI_ESCAPE_REGEX.replace(text, "")

  fun extractUrl(bannerText: String): String? {
    if (bannerText.isBlank()) return null
    val cleaned = stripAnsi(bannerText)
    LHR_LIFE_URL_REGEX.findAll(cleaned).lastOrNull()?.value?.let { return it }
    return LHR_LIFE_HOST_REGEX.findAll(cleaned).lastOrNull()?.value?.let { "https://$it" }
  }
}

class SshHostKeyMismatchException(
  message: String = HOST_KEY_MISMATCH_MESSAGE,
) : RuntimeException(message) {
  companion object {
    const val HOST_KEY_MISMATCH_MESSAGE =
      "Kunci server localhost.run berubah. Koneksi ditolak demi keamanan."
  }
}

class TofuHostKeyVerifier(
  private val prefsStore: TunnelPreferencesStore,
) : HostKeyVerifier {
  private val mismatchDetected = AtomicBoolean(false)

  fun hasMismatch(): Boolean = mismatchDetected.get()

  fun resetMismatchFlag() {
    mismatchDetected.set(false)
  }

  override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
    val hostPortKey = "$hostname:$port"
    val fingerprint = computeSha256Fingerprint(key)
    return runBlocking {
      val stored = prefsStore.getSshHostKeyFingerprint(hostPortKey)
      if (stored == null) {
        prefsStore.setSshHostKeyFingerprint(hostPortKey, fingerprint)
        true
      } else {
        val matches =
          MessageDigest.isEqual(
            stored.toByteArray(Charsets.UTF_8),
            fingerprint.toByteArray(Charsets.UTF_8),
          )
        if (!matches) {
          mismatchDetected.set(true)
        }
        matches
      }
    }
  }

  override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()

  companion object {
    fun computeSha256Fingerprint(key: PublicKey): String {
      val rawBytes =
        try {
          Buffer.PlainBuffer().putPublicKey(key).compactData
        } catch (_: Throwable) {
          key.encoded ?: key.toString().toByteArray(Charsets.UTF_8)
        }
      val digest = MessageDigest.getInstance("SHA-256").digest(rawBytes)
      val encoded = Base64.getEncoder().withoutPadding().encodeToString(digest)
      return "SHA256:$encoded"
    }
  }
}

interface SshSessionHandle {
  suspend fun awaitDisconnect()

  fun close()
}

interface SshTunnelConnector {
  suspend fun connectAndForward(
    localPort: Int,
    onBannerText: (String) -> Unit,
  ): SshSessionHandle
}

class SshjLocalhostRunConnector(
  private val prefsStore: TunnelPreferencesStore,
  private val host: String = LOCALHOST_RUN_HOST,
  private val sshPort: Int = DEFAULT_SSH_PORT,
  private val username: String = DEFAULT_USER,
  private val remotePort: Int = DEFAULT_REMOTE_PORT,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SshTunnelConnector {

  override suspend fun connectAndForward(
    localPort: Int,
    onBannerText: (String) -> Unit,
  ): SshSessionHandle =
    withContext(ioDispatcher) {
      val verifier = TofuHostKeyVerifier(prefsStore)
      val client = SSHClient(DefaultConfig())
      client.connectTimeout = 15_000
      client.timeout = 15_000
      client.addHostKeyVerifier(verifier)

      val readerScope = CoroutineScope(SupervisorJob() + ioDispatcher)
      var session: Session? = null

      try {
        step("terhubung ke server") { client.connect(host, sshPort) }
        step("autentikasi") { authenticateNokey(client) }

        client.userAuth.banner?.takeIf { it.isNotBlank() }?.let(onBannerText)

        client.connection.keepAlive.keepAliveInterval = 15

        val openedSession = step("membuka sesi") { client.startSession() }
        session = openedSession

        // Seperti OpenSSH: port forward diminta bersamaan dengan sesi terminal (PTY) dan shell.
        // localhost.run tidak membalas permintaan sesi dengan cara yang ditunggu sshj (galat
        // "Timeout expired" pada tahap terminal dan shell), padahal port forward berhasil. Jadi
        // permintaan sesi dikirim tanpa menunggu balasan, dan keluaran sesi langsung dibaca.
        val bindStatus = AtomicReference("belum dikirim")
        val bindJob =
          readerScope.async {
            bindStatus.set("menunggu balasan server")
            try {
              val forward =
                step("meminta port forward") {
                  client.remotePortForwarder.bind(
                    RemotePortForwarder.Forward("localhost", remotePort),
                    SocketForwardingConnectListener(InetSocketAddress("127.0.0.1", localPort)),
                  )
                }
              bindStatus.set("berhasil")
              forward
            } catch (t: Throwable) {
              bindStatus.set("gagal: ${t.message}")
              throw t
            }
          }

        val closed = AtomicBoolean(false)
        readerScope.launch { readStreamText(openedSession.inputStream, closed, onBannerText) }

        readerScope.launch { runCatching { openedSession.allocateDefaultPTY() } }
        delay(300)
        readerScope.launch { runCatching { openedSession.startShell() } }

        try {
          bindJob.await()
        } catch (t: Throwable) {
          throw java.io.IOException("${t.message} [port forward: ${bindStatus.get()}]", t)
        }

        object : SshSessionHandle {
          override suspend fun awaitDisconnect() {
            withContext(ioDispatcher) {
              try {
                client.transport.join()
              } catch (_: Throwable) {
                // Transport terminated or disconnected
              }
            }
          }

          override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { openedSession.close() }
            runCatching { client.disconnect() }
            runCatching { client.close() }
            readerScope.cancel()
          }
        }
      } catch (t: Throwable) {
        readerScope.cancel()
        runCatching { session?.close() }
        runCatching { client.disconnect() }
        runCatching { client.close() }
        if (verifier.hasMismatch()) {
          throw SshHostKeyMismatchException()
        }
        throw t
      }
    }

  // Menandai tahap yang gagal supaya pesan galat di notifikasi jelas.
  private inline fun <T> step(name: String, block: () -> T): T =
    try {
      block()
    } catch (e: SshHostKeyMismatchException) {
      throw e
    } catch (t: Throwable) {
      throw java.io.IOException("Gagal pada tahap $name: ${t.message ?: t.javaClass.simpleName}", t)
    }

  private fun authenticateNokey(client: SSHClient) {
    try {
      client.auth(username, AuthNone())
    } catch (_: UserAuthException) {
      client.authPassword(username, "")
    }
  }

  // Keluaran terminal dibaca per potongan (bukan per baris) karena layar terminal tidak selalu
  // memakai baris baru. Jendela bergulir 4000 karakter terakhir dikirim ke pembaca URL.
  private fun readStreamText(
    stream: java.io.InputStream,
    closed: AtomicBoolean,
    onBannerText: (String) -> Unit,
  ) {
    try {
      val reader = InputStreamReader(stream, Charsets.UTF_8)
      val buffer = CharArray(2048)
      val window = StringBuilder()
      while (!closed.get()) {
        val count = reader.read(buffer)
        if (count < 0) break
        window.append(buffer, 0, count)
        if (window.length > 4_000) window.delete(0, window.length - 4_000)
        onBannerText(window.toString())
      }
    } catch (_: Throwable) {
      // Stream closed during disconnect
    }
  }

  companion object {
    const val LOCALHOST_RUN_HOST = "localhost.run"
    const val DEFAULT_SSH_PORT = 22
    const val DEFAULT_USER = "nokey"
    const val DEFAULT_REMOTE_PORT = 80
  }
}

class SshTunnelProvider(
  private val connector: SshTunnelConnector,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val initialBackoffMs: Long = 1_000L,
  private val maxBackoffMs: Long = 30_000L,
  private val delayFn: suspend (Long) -> Unit = { delay(it) },
) : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "SSH (localhost.run)"

  private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
  override val state: StateFlow<TunnelState> = _state.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val lock = Any()
  private var supervisorJob: Job? = null
  @Volatile private var activeHandle: SshSessionHandle? = null
  @Volatile private var isRunningRequested: Boolean = false

  override suspend fun start(localPort: Int) {
    stop()
    val job: Job
    synchronized(lock) {
      isRunningRequested = true
      _state.value = TunnelState.Starting
      job =
        scope.launch {
          runReconnectLoop(localPort)
        }
      supervisorJob = job
    }
  }

  override suspend fun stop() {
    val jobToCancel: Job?
    val handleToClose: SshSessionHandle?
    synchronized(lock) {
      isRunningRequested = false
      jobToCancel = supervisorJob
      supervisorJob = null
      handleToClose = activeHandle
      activeHandle = null
    }
    handleToClose?.close()
    jobToCancel?.cancel()
    runCatching { jobToCancel?.join() }
    _state.value = TunnelState.Idle
  }

  private suspend fun CoroutineScope.runReconnectLoop(localPort: Int) {
    var currentBackoffMs = initialBackoffMs

    while (isActive && isRunningRequested) {
      var sessionHandle: SshSessionHandle? = null
      var receivedUrlThisAttempt = false
      var lastOutputTail = ""
      var watchdog: Job? = null

      try {
        _state.value = TunnelState.Starting
        sessionHandle =
          connector.connectAndForward(localPort) { bannerText ->
            if (!isRunningRequested) return@connectAndForward
            lastOutputTail = bannerText.takeLast(240)
            val extracted = LhrLifeUrlParser.extractUrl(bannerText)
            if (extracted != null) {
              receivedUrlThisAttempt = true
              currentBackoffMs = initialBackoffMs
              val current = _state.value
              if (current !is TunnelState.Running || current.publicUrl != extracted) {
                _state.value = TunnelState.Running(extracted)
              }
            }
          }
        activeHandle = sessionHandle
        watchdog = launch {
          delay(URL_WAIT_MS)
          if (!receivedUrlThisAttempt && isRunningRequested) {
            val seen = LhrLifeUrlParser.stripAnsi(lastOutputTail).trim().takeLast(120)
            _state.value =
              TunnelState.Error(
                "Terhubung, tetapi URL belum muncul setelah 40 detik. Keluaran server: " +
                  seen.ifBlank { "(kosong)" }
              )
          }
        }
        sessionHandle.awaitDisconnect()

        if (isActive && isRunningRequested) {
          _state.value = TunnelState.Error("Koneksi SSH terputus, mencoba ulang…")
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        if (hasHostKeyMismatch(t)) {
          isRunningRequested = false
          _state.value = TunnelState.Error(SshHostKeyMismatchException.HOST_KEY_MISMATCH_MESSAGE)
          break
        }
        if (isActive && isRunningRequested) {
          val reason = t.message?.takeIf { it.isNotBlank() } ?: "Gagal terhubung ke localhost.run"
          _state.value = TunnelState.Error(reason)
        }
      } finally {
        watchdog?.cancel()
        activeHandle = null
        sessionHandle?.close()
      }

      if (!isActive || !isRunningRequested) break

      val waitMs = if (receivedUrlThisAttempt) initialBackoffMs else currentBackoffMs
      delayFn(waitMs)
      currentBackoffMs =
        if (receivedUrlThisAttempt) {
          initialBackoffMs
        } else {
          (currentBackoffMs * 2).coerceAtMost(maxBackoffMs)
        }
    }
  }

  private fun hasHostKeyMismatch(t: Throwable): Boolean {
    var cur: Throwable? = t
    while (cur != null) {
      if (cur is SshHostKeyMismatchException) return true
      cur = cur.cause
    }
    return false
  }

  companion object {
    const val ID = "ssh_localhost_run"
    private const val URL_WAIT_MS = 40_000L
  }
}
