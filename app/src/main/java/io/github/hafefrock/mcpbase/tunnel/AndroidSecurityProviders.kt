package io.github.hafefrock.mcpbase.tunnel

import android.util.Log
import java.security.Provider
import java.security.Security

/**
 * Android membawa BouncyCastle bawaan yang dipangkas (tanpa X25519 dan Ed25519), sehingga sshj gagal
 * dengan pesan "no such algorithm: X25519 for provider BC". Di sini provider "BC" bawaan diganti
 * dengan BouncyCastle lengkap yang ikut terbawa bersama sshj. Dipanggil sekali saat aplikasi dimulai.
 */
object AndroidSecurityProviders {
  private const val TAG = "SecurityProviders"
  private const val BC_NAME = "BC"
  private const val BC_CLASS = "org.bouncycastle.jce.provider.BouncyCastleProvider"

  @Volatile private var installed = false

  fun ensureFullBouncyCastle() {
    if (installed) return
    synchronized(this) {
      if (installed) return
      runCatching {
          val provider = Class.forName(BC_CLASS).getDeclaredConstructor().newInstance() as Provider
          Security.removeProvider(BC_NAME)
          Security.insertProviderAt(provider, 1)
          installed = true
        }
        .onFailure { Log.w(TAG, "Gagal memasang BouncyCastle lengkap", it) }
    }
  }
}
