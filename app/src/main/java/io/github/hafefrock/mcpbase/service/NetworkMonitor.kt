package io.github.hafefrock.mcpbase.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Memancarkan satu sinyal setiap kali tunnel perlu dimulai ulang karena jaringan (lihat
 * NetworkRestartPolicy). Mendengarkan jaringan bawaan sistem selama flow dikumpulkan.
 */
fun networkRestartRequests(context: Context, tunnelState: () -> TunnelState): Flow<Unit> =
  callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    if (manager == null) {
      close()
      return@callbackFlow
    }

    val policy = NetworkRestartPolicy()
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          if (policy.onAvailable(network.networkHandle, tunnelState())) trySend(Unit)
        }

        override fun onLost(network: Network) {
          policy.onLost(network.networkHandle)
        }
      }

    try {
      manager.registerDefaultNetworkCallback(callback)
    } catch (_: Throwable) {
      close()
      return@callbackFlow
    }

    awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
  }
