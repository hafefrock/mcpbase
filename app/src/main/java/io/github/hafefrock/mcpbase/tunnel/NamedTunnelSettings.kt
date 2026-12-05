package io.github.hafefrock.mcpbase.tunnel

import io.github.hafefrock.mcpbase.auth.EncryptedPrefsFactory
import io.github.hafefrock.mcpbase.auth.EncryptedPrefsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NamedTunnelSettings(
  val token: String = "",
  val hostname: String = "",
) {
  val publicUrl: String?
    get() = NamedTunnelHostname.normalize(hostname)?.let { "https://$it" }

  val isComplete: Boolean
    get() = token.isNotBlank() && publicUrl != null
}

object NamedTunnelHostname {
  private val HOST_REGEX =
    Regex("""^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$""")

  // Menerima "mcp.contoh.com", "https://mcp.contoh.com/" atau "HTTP://MCP.contoh.com/mcp".
  fun normalize(input: String): String? {
    val host =
      input
        .trim()
        .lowercase()
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .trim()
        .trimEnd('.')
    return host.takeIf { HOST_REGEX.matches(it) }
  }
}

object NamedTunnelToken {
  // Menerima token polos, atau seluruh perintah yang disalin dari Cloudflare
  // (misalnya "cloudflared service install eyJ..."), lalu mengambil token di ujungnya.
  fun normalize(input: String): String =
    input.trim().split(Regex("\\s+")).lastOrNull().orEmpty().trim('"', '\'')
}

interface NamedTunnelSettingsStore {
  val settings: StateFlow<NamedTunnelSettings>

  /** [token] null berarti token yang sudah tersimpan dipertahankan. */
  fun save(token: String?, hostname: String)

  fun clear()
}

class EncryptedNamedTunnelSettingsStore(
  factory: EncryptedPrefsFactory,
) : NamedTunnelSettingsStore {
  private val lock = Any()
  private val storage: EncryptedPrefsStorage? = runCatching { factory.open() }.getOrNull()
  private val _settings = MutableStateFlow(readStored())
  override val settings: StateFlow<NamedTunnelSettings> = _settings.asStateFlow()

  private fun readStored(): NamedTunnelSettings {
    val s = storage ?: return NamedTunnelSettings()
    return runCatching {
        NamedTunnelSettings(
          token = s.readToken(KEY_TOKEN).orEmpty(),
          hostname = s.readToken(KEY_HOSTNAME).orEmpty(),
        )
      }
      .getOrDefault(NamedTunnelSettings())
  }

  override fun save(token: String?, hostname: String) {
    synchronized(lock) {
      val nextToken = token?.let { NamedTunnelToken.normalize(it) } ?: _settings.value.token
      val nextHost = NamedTunnelHostname.normalize(hostname) ?: hostname.trim()
      runCatching {
        storage?.writeToken(KEY_TOKEN, nextToken)
        storage?.writeToken(KEY_HOSTNAME, nextHost)
      }
      _settings.value = NamedTunnelSettings(token = nextToken, hostname = nextHost)
    }
  }

  override fun clear() {
    synchronized(lock) {
      runCatching {
        storage?.removeToken(KEY_TOKEN)
        storage?.removeToken(KEY_HOSTNAME)
      }
      _settings.value = NamedTunnelSettings()
    }
  }

  companion object {
    const val PREFS_FILE_NAME = "mcpbase_named_tunnel"
    private const val KEY_TOKEN = "named_tunnel_token"
    private const val KEY_HOSTNAME = "named_tunnel_hostname"
  }
}

class InMemoryNamedTunnelSettingsStore(
  initial: NamedTunnelSettings = NamedTunnelSettings(),
) : NamedTunnelSettingsStore {
  private val _settings = MutableStateFlow(initial)
  override val settings: StateFlow<NamedTunnelSettings> = _settings.asStateFlow()

  override fun save(token: String?, hostname: String) {
    val nextToken = token?.let { NamedTunnelToken.normalize(it) } ?: _settings.value.token
    val nextHost = NamedTunnelHostname.normalize(hostname) ?: hostname.trim()
    _settings.value = NamedTunnelSettings(token = nextToken, hostname = nextHost)
  }

  override fun clear() {
    _settings.value = NamedTunnelSettings()
  }
}
