package io.github.hafefrock.mcpbase

import io.github.hafefrock.mcpbase.auth.EncryptedPrefsFactory
import io.github.hafefrock.mcpbase.auth.EncryptedPrefsStorage
import io.github.hafefrock.mcpbase.auth.EncryptedTokenStore
import io.github.hafefrock.mcpbase.auth.TokenGenerator
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedTokenStoreRecoveryTest {

  @Test
  fun `recovers from AEADBadTagException during create by deleting corrupted prefs and creating new token`() {
    var openCalls = 0
    var deleteCalls = 0
    val persisted = mutableMapOf<String, String>()

    val factory =
      object : EncryptedPrefsFactory {
        override fun open(): EncryptedPrefsStorage {
          openCalls += 1
          if (openCalls == 1) {
            throw AEADBadTagException("Corrupted keyset after restore")
          }
          return object : EncryptedPrefsStorage {
            override fun readToken(key: String): String? = persisted[key]

            override fun writeToken(key: String, value: String) {
              persisted[key] = value
            }

            override fun removeToken(key: String) {
              persisted.remove(key)
            }
          }
        }

        override fun deleteCorruptedStorage() {
          deleteCalls += 1
          persisted.clear()
        }
      }

    val store = EncryptedTokenStore(factory)

    assertEquals(1, deleteCalls)
    val recoveredToken = store.getToken()
    assertNotNull(recoveredToken)
    assertTrue(recoveredToken!!.startsWith(TokenGenerator.TOKEN_PREFIX))
    assertEquals(recoveredToken, persisted["mcp_auth_token"])
    assertTrue(store.consumeRecoveryNotice())
    assertFalse(store.consumeRecoveryNotice())
  }

  @Test
  fun `recovers from GeneralSecurityException during token read without crashing`() {
    var corruptedRead = true
    var deleteCalls = 0
    val persisted = mutableMapOf<String, String>()

    val factory =
      object : EncryptedPrefsFactory {
        override fun open(): EncryptedPrefsStorage {
          return object : EncryptedPrefsStorage {
            override fun readToken(key: String): String? {
              if (corruptedRead) {
                throw AEADBadTagException("Corrupted encrypted value")
              }
              return persisted[key]
            }

            override fun writeToken(key: String, value: String) {
              persisted[key] = value
            }

            override fun removeToken(key: String) {
              persisted.remove(key)
            }
          }
        }

        override fun deleteCorruptedStorage() {
          deleteCalls += 1
          corruptedRead = false
          persisted.clear()
        }
      }

    val store = EncryptedTokenStore(factory)

    assertEquals(1, deleteCalls)
    val token = store.getToken()
    assertNotNull(token)
    assertTrue(token!!.startsWith(TokenGenerator.TOKEN_PREFIX))
    assertTrue(store.consumeRecoveryNotice())
  }
}
