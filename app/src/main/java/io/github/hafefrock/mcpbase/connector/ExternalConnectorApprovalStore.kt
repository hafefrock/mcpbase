package io.github.hafefrock.mcpbase.connector

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface ExternalConnectorApprovalStore {
  val approvals: Flow<Set<ExternalConnectorApproval>>

  suspend fun current(): Set<ExternalConnectorApproval>

  /** Records an explicit user decision for this exact installed signer identity. */
  suspend fun approve(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  )

  suspend fun setEnabled(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  ): Boolean

  suspend fun revoke(connectorId: String)
}

private val Context.externalConnectorDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "mcpbase_external_connectors")

class DataStoreExternalConnectorApprovalStore(
  context: Context,
) : ExternalConnectorApprovalStore {
  private val dataStore = context.applicationContext.externalConnectorDataStore

  override val approvals: Flow<Set<ExternalConnectorApproval>> =
    dataStore.data.map { preferences ->
      preferences[KEY_APPROVALS].orEmpty().mapNotNull(::decode).toSet()
    }

  override suspend fun current(): Set<ExternalConnectorApproval> = approvals.first()

  override suspend fun approve(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  ) {
    val approval = ExternalConnectorApproval(packageName, connectorId, signerSha256, enabled)
    dataStore.edit { preferences ->
      val updated = preferences[KEY_APPROVALS].orEmpty().mapNotNull(::decode)
        .filterNot { it.connectorId == connectorId }
        .toMutableSet()
      updated += approval
      preferences[KEY_APPROVALS] = updated.map(::encode).toSet()
    }
  }

  override suspend fun setEnabled(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  ): Boolean {
    var updatedIdentity = false
    dataStore.edit { preferences ->
      val existing = preferences[KEY_APPROVALS].orEmpty().mapNotNull(::decode)
      val matching = existing.firstOrNull {
        it.packageName == packageName &&
          it.connectorId == connectorId &&
          it.signerSha256 == signerSha256
      }
      if (matching != null) {
        updatedIdentity = true
        preferences[KEY_APPROVALS] =
          (existing - matching + matching.copy(enabled = enabled)).map(::encode).toSet()
      }
    }
    return updatedIdentity
  }

  override suspend fun revoke(connectorId: String) {
    dataStore.edit { preferences ->
      preferences[KEY_APPROVALS] =
        preferences[KEY_APPROVALS].orEmpty().mapNotNull(::decode)
          .filterNot { it.connectorId == connectorId }
          .map(::encode)
          .toSet()
    }
  }

  private fun encode(approval: ExternalConnectorApproval): String =
    listOf(
      approval.packageName,
      approval.connectorId,
      approval.signerSha256,
      approval.enabled.toString(),
    ).joinToString(DELIMITER)

  private fun decode(value: String): ExternalConnectorApproval? {
    val fields = value.split(DELIMITER)
    if (fields.size != 4 || fields[3] !in setOf("true", "false")) return null
    if (!McpConnectorContract.isValidAndroidPackageName(fields[0])) return null
    if (!McpConnectorContract.isValidConnectorId(fields[1])) return null
    if (!McpConnectorContract.isValidSha256Fingerprint(fields[2])) return null
    return ExternalConnectorApproval(
      packageName = fields[0],
      connectorId = fields[1],
      signerSha256 = fields[2],
      enabled = fields[3].toBoolean(),
    )
  }

  companion object {
    private val KEY_APPROVALS = stringSetPreferencesKey("approved_connectors")
    private const val DELIMITER = "|"
  }
}

class InMemoryExternalConnectorApprovalStore(
  initialApprovals: Set<ExternalConnectorApproval> = emptySet(),
) : ExternalConnectorApprovalStore {
  private val mutableApprovals = MutableStateFlow(initialApprovals)
  override val approvals: Flow<Set<ExternalConnectorApproval>> = mutableApprovals.asStateFlow()

  override suspend fun current(): Set<ExternalConnectorApproval> = mutableApprovals.value

  override suspend fun approve(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  ) {
    mutableApprovals.value =
      mutableApprovals.value.filterNot { it.connectorId == connectorId }.toSet() +
        ExternalConnectorApproval(packageName, connectorId, signerSha256, enabled)
  }

  override suspend fun setEnabled(
    packageName: String,
    connectorId: String,
    signerSha256: String,
    enabled: Boolean,
  ): Boolean {
    val existing = mutableApprovals.value.firstOrNull {
      it.packageName == packageName &&
        it.connectorId == connectorId &&
        it.signerSha256 == signerSha256
    } ?: return false
    mutableApprovals.value = mutableApprovals.value - existing + existing.copy(enabled = enabled)
    return true
  }

  override suspend fun revoke(connectorId: String) {
    mutableApprovals.value = mutableApprovals.value.filterNot { it.connectorId == connectorId }.toSet()
  }
}
