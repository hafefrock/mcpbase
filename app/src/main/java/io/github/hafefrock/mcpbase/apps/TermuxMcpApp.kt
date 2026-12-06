package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class TermuxMcpApp(
  private val bridge: TermuxBridge,
  initialActive: Boolean = false,
) : McpApp {
  override val id: String = ID
  override val name: String = "Termux"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "status",
        description =
          "Checks whether Termux (com.termux) is installed and the RUN_COMMAND permission is granted.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "run",
        description =
          "Executes a shell command or script inside Termux and returns stdout, stderr, and exitCode.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("command") {
                put("type", "string")
                put(
                  "description",
                  "Shell command to run via Termux bash -lc (e.g. 'python3 --version' or 'ls -la').",
                )
              }
              putJsonObject("executable") {
                put("type", "string")
                put(
                  "description",
                  "Optional absolute executable path inside Termux instead of bash -lc.",
                )
              }
              putJsonObject("args") {
                put("type", "array")
                putJsonObject("items") { put("type", "string") }
                put("description", "Optional arguments list when using 'executable'.")
              }
              putJsonObject("workdir") {
                put("type", "string")
                put("description", "Optional working directory (default Termux home).")
              }
              putJsonObject("background") {
                put("type", "boolean")
                put(
                  "description",
                  "Run in background and capture stdout/stderr (default true), or false to open Termux terminal.",
                )
              }
              putJsonObject("timeout_seconds") {
                put("type", "integer")
                put("description", "Timeout in seconds while waiting for output (1..120, default 30).")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "list_scripts",
        description =
          "Lists user scripts inside Termux ~/.shortcuts, ~/.termux/tasker, and ~/bin folders.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "run_script",
        description =
          "Runs a named script located in Termux ~/.shortcuts, ~/.termux/tasker, or ~/bin without guessing full paths.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("name") {
                put("type", "string")
                put("description", "Script file name or relative path (e.g. 'backup.sh').")
              }
              putJsonObject("args") {
                put("type", "array")
                putJsonObject("items") { put("type", "string") }
                put("description", "Optional arguments passed to the script.")
              }
              putJsonObject("background") {
                put("type", "boolean")
                put("description", "Run in background (default true) or open Termux terminal.")
              }
              putJsonObject("timeout_seconds") {
                put("type", "integer")
                put("description", "Timeout in seconds (1..120, default 30).")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("name")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "pkg_list",
        description = "Lists installed Termux packages, optionally filtered by package name query.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("query") {
                put("type", "string")
                put("description", "Optional case-insensitive filter on package name.")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "pkg_install",
        description = "Installs a package in Termux via 'pkg install -y <package>'.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("package") {
                put("type", "string")
                put("description", "Package name to install (e.g. 'python', 'ffmpeg', 'git').")
              }
              putJsonObject("timeout_seconds") {
                put("type", "integer")
                put("description", "Timeout in seconds (1..300, default 90).")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("package")) })
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "pkg_upgrade",
        description =
          "Runs non-interactive Termux package update and upgrade without blocking on dpkg config prompts.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("upgrade") {
                put("type", "boolean")
                put(
                  "description",
                  "When true (default), runs update and upgrade; when false, runs update only.",
                )
              }
              putJsonObject("background") {
                put("type", "boolean")
                put("description", "Run in background (default true) or open Termux terminal.")
              }
              putJsonObject("timeout_seconds") {
                put("type", "integer")
                put("description", "Timeout in seconds (1..300, default 180).")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "process_list",
        description = "Lists currently running processes inside the Termux environment.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
            put("additionalProperties", false)
          },
      ),
    )

  override fun toolTimeoutMs(toolName: String, arguments: JsonObject?): Long? {
    val defaultSeconds =
      when (toolName) {
        "run", "run_script" -> 30
        "pkg_install" -> 90
        "pkg_upgrade" -> 180
        else -> return null
      }
    val requestedSeconds =
      (arguments?.get("timeout_seconds") as? JsonPrimitive)?.intOrNull ?: defaultSeconds
    // Keep the registry deadline just beyond the Termux bridge's own bounded wait.
    return requestedSeconds.coerceIn(1, 300).toLong() * 1_000L + 2_000L
  }

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "status" -> handleStatus()
      "run" -> handleRun(arguments)
      "list_scripts" -> handleListScripts()
      "run_script" -> handleRunScript(arguments)
      "pkg_list" -> handlePkgList(arguments)
      "pkg_install" -> handlePkgInstall(arguments)
      "pkg_upgrade" -> handlePkgUpgrade(arguments)
      "process_list" -> handleProcessList()
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private fun handleStatus(): McpToolResult {
    val status = bridge.getStatus()
    val payload =
      buildJsonObject {
        put("packageName", AndroidTermuxBridge.TERMUX_PACKAGE)
        put("installed", status.installed)
        status.versionName?.let { put("versionName", it) }
        put("permissionGranted", status.permissionGranted)
        put("requiresProperty", "allow-external-apps = true in ~/.termux/termux.properties")
      }.toString()
    return McpToolResult(listOf(McpToolContent(text = payload)))
  }

  private suspend fun handleRun(arguments: JsonObject?): McpToolResult {
    val command = (arguments?.get("command") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val executable =
      (arguments?.get("executable") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (command.isNullOrBlank() && executable.isNullOrBlank()) {
      return McpToolResult(
        listOf(McpToolContent(text = "Berikan parameter 'command' atau 'executable'.")),
        isError = true,
      )
    }
    val args = extractStringList(arguments["args"])
    val workdir = (arguments["workdir"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val background = (arguments["background"] as? JsonPrimitive)?.booleanOrNull ?: true
    val timeout = (arguments["timeout_seconds"] as? JsonPrimitive)?.intOrNull ?: 30

    return toExecutionToolResult(
      bridge.runCommand(
        command = command,
        executable = executable,
        args = args,
        workdir = workdir,
        background = background,
        timeoutSeconds = timeout,
      )
    )
  }

  private suspend fun handleListScripts(): McpToolResult {
    val scriptDiscoveryCmd =
      "for d in \"\$HOME/.shortcuts\" \"\$HOME/.termux/tasker\" \"\$HOME/bin\"; do [ -d \"\$d\" ] && find \"\$d\" -maxdepth 2 -type f 2>/dev/null; done | sort"
    return when (
      val res =
        bridge.runCommand(
          command = scriptDiscoveryCmd,
          background = true,
          timeoutSeconds = 10,
        )
    ) {
      is TermuxExecutionResult.Ok -> {
        val scripts =
          res.stdout
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val payload =
          buildJsonObject {
            put("count", scripts.size)
            put(
              "scripts",
              buildJsonArray {
                for (path in scripts) {
                  add(JsonPrimitive(path))
                }
              },
            )
          }.toString()
        McpToolResult(listOf(McpToolContent(text = payload)))
      }
      is TermuxExecutionResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  private suspend fun handleRunScript(arguments: JsonObject?): McpToolResult {
    val rawName =
      (arguments?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    if (!isValidScriptName(rawName)) {
      return McpToolResult(
        listOf(
          McpToolContent(
            text = "Nama skrip tidak valid: '$rawName'. Gunakan nama file/path relatif yang aman tanpa '..'."
          )
        ),
        isError = true,
      )
    }
    val args = extractStringList(arguments?.get("args"))
    val background = (arguments?.get("background") as? JsonPrimitive)?.booleanOrNull ?: true
    val timeout = (arguments?.get("timeout_seconds") as? JsonPrimitive)?.intOrNull ?: 30

    val escapedRel = shellSingleQuote(rawName)
    val escapedArgs =
      if (args.isEmpty()) "" else " " + args.joinToString(" ") { shellSingleQuote(it) }
    val scriptCmd =
      "rel=$escapedRel; target=\"\"; " +
        "for d in \"\$HOME/.shortcuts\" \"\$HOME/.termux/tasker\" \"\$HOME/bin\"; do " +
        "if [ -f \"\$d/\$rel\" ]; then target=\"\$d/\$rel\"; break; fi; done; " +
        "if [ -z \"\$target\" ]; then echo \"Skrip '\$rel' tidak ditemukan di ~/.shortcuts, ~/.termux/tasker, atau ~/bin.\" >&2; exit 127; fi; " +
        "if [ -x \"\$target\" ]; then \"\$target\"$escapedArgs; else bash \"\$target\"$escapedArgs; fi"

    return toExecutionToolResult(
      bridge.runCommand(
        command = scriptCmd,
        background = background,
        timeoutSeconds = timeout,
      )
    )
  }

  private suspend fun handlePkgList(arguments: JsonObject?): McpToolResult {
    val query =
      (arguments?.get("query") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    val cmd = "dpkg-query -W -f='\${Package}\\t\${Version}\\n' 2>/dev/null | sort"
    return when (
      val res = bridge.runCommand(command = cmd, background = true, timeoutSeconds = 15)
    ) {
      is TermuxExecutionResult.Ok -> {
        val packages =
          res.stdout
            .lineSequence()
            .mapNotNull { line ->
              val parts = line.split('\t', limit = 2)
              val pkgName = parts.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
              val version = parts.getOrNull(1)?.trim().orEmpty()
              pkgName to version
            }
            .filter { (pkgName, _) ->
              query.isEmpty() || pkgName.contains(query, ignoreCase = true)
            }
            .take(100)
            .toList()
        val payload =
          buildJsonObject {
            put("count", packages.size)
            put(
              "packages",
              buildJsonArray {
                for ((pkgName, version) in packages) {
                  add(
                    buildJsonObject {
                      put("name", pkgName)
                      put("version", version)
                    }
                  )
                }
              },
            )
          }.toString()
        McpToolResult(listOf(McpToolContent(text = payload)))
      }
      is TermuxExecutionResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  private suspend fun handlePkgInstall(arguments: JsonObject?): McpToolResult {
    val pkg =
      (arguments?.get("package") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    if (!PACKAGE_NAME_REGEX.matches(pkg)) {
      return McpToolResult(
        listOf(
          McpToolContent(
            text = "Nama paket tidak valid: '$pkg'. Gunakan hanya satu nama paket Termux yang sah."
          )
        ),
        isError = true,
      )
    }
    val timeout = (arguments?.get("timeout_seconds") as? JsonPrimitive)?.intOrNull ?: 90
    return toExecutionToolResult(
      bridge.runCommand(
        command = "DEBIAN_FRONTEND=noninteractive pkg install -y ${shellSingleQuote(pkg)}",
        background = true,
        timeoutSeconds = timeout,
      )
    )
  }

  private suspend fun handlePkgUpgrade(arguments: JsonObject?): McpToolResult {
    val doUpgrade = (arguments?.get("upgrade") as? JsonPrimitive)?.booleanOrNull ?: true
    val background = (arguments?.get("background") as? JsonPrimitive)?.booleanOrNull ?: true
    val timeout = (arguments?.get("timeout_seconds") as? JsonPrimitive)?.intOrNull ?: 180
    val cmd =
      if (doUpgrade) {
        "DEBIAN_FRONTEND=noninteractive pkg update -y && " +
          "DEBIAN_FRONTEND=noninteractive apt-get -y " +
          "-o Dpkg::Options::=\"--force-confdef\" " +
          "-o Dpkg::Options::=\"--force-confold\" upgrade"
      } else {
        "DEBIAN_FRONTEND=noninteractive pkg update -y"
      }
    return toExecutionToolResult(
      bridge.runCommand(
        command = cmd,
        background = background,
        timeoutSeconds = timeout,
      )
    )
  }

  private suspend fun handleProcessList(): McpToolResult {
    return toExecutionToolResult(
      bridge.runCommand(
        command = "ps -eo pid,etime,comm,args 2>/dev/null || ps",
        background = true,
        timeoutSeconds = 10,
      )
    )
  }

  private fun extractStringList(element: kotlinx.serialization.json.JsonElement?): List<String> {
    return (element as? JsonArray)?.mapNotNull { elem ->
      (elem as? JsonPrimitive)?.contentOrNull ?: runCatching { elem.jsonPrimitive.content }.getOrNull()
    } ?: emptyList()
  }

  private fun toExecutionToolResult(res: TermuxExecutionResult): McpToolResult {
    return when (res) {
      is TermuxExecutionResult.Ok -> {
        val payload =
          buildJsonObject {
            put("exitCode", res.exitCode)
            put("stdout", res.stdout)
            put("stderr", res.stderr)
            if (res.launchedInForeground) {
              put("launchedInForeground", true)
            }
          }.toString()
        McpToolResult(listOf(McpToolContent(text = payload)))
      }
      is TermuxExecutionResult.Err ->
        McpToolResult(listOf(McpToolContent(text = res.message)), isError = true)
    }
  }

  companion object {
    const val ID = "termux"
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._+-]*$")
    private val SCRIPT_NAME_REGEX = Regex("^[a-zA-Z0-9._/-]+$")

    fun isValidScriptName(name: String): Boolean {
      if (name.isEmpty() || name.startsWith("/") || name.contains("..")) return false
      return SCRIPT_NAME_REGEX.matches(name)
    }

    fun shellSingleQuote(value: String): String {
      return "'" + value.replace("'", "'\"'\"'") + "'"
    }
  }
}
