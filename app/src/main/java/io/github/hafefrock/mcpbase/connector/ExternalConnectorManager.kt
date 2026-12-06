package io.github.hafefrock.mcpbase.connector

import android.content.Context
import android.content.pm.PackageManager
import io.github.hafefrock.mcpbase.apps.AppRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Discovers connectors and only binds/registers their tools after explicit per-signer approval. */
class ExternalConnectorManager(
  context: Context,
  private val appRegistry: AppRegistry,
  private val approvalStore: ExternalConnectorApprovalStore,
  private val connectorSource: ExternalConnectorSource =
    ExternalConnectorDiscovery(context.applicationContext.packageManager),
  private val discoverySnapshotStore: ExternalConnectorDiscoverySnapshotStore =
    DataStoreExternalConnectorDiscoverySnapshotStore(context.applicationContext),
  private val toolCacheStore: ExternalConnectorToolCacheStore =
    DataStoreExternalConnectorToolCacheStore(context.applicationContext),
) {
  private val appContext = context.applicationContext
  private val packageManager = appContext.packageManager
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutex = Mutex()
  private val refreshMutex = Mutex()
  private val externalApps = LinkedHashMap<String, ExternalMcpApp>()
  private val candidates = LinkedHashMap<String, ExternalConnectorCandidate>()
  private val reconnectJobs = ConcurrentHashMap<String, Job>()
  private val reconnectLock = Any()
  private val _discoveryState = MutableStateFlow(ExternalConnectorDiscoveryUiState())
  val discoveryState: StateFlow<ExternalConnectorDiscoveryUiState> = _discoveryState.asStateFlow()

  fun refreshInBackground() {
    scope.launch { refresh() }
  }

  suspend fun refresh(): ExternalConnectorDiscoveryResult = refreshMutex.withLock {
    _discoveryState.value = _discoveryState.value.copy(isScanning = true)
    try {
      _discoveryState.value = _discoveryState.value.copy(
        cachedToolLists = loadCacheMetadata(),
        discoveredConnectorSnapshots = loadDiscoverySnapshots(),
      )
      val raw = withContext(Dispatchers.IO) { connectorSource.discover() }
      val pendingRestores = mutableListOf<Pair<ExternalMcpApp, ExternalConnectorCandidate>>()
      val finalized = mutex.withLock {
        val result = rejectBuiltInIdCollisions(raw)
        recordDiscoverySnapshots(result.candidates)
        reconcile(result, pendingRestores)
        _discoveryState.value =
          ExternalConnectorDiscoveryUiState(
            isScanning = false,
            result = result,
            cachedToolLists = loadCacheMetadata(),
            discoveredConnectorSnapshots = loadDiscoverySnapshots(),
          )
        result
      }
      for ((app, candidate) in pendingRestores) {
        if (app.connect()) {
          mutex.withLock {
            val stillCurrent = externalApps[candidate.connectorId] === app && candidates[candidate.connectorId] == candidate
            val currentApproval = approvalStore.current().firstOrNull { it.connectorId == candidate.connectorId }
            if (stillCurrent && app.status == ExternalConnectorStatus.CONNECTED &&
              matches(currentApproval, candidate) && currentApproval?.enabled == true
            ) {
              appRegistry.setAppActive(candidate.connectorId, true)
              app.markEnabled()
            } else {
              app.disconnect(reason = "Pilihan enable berubah selama connector sedang dipulihkan.")
            }
          }
        }
      }
      finalized
    } catch (cancelled: CancellationException) {
      _discoveryState.value = _discoveryState.value.copy(isScanning = false)
      throw cancelled
    } catch (_: Exception) {
      mutex.withLock {
        externalApps.forEach { (connectorId, app) ->
          appRegistry.setAppActive(connectorId, false)
          app.disconnect(
            status = ExternalConnectorStatus.ERROR,
            reason = "Discovery gagal; tool eksternal dinonaktifkan sampai identitas tervalidasi ulang.",
            clearDescriptors = true,
          )
        }
      }
      val failureResult =
        ExternalConnectorDiscoveryResult(
          candidates = emptyList(),
          issues = listOf(ExternalConnectorIssue("", null, "Discovery connector gagal; coba pindai ulang.")),
        )
      _discoveryState.value =
        ExternalConnectorDiscoveryUiState(
          isScanning = false,
          result = failureResult,
          cachedToolLists = _discoveryState.value.cachedToolLists,
          discoveredConnectorSnapshots = _discoveryState.value.discoveredConnectorSnapshots,
        )
      failureResult
    }
  }

  /** Records consent for the exact identity shown to the user, then binds and validates tools. */
  suspend fun approveAndEnable(shownCandidate: ExternalConnectorCandidate): Boolean = mutex.withLock {
    val currentResult = rejectBuiltInIdCollisions(withContext(Dispatchers.IO) { connectorSource.discover() })
    recordDiscoverySnapshots(currentResult.candidates)
    val freshCandidate = currentResult.candidates.singleOrNull { it == shownCandidate }
    if (freshCandidate == null || currentResult.issues.any { it.connectorId == shownCandidate.connectorId }) {
      publishDiscoveryResult(currentResult)
      externalApps[shownCandidate.connectorId]?.setFailure(
        "Identitas connector berubah sejak dialog persetujuan dibuka; pindai ulang dan tinjau kembali.",
      )
      return@withLock false
    }
    if (isBuiltInId(freshCandidate.connectorId)) {
      publishDiscoveryResult(
        currentResult.copy(
          candidates = currentResult.candidates - freshCandidate,
          issues = currentResult.issues +
            ExternalConnectorIssue(
              freshCandidate.packageName,
              freshCandidate.connectorId,
              "ID connector bentrok dengan aplikasi bawaan McpBase.",
            ),
        ),
      )
      return@withLock false
    }

    val app = ensureRegistered(freshCandidate)
    app.updateCandidate(freshCandidate)
    candidates[freshCandidate.connectorId] = freshCandidate
    app.setTrusted(true)
    approvalStore.approve(
      freshCandidate.packageName,
      freshCandidate.connectorId,
      freshCandidate.signerSha256,
      enabled = false,
    )
    app.disconnect(status = ExternalConnectorStatus.CONNECTING, reason = "Persetujuan tersimpan; menghubungkan service…")
    val connected = app.connect()
    if (!connected || app.status != ExternalConnectorStatus.CONNECTED) return@withLock false
    val enabledPersisted = approvalStore.setEnabled(
      freshCandidate.packageName,
      freshCandidate.connectorId,
      freshCandidate.signerSha256,
      enabled = true,
    )
    if (!enabledPersisted) {
      app.disconnect(
        status = ExternalConnectorStatus.ERROR,
        reason = "Status aktif tidak dapat disimpan; connector tetap dinonaktifkan.",
        clearDescriptors = true,
      )
      return@withLock false
    }
    appRegistry.setAppActive(freshCandidate.connectorId, true)
    app.markEnabled()
    true
  }

  suspend fun setEnabled(
    connectorId: String,
    enabled: Boolean,
  ): Boolean {
    if (!enabled) {
      reconnectJobs.remove(connectorId)?.cancel()
      return mutex.withLock {
        val app = externalApps[connectorId] ?: return@withLock false
        appRegistry.setAppActive(connectorId, false)
        app.disconnect(reason = "Dinonaktifkan oleh pengguna.")
        val candidate = candidates[connectorId] ?: app.candidate
        val persisted = approvalStore.setEnabled(
          candidate.packageName,
          connectorId,
          candidate.signerSha256,
          enabled = false,
        )
        if (!persisted) approvalStore.revoke(connectorId)
        true
      }
    }

    return mutex.withLock {
      val candidate = candidates[connectorId] ?: return@withLock false
      val app = externalApps[connectorId] ?: return@withLock false
      val approved = approvalStore.current().firstOrNull { it.connectorId == connectorId }
      if (!matches(approved, candidate)) {
        app.setTrusted(false)
        return@withLock false
      }
      val currentDiscovery = rejectBuiltInIdCollisions(withContext(Dispatchers.IO) { connectorSource.discover() })
      recordDiscoverySnapshots(currentDiscovery.candidates)
      val replacement = currentDiscovery.candidates.singleOrNull { it.connectorId == connectorId }
      val fresh = replacement?.takeIf {
        it.packageName == candidate.packageName && it.signerSha256 == candidate.signerSha256
      }
      if (fresh == null) {
        appRegistry.setAppActive(connectorId, false)
        if (replacement != null) {
          app.updateCandidate(replacement)
          app.markTrustChanged()
        } else {
          app.setTrusted(false)
          app.disconnect(
            status = ExternalConnectorStatus.ERROR,
            reason = "Package atau service connector tidak ditemukan; tool dinonaktifkan sampai discovery berhasil.",
            clearDescriptors = true,
          )
        }
        publishDiscoveryResult(currentDiscovery)
        return@withLock false
      }
      if (fresh != candidate) {
        app.disconnect(
          status = ExternalConnectorStatus.CONNECTING,
          reason = "Versi aplikasi berubah; memvalidasi ulang daftar tool…",
          clearDescriptors = true,
        )
        app.updateCandidate(fresh)
        candidates[connectorId] = fresh
      }
      app.setTrusted(true)
      if (!app.connect() || app.status != ExternalConnectorStatus.CONNECTED) return@withLock false
      val enabledPersisted = approvalStore.setEnabled(
        fresh.packageName,
        connectorId,
        fresh.signerSha256,
        enabled = true,
      )
      if (!enabledPersisted) {
        app.disconnect(
          status = ExternalConnectorStatus.ERROR,
          reason = "Status aktif tidak dapat disimpan; connector tetap dinonaktifkan.",
          clearDescriptors = true,
        )
        return@withLock false
      }
      appRegistry.setAppActive(connectorId, true)
      app.markEnabled()
      true
    }
  }

  suspend fun reject(connectorId: String) {
    reconnectJobs.remove(connectorId)?.cancel()
    mutex.withLock {
      externalApps[connectorId]?.let { app ->
        appRegistry.setAppActive(connectorId, false)
        app.setTrusted(false)
        app.disconnect(
          status = ExternalConnectorStatus.APPROVAL_REQUIRED,
          reason = "Pengguna belum memberikan persetujuan; connector tetap nonaktif.",
          clearDescriptors = true,
        )
      }
      approvalStore.revoke(connectorId)
      removeToolCache(connectorId)
      val candidate = candidates[connectorId]
      val result = _discoveryState.value.result
      if (candidate != null && result != null) {
        publishDiscoveryResult(
          result.copy(
            candidates = result.candidates.filterNot { it.connectorId == connectorId },
            issues = result.issues + ExternalConnectorIssue(
              packageName = candidate.packageName,
              connectorId = connectorId,
              reason = "Connector ditolak oleh pengguna dan tetap nonaktif.",
            ),
          ),
        )
      }
    }
  }

  suspend fun revoke(connectorId: String) = mutex.withLock {
    reconnectJobs.remove(connectorId)?.cancel()
    externalApps[connectorId]?.let { app ->
      appRegistry.setAppActive(connectorId, false)
      app.setTrusted(false)
      app.disconnect(
        status = ExternalConnectorStatus.APPROVAL_REQUIRED,
        reason = "Persetujuan connector dicabut oleh pengguna.",
        clearDescriptors = true,
      )
    }
    approvalStore.revoke(connectorId)
    removeToolCache(connectorId)
  }

  fun close() {
    reconnectJobs.values.forEach(Job::cancel)
    reconnectJobs.clear()
    externalApps.values.forEach { app ->
      appRegistry.setAppActive(app.id, false)
      app.disconnect(reason = "McpBase ditutup.")
    }
    scope.cancel()
  }

  private suspend fun reconcile(
    result: ExternalConnectorDiscoveryResult,
    pendingRestores: MutableList<Pair<ExternalMcpApp, ExternalConnectorCandidate>>,
  ) {
    val validById = result.candidates.associateBy { it.connectorId }
    val approvals = approvalStore.current()
    val cachedEntries = loadCacheEntries()
    val disappeared = externalApps.keys - validById.keys
    for (connectorId in disappeared) {
      val app = externalApps.remove(connectorId) ?: continue
      app.disconnect(
        status = ExternalConnectorStatus.ERROR,
        reason = "Service tidak lagi ditemukan; tool dihapus dari registry.",
        clearDescriptors = true,
      )
      appRegistry.unregister(connectorId)
      val packageInstalled = packageInstalled(app.packageName.orEmpty())
      if (packageInstalled == false) {
        approvalStore.revoke(connectorId)
        removeToolCache(connectorId)
      }
      candidates.remove(connectorId)
      reconnectJobs.remove(connectorId)?.cancel()
    }

    for (candidate in result.candidates) {
      val existing = externalApps[candidate.connectorId]
      val identityChanged = existing != null &&
        (existing.packageName != candidate.packageName || existing.signerSha256 != candidate.signerSha256)
      if (identityChanged) {
        existing!!.disconnect(
          status = ExternalConnectorStatus.TRUST_CHANGED,
          reason = "Package atau signer berubah; approval lama tidak berlaku.",
          clearDescriptors = true,
        )
        appRegistry.setAppActive(candidate.connectorId, false)
        appRegistry.unregister(candidate.connectorId)
        externalApps.remove(candidate.connectorId)
        removeToolCache(candidate.connectorId)
      }

      val cachedIdentity = cachedEntries.firstOrNull { it.connectorId == candidate.connectorId }
      if (cachedIdentity != null &&
        (cachedIdentity.packageName != candidate.packageName || cachedIdentity.signerSha256 != candidate.signerSha256)
      ) {
        removeToolCache(candidate.connectorId)
      }

      val app = ensureRegistered(candidate)
      val previous = candidates[candidate.connectorId]
      if (previous != null && previous != candidate) {
        app.disconnect(
          status = ExternalConnectorStatus.CONNECTING,
          reason = "Versi atau service berubah; daftar tool akan divalidasi ulang.",
          clearDescriptors = true,
        )
      }
      app.updateCandidate(candidate)
      candidates[candidate.connectorId] = candidate

      val approval = approvals.firstOrNull { it.connectorId == candidate.connectorId }
      if (matches(approval, candidate)) {
        app.setTrusted(true)
        if (approval!!.enabled) {
          if (app.isActive && app.status == ExternalConnectorStatus.ENABLED && previous == candidate) {
            // Keep the already validated binding; foreground refresh must not flap healthy services.
          } else {
            app.disconnect(
              status = ExternalConnectorStatus.CONNECTING,
              reason = "Memulihkan connector yang sebelumnya disetujui…",
            )
            pendingRestores += app to candidate
          }
        } else if (app.isActive) {
          appRegistry.setAppActive(candidate.connectorId, false)
          app.disconnect(reason = "Disetujui, tetapi sedang nonaktif.")
        }
      } else {
        appRegistry.setAppActive(candidate.connectorId, false)
        if (approval != null) {
          app.markTrustChanged()
        } else {
          app.setTrusted(false)
          app.disconnect(
            status = ExternalConnectorStatus.APPROVAL_REQUIRED,
            reason = "Belum disetujui; aplikasi eksternal dapat menjalankan kode sesuai tool yang dipilih.",
          )
        }
      }
    }
  }

  private fun ensureRegistered(candidate: ExternalConnectorCandidate): ExternalMcpApp {
    externalApps[candidate.connectorId]?.let { return it }
    val app =
      ExternalMcpApp(
        context = appContext,
        candidate = candidate,
        onChanged = { appRegistry.refreshApp(it) },
        onConnectionLost = ::scheduleReconnect,
        onToolsValidated = { validatedCandidate, descriptorJson, toolCount ->
          scope.launch { persistToolCache(validatedCandidate, descriptorJson, toolCount) }
        },
      )
    externalApps[candidate.connectorId] = app
    appRegistry.register(app)
    return app
  }

  private fun rejectBuiltInIdCollisions(
    raw: ExternalConnectorDiscoveryResult,
  ): ExternalConnectorDiscoveryResult {
    val builtInIds = appRegistry.appsState.value.filterNot { it.isExternal }.map { it.id }.toSet()
    val conflicts = raw.candidates.filter { it.connectorId in builtInIds }
    return ExternalConnectorDiscoveryResult(
      candidates = raw.candidates - conflicts.toSet(),
      issues = raw.issues + conflicts.map { candidate ->
        ExternalConnectorIssue(
          candidate.packageName,
          candidate.connectorId,
          "ID connector bentrok dengan aplikasi bawaan McpBase; connector ditolak.",
        )
      },
    )
  }

  private suspend fun publishDiscoveryResult(result: ExternalConnectorDiscoveryResult) {
    _discoveryState.value =
      _discoveryState.value.copy(
        isScanning = false,
        result = result,
        discoveredConnectorSnapshots = loadDiscoverySnapshots(),
      )
  }

  private suspend fun recordDiscoverySnapshots(candidates: List<ExternalConnectorCandidate>) {
    val observedAt = System.currentTimeMillis()
    for (candidate in candidates) {
      try {
        discoverySnapshotStore.record(candidate, observedAt)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        // History is passive and must never block live discovery or connector activation.
      }
    }
  }

  private suspend fun loadDiscoverySnapshots(): List<ExternalConnectorDiscoverySnapshot> =
    try {
      discoverySnapshotStore.all()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      emptyList()
    }

  private suspend fun loadCacheEntries(): List<ExternalConnectorToolCacheEntry> =
    try {
      toolCacheStore.all()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      emptyList()
    }

  private suspend fun loadCacheMetadata(): List<ExternalConnectorToolCacheMetadata> =
    loadCacheEntries()
      .map(ExternalConnectorToolCacheEntry::toMetadata)
      .sortedBy { it.connectorId }

  private suspend fun removeToolCache(connectorId: String) {
    try {
      toolCacheStore.remove(connectorId)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      return
    }
    _discoveryState.value = _discoveryState.value.copy(cachedToolLists = loadCacheMetadata())
  }

  private suspend fun persistToolCache(
    candidate: ExternalConnectorCandidate,
    descriptorJson: String,
    toolCount: Int,
  ) = mutex.withLock {
    val app = externalApps[candidate.connectorId] ?: return@withLock
    val currentCandidate = candidates[candidate.connectorId] ?: return@withLock
    val approval = approvalStore.current().firstOrNull { it.connectorId == candidate.connectorId }
    if (currentCandidate != candidate || !app.isTrusted || !matches(approval, candidate)) return@withLock

    val entry =
      ExternalConnectorToolCacheEntry(
        connectorId = candidate.connectorId,
        packageName = candidate.packageName,
        signerSha256 = candidate.signerSha256,
        contractVersion = candidate.contractVersion,
        versionName = candidate.versionName,
        versionCode = candidate.versionCode,
        fetchedAtEpochMillis = System.currentTimeMillis(),
        toolCount = toolCount,
        descriptorJson = descriptorJson,
      )
    try {
      toolCacheStore.save(entry)
      _discoveryState.value = _discoveryState.value.copy(cachedToolLists = loadCacheMetadata())
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      // Cache failure must never block a successfully validated live connector.
    }
  }

  private fun isBuiltInId(connectorId: String): Boolean =
    appRegistry.appsState.value.any { !it.isExternal && it.id == connectorId }

  private fun matches(
    approval: ExternalConnectorApproval?,
    candidate: ExternalConnectorCandidate,
  ): Boolean =
    approval != null &&
      approval.packageName == candidate.packageName &&
      approval.connectorId == candidate.connectorId &&
      approval.signerSha256 == candidate.signerSha256

  private fun packageInstalled(packageName: String): Boolean? =
    try {
      @Suppress("DEPRECATION")
      packageManager.getPackageInfo(packageName, 0)
      true
    } catch (_: PackageManager.NameNotFoundException) {
      false
    } catch (_: SecurityException) {
      null
    }

  private fun scheduleReconnect(connectorId: String) {
    synchronized(reconnectLock) {
      if (reconnectJobs[connectorId]?.isActive == true) return
      val job = scope.launch(start = CoroutineStart.LAZY) {
      for (backoffMs in RECONNECT_BACKOFF_MS) {
        delay(backoffMs)
        val appAndCandidate = mutex.withLock {
          val app = externalApps[connectorId] ?: return@withLock null
          val candidate = candidates[connectorId] ?: return@withLock null
          val approval = approvalStore.current().firstOrNull { it.connectorId == connectorId }
          if (!matches(approval, candidate) || approval?.enabled != true) null else app to candidate
        } ?: return@launch
        val (app, candidate) = appAndCandidate
        if (app.connect()) {
          val activated = mutex.withLock {
            val stillCurrent = externalApps[connectorId] === app && candidates[connectorId] == candidate
            val approval = approvalStore.current().firstOrNull { it.connectorId == connectorId }
            if (stillCurrent && app.status == ExternalConnectorStatus.CONNECTED &&
              matches(approval, candidate) && approval?.enabled == true
            ) {
              appRegistry.setAppActive(connectorId, true)
              app.markEnabled()
              true
            } else {
              app.disconnect(reason = "Pilihan enable berubah selama reconnect.")
              false
            }
          }
          if (activated) return@launch
          return@launch
        }
      }
      mutex.withLock {
        externalApps[connectorId]?.setFailure("Reconnect berhenti setelah beberapa percobaan terbatas.")
      }
      }
      reconnectJobs[connectorId] = job
      job.invokeOnCompletion { reconnectJobs.remove(connectorId, job) }
      job.start()
    }
  }

  companion object {
    private val RECONNECT_BACKOFF_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)
  }
}
