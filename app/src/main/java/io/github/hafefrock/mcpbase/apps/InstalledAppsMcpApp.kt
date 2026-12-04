package io.github.hafefrock.mcpbase.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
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

data class InstalledAppSummary(
  val packageName: String,
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val isSystemApp: Boolean,
  val hasLauncher: Boolean,
)

data class InstalledAppDetail(
  val packageName: String,
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val isSystemApp: Boolean,
  val hasLauncher: Boolean,
  val targetSdk: Int,
  val minSdk: Int,
  val firstInstallTimeMs: Long,
  val lastUpdateTimeMs: Long,
  val requestedPermissions: List<String>,
  val grantedPermissions: List<String>,
)

interface InstalledAppsBridge {
  suspend fun listApps(
    query: String? = null,
    includeSystem: Boolean = false,
    limit: Int = 50,
  ): List<InstalledAppSummary>

  suspend fun getAppDetail(packageName: String): InstalledAppDetail?

  suspend fun findAppsWithPermission(
    permission: String,
    includeSystem: Boolean = false,
    limit: Int = 50,
  ): List<InstalledAppSummary>
}

class AndroidInstalledAppsBridge(
  context: Context,
) : InstalledAppsBridge {
  private val appContext = context.applicationContext

  override suspend fun listApps(
    query: String?,
    includeSystem: Boolean,
    limit: Int,
  ): List<InstalledAppSummary> =
    withContext(Dispatchers.IO) {
      val pm = appContext.packageManager
      val launchablePackages = queryLaunchablePackages(pm)
      val packages = getInstalledPackagesCompat(pm, 0)
      val q = query?.trim()?.takeIf { it.isNotEmpty() }
      val safeLimit = limit.coerceIn(1, 200)

      packages
        .asSequence()
        .mapNotNull { pkg ->
          val appInfo = pkg.applicationInfo ?: return@mapNotNull null
          val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
          if (!includeSystem && isSystem) return@mapNotNull null
          val label = pm.getApplicationLabel(appInfo).toString()
          val pkgName = pkg.packageName
          if (q != null &&
            !label.contains(q, ignoreCase = true) &&
            !pkgName.contains(q, ignoreCase = true)
          ) {
            return@mapNotNull null
          }
          InstalledAppSummary(
            packageName = pkgName,
            appName = label,
            versionName = pkg.versionName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(pkg),
            isSystemApp = isSystem,
            hasLauncher = pkgName in launchablePackages,
          )
        }
        .sortedBy { it.appName.lowercase() }
        .take(safeLimit)
        .toList()
    }

  override suspend fun getAppDetail(packageName: String): InstalledAppDetail? =
    withContext(Dispatchers.IO) {
      val pm = appContext.packageManager
      val pkg = getPackageInfoCompat(pm, packageName.trim(), PackageManager.GET_PERMISSIONS)
        ?: return@withContext null
      val appInfo = pkg.applicationInfo ?: return@withContext null
      val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
      val hasLauncher = pm.getLaunchIntentForPackage(pkg.packageName) != null

      val reqPerms = pkg.requestedPermissions?.toList().orEmpty()
      val permFlags = pkg.requestedPermissionsFlags
      val grantedPerms =
        if (permFlags != null) {
          reqPerms.filterIndexed { idx, _ ->
            idx < permFlags.size && (permFlags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
          }
        } else {
          emptyList()
        }

      InstalledAppDetail(
        packageName = pkg.packageName,
        appName = pm.getApplicationLabel(appInfo).toString(),
        versionName = pkg.versionName.orEmpty(),
        versionCode = PackageInfoCompat.getLongVersionCode(pkg),
        isSystemApp = isSystem,
        hasLauncher = hasLauncher,
        targetSdk = appInfo.targetSdkVersion,
        minSdk = appInfo.minSdkVersion,
        firstInstallTimeMs = pkg.firstInstallTime,
        lastUpdateTimeMs = pkg.lastUpdateTime,
        requestedPermissions = reqPerms.sorted(),
        grantedPermissions = grantedPerms.sorted(),
      )
    }

  override suspend fun findAppsWithPermission(
    permission: String,
    includeSystem: Boolean,
    limit: Int,
  ): List<InstalledAppSummary> =
    withContext(Dispatchers.IO) {
      val pm = appContext.packageManager
      val launchablePackages = queryLaunchablePackages(pm)
      val packages = getInstalledPackagesCompat(pm, PackageManager.GET_PERMISSIONS)
      val target = permission.trim()
      val safeLimit = limit.coerceIn(1, 200)

      packages
        .asSequence()
        .mapNotNull { pkg ->
          val appInfo = pkg.applicationInfo ?: return@mapNotNull null
          val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
          if (!includeSystem && isSystem) return@mapNotNull null
          val perms = pkg.requestedPermissions ?: return@mapNotNull null
          val matches =
            perms.any { p ->
              p.equals(target, ignoreCase = true) ||
                p.substringAfterLast('.').equals(target, ignoreCase = true) ||
                p.contains(target, ignoreCase = true)
            }
          if (!matches) return@mapNotNull null
          InstalledAppSummary(
            packageName = pkg.packageName,
            appName = pm.getApplicationLabel(appInfo).toString(),
            versionName = pkg.versionName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(pkg),
            isSystemApp = isSystem,
            hasLauncher = pkg.packageName in launchablePackages,
          )
        }
        .sortedBy { it.appName.lowercase() }
        .take(safeLimit)
        .toList()
    }

  private fun queryLaunchablePackages(pm: PackageManager): Set<String> {
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val infos =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
      }
    return infos.mapNotNull { it.activityInfo?.packageName }.toSet()
  }

  private fun getInstalledPackagesCompat(pm: PackageManager, flags: Int): List<PackageInfo> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
      @Suppress("DEPRECATION")
      pm.getInstalledPackages(flags)
    }
  }

  private fun getPackageInfoCompat(
    pm: PackageManager,
    packageName: String,
    flags: Int,
  ): PackageInfo? {
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(packageName, flags)
      }
    }.getOrNull()
  }
}

class InstalledAppsMcpApp(
  private val bridge: InstalledAppsBridge,
  initialActive: Boolean = true,
) : McpApp {
  override val id: String = ID
  override val name: String = "Inspektor Aplikasi"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "list",
        description =
          "Lists installed Android apps with app name, package name, and version, optionally filtered by query.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("query") {
                put("type", "string")
                put("description", "Optional filter matching app name or package name.")
              }
              putJsonObject("include_system") {
                put("type", "boolean")
                put("description", "Whether to include pre-installed system apps (default false).")
              }
              putJsonObject("limit") {
                put("type", "integer")
                put("description", "Maximum number of apps to return (1..200, default 50).")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "info",
        description =
          "Returns detailed metadata for a specific installed app (version, SDK levels, install/update timestamps, requested and granted permissions).",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("package_name") {
                put("type", "string")
                put("description", "Android package name (e.g. 'com.whatsapp', 'com.termux').")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("package_name")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "by_permission",
        description =
          "Finds installed apps that declare a given Android permission (e.g. 'CAMERA', 'RECORD_AUDIO', 'ACCESS_FINE_LOCATION').",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("permission") {
                put("type", "string")
                put("description", "Permission name or suffix to search for.")
              }
              putJsonObject("include_system") {
                put("type", "boolean")
                put("description", "Whether to include pre-installed system apps (default false).")
              }
              putJsonObject("limit") {
                put("type", "integer")
                put("description", "Maximum number of apps to return (1..200, default 50).")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("permission")) })
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "list" -> handleList(arguments)
      "info" -> handleInfo(arguments)
      "by_permission" -> handleByPermission(arguments)
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private suspend fun handleList(arguments: JsonObject?): McpToolResult {
    val query = (arguments?.get("query") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val includeSystem = (arguments?.get("include_system") as? JsonPrimitive)?.booleanOrNull ?: false
    val limit = (arguments?.get("limit") as? JsonPrimitive)?.intOrNull ?: 50
    val apps = bridge.listApps(query = query, includeSystem = includeSystem, limit = limit)
    return McpToolResult(listOf(McpToolContent(text = summaryListToJson(apps))))
  }

  private suspend fun handleInfo(arguments: JsonObject?): McpToolResult {
    val pkg =
      (arguments?.get("package_name") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    if (pkg.isNullOrEmpty()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'package_name'.")),
        isError = true,
      )
    }
    val detail =
      bridge.getAppDetail(pkg)
        ?: return McpToolResult(
          listOf(
            McpToolContent(
              text = "Paket '$pkg' tidak ditemukan. Gunakan apps_list untuk mencari nama paket yang benar."
            )
          ),
          isError = true,
        )

    val payload =
      buildJsonObject {
        put("packageName", detail.packageName)
        put("appName", detail.appName)
        put("versionName", detail.versionName)
        put("versionCode", detail.versionCode)
        put("isSystemApp", detail.isSystemApp)
        put("hasLauncher", detail.hasLauncher)
        put("targetSdk", detail.targetSdk)
        put("minSdk", detail.minSdk)
        put("firstInstallTimeMs", detail.firstInstallTimeMs)
        put("lastUpdateTimeMs", detail.lastUpdateTimeMs)
        put(
          "requestedPermissions",
          buildJsonArray {
            for (perm in detail.requestedPermissions) add(JsonPrimitive(perm))
          },
        )
        put(
          "grantedPermissions",
          buildJsonArray {
            for (perm in detail.grantedPermissions) add(JsonPrimitive(perm))
          },
        )
      }.toString()
    return McpToolResult(listOf(McpToolContent(text = payload)))
  }

  private suspend fun handleByPermission(arguments: JsonObject?): McpToolResult {
    val permission =
      (arguments?.get("permission") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    if (permission.isNullOrEmpty()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Missing required string parameter 'permission'.")),
        isError = true,
      )
    }
    val includeSystem = (arguments["include_system"] as? JsonPrimitive)?.booleanOrNull ?: false
    val limit = (arguments["limit"] as? JsonPrimitive)?.intOrNull ?: 50
    val apps =
      bridge.findAppsWithPermission(
        permission = permission,
        includeSystem = includeSystem,
        limit = limit,
      )
    return McpToolResult(listOf(McpToolContent(text = summaryListToJson(apps))))
  }

  private fun summaryListToJson(apps: List<InstalledAppSummary>): String {
    return buildJsonObject {
      put("count", apps.size)
      put(
        "apps",
        buildJsonArray {
          for (app in apps) {
            add(
              buildJsonObject {
                put("appName", app.appName)
                put("packageName", app.packageName)
                put("versionName", app.versionName)
                put("versionCode", app.versionCode)
                put("isSystemApp", app.isSystemApp)
                put("hasLauncher", app.hasLauncher)
              }
            )
          }
        },
      )
    }.toString()
  }

  companion object {
    const val ID = "apps"
  }
}
