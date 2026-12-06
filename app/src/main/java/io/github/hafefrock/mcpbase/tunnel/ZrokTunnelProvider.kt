package io.github.hafefrock.mcpbase.tunnel

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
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

/** Memulai proses zrok2. Dipisah supaya bisa diganti di tes. */
fun interface ZrokProcessStarter {
  fun start(command: List<String>, workDir: File): Process
}

object DefaultZrokProcessStarter : ZrokProcessStarter {
  override fun start(command: List<String>, workDir: File): Process {
    workDir.mkdirs()
    val builder = ProcessBuilder(command)
    builder.redirectErrorStream(true)
    builder.directory(workDir)
    // zrok2 menyimpan lingkungannya di ~/.zrok2, jadi HOME harus menunjuk ke folder aplikasi.
    builder.environment()["HOME"] = workDir.absolutePath
    builder.environment()["TMPDIR"] = workDir.absolutePath
    return builder.start()
  }
}

object ZrokUrlParser {
  private val ANSI_REGEX = Regex("\u001B\\[[0-9;]*[A-Za-z]")

  fun stripAnsi(text: String): String = ANSI_REGEX.replace(text, "")

  /**
   * Mengambil URL publik yang diawali nama reserved, misalnya https://nama.share.zrok.io. zrok2 v2
   * mencetak endpoint tanpa awalan https://, jadi awalan itu opsional dan hasilnya selalu
   * dinormalkan menjadi https://host. Tanpa awalan, nama harus berdiri sendiri (bukan bagian dari
   * host lain) atau langsung mengikuti urutan \n literal pada baris log JSON.
   */
  fun extractUrl(text: String, name: String): String? {
    val regex =
      Regex(
        "(?:https://|(?<=\\\\n)|(?<![A-Za-z0-9./-]))" +
          Regex.escape(name) +
          "\\.[A-Za-z0-9.-]*[A-Za-z0-9]",
        RegexOption.IGNORE_CASE,
      )
    val match = regex.findAll(stripAnsi(text)).map { it.value }.lastOrNull() ?: return null
    val host = if (match.startsWith("https://", ignoreCase = true)) match.substring(8) else match
    return "https://$host"
  }
}

/**
 * Menjalankan zrok2 (libzrok2.so di nativeLibraryDir) dengan nama reserved supaya alamat publik
 * tetap. Pertama kali: `enable <token>` lalu `create name -n public <nama>`. Setelah itu hanya
 * `share public`, dengan watchdog dan backoff seperti CloudflareTunnelProvider.
 */
class ZrokTunnelProvider(
  private val credentials: ZrokCredentialStore,
  private val binaryPath: () -> String?,
  private val workDir: () -> File,
  private val processStarter: ZrokProcessStarter = DefaultZrokProcessStarter,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val initialBackoffMs: Long = 2_000L,
  private val maxBackoffMs: Long = 30_000L,
  private val setupTimeoutMs: Long = 60_000L,
  private val startWaitMs: Long = 60_000L,
) : TunnelProvider {
  override val id: String = ID
  override val displayName: String = "Zrok Tunnel"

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
      supervisorJob = scope.launch { runLoop(localPort) }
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

  private suspend fun CoroutineScope.runLoop(localPort: Int) {
    var backoffMs = initialBackoffMs

    while (isActive && isRunningRequested) {
      val path = binaryPath()
      if (path == null || !File(path).exists()) {
        _state.value = TunnelState.Error(MISSING_BINARY_MESSAGE)
        break
      }

      val token = credentials.getToken()
      val name = credentials.getName()
      if (token.isNullOrBlank() || name.isNullOrBlank()) {
        _state.value = TunnelState.Error(MISSING_CREDENTIALS_MESSAGE)
        break
      }
      if (!isValidName(name)) {
        _state.value = TunnelState.Error(INVALID_NAME_MESSAGE)
        break
      }

      val dir = workDir()
      _state.value = TunnelState.Starting

      val setupError =
        try {
          ensureSetup(path, dir, token, name)
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          "Gagal menyiapkan zrok2: ${t.message ?: t.javaClass.simpleName}"
        }
      if (setupError != null) {
        // Kegagalan penyiapan (token salah, tidak ada internet) tidak diulang otomatis.
        if (isActive && isRunningRequested) _state.value = TunnelState.Error(setupError)
        break
      }

      var process: Process? = null
      var watchdog: Job? = null
      var everRunning = false

      try {
        val command =
          listOf(
            path,
            "share",
            "public",
            "--headless",
            "-b",
            "proxy",
            "http://127.0.0.1:$localPort",
            "-n",
            "public:$name",
          )
        val started = processStarter.start(command, dir)
        process = started
        activeProcess = started

        var lastLine = ""

        watchdog = launch {
          delay(startWaitMs)
          if (isRunningRequested && _state.value !is TunnelState.Running) {
            val seen = redact(lastLine, token).takeLast(160).ifBlank { "(kosong)" }
            _state.value =
              TunnelState.Error(
                "zrok2 berjalan, tetapi tunnel belum siap setelah 60 detik. Keluaran terakhir: $seen"
              )
          }
        }

        val exitCode =
          withContext(ioDispatcher) {
            started.inputStream.bufferedReader().use { reader ->
              while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                lastLine = ZrokUrlParser.stripAnsi(line)

                val url = ZrokUrlParser.extractUrl(line, name)
                if (url != null && isRunningRequested) {
                  everRunning = true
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
          _state.value = TunnelState.Error("zrok2 berhenti (kode $exitCode), mencoba ulang…")
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        if (isActive && isRunningRequested) {
          _state.value =
            TunnelState.Error("Gagal menjalankan zrok2: ${t.message ?: t.javaClass.simpleName}")
        }
      } finally {
        watchdog?.cancel()
        activeProcess = null
        process?.destroy()
      }

      if (!isActive || !isRunningRequested) break

      if (everRunning) backoffMs = initialBackoffMs
      delay(backoffMs)
      backoffMs = (backoffMs * 2).coerceAtMost(maxBackoffMs)
    }
  }

  /** Mengembalikan pesan galat, atau null jika semua langkah penyiapan sudah beres. */
  private suspend fun CoroutineScope.ensureSetup(
    path: String,
    dir: File,
    token: String,
    name: String,
  ): String? {
    val fingerprint = fingerprintOf(token)
    var setup = credentials.getSetupState()

    if (setup.tokenFingerprint != fingerprint) {
      // Token baru: buang lingkungan lama supaya `enable` tidak menolak.
      File(dir, ".zrok2").deleteRecursively()
      val result = runCommand(listOf(path, "enable", token), dir)
      if (result.exitCode != 0) return failure("zrok2 enable", result, token)
      setup = ZrokSetupState(fingerprint, emptySet())
      credentials.setSetupState(setup)
    }

    if (name !in setup.createdNames) {
      val result = runCommand(listOf(path, "create", "name", "-n", "public", name), dir)
      val alreadyExists =
        result.exitCode != 0 && result.output.contains("exist", ignoreCase = true)
      if (result.exitCode != 0 && !alreadyExists) return failure("zrok2 create name", result, token)
      credentials.setSetupState(setup.copy(createdNames = setup.createdNames + name))
    }
    return null
  }

  private class CommandResult(val exitCode: Int, val output: String, val timedOut: Boolean)

  private suspend fun CoroutineScope.runCommand(command: List<String>, dir: File): CommandResult {
    val process = processStarter.start(command, dir)
    activeProcess = process
    val timedOut = AtomicBoolean(false)
    val timer = launch {
      delay(setupTimeoutMs)
      timedOut.set(true)
      process.destroy()
    }
    try {
      return withContext(ioDispatcher) {
        val text = process.inputStream.bufferedReader().use { it.readText() }
        CommandResult(process.waitFor(), text, timedOut.get())
      }
    } finally {
      timer.cancel()
      activeProcess = null
      process.destroy()
    }
  }

  private fun failure(label: String, result: CommandResult, token: String): String {
    if (result.timedOut) {
      return "$label tidak selesai dalam 60 detik. Periksa koneksi internet."
    }
    val last =
      redact(ZrokUrlParser.stripAnsi(result.output), token)
        .lines()
        .lastOrNull { it.isNotBlank() }
        ?.takeLast(160)
        ?: "(kosong)"
    return "$label gagal (kode ${result.exitCode}). Keluaran terakhir: $last"
  }

  private fun redact(text: String, token: String): String = text.replace(token, "***")

  private fun fingerprintOf(token: String): String =
    MessageDigest.getInstance("SHA-256")
      .digest(token.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
      .take(16)

  companion object {
    const val ID = "zrok"
    const val BINARY_NAME = "libzrok2.so"
    private val NAME_REGEX = Regex("^[a-z0-9][a-z0-9-]{0,62}$")
    private const val MISSING_BINARY_MESSAGE =
      "Program zrok2 tidak ditemukan di APK ini. Pasang APK dari build GitHub terbaru."
    private const val MISSING_CREDENTIALS_MESSAGE =
      "Isi token akun zrok dan nama reserved di Pengaturan terlebih dahulu."
    private const val INVALID_NAME_MESSAGE =
      "Nama zrok hanya boleh huruf kecil, angka, dan tanda hubung."

    fun isValidName(name: String): Boolean = NAME_REGEX.matches(name)
  }
}
