package io.github.hafefrock.mcpbase.service

import io.github.hafefrock.mcpbase.tunnel.TunnelState

/**
 * Menentukan kapan tunnel perlu dimulai ulang karena jaringan berubah. Tidak memakai API Android
 * supaya bisa dites di JVM; pemantauan jaringan sebenarnya ada di NetworkMonitor.
 *
 * Tunnel dimulai ulang jika: jaringan sempat hilang lalu kembali, jaringan bawaan berpindah
 * (misalnya Wi-Fi ke data seluler), atau jaringan tersedia sementara tunnel berstatus Error
 * (misalnya penyiapan gagal karena sedang offline). Tunnel yang sehat tidak diganggu.
 */
class NetworkRestartPolicy {
  private var currentId: Long? = null
  private var wasLost = false

  /** Dipanggil saat sebuah jaringan menjadi jaringan bawaan. Mengembalikan true jika perlu restart. */
  @Synchronized
  fun onAvailable(id: Long, tunnelState: TunnelState): Boolean {
    val previous = currentId
    val switched = previous != null && previous != id
    val restart = wasLost || switched || tunnelState is TunnelState.Error
    currentId = id
    wasLost = false
    return restart
  }

  /** Dipanggil saat sebuah jaringan hilang. Jaringan lama yang hilang setelah berpindah diabaikan. */
  @Synchronized
  fun onLost(id: Long) {
    if (id == currentId) {
      currentId = null
      wasLost = true
    }
  }
}
