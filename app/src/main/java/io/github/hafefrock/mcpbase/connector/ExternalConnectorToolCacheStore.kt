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

/** Persisted descriptor snapshot; it is metadata/history only and is never registered as live tools. */
data class ExternalConnectorToolCacheEntry(
  val connectorId: String,
  val packageName: String,
  val signerSha256: String,
  val contractVersion: Int,
  val versionName: String,
  val versionCode: Long,
  val fetchedAtEpochMillis: Long,
  val toolCount: Int,
  val descriptorJson: String,
) {
  fun toMetadata(): ExternalConnectorToolCacheMetadata =
    ExternalConnectorToolCacheMetadata(
      connectorId = connectorId,
      packageName = packageName,
      versionName = versionName,
      versionCode = versionCode,
      fetchedAtEpochMillis = fetchedAtEpochMillis,
      toolCount = toolCount,
    )
}

data class ExternalConnectorToolCacheMetadata(
  val connectorId: String,
  val packageName: String,
  val versionName: String,
  val versionCode: Long,
  val fetchedAtEpochMillis: Long,
  val toolCount: Int,
)

interface ExternalConnectorToolCacheStore {
  suspend fun all(): List<ExternalConnectorToolCacheEntry>

  suspend fun save(entry: ExternalConnectorToolCacheEntry)

  suspend fun remove(connectorId: String)
}

private val Context.externalConnectorToolCacheDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_external_connector_tool_cache")

class DataStoreExternalConnectorToolCacheStore(
  context: Context,
) : ExternalConnectorToolCacheStore {
  private val dataStore = context.applicationContext.externalConnectorToolCacheDataStore
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun all(): List<ExternalConnectorToolCacheEntry> =
    dataStore.data.first().asMap().mapNotNull { (key, value) ->
      if (!key.name.startsWith(CACHE_KEY_PREFIX)) return@mapNotNull null
      decode(value as? String ?: return@mapNotNull null)
    }

  override suspend fun save(entry: ExternalConnectorToolCacheEntry) {
    validate(entry)
    val descriptor = json.parseToJsonElement(entry.descriptorJson)
    val encoded =
      buildJsonObject {
        put("formatVersion", CACHE_FORMAT_VERSION)
        put("connectorId", entry.connectorId)
        put("packageName", entry.packageName)
        put("signerSha256", entry.signerSha256)
        put("contractVersion", entry.contractVersion)
        put("versionName", entry.versionName)
        put("versionCode", entry.versionCode)
        put("fetchedAtEpochMillis", entry.fetchedAtEpochMillis)
        put("toolCount", entry.toolCount)
        put("descriptor", descriptor)
      }.toString()
    dataStore.edit { preferences ->
      preferences[cacheKey(entry.connectorId)] = encoded
    }
  }

  override suspend fun remove(connectorId: String) {
    if (!McpConnectorContract.isValidConnectorId(connectorId)) return
    dataStore.edit { preferences -> preferences.remove(cacheKey(connectorId)) }
  }

  private fun decode(encoded: String): ExternalConnectorToolCacheEntry? =
    runCatching {
      val value = json.parseToJsonElement(encoded).jsonObject
      val entry =
        ExternalConnectorToolCacheEntry(
          connectorId = value.requiredString("connectorId"),
          packageName = value.requiredString("packageName"),
          signerSha256 = value.requiredString("signerSha256"),
          contractVersion = value.requiredInt("contractVersion"),
          versionName = value.requiredString("versionName"),
          versionCode = value.requiredLong("versionCode"),
          fetchedAtEpochMillis = value.requiredLong("fetchedAtEpochMillis"),
          toolCount = value.requiredInt("toolCount"),
          descriptorJson = (value["descriptor"] as? JsonObject)?.toString()
            ?: throw IllegalArgumentException("Cache descriptor harus berupa object."),
        )
      require(value.requiredInt("formatVersion") == CACHE_FORMAT_VERSION) { "Format cache connector tidak didukung." }
      validate(entry)
      entry
    }.getOrNull()

  private fun validate(entry: ExternalConnectorToolCacheEntry) {
    require(McpConnectorContract.isValidConnectorId(entry.connectorId))
    require(McpConnectorContract.isValidAndroidPackageName(entry.packageName))
    require(McpConnectorContract.isValidSha256Fingerprint(entry.signerSha256))
    require(entry.contractVersion == McpConnectorContract.CONTRACT_VERSION)
    require(entry.versionName.isNotBlank() && McpConnectorContract.utf8ByteSize(entry.versionName) <= MAX_VERSION_NAME_UTF8_BYTES)
    require(entry.versionCode >= 0L && entry.fetchedAtEpochMillis > 0L)
    require(entry.toolCount in 0..McpConnectorContract.MAX_TOOL_COUNT)
    McpConnectorContract.requireWithinUtf8Limit(
      entry.descriptorJson,
      McpConnectorContract.MAX_TOOL_LIST_UTF8_BYTES,
      "cached descriptor",
    )
    val parsedTools = ExternalConnectorToolDescriptorParser.parse(entry.descriptorJson, entry.connectorId)
    require(parsedTools.size == entry.toolCount) { "Jumlah tool cache tidak cocok dengan descriptor." }
  }

  private fun JsonObject.requiredString(key: String): String =
    this[key]?.jsonPrimitive?.content
      ?: throw IllegalArgumentException("Field cache $key tidak valid.")

  private fun JsonObject.requiredInt(key: String): Int =
    this[key]?.jsonPrimitive?.intOrNull
      ?: throw IllegalArgumentException("Field cache $key tidak valid.")

  private fun JsonObject.requiredLong(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull
      ?: throw IllegalArgumentException("Field cache $key tidak valid.")

  private fun cacheKey(connectorId: String) = stringPreferencesKey(CACHE_KEY_PREFIX + connectorId)

  companion object {
    private const val CACHE_KEY_PREFIX = "tool_snapshot_"
    private const val CACHE_FORMAT_VERSION = 1
    private const val MAX_VERSION_NAME_UTF8_BYTES = 128
  }
}

class InMemoryExternalConnectorToolCacheStore(
  initialEntries: List<ExternalConnectorToolCacheEntry> = emptyList(),
) : ExternalConnectorToolCacheStore {
  private val entries = LinkedHashMap(initialEntries.associateBy { it.connectorId })

  override suspend fun all(): List<ExternalConnectorToolCacheEntry> = entries.values.toList()

  override suspend fun save(entry: ExternalConnectorToolCacheEntry) {
    entries[entry.connectorId] = entry
  }

  override suspend fun remove(connectorId: String) {
    entries.remove(connectorId)
  }
}
