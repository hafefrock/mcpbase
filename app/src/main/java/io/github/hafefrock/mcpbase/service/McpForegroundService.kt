package io.github.hafefrock.mcpbase.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.hafefrock.mcpbase.MainActivity
import io.github.hafefrock.mcpbase.McpBaseApplication
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class McpForegroundService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val lockGuard = Any()
  private var stateObserverJob: Job? = null
  private var lifecycleJob: Job? = null
  private var networkJob: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null
  @Volatile private var currentWakeLockEnabled: Boolean = false

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // Only start from explicit user action in the app; never auto-restart on null intent.
    if (intent == null) {
      stopSelf()
      return START_NOT_STICKY
    }

    if (intent.action == ACTION_STOP) {
      stopServerAndTunnel()
      return START_NOT_STICKY
    }

    if (intent.action == ACTION_ACQUIRE_WAKELOCK || intent.action == ACTION_RELEASE_WAKELOCK) {
      val enable = intent.action == ACTION_ACQUIRE_WAKELOCK
      val container = (application as McpBaseApplication).container
      serviceScope.launch {
        container.servicePreferencesStore.setWakeLockEnabled(enable)
      }
      if (stateObserverJob == null) {
        stopSelf()
      }
      return START_NOT_STICKY
    }

    if (intent.action != ACTION_START) {
      stopSelf()
      return START_NOT_STICKY
    }

    val container = (application as McpBaseApplication).container
    val currentProvider = container.tunnelRegistry.selectedProvider.value
    val initialNotification =
      buildNotification(
        providerName = currentProvider.displayName,
        tunnelState = currentProvider.state.value,
        wakeLockEnabled = currentWakeLockEnabled,
        port = container.mcpHttpServer.port,
      )
    val fgsType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
      } else {
        0
      }
    ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, fgsType)
    McpQuickSettingsTileService.requestRefresh(this)

    observeTunnelAndWakeLockState()

    lifecycleJob?.cancel()
    lifecycleJob =
      serviceScope.launch {
        container.mcpHttpServer.start()
        McpQuickSettingsTileService.requestRefresh(this@McpForegroundService)
        try {
          container.tunnelRegistry.startSelected(container.mcpHttpServer.port)
        } catch (notImpl: NotImplementedError) {
          val providerName = container.tunnelRegistry.selectedProvider.value.displayName
          updateNotification(
            providerName = providerName,
            tunnelState = TunnelState.Error(notImpl.message ?: "Belum diimplementasikan"),
            wakeLockEnabled = currentWakeLockEnabled,
          )
        } catch (t: Throwable) {
          val providerName = container.tunnelRegistry.selectedProvider.value.displayName
          updateNotification(
            providerName = providerName,
            tunnelState = TunnelState.Error(t.message ?: "Gagal memulai tunnel"),
            wakeLockEnabled = currentWakeLockEnabled,
          )
        }
        observeNetwork()
      }

    return START_NOT_STICKY
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    stateObserverJob?.cancel()
    lifecycleJob?.cancel()
    networkJob?.cancel()
    applyWakeLock(false)

    val container = (application as McpBaseApplication).container
    runBlocking(Dispatchers.IO) {
      withTimeoutOrNull(TIMEOUT_SHUTDOWN_MS) {
        container.tunnelRegistry.stopSelected()
      }
      withTimeoutOrNull(TIMEOUT_SHUTDOWN_MS) {
        container.mcpHttpServer.stop()
      }
    }

    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    postSystemTimeoutNotification()
    McpQuickSettingsTileService.requestRefresh(this)
    stopSelf()
  }

  override fun onDestroy() {
    stateObserverJob?.cancel()
    lifecycleJob?.cancel()
    networkJob?.cancel()
    applyWakeLock(false)
    val container = (application as McpBaseApplication).container
    runBlocking(Dispatchers.IO) {
      withTimeoutOrNull(1_000L) {
        container.tunnelRegistry.stopSelected()
      }
    }
    container.mcpHttpServer.stop()
    McpQuickSettingsTileService.requestRefresh(this)
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun observeTunnelAndWakeLockState() {
    val container = (application as McpBaseApplication).container
    stateObserverJob?.cancel()
    stateObserverJob =
      serviceScope.launch {
        val tunnelFlow =
          container.tunnelRegistry.selectedProvider.flatMapLatest { provider ->
            provider.state.map { tunnelState -> provider.displayName to tunnelState }
          }
        combine(
            tunnelFlow,
            container.servicePreferencesStore.wakeLockEnabledFlow,
          ) { (providerName, tunnelState), wakeLockEnabled ->
            Triple(providerName, tunnelState, wakeLockEnabled)
          }
          .collectLatest { (providerName, tunnelState, wakeLockEnabled) ->
            currentWakeLockEnabled = wakeLockEnabled
            applyWakeLock(wakeLockEnabled)
            updateNotification(providerName, tunnelState, wakeLockEnabled)
            McpQuickSettingsTileService.requestRefresh(this@McpForegroundService)
          }
      }
  }

  // Memulai ulang tunnel saat internet kembali, jaringan berpindah, atau tunnel berstatus Error
  // ketika jaringan tersedia. Jeda singkat meredam rentetan callback saat jaringan berganti.
  private fun observeNetwork() {
    val container = (application as McpBaseApplication).container
    networkJob?.cancel()
    networkJob =
      serviceScope.launch {
        networkRestartRequests(this@McpForegroundService) {
            container.tunnelRegistry.selectedProvider.value.state.value
          }
          .collectLatest {
            delay(NETWORK_RESTART_DELAY_MS)
            withContext(NonCancellable) {
              runCatching { container.tunnelRegistry.startSelected(container.mcpHttpServer.port) }
            }
          }
      }
  }

  @SuppressLint("WakelockTimeout")
  private fun applyWakeLock(enabled: Boolean) {
    synchronized(lockGuard) {
      if (enabled) {
        if (wakeLock == null) {
          val powerManager = getSystemService(PowerManager::class.java)
          wakeLock =
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
              setReferenceCounted(false)
            }
        }
        runCatching {
          wakeLock?.let { if (!it.isHeld) it.acquire() }
        }

        if (wifiLock == null) {
          val wifiManager = applicationContext.getSystemService(WifiManager::class.java)
          val wifiMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
              @Suppress("DEPRECATION")
              WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
          wifiLock =
            wifiManager?.createWifiLock(wifiMode, WIFI_LOCK_TAG)?.apply {
              setReferenceCounted(false)
            }
        }
        runCatching {
          wifiLock?.let { if (!it.isHeld) it.acquire() }
        }
      } else {
        runCatching {
          wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null

        runCatching {
          wifiLock?.let { if (it.isHeld) it.release() }
        }
        wifiLock = null
      }
    }
  }

  private fun stopServerAndTunnel() {
    stateObserverJob?.cancel()
    lifecycleJob?.cancel()
    networkJob?.cancel()
    applyWakeLock(false)
    val container = (application as McpBaseApplication).container
    serviceScope.launch {
      withTimeoutOrNull(1_500L) {
        container.tunnelRegistry.stopSelected()
      }
      container.mcpHttpServer.stop()
      ServiceCompat.stopForeground(this@McpForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
    }
  }

  private fun createNotificationChannel() {
    val manager = getSystemService(NotificationManager::class.java)
    val port = (application as McpBaseApplication).container.mcpHttpServer.port
    val channel =
      NotificationChannel(
        CHANNEL_ID,
        getString(R.string.notification_channel_name),
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = getString(R.string.notification_channel_desc, port)
        setShowBadge(false)
      }
    manager.createNotificationChannel(channel)
  }

  private fun updateNotification(
    providerName: String,
    tunnelState: TunnelState,
    wakeLockEnabled: Boolean,
  ) {
    val manager = getSystemService(NotificationManager::class.java)
    manager.notify(
      NOTIFICATION_ID,
      buildNotification(
        providerName = providerName,
        tunnelState = tunnelState,
        wakeLockEnabled = wakeLockEnabled,
        port = (application as McpBaseApplication).container.mcpHttpServer.port,
      ),
    )
  }

  private fun postSystemTimeoutNotification() {
    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val openPendingIntent =
      PendingIntent.getActivity(
        this,
        2,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val message = getString(R.string.notification_timeout_text)
    val notification =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_mcp_notification)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(message)
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setOngoing(false)
        .setAutoCancel(true)
        .setContentIntent(openPendingIntent)
        .build()

    val manager = getSystemService(NotificationManager::class.java)
    manager.notify(TIMEOUT_NOTIFICATION_ID, notification)
  }

  private fun buildNotification(
    providerName: String,
    tunnelState: TunnelState,
    wakeLockEnabled: Boolean,
    port: Int,
  ): Notification {
    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val openPendingIntent =
      PendingIntent.getActivity(
        this,
        0,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent = Intent(this, McpForegroundService::class.java).apply { action = ACTION_STOP }
    val stopPendingIntent =
      PendingIntent.getService(
        this,
        1,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val wakeLockIntent =
      Intent(this, McpForegroundService::class.java).apply {
        action = if (wakeLockEnabled) ACTION_RELEASE_WAKELOCK else ACTION_ACQUIRE_WAKELOCK
      }
    val wakeLockPendingIntent =
      PendingIntent.getService(
        this,
        3,
        wakeLockIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val wakeLockActionLabel =
      getString(
        if (wakeLockEnabled) {
          R.string.notification_action_release_wakelock
        } else {
          R.string.notification_action_acquire_wakelock
        },
      )

    val baseLine =
      getString(
        if (wakeLockEnabled) R.string.notification_text_wakelock else R.string.notification_text,
        port,
      )

    val tunnelSummary =
      when (tunnelState) {
        TunnelState.Idle -> getString(R.string.notification_tunnel_idle, providerName)
        TunnelState.Starting -> getString(R.string.notification_tunnel_starting, providerName)
        is TunnelState.Running ->
          getString(R.string.notification_tunnel_running, tunnelState.publicUrl)
        is TunnelState.Error ->
          getString(R.string.notification_tunnel_error, tunnelState.message)
      }

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_mcp_notification)
      .setContentTitle(getString(R.string.notification_title))
      .setContentText(tunnelSummary)
      .setStyle(
        NotificationCompat.BigTextStyle().bigText("$baseLine\n$tunnelSummary"),
      )
      .setOngoing(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setContentIntent(openPendingIntent)
      .addAction(
        0,
        getString(R.string.notification_action_stop),
        stopPendingIntent,
      )
      .addAction(
        0,
        wakeLockActionLabel,
        wakeLockPendingIntent,
      )
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "mcpbase_server_channel"
    private const val NOTIFICATION_ID = 1001
    private const val TIMEOUT_NOTIFICATION_ID = 1002
    private const val TIMEOUT_SHUTDOWN_MS = 2_000L
    private const val NETWORK_RESTART_DELAY_MS = 1_500L
    private const val WAKE_LOCK_TAG = "McpBase:ServerWakeLock"
    private const val WIFI_LOCK_TAG = "McpBase:ServerWifiLock"
    const val ACTION_START = "io.github.hafefrock.mcpbase.action.START_SERVER"
    const val ACTION_STOP = "io.github.hafefrock.mcpbase.action.STOP_SERVER"
    const val ACTION_ACQUIRE_WAKELOCK = "io.github.hafefrock.mcpbase.action.ACQUIRE_WAKELOCK"
    const val ACTION_RELEASE_WAKELOCK = "io.github.hafefrock.mcpbase.action.RELEASE_WAKELOCK"

    fun start(context: Context) {
      val intent = Intent(context, McpForegroundService::class.java).apply { action = ACTION_START }
      ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
      val intent = Intent(context, McpForegroundService::class.java).apply { action = ACTION_STOP }
      context.startService(intent)
    }
  }
}
