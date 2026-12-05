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

object CloudflareUrlParser {
  private val URL_REGEX = Regex("""https://[a-z0-9-]+\.trycloudflare\.com""")
  private const val API_URL = "https://api.trycloudflare.com"

  // Alamat api.trycloudflare.com muncul di log galat dan bukan alamat tunnel kita.
  fun extractUrl(text: String): String? =
    URL_REGEX.findAll(text).map { it.value }.lastOrNull { it != API_URL }

  fun isRegistered(line: String): Boolean = line.contains("Registered tunnel connection")

  fun isUnregistered(line: String): Boolean = line.contains("Unregistered tunnel connection")
}

/**
 * Menjalankan program cloudflared (quick tunnel) yang dibundel di APK sebagai libcloudflared.so.
 * Alamat baru dianggap siap (Running) hanya setelah cloudflared menulis "Registered tunnel
 * connection"; membuka alamat sebelum itu menghasilkan Error 1033 dari Cloudflare.
 */
class CloudflareTunnelProvider(
  private val binaryPath: (() -> String?)? = null,
  private val workDir: (() -> File?)? = null,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val initialBackoffMs: Long = 2_000L,
  private val maxBackoffMs: Long = 30_000L,
) : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Cloudflare Tunnel"

  private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
  override val state: StateFlow<TunnelState> = _state.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val lock = Any()
  private var supervisorJob: Job? = null
  @Volatile private var activeProcess: Process? = null
  @Volatile private var isRunningRequested: Boolean = false

  override suspend fun start(localPort: Int) {
    val pathProvider = binaryPath ?: throw NotImplementedError(NOT_CONFIGURED_MESSAGE)
    stop()
    synchronized(lock) {
      isRunningRequested = true
      _state.value = TunnelState.Starting
      supervisorJob = scope.launch { runLoop(localPort, pathProvider) }
    }
  }

  override suspend fun stop() {
    if (binaryPath == null) throw NotImplementedError(NOT_CONFIGURED_MESSAGE)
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

  private suspend fun CoroutineScope.runLoop(localPort: Int, pathProvider: () -> String?) {
    var backoffMs = initialBackoffMs

    while (isActive && isRunningRequested) {
      val path = pathProvider()
      if (path == null || !File(path).exists()) {
        _state.value = TunnelState.Error(MISSING_BINARY_MESSAGE)
        break
      }

      var process: Process? = null
      var watchdog: Job? = null
      var everRegistered = false

      try {
        _state.value = TunnelState.Starting
        val builder =
          ProcessBuilder(
            path,
            "tunnel",
            "--protocol",
            "http2",
            "--url",
            "http://127.0.0.1:$localPort",
          )
        builder.redirectErrorStream(true)
        workDir?.invoke()?.let { dir ->
          dir.mkdirs()
          builder.directory(dir)
          builder.environment()["HOME"] = dir.absolutePath
          builder.environment()["TMPDIR"] = dir.absolutePath
        }

        val started = builder.start()
        process = started
        activeProcess = started

        var publicUrl: String? = null
        var registered = false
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

                CloudflareUrlParser.extractUrl(line)?.let { publicUrl = it }
                if (CloudflareUrlParser.isUnregistered(line)) {
                  registered = false
                  if (isRunningRequested) _state.value = TunnelState.Starting
                }
                if (CloudflareUrlParser.isRegistered(line)) {
                  registered = true
                  everRegistered = true
                }

                val url = publicUrl
                if (registered && url != null && isRunningRequested) {
                  val current = _state.value
                  if (current !is TunnelState.Running || current.publicUrl != url) {
                    _state.value = TunnelState.Running(url)
                  }
                }
              }
            }
            started.waitFor()
          }

        if (isActive && isRunningRequested) {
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
    const val ID = "cloudflare"
    const val BINARY_NAME = "libcloudflared.so"
    private const val START_WAIT_MS = 60_000L
    private const val NOT_CONFIGURED_MESSAGE =
      "Penyedia Cloudflare belum dikonfigurasi (jalur program cloudflared tidak diberikan)."
    private const val MISSING_BINARY_MESSAGE =
      "Program cloudflared tidak ditemukan di APK ini. Pasang APK dari build GitHub terbaru."
  }
}
