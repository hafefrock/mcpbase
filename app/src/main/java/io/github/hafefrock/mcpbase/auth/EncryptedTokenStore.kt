package io.github.hafefrock.mcpbase.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface EncryptedPrefsStorage {
  fun readToken(key: String): String?

  fun writeToken(key: String, value: String)

  fun removeToken(key: String)
}

interface EncryptedPrefsFactory {
  fun open(): EncryptedPrefsStorage

  fun deleteCorruptedStorage()
}

@Suppress("DEPRECATION")
class AndroidEncryptedPrefsFactory(
  private val context: Context,
  private val prefsFileName: String = DEFAULT_PREFS_FILE_NAME,
) : EncryptedPrefsFactory {
  private val appContext = context.applicationContext

  override fun open(): EncryptedPrefsStorage {
    val masterKey =
      MasterKey.Builder(appContext)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    val prefs: SharedPreferences =
      EncryptedSharedPreferences.create(
        appContext,
        prefsFileName,
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
      )
    return object : EncryptedPrefsStorage {
      override fun readToken(key: String): String? = prefs.getString(key, null)

      override fun writeToken(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
      }

      override fun removeToken(key: String) {
        prefs.edit().remove(key).commit()
      }
    }
  }

  override fun deleteCorruptedStorage() {
    runCatching { appContext.deleteSharedPreferences(prefsFileName) }
    runCatching {
      val prefsFile = File(appContext.applicationInfo.dataDir, "shared_prefs/$prefsFileName.xml")
      if (prefsFile.exists()) prefsFile.delete()
    }
    runCatching {
      val keyStore = KeyStore.getInstance("AndroidKeyStore")
      keyStore.load(null)
      if (keyStore.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
        keyStore.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
      }
    }
  }

  companion object {
    const val DEFAULT_PREFS_FILE_NAME = "mcpbase_secure_prefs"
  }
}

class EncryptedTokenStore(
  private val storageFactory: EncryptedPrefsFactory,
) : TokenStore {

  constructor(context: Context) : this(AndroidEncryptedPrefsFactory(context))

  private val lock = Any()
  private var storage: EncryptedPrefsStorage? = null
  private val _tokenState = MutableStateFlow<String?>(null)
  override val tokenState: StateFlow<String?> = _tokenState.asStateFlow()
  private val recoveryNoticePending = AtomicBoolean(false)

  init {
    initializeOrRecover()
  }

  override fun consumeRecoveryNotice(): Boolean = recoveryNoticePending.getAndSet(false)

  override fun getToken(): String? = synchronized(lock) { _tokenState.value }

  override fun getOrCreateToken(): String = synchronized(lock) {
    val existing = _tokenState.value
    if (!existing.isNullOrEmpty()) {
      existing
    } else {
      val generated = TokenGenerator.generate()
      saveTokenLocked(generated)
      generated
    }
  }

  override fun regenerateToken(): String = synchronized(lock) {
    val next = TokenGenerator.generate()
    saveTokenLocked(next)
    next
  }

  override fun clearToken() {
    synchronized(lock) {
      runCatching { ensureStorageLocked().removeToken(KEY_TOKEN) }
      _tokenState.value = null
    }
  }

  private fun initializeOrRecover() {
    synchronized(lock) {
      try {
        val opened = storageFactory.open()
        storage = opened
        val existing = opened.readToken(KEY_TOKEN)?.takeIf { it.isNotEmpty() }
        _tokenState.value = existing
      } catch (t: Throwable) {
        if (isCryptoOrCorruptionError(t)) {
          recoverFromCorruptionLocked()
        } else {
          throw t
        }
      }
    }
  }

  private fun saveTokenLocked(token: String) {
    try {
      ensureStorageLocked().writeToken(KEY_TOKEN, token)
      _tokenState.value = token
    } catch (t: Throwable) {
      if (isCryptoOrCorruptionError(t)) {
        storageFactory.deleteCorruptedStorage()
        val reopened = storageFactory.open()
        storage = reopened
        reopened.writeToken(KEY_TOKEN, token)
        _tokenState.value = token
        recoveryNoticePending.set(true)
      } else {
        throw t
      }
    }
  }

  private fun ensureStorageLocked(): EncryptedPrefsStorage {
    return storage ?: storageFactory.open().also { storage = it }
  }

  private fun recoverFromCorruptionLocked() {
    storageFactory.deleteCorruptedStorage()
    val freshStorage = storageFactory.open()
    storage = freshStorage
    val newToken = TokenGenerator.generate()
    freshStorage.writeToken(KEY_TOKEN, newToken)
    _tokenState.value = newToken
    recoveryNoticePending.set(true)
  }

  private fun isCryptoOrCorruptionError(t: Throwable): Boolean {
    var cur: Throwable? = t
    while (cur != null) {
      if (cur is GeneralSecurityException || cur is SecurityException) {
        return true
      }
      cur = cur.cause
    }
    return false
  }

  companion object {
    private const val KEY_TOKEN = "mcp_auth_token"
  }
}
