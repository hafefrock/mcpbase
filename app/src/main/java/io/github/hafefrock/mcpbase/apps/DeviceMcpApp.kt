package io.github.hafefrock.mcpbase.apps

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class DeviceInfoSnapshot(
  val manufacturer: String,
  val model: String,
  val androidRelease: String,
  val sdkInt: Int,
  val batteryPercent: Int,
  val isCharging: Boolean,
  val networkType: String,
)

data class AppUsageStat(
  val packageName: String,
  val appName: String,
  val totalForegroundMinutes: Long,
  val lastUsedEpochMs: Long,
)

sealed class UsageStatsResult {
  data class Ok(val days: Int, val apps: List<AppUsageStat>) : UsageStatsResult()

  data class Err(val message: String) : UsageStatsResult()
}

data class DisplaySettingsSnapshot(
  val canWriteSettings: Boolean,
  val brightnessPercent: Int,
  val autoBrightness: Boolean,
  val timeoutSeconds: Int,
)

sealed class DisplaySettingsResult {
  data class Ok(val snapshot: DisplaySettingsSnapshot) : DisplaySettingsResult()

  data class Err(val message: String) : DisplaySettingsResult()
}

interface DeviceSystemBridge {
  suspend fun getDeviceInfo(): DeviceInfoSnapshot

  suspend fun getClipboardText(): String?

  suspend fun setClipboardText(text: String)

  suspend fun getUsageStats(days: Int = 1): UsageStatsResult

  suspend fun getDisplaySettings(): DisplaySettingsSnapshot

  suspend fun setDisplaySettings(
    brightnessPercent: Int? = null,
    autoBrightness: Boolean? = null,
    timeoutSeconds: Int? = null,
  ): DisplaySettingsResult
}

class AndroidDeviceSystemBridge(
  context: Context,
) : DeviceSystemBridge {
  private val appContext = context.applicationContext

  fun hasUsageStatsAccess(): Boolean {
    val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
    val mode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          appContext.packageName,
        )
      } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          appContext.packageName,
        )
      }
    return mode == AppOpsManager.MODE_ALLOWED
  }

  fun hasWriteSettingsAccess(): Boolean = Settings.System.canWrite(appContext)

  override suspend fun getDeviceInfo(): DeviceInfoSnapshot =
    withContext(Dispatchers.IO) {
      val batteryIntent =
        appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
      val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
      val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
      val batteryPct =
        if (level >= 0 && scale > 0) {
          (level * 100) / scale
        } else {
          val bm = appContext.getSystemService(BatteryManager::class.java)
          bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        }
      val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
      val isCharging =
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
          status == BatteryManager.BATTERY_STATUS_FULL

      val cm = appContext.getSystemService(ConnectivityManager::class.java)
      val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
      val networkType =
        when {
          caps == null -> "none"
          caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
          caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
          caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
          caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
          else -> "other"
        }

      DeviceInfoSnapshot(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        androidRelease = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        batteryPercent = batteryPct,
        isCharging = isCharging,
        networkType = networkType,
      )
    }

  override suspend fun getClipboardText(): String? =
    withContext(Dispatchers.Main) {
      val clipboard = appContext.getSystemService(ClipboardManager::class.java)
      val clip = clipboard?.primaryClip
      if (clip != null && clip.itemCount > 0) {
        clip.getItemAt(0).coerceToText(appContext)?.toString()
      } else {
        null
      }
    }

  override suspend fun setClipboardText(text: String) {
    withContext(Dispatchers.Main) {
      val clipboard = appContext.getSystemService(ClipboardManager::class.java)
      clipboard?.setPrimaryClip(ClipData.newPlainText("MCP Clipboard", text))
    }
  }

  override suspend fun getUsageStats(days: Int): UsageStatsResult =
    withContext(Dispatchers.IO) {
      if (!hasUsageStatsAccess()) {
        return@withContext UsageStatsResult.Err(
          "Izin Statistik Aplikasi belum aktif. Buka Pengaturan → Akses sistem → Statistik aplikasi untuk mengaktifkannya."
        )
      }
      val safeDays = days.coerceIn(1, 30)
      val usm =
        appContext.getSystemService(UsageStatsManager::class.java)
          ?: return@withContext UsageStatsResult.Err("UsageStatsManager tidak tersedia.")
      val endMs = System.currentTimeMillis()
      val startMs = endMs - safeDays * 86_400_000L
      val statsMap = usm.queryAndAggregateUsageStats(startMs, endMs)
      val pm = appContext.packageManager

      val items =
        statsMap.values
          .filter { it.totalTimeInForeground >= 60_000L }
          .sortedByDescending { it.totalTimeInForeground }
          .take(25)
          .map { stat ->
            val label =
              runCatching {
                val appInfo = pm.getApplicationInfo(stat.packageName, 0)
                pm.getApplicationLabel(appInfo).toString()
              }.getOrDefault(stat.packageName)
            AppUsageStat(
              packageName = stat.packageName,
              appName = label,
              totalForegroundMinutes = stat.totalTimeInForeground / 60_000L,
              lastUsedEpochMs = stat.lastTimeUsed,
            )
          }

      UsageStatsResult.Ok(days = safeDays, apps = items)
    }

  override suspend fun getDisplaySettings(): DisplaySettingsSnapshot =
    withContext(Dispatchers.IO) {
      val resolver = appContext.contentResolver
      val rawBrightness =
        Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128).coerceIn(0, 255)
      val mode =
        Settings.System.getInt(
          resolver,
          Settings.System.SCREEN_BRIGHTNESS_MODE,
          Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        )
      val timeoutMs = Settings.System.getInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)

      DisplaySettingsSnapshot(
        canWriteSettings = hasWriteSettingsAccess(),
        brightnessPercent = ((rawBrightness * 100.0) / 255.0).roundToInt().coerceIn(0, 100),
        autoBrightness = mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
        timeoutSeconds = (timeoutMs / 1000).coerceAtLeast(1),
      )
    }

  override suspend fun setDisplaySettings(
    brightnessPercent: Int?,
    autoBrightness: Boolean?,
    timeoutSeconds: Int?,
  ): DisplaySettingsResult =
    withContext(Dispatchers.IO) {
      if (!hasWriteSettingsAccess()) {
        return@withContext DisplaySettingsResult.Err(
          "Izin Ubah Setelan Layar belum aktif. Buka Pengaturan → Akses sistem → Ubah setelan layar untuk mengaktifkannya."
        )
      }
      val resolver = appContext.contentResolver
      if (autoBrightness != null) {
        val mode =
          if (autoBrightness) {
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
          } else {
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
          }
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
      }
      if (brightnessPercent != null) {
        val clampedPct = brightnessPercent.coerceIn(0, 100)
        val raw = ((clampedPct * 255.0) / 100.0).roundToInt().coerceIn(0, 255)
        if (autoBrightness == null) {
          Settings.System.putInt(
            resolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
          )
        }
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, raw)
      }
      if (timeoutSeconds != null) {
        val clampedSec = timeoutSeconds.coerceIn(5, 1800)
        Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, clampedSec * 1000)
      }
      DisplaySettingsResult.Ok(getDisplaySettings())
    }
}

class DeviceMcpApp(
  private val bridge: DeviceSystemBridge,
  initialActive: Boolean = true,
) : McpApp {
  override val id: String = ID
  override val name: String = "Perangkat"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "info",
        description = "Returns Android device model, OS version, battery level, and active network.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "clipboard_get",
        description = "Reads current plain text from the Android clipboard if accessible.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "clipboard_set",
        description = "Writes plain text to the Android clipboard.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("text") {
                put("type", "string")
                put("description", "Text to place on the clipboard.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("text")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "usage_stats",
        description = "Lists top Android app foreground usage time (screen time) over the past N days.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("days") {
                put("type", "integer")
                put("description", "Number of days to inspect (1..30, default 1).")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "settings_get",
        description = "Reads current screen brightness, auto-brightness mode, and screen timeout.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "settings_set",
        description =
          "Updates screen brightness (0..100%), auto-brightness mode, or screen timeout in seconds.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("brightness_percent") {
                put("type", "integer")
                put("description", "Optional screen brightness percentage (0..100).")
              }
              putJsonObject("auto_brightness") {
                put("type", "boolean")
                put("description", "Optional adaptive brightness toggle.")
              }
              putJsonObject("timeout_seconds") {
                put("type", "integer")
                put("description", "Optional screen-off timeout in seconds (5..1800).")
              }
            }
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "info" -> {
        val info = bridge.getDeviceInfo()
        val payload =
          buildJsonObject {
            put("manufacturer", info.manufacturer)
            put("model", info.model)
            put("androidRelease", info.androidRelease)
            put("sdkInt", info.sdkInt)
            put("batteryPercent", info.batteryPercent)
            put("isCharging", info.isCharging)
            put("networkType", info.networkType)
          }.toString()
        McpToolResult(listOf(McpToolContent(text = payload)))
      }
      "clipboard_get" -> {
        val text = bridge.getClipboardText()
        if (text == null) {
          McpToolResult(
            listOf(
              McpToolContent(
                text = "Clipboard kosong atau akses latar belakang dibatasi oleh Android."
              )
            )
          )
        } else {
          McpToolResult(listOf(McpToolContent(text = text)))
        }
      }
      "clipboard_set" -> {
        val textArg = (arguments?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (textArg == null) {
          McpToolResult(
            listOf(McpToolContent(text = "Missing required string parameter 'text'.")),
            isError = true,
          )
        } else {
          bridge.setClipboardText(textArg)
          McpToolResult(
            listOf(McpToolContent(text = "Clipboard diperbarui (${textArg.length} karakter)."))
          )
        }
      }
      "usage_stats" -> {
        val days = (arguments?.get("days") as? JsonPrimitive)?.intOrNull ?: 1
        when (val res = bridge.getUsageStats(days)) {
          is UsageStatsResult.Ok -> {
            val payload =
              buildJsonObject {
                put("days", res.days)
                put(
                  "apps",
                  buildJsonArray {
                    for (app in res.apps) {
                      add(
                        buildJsonObject {
                          put("packageName", app.packageName)
                          put("appName", app.appName)
                          put("foregroundMinutes", app.totalForegroundMinutes)
                          put("lastUsedEpochMs", app.lastUsedEpochMs)
                        }
                      )
                    }
                  },
                )
              }.toString()
            McpToolResult(listOf(McpToolContent(text = payload)))
          }
          is UsageStatsResult.Err ->
            McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
        }
      }
      "settings_get" -> {
        val snap = bridge.getDisplaySettings()
        McpToolResult(listOf(McpToolContent(text = displaySnapshotJson(snap).toString())))
      }
      "settings_set" -> {
        val brightness = (arguments?.get("brightness_percent") as? JsonPrimitive)?.intOrNull
        val auto = (arguments?.get("auto_brightness") as? JsonPrimitive)?.booleanOrNull
        val timeout = (arguments?.get("timeout_seconds") as? JsonPrimitive)?.intOrNull
        if (brightness == null && auto == null && timeout == null) {
          return McpToolResult(
            listOf(
              McpToolContent(
                text = "Berikan minimal satu parameter: 'brightness_percent', 'auto_brightness', atau 'timeout_seconds'."
              )
            ),
            isError = true,
          )
        }
        when (val res = bridge.setDisplaySettings(brightness, auto, timeout)) {
          is DisplaySettingsResult.Ok ->
            McpToolResult(listOf(McpToolContent(text = displaySnapshotJson(res.snapshot).toString())))
          is DisplaySettingsResult.Err ->
            McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
        }
      }
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private fun displaySnapshotJson(snap: DisplaySettingsSnapshot): JsonObject = buildJsonObject {
    put("canWriteSettings", snap.canWriteSettings)
    put("brightnessPercent", snap.brightnessPercent)
    put("autoBrightness", snap.autoBrightness)
    put("timeoutSeconds", snap.timeoutSeconds)
  }

  companion object {
    const val ID = "device"
  }
}
