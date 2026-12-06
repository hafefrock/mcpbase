package io.github.hafefrock.mcpbase.tunnel

import android.content.Context
import io.github.hafefrock.mcpbase.auth.AndroidEncryptedPrefsFactory
import io.github.hafefrock.mcpbase.auth.EncryptedPrefsFactory
import io.github.hafefrock.mcpbase.auth.EncryptedPrefsStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ringkasan untuk layar Pengaturan. Token mentah tidak pernah keluar dari penyimpanan. */
data class ZrokCredentialsInfo(
  val hasToken: Boolean = false,
  val name: String = "",
)

/**
 * Catatan langkah yang sudah dijalankan: sidik jari token yang dipakai untuk `zrok2 enable`, dan
 * nama reserved yang sudah dibuat dengan `zrok2 create name`.
 */
data class ZrokSetupState(
  val tokenFingerprint: String? = null,
  val createdNames: Set<String> = emptySet(),
)

interface ZrokCredentialStore {
  val info: StateFlow<ZrokCredentialsInfo>

  fun getToken(): String?

  fun getName(): String?

  /** Token kosong atau null berarti token yang tersimpan dipertahankan. */
  fun save(token: String?, name: String)

  fun getSetupState(): ZrokSetupState

  fun setSetupState(state: ZrokSetupState)
}

/**
 * Menyimpan token akun zrok dan nama reserved di EncryptedSharedPreferences, terpisah dari token
 * autentikasi MCP. Sengaja tidak memanggil deleteCorruptedStorage(): fungsi itu ikut menghapus
 * master key bersama yang dipakai EncryptedTokenStore.
 */
class EncryptedZrokCredentialStore(
  private val storageFactory: EncryptedPrefsFactory,
) : ZrokCredentialStore {

  constructor(context: Context) : this(AndroidEncryptedPrefsFactory(context, PREFS_FILE_NAME))

  private val lock = Any()
  private var storage: EncryptedPrefsStorage? = null
  private val _info = MutableStateFlow(ZrokCredentialsInfo())
  override val info: StateFlow<ZrokCredentialsInfo> = _info.asStateFlow()

  init {
    synchronized(lock) { _info.value = readInfoLocked() }
  }

  override fun getToken(): String? =
    synchronized(lock) { readLocked(KEY_TOKEN)?.takeIf { it.isNotBlank() } }

  override fun getName(): String? =
    synchronized(lock) { readLocked(KEY_NAME)?.takeIf { it.isNotBlank() } }

  override fun save(token: String?, name: String) {
    synchronized(lock) {
      val s = storageLocked()
      if (!token.isNullOrBlank()) s.writeToken(KEY_TOKEN, token.trim())
      s.writeToken(KEY_NAME, name.trim())
      _info.value = readInfoLocked()
    }
  }

  override fun getSetupState(): ZrokSetupState =
    synchronized(lock) {
      ZrokSetupState(
        tokenFingerprint = readLocked(KEY_SETUP_FP)?.takeIf { it.isNotBlank() },
        createdNames =
          readLocked(KEY_SETUP_NAMES).orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
      )
    }

  override fun setSetupState(state: ZrokSetupState) {
    synchronized(lock) {
      val s = storageLocked()
      s.writeToken(KEY_SETUP_FP, state.tokenFingerprint.orEmpty())
      s.writeToken(KEY_SETUP_NAMES, state.createdNames.joinToString(","))
    }
  }

  private fun storageLocked(): EncryptedPrefsStorage =
    storage ?: storageFactory.open().also { storage = it }

  private fun readLocked(key: String): String? =
    runCatching { storageLocked().readToken(key) }.getOrNull()

  private fun readInfoLocked(): ZrokCredentialsInfo =
    ZrokCredentialsInfo(
      hasToken = !readLocked(KEY_TOKEN).isNullOrBlank(),
      name = readLocked(KEY_NAME).orEmpty(),
    )

  companion object {
    const val PREFS_FILE_NAME = "mcpbase_zrok_prefs"
    private const val KEY_TOKEN = "zrok_account_token"
    private const val KEY_NAME = "zrok_reserved_name"
    private const val KEY_SETUP_FP = "zrok_setup_token_fp"
    private const val KEY_SETUP_NAMES = "zrok_setup_names"
  }
}

class InMemoryZrokCredentialStore(
  initialToken: String? = null,
  initialName: String = "",
) : ZrokCredentialStore {
  private val lock = Any()
  private var token: String? = initialToken
  private var name: String = initialName
  private var setup = ZrokSetupState()
  private val _info = MutableStateFlow(ZrokCredentialsInfo(!initialToken.isNullOrBlank(), initialName))
  override val info: StateFlow<ZrokCredentialsInfo> = _info.asStateFlow()

  override fun getToken(): String? = synchronized(lock) { token?.takeIf { it.isNotBlank() } }

  override fun getName(): String? = synchronized(lock) { name.takeIf { it.isNotBlank() } }

  override fun save(token: String?, name: String) {
    synchronized(lock) {
      if (!token.isNullOrBlank()) this.token = token.trim()
      this.name = name.trim()
      _info.value = ZrokCredentialsInfo(!this.token.isNullOrBlank(), this.name)
    }
  }

  override fun getSetupState(): ZrokSetupState = synchronized(lock) { setup }

  override fun setSetupState(state: ZrokSetupState) {
    synchronized(lock) { setup = state }
  }
}
