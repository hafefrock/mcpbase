package io.github.hafefrock.mcpbase.apps

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class TermuxStatus(
  val installed: Boolean,
  val versionName: String?,
  val permissionGranted: Boolean,
)

sealed class TermuxExecutionResult {
  data class Ok(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val launchedInForeground: Boolean = false,
  ) : TermuxExecutionResult()

  data class Err(
    val message: String,
    val exitCode: Int? = null,
    val errCode: Int? = null,
  ) : TermuxExecutionResult()
}

interface TermuxBridge {
  fun getStatus(): TermuxStatus

  suspend fun runCommand(
    command: String? = null,
    executable: String? = null,
    args: List<String> = emptyList(),
    workdir: String? = null,
    background: Boolean = true,
    timeoutSeconds: Int = 30,
  ): TermuxExecutionResult
}

data class TermuxRawResult(
  val exitCode: Int,
  val stdout: String,
  val stderr: String,
  val errCode: Int,
  val errMsg: String?,
)

class TermuxResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (intent == null) return
    val executionId = intent.getIntExtra(EXTRA_EXECUTION_ID, -1)
    if (executionId < 0) return
    val deferred = pendingResults.remove(executionId) ?: return
    val resultBundle = intent.getBundleExtra(EXTRA_RESULT_BUNDLE)
    val raw =
      if (resultBundle == null) {
        TermuxRawResult(
          exitCode = -1,
          stdout = "",
          stderr = "",
          errCode = -1,
          errMsg = "Bundle hasil dari Termux kosong.",
        )
      } else {
        TermuxRawResult(
          exitCode = resultBundle.getInt("exitCode", -1),
          stdout = resultBundle.getString("stdout").orEmpty(),
          stderr = resultBundle.getString("stderr").orEmpty(),
          errCode = resultBundle.getInt("err", 0),
          errMsg = resultBundle.getString("errmsg"),
        )
      }
    deferred.complete(raw)
  }

  companion object {
    const val EXTRA_EXECUTION_ID = "mcpbase_termux_execution_id"
    private const val EXTRA_RESULT_BUNDLE = "result"
    private val nextId = AtomicInteger(1000)
    private val pendingResults = ConcurrentHashMap<Int, CompletableDeferred<TermuxRawResult>>()

    fun allocateExecution(): Pair<Int, CompletableDeferred<TermuxRawResult>> {
      val id = nextId.getAndIncrement()
      val deferred = CompletableDeferred<TermuxRawResult>()
      pendingResults[id] = deferred
      return id to deferred
    }

    fun cancelExecution(id: Int) {
      pendingResults.remove(id)?.cancel()
    }
  }
}

class AndroidTermuxBridge(
  context: Context,
) : TermuxBridge {
  private val appContext = context.applicationContext

  override fun getStatus(): TermuxStatus {
    val pm = appContext.packageManager
    val pkgInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(TERMUX_PACKAGE, PackageManager.PackageInfoFlags.of(0L))
        } else {
          @Suppress("DEPRECATION")
          pm.getPackageInfo(TERMUX_PACKAGE, 0)
        }
      }.getOrNull()

    val granted =
      ContextCompat.checkSelfPermission(appContext, PERMISSION_RUN_COMMAND) ==
        PackageManager.PERMISSION_GRANTED

    return TermuxStatus(
      installed = pkgInfo != null,
      versionName = pkgInfo?.versionName,
      permissionGranted = granted,
    )
  }

  override suspend fun runCommand(
    command: String?,
    executable: String?,
    args: List<String>,
    workdir: String?,
    background: Boolean,
    timeoutSeconds: Int,
  ): TermuxExecutionResult =
    withContext(Dispatchers.IO) {
      val status = getStatus()
      if (!status.installed) {
        return@withContext TermuxExecutionResult.Err(NOT_INSTALLED_MESSAGE)
      }
      if (!status.permissionGranted) {
        return@withContext TermuxExecutionResult.Err(PERMISSION_DENIED_MESSAGE)
      }

      val (cmdPath, cmdArgs) =
        when {
          !executable.isNullOrBlank() -> executable.trim() to args
          !command.isNullOrBlank() -> TERMUX_BASH_PATH to listOf("-lc", command)
          else ->
            return@withContext TermuxExecutionResult.Err(
              "Berikan parameter 'command' atau 'executable'."
            )
        }

      val safeTimeout = timeoutSeconds.coerceIn(1, 300)
      val (executionId, deferred) =
        if (background) {
          TermuxResultReceiver.allocateExecution()
        } else {
          -1 to null
        }

      try {
        val serviceIntent =
          Intent(ACTION_RUN_COMMAND).apply {
            setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
            putExtra(EXTRA_COMMAND_PATH, cmdPath)
            putExtra(EXTRA_ARGUMENTS, cmdArgs.toTypedArray())
            putExtra(EXTRA_WORKDIR, workdir?.trim()?.takeIf { it.isNotEmpty() } ?: TERMUX_HOME_DIR)
            putExtra(EXTRA_BACKGROUND, background)
            if (!background) {
              putExtra(EXTRA_SESSION_ACTION, "0")
            }
            if (deferred != null) {
              val resultIntent =
                Intent(appContext, TermuxResultReceiver::class.java).apply {
                  action = "io.github.hafefrock.mcpbase.TERMUX_RESULT.$executionId"
                  putExtra(TermuxResultReceiver.EXTRA_EXECUTION_ID, executionId)
                }
              val pendingIntent =
                PendingIntent.getBroadcast(
                  appContext,
                  executionId,
                  resultIntent,
                  PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
              putExtra(EXTRA_PENDING_INTENT, pendingIntent)
            }
          }

        val startError =
          runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              appContext.startForegroundService(serviceIntent)
            } else {
              appContext.startService(serviceIntent)
            }
          }.exceptionOrNull()

        if (startError != null) {
          return@withContext TermuxExecutionResult.Err(
            "Gagal menjalankan layanan Termux: ${startError.message ?: startError.javaClass.simpleName}"
          )
        }

        if (!background || deferred == null) {
          return@withContext TermuxExecutionResult.Ok(
            exitCode = 0,
            stdout = "Perintah dijalankan di sesi terminal Termux.",
            stderr = "",
            launchedInForeground = true,
          )
        }

        val raw =
          withTimeoutOrNull(safeTimeout * 1_000L) { deferred.await() }
            ?: return@withContext TermuxExecutionResult.Err(
              "Timeout (${safeTimeout}d) menunggu output dari Termux. Pastikan 'allow-external-apps = true' sudah ada di ~/.termux/termux.properties."
            )

        if (raw.errCode > 0 || !raw.errMsg.isNullOrBlank()) {
          val detail = raw.errMsg ?: "Perintah ditolak oleh Termux"
          return@withContext TermuxExecutionResult.Err(
            message =
              "Termux menolak perintah (kode ${raw.errCode}): $detail. Pastikan 'allow-external-apps = true' aktif di ~/.termux/termux.properties.",
            errCode = raw.errCode,
          )
        }

        TermuxExecutionResult.Ok(
          exitCode = raw.exitCode,
          stdout = raw.stdout,
          stderr = raw.stderr,
        )
      } finally {
        if (executionId >= 0) {
          TermuxResultReceiver.cancelExecution(executionId)
        }
      }
    }

  companion object {
    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
    const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
    const val TERMUX_BASH_PATH = "/data/data/com.termux/files/usr/bin/bash"
    const val TERMUX_HOME_DIR = "/data/data/com.termux/files/home"
    const val NOT_INSTALLED_MESSAGE =
      "Aplikasi Termux (com.termux) belum terpasang di perangkat ini."
    const val PERMISSION_DENIED_MESSAGE =
      "Izin Termux (RUN_COMMAND) belum aktif. Buka Pengaturan → Akses sistem → Izin Termux untuk mengaktifkannya."
  }
}
