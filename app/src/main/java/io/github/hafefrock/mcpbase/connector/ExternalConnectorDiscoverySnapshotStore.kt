package io.github.hafefrock.mcpbase.connector

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Passive record of a connector identity seen by live PackageManager discovery. */
data class ExternalConnectorDiscoverySnapshot(
  val connectorId: String,
  val packageName: String,
  val appName: String,
  val displayName: String,
  val serviceClassName: String,
  val contractVersion: Int,
  val versionName: String,
  val versionCode: Long,
  val signerSha256: String,
  val firstSeenEpochMillis: Long,
  val lastSeenEpochMillis: Long,
)

interface ExternalConnectorDiscoverySnapshotStore {
  suspend fun all(): List<ExternalConnectorDiscoverySnapshot>

  suspend fun record(
    candidate: ExternalConnectorCandidate,
    observedAtEpochMillis: Long,
  )
}

private val Context.externalConnectorDiscoverySnapshotDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_external_connector_discovery_history")

class DataStoreExternalConnectorDiscoverySnapshotStore(
  context: Context,
) : ExternalConnectorDiscoverySnapshotStore {
  private val dataStore = context.applicationContext.externalConnectorDiscoverySnapshotDataStore
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun all(): List<ExternalConnectorDiscoverySnapshot> =
    dataStore.data.first().asMap().mapNotNull { (key, value) ->
      if (!key.name.startsWith(KEY_PREFIX)) return@mapNotNull null
      decode(value as? String ?: return@mapNotNull null)
    }.sortedByDescending(ExternalConnectorDiscoverySnapshot::lastSeenEpochMillis)

  override suspend fun record(
    candidate: ExternalConnectorCandidate,
    observedAtEpochMillis: Long,
  ) {
    require(observedAtEpochMillis > 0L)
    val key = snapshotKey(candidate)
    dataStore.edit { preferences ->
      val previous = preferences[key]?.let(::decode)
      val snapshot =
        ExternalConnectorDiscoverySnapshot(
          connectorId = candidate.connectorId,
          packageName = candidate.packageName,
          appName = candidate.appName,
          displayName = candidate.displayName,
          serviceClassName = candidate.componentName.className,
          contractVersion = candidate.contractVersion,
          versionName = candidate.versionName,
          versionCode = candidate.versionCode,
          signerSha256 = candidate.signerSha256,
          firstSeenEpochMillis = previous?.firstSeenEpochMillis ?: observedAtEpochMillis,
          lastSeenEpochMillis = maxOf(previous?.lastSeenEpochMillis ?: observedAtEpochMillis, observedAtEpochMillis),
        )
      validate(snapshot)
      preferences[key] = encode(snapshot)

      val storedKeys = preferences.asMap().keys.filter { it.name.startsWith(KEY_PREFIX) }
      if (storedKeys.size > MAX_SNAPSHOTS) {
        val oldestKeys =
          storedKeys.mapNotNull { storedKey ->
            val snapshotValue = preferences[ stringPreferencesKey(storedKey.name) ] ?: return@mapNotNull null
            val snapshot = decode(snapshotValue) ?: return@mapNotNull null
            storedKey.name to snapshot.lastSeenEpochMillis
          }.sortedBy { it.second }
        oldestKeys.take(storedKeys.size - MAX_SNAPSHOTS).forEach { (name, _) ->
          preferences.remove(stringPreferencesKey(name))
        }
      }
    }
  }

  private fun snapshotKey(candidate: ExternalConnectorCandidate) =
    stringPreferencesKey(
      "$KEY_PREFIX${candidate.connectorId}_${candidate.packageName}_${candidate.signerSha256}"
    )

  private fun encode(snapshot: ExternalConnectorDiscoverySnapshot): String =
    buildJsonObject {
      put("connectorId", snapshot.connectorId)
      put("packageName", snapshot.packageName)
      put("appName", snapshot.appName)
      put("displayName", snapshot.displayName)
      put("serviceClassName", snapshot.serviceClassName)
      put("contractVersion", snapshot.contractVersion)
      put("versionName", snapshot.versionName)
      put("versionCode", snapshot.versionCode)
      put("signerSha256", snapshot.signerSha256)
      put("firstSeenEpochMillis", snapshot.firstSeenEpochMillis)
      put("lastSeenEpochMillis", snapshot.lastSeenEpochMillis)
    }.toString()

  private fun decode(encoded: String): ExternalConnectorDiscoverySnapshot? =
    runCatching {
      val value = json.parseToJsonElement(encoded).jsonObject
      ExternalConnectorDiscoverySnapshot(
        connectorId = value.requiredString("connectorId"),
        packageName = value.requiredString("packageName"),
        appName = value.requiredString("appName"),
        displayName = value.requiredString("displayName"),
        serviceClassName = value.requiredString("serviceClassName"),
        contractVersion = value.requiredInt("contractVersion"),
        versionName = value.requiredString("versionName"),
        versionCode = value.requiredLong("versionCode"),
        signerSha256 = value.requiredString("signerSha256"),
        firstSeenEpochMillis = value.requiredLong("firstSeenEpochMillis"),
        lastSeenEpochMillis = value.requiredLong("lastSeenEpochMillis"),
      ).also(::validate)
    }.getOrNull()

  private fun validate(snapshot: ExternalConnectorDiscoverySnapshot) {
    require(McpConnectorContract.isValidConnectorId(snapshot.connectorId))
    require(McpConnectorContract.isValidAndroidPackageName(snapshot.packageName))
    require(McpConnectorContract.isValidSha256Fingerprint(snapshot.signerSha256))
    require(snapshot.contractVersion > 0)
    require(snapshot.appName.isNotBlank())
    require(snapshot.displayName.isNotBlank())
    require(snapshot.serviceClassName.isNotBlank())
    require(snapshot.versionName.isNotBlank() && McpConnectorContract.utf8ByteSize(snapshot.versionName) <= MAX_VERSION_NAME_UTF8_BYTES)
    require(snapshot.versionCode >= 0L)
    require(snapshot.firstSeenEpochMillis > 0L)
    require(snapshot.lastSeenEpochMillis >= snapshot.firstSeenEpochMillis)
  }

  private fun JsonObject.requiredString(key: String): String =
    this[key]?.jsonPrimitive?.content?.takeIf(String::isNotBlank)
      ?: throw IllegalArgumentException("Field snapshot $key tidak valid.")

  private fun JsonObject.requiredInt(key: String): Int =
    this[key]?.jsonPrimitive?.intOrNull
      ?: throw IllegalArgumentException("Field snapshot $key tidak valid.")

  private fun JsonObject.requiredLong(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull
      ?: throw IllegalArgumentException("Field snapshot $key tidak valid.")

  companion object {
    private const val KEY_PREFIX = "discovered_connector_"
    private const val MAX_SNAPSHOTS = 128
    private const val MAX_VERSION_NAME_UTF8_BYTES = 128
  }
}

class InMemoryExternalConnectorDiscoverySnapshotStore(
  initialSnapshots: List<ExternalConnectorDiscoverySnapshot> = emptyList(),
) : ExternalConnectorDiscoverySnapshotStore {
  private val snapshots = LinkedHashMap(initialSnapshots.associateBy(::identityKey))

  override suspend fun all(): List<ExternalConnectorDiscoverySnapshot> =
    snapshots.values.sortedByDescending(ExternalConnectorDiscoverySnapshot::lastSeenEpochMillis)

  override suspend fun record(
    candidate: ExternalConnectorCandidate,
    observedAtEpochMillis: Long,
  ) {
    require(observedAtEpochMillis > 0L)
    val key = identityKey(candidate.connectorId, candidate.packageName, candidate.signerSha256)
    val previous = snapshots[key]
    snapshots[key] =
      ExternalConnectorDiscoverySnapshot(
        connectorId = candidate.connectorId,
        packageName = candidate.packageName,
        appName = candidate.appName,
        displayName = candidate.displayName,
        serviceClassName = candidate.componentName.className,
        contractVersion = candidate.contractVersion,
        versionName = candidate.versionName,
        versionCode = candidate.versionCode,
        signerSha256 = candidate.signerSha256,
        firstSeenEpochMillis = previous?.firstSeenEpochMillis ?: observedAtEpochMillis,
        lastSeenEpochMillis = maxOf(previous?.lastSeenEpochMillis ?: observedAtEpochMillis, observedAtEpochMillis),
      )
  }

  private fun identityKey(snapshot: ExternalConnectorDiscoverySnapshot): String =
    identityKey(snapshot.connectorId, snapshot.packageName, snapshot.signerSha256)

  private fun identityKey(connectorId: String, packageName: String, signerSha256: String): String =
    "$connectorId|$packageName|$signerSha256"
}
