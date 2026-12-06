package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.apps.AndroidExternalStorageBridge
import io.github.hafefrock.mcpbase.apps.AppRegistry
import io.github.hafefrock.mcpbase.apps.AppUsageStat
import io.github.hafefrock.mcpbase.apps.DemoMcpApp
import io.github.hafefrock.mcpbase.apps.DeviceInfoSnapshot
import io.github.hafefrock.mcpbase.apps.DeviceMcpApp
import io.github.hafefrock.mcpbase.apps.DeviceSystemBridge
import io.github.hafefrock.mcpbase.apps.DisplaySettingsResult
import io.github.hafefrock.mcpbase.apps.DisplaySettingsSnapshot
import io.github.hafefrock.mcpbase.apps.FilesMcpApp
import io.github.hafefrock.mcpbase.apps.InstalledAppDetail
import io.github.hafefrock.mcpbase.apps.InstalledAppSummary
import io.github.hafefrock.mcpbase.apps.InstalledAppsBridge
import io.github.hafefrock.mcpbase.apps.InstalledAppsMcpApp
import io.github.hafefrock.mcpbase.apps.JsonFileNotesRepository
import io.github.hafefrock.mcpbase.apps.NotesMcpApp
import io.github.hafefrock.mcpbase.apps.SafFileEntry
import io.github.hafefrock.mcpbase.apps.SafFolderStorage
import io.github.hafefrock.mcpbase.apps.SafOperationResult
import io.github.hafefrock.mcpbase.apps.SafPathValidator
import io.github.hafefrock.mcpbase.apps.ScreenActionResult
import io.github.hafefrock.mcpbase.apps.ScreenControlBridge
import io.github.hafefrock.mcpbase.apps.ScreenDump
import io.github.hafefrock.mcpbase.apps.ScreenMcpApp
import io.github.hafefrock.mcpbase.apps.ScreenNodeInfo
import io.github.hafefrock.mcpbase.apps.ScreenReadResult
import io.github.hafefrock.mcpbase.apps.TermuxBridge
import io.github.hafefrock.mcpbase.apps.TermuxExecutionResult
import io.github.hafefrock.mcpbase.apps.TermuxMcpApp
import io.github.hafefrock.mcpbase.apps.TermuxStatus
import io.github.hafefrock.mcpbase.apps.ToolDispatchErrorCode
import io.github.hafefrock.mcpbase.apps.ToolDispatchResult
import io.github.hafefrock.mcpbase.apps.UsageStatsResult
import io.github.hafefrock.mcpbase.server.ServerStatus
import io.github.hafefrock.mcpbase.service.McpQuickSettingsTileService
import io.github.hafefrock.mcpbase.service.TileVisualState
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BuiltInAppsTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val json = Json { ignoreUnknownKeys = true }

  private class FakeSafFolderStorage(
    private val rootDir: File? = null,
    initialFolderName: String? = null,
  ) : SafFolderStorage {
    private val _selectedFolderName = MutableStateFlow(initialFolderName)
    override val selectedFolderName: StateFlow<String?> = _selectedFolderName

    override fun hasFolder(): Boolean = rootDir != null

    override suspend fun listEntries(relativePath: String): SafOperationResult<List<SafFileEntry>> {
      val root = rootDir ?: return SafOperationResult.Err("Belum ada folder yang dipilih.")
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)
          ?: return SafOperationResult.Err("Path tidak valid: $relativePath")
      val target = segments.fold(root) { acc, seg -> File(acc, seg) }
      if (!target.exists() || !target.isDirectory) {
        return SafOperationResult.Err("Folder tidak ditemukan: $relativePath")
      }
      val entries =
        target
          .listFiles()
          .orEmpty()
          .map {
            SafFileEntry(
              name = it.name,
              isDirectory = it.isDirectory,
              sizeBytes = if (it.isFile) it.length() else 0L,
            )
          }
          .sortedWith(compareByDescending<SafFileEntry> { it.isDirectory }.thenBy { it.name })
      return SafOperationResult.Ok(entries)
    }

    override suspend fun readText(relativePath: String): SafOperationResult<String> {
      val root = rootDir ?: return SafOperationResult.Err("Belum ada folder yang dipilih.")
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)?.takeIf { it.isNotEmpty() }
          ?: return SafOperationResult.Err("Path file tidak valid: $relativePath")
      val target = segments.fold(root) { acc, seg -> File(acc, seg) }
      if (!target.exists() || !target.isFile) {
        return SafOperationResult.Err("File tidak ditemukan: $relativePath")
      }
      return SafOperationResult.Ok(target.readText(Charsets.UTF_8))
    }

    override suspend fun writeText(
      relativePath: String,
      content: String,
      overwrite: Boolean,
    ): SafOperationResult<String> {
      val root = rootDir ?: return SafOperationResult.Err("Belum ada folder yang dipilih.")
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)?.takeIf { it.isNotEmpty() }
          ?: return SafOperationResult.Err("Path file tidak valid: $relativePath")
      val target = segments.fold(root) { acc, seg -> File(acc, seg) }
      if (target.exists() && !overwrite) {
        return SafOperationResult.Err("File sudah ada dan overwrite=false")
      }
      target.parentFile?.mkdirs()
      target.writeText(content, Charsets.UTF_8)
      return SafOperationResult.Ok("Tersimpan: ${segments.joinToString("/")}")
    }
  }

  private class FakeDeviceSystemBridge : DeviceSystemBridge {
    var clipboard: String? = null
    var usageStatsAllowed: Boolean = true
    var writeSettingsAllowed: Boolean = true
    var brightnessPercent: Int = 50
    var autoBrightness: Boolean = false
    var timeoutSeconds: Int = 60

    override suspend fun getDeviceInfo(): DeviceInfoSnapshot {
      return DeviceInfoSnapshot(
        manufacturer = "Google",
        model = "Pixel 9",
        androidRelease = "15",
        sdkInt = 35,
        batteryPercent = 82,
        isCharging = true,
        networkType = "wifi",
      )
    }

    override suspend fun getClipboardText(): String? = clipboard

    override suspend fun setClipboardText(text: String) {
      clipboard = text
    }

    override suspend fun getUsageStats(days: Int): UsageStatsResult {
      if (!usageStatsAllowed) {
        return UsageStatsResult.Err("Izin Statistik Aplikasi belum aktif.")
      }
      return UsageStatsResult.Ok(
        days = days.coerceIn(1, 30),
        apps =
          listOf(
            AppUsageStat(
              packageName = "com.instagram.android",
              appName = "Instagram",
              totalForegroundMinutes = 42,
              lastUsedEpochMs = 1_700_000_000_000L,
            ),
            AppUsageStat(
              packageName = "com.whatsapp",
              appName = "WhatsApp",
              totalForegroundMinutes = 28,
              lastUsedEpochMs = 1_699_999_000_000L,
            ),
          ),
      )
    }

    override suspend fun getDisplaySettings(): DisplaySettingsSnapshot {
      return DisplaySettingsSnapshot(
        canWriteSettings = writeSettingsAllowed,
        brightnessPercent = brightnessPercent,
        autoBrightness = autoBrightness,
        timeoutSeconds = timeoutSeconds,
      )
    }

    override suspend fun setDisplaySettings(
      brightnessPercent: Int?,
      autoBrightness: Boolean?,
      timeoutSeconds: Int?,
    ): DisplaySettingsResult {
      if (!writeSettingsAllowed) {
        return DisplaySettingsResult.Err("Izin Ubah Setelan Layar belum aktif.")
      }
      if (brightnessPercent != null) this.brightnessPercent = brightnessPercent.coerceIn(0, 100)
      if (autoBrightness != null) this.autoBrightness = autoBrightness
      if (timeoutSeconds != null) this.timeoutSeconds = timeoutSeconds.coerceIn(5, 1800)
      return DisplaySettingsResult.Ok(getDisplaySettings())
    }
  }

  private class FakeScreenControlBridge(initialConnected: Boolean = true) : ScreenControlBridge {
    private val _isConnected = MutableStateFlow(initialConnected)
    override val isConnected: StateFlow<Boolean> = _isConnected
    var lastActionLog: String? = null

    fun setConnected(connected: Boolean) {
      _isConnected.value = connected
    }

    override fun isServiceConnected(): Boolean = _isConnected.value

    override suspend fun readScreen(maxNodes: Int): ScreenReadResult {
      if (!_isConnected.value) {
        return ScreenReadResult.Err("Layanan Aksesibilitas belum aktif.")
      }
      return ScreenReadResult.Ok(
        ScreenDump(
          packageName = "com.facebook.katana",
          nodes =
            listOf(
              ScreenNodeInfo(
                index = 0,
                className = "TextView",
                text = "Beranda",
                contentDescription = null,
                viewId = "com.facebook.katana:id/title",
                bounds = listOf(10, 20, 200, 80),
                isClickable = true,
                isEditable = false,
                isScrollable = false,
              ),
              ScreenNodeInfo(
                index = 1,
                className = "EditText",
                text = null,
                contentDescription = "Cari",
                viewId = "com.facebook.katana:id/search_input",
                bounds = listOf(10, 90, 600, 160),
                isClickable = true,
                isEditable = true,
                isScrollable = false,
              ),
            ),
          truncated = false,
        )
      )
    }

    override suspend fun tap(target: String?, x: Float?, y: Float?): ScreenActionResult {
      if (!_isConnected.value) return ScreenActionResult.Err("Layanan Aksesibilitas belum aktif.")
      val msg =
        if (x != null && y != null) {
          "tap:${x.toInt()},${y.toInt()}"
        } else {
          "tap:$target"
        }
      lastActionLog = msg
      return ScreenActionResult.Ok(msg)
    }

    override suspend fun inputText(text: String, target: String?): ScreenActionResult {
      if (!_isConnected.value) return ScreenActionResult.Err("Layanan Aksesibilitas belum aktif.")
      val msg = "input:$text:${target ?: "focus"}"
      lastActionLog = msg
      return ScreenActionResult.Ok(msg)
    }

    override suspend fun scroll(direction: String): ScreenActionResult {
      if (!_isConnected.value) return ScreenActionResult.Err("Layanan Aksesibilitas belum aktif.")
      val msg = "scroll:$direction"
      lastActionLog = msg
      return ScreenActionResult.Ok(msg)
    }

    override suspend fun globalAction(action: String): ScreenActionResult {
      if (!_isConnected.value) return ScreenActionResult.Err("Layanan Aksesibilitas belum aktif.")
      val msg = "global:$action"
      lastActionLog = msg
      return ScreenActionResult.Ok(msg)
    }

    override suspend fun openApp(appQuery: String): ScreenActionResult {
      val msg = "open:$appQuery"
      lastActionLog = msg
      return ScreenActionResult.Ok(msg)
    }
  }

  @Test
  fun safPathValidatorRejectsTraversalAndAbsolutePaths() {
    assertEquals(emptyList<String>(), SafPathValidator.parseRelativeSegments(""))
    assertEquals(emptyList<String>(), SafPathValidator.parseRelativeSegments("/"))
    assertEquals(listOf("docs", "readme.md"), SafPathValidator.parseRelativeSegments("docs/readme.md"))
    assertNull(SafPathValidator.parseRelativeSegments("../secret.txt"))
    assertNull(SafPathValidator.parseRelativeSegments("docs/../secret.txt"))
    assertNull(SafPathValidator.parseRelativeSegments("./file.txt"))
    assertNull(SafPathValidator.parseRelativeSegments("/etc/passwd"))
    assertNull(SafPathValidator.parseRelativeSegments("\\windows\\system32"))
    assertNull(SafPathValidator.parseRelativeSegments("bad\u0000name.txt"))
  }

  @Test
  fun filesAppRequiresFolderBeforeOperations() = runBlocking {
    val filesApp = FilesMcpApp(FakeSafFolderStorage(rootDir = null), initialActive = true)

    val listRes = filesApp.callTool("list", null)
    val readRes = filesApp.callTool("read", buildJsonObject { put("path", "note.txt") })
    val writeRes =
      filesApp.callTool(
        "write",
        buildJsonObject {
          put("path", "note.txt")
          put("content", "hello")
        },
      )

    assertTrue(listRes.isError)
    assertTrue(readRes.isError)
    assertTrue(writeRes.isError)
  }

  @Test
  fun filesAppWriteListReadAndNoOverwrite() = runBlocking {
    val root = tempFolder.newFolder("saf_root")
    val filesApp =
      FilesMcpApp(FakeSafFolderStorage(rootDir = root, initialFolderName = "Documents"), true)

    val writeRes =
      filesApp.callTool(
        "write",
        buildJsonObject {
          put("path", "sub/hello.txt")
          put("content", "Halo McpBase")
        },
      )
    assertFalse(writeRes.isError)

    val noOverwriteRes =
      filesApp.callTool(
        "write",
        buildJsonObject {
          put("path", "sub/hello.txt")
          put("content", "Timpa")
          put("overwrite", false)
        },
      )
    assertTrue(noOverwriteRes.isError)

    val rootListRes = filesApp.callTool("list", null)
    assertFalse(rootListRes.isError)
    val rootEntries =
      json.parseToJsonElement(rootListRes.content.first().text).jsonObject["entries"]!!.jsonArray
    assertEquals(1, rootEntries.size)
    assertEquals("sub", rootEntries[0].jsonObject["name"]?.jsonPrimitive?.content)
    assertEquals(true, rootEntries[0].jsonObject["isDirectory"]?.jsonPrimitive?.boolean)

    val readRes = filesApp.callTool("read", buildJsonObject { put("path", "sub/hello.txt") })
    assertFalse(readRes.isError)
    assertEquals("Halo McpBase", readRes.content.first().text)
  }

  @Test
  fun filesAppUsesAllFilesStorageWhenGrantedAndRejectsTraversal() = runBlocking {
    val extRoot = tempFolder.newFolder("external_root")
    val extBridge =
      AndroidExternalStorageBridge(
        rootDirProvider = { extRoot },
        permissionChecker = { true },
      )
    val filesApp =
      FilesMcpApp(
        storage = FakeSafFolderStorage(rootDir = null),
        initialActive = true,
        externalStorage = extBridge,
      )

    val writeRes =
      filesApp.callTool(
        "write",
        buildJsonObject {
          put("path", "Download/catatan.txt")
          put("content", "Akses semua file berhasil")
        },
      )
    assertFalse(writeRes.isError)

    val listRes =
      filesApp.callTool(
        "list",
        buildJsonObject { put("path", "Download") },
      )
    assertFalse(listRes.isError)
    val listJson = json.parseToJsonElement(listRes.content.first().text).jsonObject
    assertEquals("storage", listJson["scope"]?.jsonPrimitive?.content)
    assertEquals("catatan.txt", listJson["entries"]!!.jsonArray[0].jsonObject["name"]?.jsonPrimitive?.content)

    val readRes =
      filesApp.callTool(
        "read",
        buildJsonObject { put("path", "Download/catatan.txt") },
      )
    assertFalse(readRes.isError)
    assertEquals("Akses semua file berhasil", readRes.content.first().text)

    val traversalRes =
      filesApp.callTool(
        "read",
        buildJsonObject { put("path", "../etc/passwd") },
      )
    assertTrue(traversalRes.isError)
  }

  @Test
  fun deviceAppReturnsInfoClipboardUsageStatsAndDisplaySettings() = runBlocking {
    val bridge = FakeDeviceSystemBridge()
    val deviceApp = DeviceMcpApp(bridge)

    val infoRes = deviceApp.callTool("info", null)
    assertFalse(infoRes.isError)
    val infoObj = json.parseToJsonElement(infoRes.content.first().text).jsonObject
    assertEquals("Pixel 9", infoObj["model"]?.jsonPrimitive?.content)
    assertEquals(82, infoObj["batteryPercent"]?.jsonPrimitive?.int)
    assertEquals("wifi", infoObj["networkType"]?.jsonPrimitive?.content)

    val emptyClip = deviceApp.callTool("clipboard_get", null)
    assertFalse(emptyClip.isError)
    assertTrue(emptyClip.content.first().text.contains("Clipboard kosong"))

    val setMissing = deviceApp.callTool("clipboard_set", buildJsonObject {})
    assertTrue(setMissing.isError)

    val setOk = deviceApp.callTool("clipboard_set", buildJsonObject { put("text", "Token: 123") })
    assertFalse(setOk.isError)

    val getOk = deviceApp.callTool("clipboard_get", null)
    assertFalse(getOk.isError)
    assertEquals("Token: 123", getOk.content.first().text)

    // Usage stats
    val usageOk = deviceApp.callTool("usage_stats", buildJsonObject { put("days", 7) })
    assertFalse(usageOk.isError)
    val usageJson = json.parseToJsonElement(usageOk.content.first().text).jsonObject
    assertEquals(7, usageJson["days"]?.jsonPrimitive?.int)
    assertEquals("Instagram", usageJson["apps"]!!.jsonArray[0].jsonObject["appName"]?.jsonPrimitive?.content)

    bridge.usageStatsAllowed = false
    assertTrue(deviceApp.callTool("usage_stats", null).isError)

    // Display settings get & set
    val settingsGet = deviceApp.callTool("settings_get", null)
    assertFalse(settingsGet.isError)
    assertEquals(50, json.parseToJsonElement(settingsGet.content.first().text).jsonObject["brightnessPercent"]?.jsonPrimitive?.int)

    val emptySet = deviceApp.callTool("settings_set", buildJsonObject {})
    assertTrue(emptySet.isError)

    val settingsSetOk =
      deviceApp.callTool(
        "settings_set",
        buildJsonObject {
          put("brightness_percent", 120) // clamped to 100
          put("auto_brightness", true)
          put("timeout_seconds", 120)
        },
      )
    assertFalse(settingsSetOk.isError)
    val updatedObj = json.parseToJsonElement(settingsSetOk.content.first().text).jsonObject
    assertEquals(100, updatedObj["brightnessPercent"]?.jsonPrimitive?.int)
    assertEquals(true, updatedObj["autoBrightness"]?.jsonPrimitive?.boolean)
    assertEquals(120, updatedObj["timeoutSeconds"]?.jsonPrimitive?.int)

    bridge.writeSettingsAllowed = false
    assertTrue(
      deviceApp.callTool("settings_set", buildJsonObject { put("brightness_percent", 30) }).isError
    )
  }

  @Test
  fun screenAppReadsUiAndExecutesActions() = runBlocking {
    val bridge = FakeScreenControlBridge(initialConnected = false)
    val screenApp = ScreenMcpApp(bridge, initialActive = true)

    assertTrue(screenApp.callTool("read", null).isError)

    bridge.setConnected(true)
    val dumpRes = screenApp.callTool("read", null)
    assertFalse(dumpRes.isError)
    val dumpObj = json.parseToJsonElement(dumpRes.content.first().text).jsonObject
    assertEquals("com.facebook.katana", dumpObj["packageName"]?.jsonPrimitive?.content)
    assertEquals(2, dumpObj["nodes"]!!.jsonArray.size)

    assertTrue(screenApp.callTool("tap", buildJsonObject {}).isError)

    val tapTarget = screenApp.callTool("tap", buildJsonObject { put("target", "Beranda") })
    assertFalse(tapTarget.isError)
    assertEquals("tap:Beranda", bridge.lastActionLog)

    val tapCoords =
      screenApp.callTool(
        "tap",
        buildJsonObject {
          put("x", 150)
          put("y", 400)
        },
      )
    assertFalse(tapCoords.isError)
    assertEquals("tap:150,400", bridge.lastActionLog)

    val inputRes =
      screenApp.callTool(
        "input",
        buildJsonObject {
          put("text", "McpBase")
          put("target", "Cari")
        },
      )
    assertFalse(inputRes.isError)
    assertEquals("input:McpBase:Cari", bridge.lastActionLog)

    val scrollRes = screenApp.callTool("scroll", buildJsonObject { put("direction", "down") })
    assertFalse(scrollRes.isError)
    assertEquals("scroll:down", bridge.lastActionLog)

    val globalRes = screenApp.callTool("global", buildJsonObject { put("action", "back") })
    assertFalse(globalRes.isError)
    assertEquals("global:back", bridge.lastActionLog)

    val openRes = screenApp.callTool("open_app", buildJsonObject { put("app", "Facebook") })
    assertFalse(openRes.isError)
    assertEquals("open:Facebook", bridge.lastActionLog)
  }

  private class FakeTermuxBridge(
    var currentStatus: TermuxStatus =
      TermuxStatus(installed = true, versionName = "0.118.1", permissionGranted = true),
  ) : TermuxBridge {
    var lastCommand: String? = null
    var lastExecutable: String? = null
    var lastArgs: List<String> = emptyList()
    var lastBackground: Boolean = true
    var nextResult: TermuxExecutionResult = TermuxExecutionResult.Ok(exitCode = 0, stdout = "ok\n", stderr = "")

    override fun getStatus(): TermuxStatus = currentStatus

    override suspend fun runCommand(
      command: String?,
      executable: String?,
      args: List<String>,
      workdir: String?,
      background: Boolean,
      timeoutSeconds: Int,
    ): TermuxExecutionResult {
      if (!currentStatus.installed) return TermuxExecutionResult.Err("Termux belum terpasang")
      if (!currentStatus.permissionGranted) return TermuxExecutionResult.Err("Izin Termux belum aktif")
      lastCommand = command
      lastExecutable = executable
      lastArgs = args
      lastBackground = background
      return nextResult
    }
  }

  @Test
  fun termuxAppStatusRunAndListScripts() = runBlocking {
    val bridge = FakeTermuxBridge()
    val termuxApp = TermuxMcpApp(bridge, initialActive = true)

    val statusRes = termuxApp.callTool("status", null)
    assertFalse(statusRes.isError)
    val statusObj = json.parseToJsonElement(statusRes.content.first().text).jsonObject
    assertEquals(true, statusObj["installed"]?.jsonPrimitive?.boolean)
    assertEquals(true, statusObj["permissionGranted"]?.jsonPrimitive?.boolean)

    assertTrue(termuxApp.callTool("run", buildJsonObject {}).isError)

    bridge.nextResult = TermuxExecutionResult.Ok(exitCode = 0, stdout = "Python 3.12.2\n", stderr = "")
    val runCmd = termuxApp.callTool("run", buildJsonObject { put("command", "python3 --version") })
    assertFalse(runCmd.isError)
    assertEquals("python3 --version", bridge.lastCommand)
    val runObj = json.parseToJsonElement(runCmd.content.first().text).jsonObject
    assertEquals(0, runObj["exitCode"]?.jsonPrimitive?.int)
    assertEquals("Python 3.12.2\n", runObj["stdout"]?.jsonPrimitive?.content)

    val runExec =
      termuxApp.callTool(
        "run",
        buildJsonObject {
          put("executable", "/data/data/com.termux/files/usr/bin/git")
          put("args", buildJsonArray { add(JsonPrimitive("status")) })
          put("background", false)
        },
      )
    assertFalse(runExec.isError)
    assertEquals("/data/data/com.termux/files/usr/bin/git", bridge.lastExecutable)
    assertEquals(listOf("status"), bridge.lastArgs)
    assertFalse(bridge.lastBackground)

    bridge.nextResult =
      TermuxExecutionResult.Ok(
        exitCode = 0,
        stdout = "/data/data/com.termux/files/home/.shortcuts/backup.sh\n/data/data/com.termux/files/home/bin/sync.py\n",
        stderr = "",
      )
    val scriptsRes = termuxApp.callTool("list_scripts", null)
    assertFalse(scriptsRes.isError)
    val scriptsObj = json.parseToJsonElement(scriptsRes.content.first().text).jsonObject
    assertEquals(2, scriptsObj["count"]?.jsonPrimitive?.int)

    bridge.currentStatus = TermuxStatus(installed = true, versionName = "0.118.1", permissionGranted = false)
    assertTrue(termuxApp.callTool("run", buildJsonObject { put("command", "ls") }).isError)
  }

  @Test
  fun termuxAppHelperToolsAndValidation() = runBlocking {
    val bridge = FakeTermuxBridge()
    val termuxApp = TermuxMcpApp(bridge, initialActive = true)

    // run_script validation & safe quoting
    assertTrue(
      termuxApp.callTool("run_script", buildJsonObject { put("name", "../evil.sh") }).isError
    )
    assertTrue(
      termuxApp.callTool("run_script", buildJsonObject { put("name", "a.sh;rm -rf") }).isError
    )
    bridge.nextResult = TermuxExecutionResult.Ok(exitCode = 0, stdout = "backed up\n", stderr = "")
    val scriptOk =
      termuxApp.callTool(
        "run_script",
        buildJsonObject {
          put("name", "backup.sh")
          put("args", buildJsonArray { add(JsonPrimitive("my 'arg'")) })
        },
      )
    assertFalse(scriptOk.isError)
    assertTrue(bridge.lastCommand!!.contains("'backup.sh'"))
    assertTrue(bridge.lastCommand!!.contains("'my '\"'\"'arg'\"'\"''"))

    // pkg_list parsing & query filtering
    bridge.nextResult =
      TermuxExecutionResult.Ok(
        exitCode = 0,
        stdout = "ffmpeg\t7.0.1\ngit\t2.45.0\npython\t3.12.2\n",
        stderr = "",
      )
    val pkgListRes = termuxApp.callTool("pkg_list", buildJsonObject { put("query", "py") })
    assertFalse(pkgListRes.isError)
    val pkgObj = json.parseToJsonElement(pkgListRes.content.first().text).jsonObject
    assertEquals(1, pkgObj["count"]?.jsonPrimitive?.int)
    assertEquals(
      "python",
      pkgObj["packages"]!!.jsonArray[0].jsonObject["name"]?.jsonPrimitive?.content,
    )

    // pkg_install validation & execution
    assertTrue(
      termuxApp.callTool("pkg_install", buildJsonObject { put("package", "git && id") }).isError
    )
    bridge.nextResult = TermuxExecutionResult.Ok(exitCode = 0, stdout = "Installed\n", stderr = "")
    val installOk = termuxApp.callTool("pkg_install", buildJsonObject { put("package", "ffmpeg") })
    assertFalse(installOk.isError)
    assertEquals("DEBIAN_FRONTEND=noninteractive pkg install -y 'ffmpeg'", bridge.lastCommand)

    // pkg_upgrade (non-interactive update + upgrade, and update-only)
    bridge.nextResult = TermuxExecutionResult.Ok(exitCode = 0, stdout = "Upgraded\n", stderr = "")
    val upgradeOk = termuxApp.callTool("pkg_upgrade", null)
    assertFalse(upgradeOk.isError)
    assertTrue(bridge.lastCommand!!.contains("--force-confdef"))
    assertTrue(bridge.lastCommand!!.contains("--force-confold"))
    assertTrue(bridge.lastCommand!!.contains("apt-get -y"))

    val updateOnlyOk = termuxApp.callTool("pkg_upgrade", buildJsonObject { put("upgrade", false) })
    assertFalse(updateOnlyOk.isError)
    assertEquals("DEBIAN_FRONTEND=noninteractive pkg update -y", bridge.lastCommand)

    // process_list
    bridge.nextResult =
      TermuxExecutionResult.Ok(
        exitCode = 0,
        stdout = "  1234 00:12 bash /data/data/com.termux/files/usr/bin/bash\n",
        stderr = "",
      )
    val psRes = termuxApp.callTool("process_list", null)
    assertFalse(psRes.isError)
    assertTrue(psRes.content.first().text.contains("bash"))
  }

  @Test
  fun notesAppPersistsUpdatesFiltersAndDeletes() = runBlocking {
    val notesFile = File(tempFolder.newFolder("notes"), "mcp_notes.json")
    val repo1 = JsonFileNotesRepository(notesFile)
    val notesApp1 = NotesMcpApp(repo1)

    val save1 =
      notesApp1.callTool(
        "save",
        buildJsonObject {
          put("title", "Belanja")
          put("content", "Beli kopi dan susu")
        },
      )
    assertFalse(save1.isError)
    val savedObj = json.parseToJsonElement(save1.content.first().text).jsonObject
    val noteId = savedObj["id"]?.jsonPrimitive?.content
    assertNotNull(noteId)
    assertEquals(false, savedObj["done"]?.jsonPrimitive?.boolean)

    notesApp1.callTool(
      "save",
      buildJsonObject {
        put("title", "Rilis aplikasi")
        put("content", "Jalankan unit test")
      },
    )

    // Recreate repository from the same file to verify disk persistence
    val notesApp2 = NotesMcpApp(JsonFileNotesRepository(notesFile))
    val filtered = notesApp2.callTool("list", buildJsonObject { put("query", "kopi") })
    assertFalse(filtered.isError)
    val filteredArr =
      json.parseToJsonElement(filtered.content.first().text).jsonObject["notes"]!!.jsonArray
    assertEquals(1, filteredArr.size)
    assertEquals("Belanja", filteredArr[0].jsonObject["title"]?.jsonPrimitive?.content)

    // Update existing note to done = true
    val updated =
      notesApp2.callTool(
        "save",
        buildJsonObject {
          put("id", noteId!!)
          put("title", "Belanja")
          put("content", "Sudah dibeli")
          put("done", true)
        },
      )
    assertFalse(updated.isError)
    assertEquals(
      true,
      json.parseToJsonElement(updated.content.first().text).jsonObject["done"]?.jsonPrimitive?.boolean,
    )

    val deleteMissing = notesApp2.callTool("delete", buildJsonObject { put("id", "missing-id") })
    assertTrue(deleteMissing.isError)

    val deleteOk = notesApp2.callTool("delete", buildJsonObject { put("id", noteId) })
    assertFalse(deleteOk.isError)

    val listAfterDelete = notesApp2.callTool("list", null)
    val remaining =
      json.parseToJsonElement(listAfterDelete.content.first().text).jsonObject["notes"]!!.jsonArray
    assertEquals(1, remaining.size)
  }

  private class FakeInstalledAppsBridge : InstalledAppsBridge {
    private val details =
      listOf(
        InstalledAppDetail(
          packageName = "com.termux",
          appName = "Termux",
          versionName = "0.118.1",
          versionCode = 118,
          isSystemApp = false,
          hasLauncher = true,
          targetSdk = 28,
          minSdk = 24,
          firstInstallTimeMs = 1_700_000_000_000L,
          lastUpdateTimeMs = 1_700_100_000_000L,
          requestedPermissions =
            listOf(
              "android.permission.INTERNET",
              "android.permission.WAKE_LOCK",
            ),
          grantedPermissions =
            listOf(
              "android.permission.INTERNET",
              "android.permission.WAKE_LOCK",
            ),
        ),
        InstalledAppDetail(
          packageName = "com.whatsapp",
          appName = "WhatsApp",
          versionName = "2.25.1.10",
          versionCode = 250110,
          isSystemApp = false,
          hasLauncher = true,
          targetSdk = 35,
          minSdk = 21,
          firstInstallTimeMs = 1_690_000_000_000L,
          lastUpdateTimeMs = 1_710_000_000_000L,
          requestedPermissions =
            listOf(
              "android.permission.CAMERA",
              "android.permission.INTERNET",
            ),
          grantedPermissions = listOf("android.permission.INTERNET"),
        ),
        InstalledAppDetail(
          packageName = "com.android.camera2",
          appName = "Camera",
          versionName = "2.0",
          versionCode = 200,
          isSystemApp = true,
          hasLauncher = true,
          targetSdk = 35,
          minSdk = 26,
          firstInstallTimeMs = 1_600_000_000_000L,
          lastUpdateTimeMs = 1_600_000_000_000L,
          requestedPermissions = listOf("android.permission.CAMERA"),
          grantedPermissions = listOf("android.permission.CAMERA"),
        ),
      )

    override suspend fun listApps(
      query: String?,
      includeSystem: Boolean,
      limit: Int,
    ): List<InstalledAppSummary> {
      val q = query?.trim()?.takeIf { it.isNotEmpty() }
      return details
        .asSequence()
        .filter { includeSystem || !it.isSystemApp }
        .filter {
          q == null ||
            it.appName.contains(q, ignoreCase = true) ||
            it.packageName.contains(q, ignoreCase = true)
        }
        .sortedBy { it.appName.lowercase() }
        .take(limit.coerceIn(1, 200))
        .map {
          InstalledAppSummary(
            packageName = it.packageName,
            appName = it.appName,
            versionName = it.versionName,
            versionCode = it.versionCode,
            isSystemApp = it.isSystemApp,
            hasLauncher = it.hasLauncher,
          )
        }
        .toList()
    }

    override suspend fun getAppDetail(packageName: String): InstalledAppDetail? {
      return details.firstOrNull { it.packageName == packageName.trim() }
    }

    override suspend fun findAppsWithPermission(
      permission: String,
      includeSystem: Boolean,
      limit: Int,
    ): List<InstalledAppSummary> {
      val target = permission.trim()
      return details
        .asSequence()
        .filter { includeSystem || !it.isSystemApp }
        .filter { detail ->
          detail.requestedPermissions.any { p ->
            p.equals(target, ignoreCase = true) ||
              p.substringAfterLast('.').equals(target, ignoreCase = true) ||
              p.contains(target, ignoreCase = true)
          }
        }
        .sortedBy { it.appName.lowercase() }
        .take(limit.coerceIn(1, 200))
        .map {
          InstalledAppSummary(
            packageName = it.packageName,
            appName = it.appName,
            versionName = it.versionName,
            versionCode = it.versionCode,
            isSystemApp = it.isSystemApp,
            hasLauncher = it.hasLauncher,
          )
        }
        .toList()
    }
  }

  @Test
  fun installedAppsListInfoAndByPermission() = runBlocking {
    val appsApp = InstalledAppsMcpApp(FakeInstalledAppsBridge(), initialActive = true)

    // Default excludes system apps (2 user apps: Termux, WhatsApp)
    val listUserOnly = appsApp.callTool("list", null)
    assertFalse(listUserOnly.isError)
    val userJson = json.parseToJsonElement(listUserOnly.content.first().text).jsonObject
    assertEquals(2, userJson["count"]?.jsonPrimitive?.int)

    // Include system apps + limit
    val listAll =
      appsApp.callTool(
        "list",
        buildJsonObject {
          put("include_system", true)
          put("limit", 2)
        },
      )
    assertFalse(listAll.isError)
    assertEquals(
      2,
      json.parseToJsonElement(listAll.content.first().text).jsonObject["count"]?.jsonPrimitive?.int,
    )

    // Filter by query
    val listQuery = appsApp.callTool("list", buildJsonObject { put("query", "termux") })
    assertFalse(listQuery.isError)
    val queryJson = json.parseToJsonElement(listQuery.content.first().text).jsonObject
    assertEquals(1, queryJson["count"]?.jsonPrimitive?.int)
    assertEquals(
      "com.termux",
      queryJson["apps"]!!.jsonArray[0].jsonObject["packageName"]?.jsonPrimitive?.content,
    )

    // Info missing package_name or unknown package
    assertTrue(appsApp.callTool("info", buildJsonObject {}).isError)
    assertTrue(
      appsApp.callTool("info", buildJsonObject { put("package_name", "com.tidak.ada") }).isError
    )

    // Info valid package
    val infoOk =
      appsApp.callTool("info", buildJsonObject { put("package_name", "com.whatsapp") })
    assertFalse(infoOk.isError)
    val infoObj = json.parseToJsonElement(infoOk.content.first().text).jsonObject
    assertEquals("WhatsApp", infoObj["appName"]?.jsonPrimitive?.content)
    assertEquals(35, infoObj["targetSdk"]?.jsonPrimitive?.int)
    assertEquals(2, infoObj["requestedPermissions"]!!.jsonArray.size)
    assertEquals(1, infoObj["grantedPermissions"]!!.jsonArray.size)

    // by_permission validation & matching
    assertTrue(appsApp.callTool("by_permission", buildJsonObject {}).isError)

    val camUser =
      appsApp.callTool("by_permission", buildJsonObject { put("permission", "CAMERA") })
    assertFalse(camUser.isError)
    val camUserObj = json.parseToJsonElement(camUser.content.first().text).jsonObject
    assertEquals(1, camUserObj["count"]?.jsonPrimitive?.int)
    assertEquals(
      "com.whatsapp",
      camUserObj["apps"]!!.jsonArray[0].jsonObject["packageName"]?.jsonPrimitive?.content,
    )

    val camAll =
      appsApp.callTool(
        "by_permission",
        buildJsonObject {
          put("permission", "CAMERA")
          put("include_system", true)
        },
      )
    assertFalse(camAll.isError)
    assertEquals(
      2,
      json.parseToJsonElement(camAll.content.first().text).jsonObject["count"]?.jsonPrimitive?.int,
    )
  }

  @Test
  fun registryRoutesPrefixedToolsAcrossBuiltInApps() = runBlocking {
    val root = tempFolder.newFolder("registry_saf")
    val notesFile = File(tempFolder.newFolder("registry_notes"), "mcp_notes.json")
    val registry =
      AppRegistry(
        initialApps =
          listOf(
            DemoMcpApp(),
            NotesMcpApp(JsonFileNotesRepository(notesFile)),
            DeviceMcpApp(FakeDeviceSystemBridge()),
            FilesMcpApp(FakeSafFolderStorage(root, "Shared"), initialActive = false),
            ScreenMcpApp(FakeScreenControlBridge(true), initialActive = false),
            TermuxMcpApp(FakeTermuxBridge(), initialActive = false),
            InstalledAppsMcpApp(FakeInstalledAppsBridge(), initialActive = false),
          )
      )

    val initialNames = registry.listActiveTools().map { it.name }.toSet()
    assertTrue("demo_ping" in initialNames)
    assertTrue("notes_save" in initialNames)
    assertTrue("device_info" in initialNames)
    assertTrue("device_usage_stats" in initialNames)
    assertFalse("files_list" in initialNames)
    assertFalse("screen_read" in initialNames)
    assertFalse("termux_run" in initialNames)
    assertFalse("apps_list" in initialNames)

    val inactiveCall = registry.callTool("files_list", null)
    assertEquals(
      ToolDispatchErrorCode.APP_INACTIVE,
      (inactiveCall as ToolDispatchResult.Error).code,
    )

    assertTrue(registry.setAppActive(FilesMcpApp.ID, true))
    assertTrue(registry.setAppActive(ScreenMcpApp.ID, true))
    assertTrue(registry.setAppActive(TermuxMcpApp.ID, true))
    assertTrue(registry.setAppActive(InstalledAppsMcpApp.ID, true))
    val enabledNames = registry.listActiveTools().map { it.name }.toSet()
    assertTrue("files_list" in enabledNames)
    assertTrue("screen_read" in enabledNames)
    assertTrue("termux_run" in enabledNames)
    assertTrue("apps_list" in enabledNames)

    assertTrue(registry.callTool("files_list", null) is ToolDispatchResult.Success)
    assertTrue(registry.callTool("screen_read", null) is ToolDispatchResult.Success)
    assertTrue(registry.callTool("termux_status", null) is ToolDispatchResult.Success)
    assertTrue(registry.callTool("apps_list", null) is ToolDispatchResult.Success)
  }

  @Test
  fun quickSettingsTileStateMapsServerAndTunnelStates() {
    assertEquals(
      TileVisualState.INACTIVE,
      McpQuickSettingsTileService.resolveTileVisualState(ServerStatus.STOPPED, TunnelState.Idle),
    )
    assertEquals(
      TileVisualState.INACTIVE,
      McpQuickSettingsTileService.resolveTileVisualState(ServerStatus.ERROR, TunnelState.Idle),
    )
    assertEquals(
      TileVisualState.STARTING,
      McpQuickSettingsTileService.resolveTileVisualState(ServerStatus.STARTING, TunnelState.Idle),
    )
    assertEquals(
      TileVisualState.ACTIVE_LOCAL,
      McpQuickSettingsTileService.resolveTileVisualState(ServerStatus.RUNNING, TunnelState.Idle),
    )
    assertEquals(
      TileVisualState.ACTIVE_LOCAL,
      McpQuickSettingsTileService.resolveTileVisualState(
        ServerStatus.RUNNING,
        TunnelState.Error("disconnected"),
      ),
    )
    assertEquals(
      TileVisualState.ACTIVE_CONNECTING,
      McpQuickSettingsTileService.resolveTileVisualState(ServerStatus.RUNNING, TunnelState.Starting),
    )
    assertEquals(
      TileVisualState.ACTIVE_CONNECTED,
      McpQuickSettingsTileService.resolveTileVisualState(
        ServerStatus.RUNNING,
        TunnelState.Running("https://abc.lhr.life"),
      ),
    )
  }
}
