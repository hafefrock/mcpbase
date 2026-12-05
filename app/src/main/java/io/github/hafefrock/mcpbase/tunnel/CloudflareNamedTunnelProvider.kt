package io.github.hafefrock.mcpbase.tunnel

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Named tunnel Cloudflare: alamat tetap di domain milik pengguna. Memakai libcloudflared.so yang
 * sama dengan quick tunnel, dijalankan sebagai `tunnel run` dengan token dari dasbor Cloudflare.
 * Token dikirim lewat variabel lingkungan TUNNEL_TOKEN (bukan argumen) agar tidak muncul di daftar
 * proses. Status Running baru dipasang setelah sambungan terdaftar.
 */
class CloudflareNamedTunnelProvider(
  private val settingsStore: NamedTunnelSettingsStore,
  private val binaryPath: () -> String?,
  private val workDir: () -> File?,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val initialBackoffMs: Long = 2_000L,
  private val maxBackoffMs: Long = 30_000L,
) : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Cloudflare Named Tunnel (alamat tetap)"

  private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
  override val state: StateFlow<TunnelState> = _state.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val lock = Any()
  private var supervisorJob: Job? = null
  @Volatile private var activeProcess: Process? = null
  @Volatile private var isRunningRequested: Boolean = false

  override suspend fun start(localPort: Int) {
    stop()
    synchronized(lock) {
      isRunningRequested = true
      _state.value = TunnelState.Starting
      supervisorJob = scope.launch { runLoop() }
    }
  }

  override suspend fun stop() {
    val jobToCancel: Job?
    val processToStop: Process?
    synchronized(lock) {
      isRunningRequested = false
      jobToCancel = supervisorJob
      supervisorJob = null
      processToStop = activeProcess
      activeProcess = null
    }
    processToStop?.destroy()
    jobToCancel?.cancel()
    runCatching { jobToCancel?.join() }
    _state.value = TunnelState.Idle
  }

  private suspend fun CoroutineScope.runLoop() {
    var backoffMs = initialBackoffMs

    while (isActive && isRunningRequested) {
      val settings = settingsStore.settings.value
      val publicUrl = settings.publicUrl
      if (!settings.isComplete || publicUrl == null) {
        isRunningRequested = false
        _state.value = TunnelState.Error(NOT_CONFIGURED_MESSAGE)
        break
      }
      val path = binaryPath()
      if (path == null || !File(path).exists()) {
        isRunningRequested = false
        _state.value = TunnelState.Error(MISSING_BINARY_MESSAGE)
        break
      }

      var process: Process? = null
      var watchdog: Job? = null
      var everRegistered = false
      var fatalMessage: String? = null

      try {
        _state.value = TunnelState.Starting
        val builder = ProcessBuilder(path, "tunnel", "run")
        builder.redirectErrorStream(true)
        builder.environment()["TUNNEL_TOKEN"] = settings.token
        builder.environment()["TUNNEL_TRANSPORT_PROTOCOL"] = "http2"
        workDir()?.let { dir ->
          dir.mkdirs()
          builder.directory(dir)
          builder.environment()["HOME"] = dir.absolutePath
          builder.environment()["TMPDIR"] = dir.absolutePath
        }

        val started = builder.start()
        process = started
        activeProcess = started

        var lastLine = ""

        watchdog = launch {
          delay(START_WAIT_MS)
          if (isRunningRequested && _state.value !is TunnelState.Running) {
            val seen = lastLine.takeLast(160).ifBlank { "(kosong)" }
            _state.value =
              TunnelState.Error(
                "cloudflared berjalan, tetapi tunnel belum siap setelah 60 detik. Keluaran terakhir: $seen"
              )
          }
        }

        val exitCode =
          withContext(ioDispatcher) {
            started.inputStream.bufferedReader().use { reader ->
              while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                lastLine = line

                if (line.contains("token is not valid", ignoreCase = true)) {
                  fatalMessage = INVALID_TOKEN_MESSAGE
                  isRunningRequested = false
                  _state.value = TunnelState.Error(INVALID_TOKEN_MESSAGE)
                  started.destroy()
                  break
                }
                if (CloudflareUrlParser.isUnregistered(line)) {
                  if (isRunningRequested) _state.value = TunnelState.Starting
                }
                if (CloudflareUrlParser.isRegistered(line)) {
                  everRegistered = true
                  if (isRunningRequested) {
                    val current = _state.value
                    if (current !is TunnelState.Running || current.publicUrl != publicUrl) {
                      _state.value = TunnelState.Running(publicUrl)
                    }
                  }
                }
              }
            }
            started.waitFor()
          }

        if (fatalMessage == null && isActive && isRunningRequested) {
          _state.value = TunnelState.Error("cloudflared berhenti (kode $exitCode), mencoba ulang…")
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        if (isActive && isRunningRequested) {
          _state.value =
            TunnelState.Error("Gagal menjalankan cloudflared: ${t.message ?: t.javaClass.simpleName}")
        }
      } finally {
        watchdog?.cancel()
        activeProcess = null
        process?.destroy()
      }

      if (!isActive || !isRunningRequested) break

      if (everRegistered) backoffMs = initialBackoffMs
      delay(backoffMs)
      backoffMs = (backoffMs * 2).coerceAtMost(maxBackoffMs)
    }
  }

  companion object {
    const val ID = "cloudflare_named"
    private const val START_WAIT_MS = 60_000L
    private const val NOT_CONFIGURED_MESSAGE =
      "Token dan alamat domain belum diisi. Buka Pengaturan, bagian Tunnel, lalu isi Token dan domain."
    private const val MISSING_BINARY_MESSAGE =
      "Program cloudflared tidak ditemukan di APK ini. Pasang APK dari build GitHub terbaru."
    private const val INVALID_TOKEN_MESSAGE =
      "Token tunnel tidak valid. Salin ulang token dari dasbor Cloudflare."
  }
}
