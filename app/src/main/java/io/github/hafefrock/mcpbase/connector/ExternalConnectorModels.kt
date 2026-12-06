package io.github.hafefrock.mcpbase.connector

import android.content.ComponentName

/** A service found by PackageManager whose manifest metadata and signer passed local validation. */
data class ExternalConnectorCandidate(
  val componentName: ComponentName,
  val packageName: String,
  val connectorId: String,
  val appName: String,
  val displayName: String,
  val contractVersion: Int,
  val capabilities: Set<String>,
  val requiresApproval: Boolean,
  val versionName: String,
  val versionCode: Long,
  val signerSha256: String,
)

data class ExternalConnectorIssue(
  val packageName: String,
  val connectorId: String?,
  val reason: String,
)

data class ExternalConnectorDiscoveryResult(
  val candidates: List<ExternalConnectorCandidate>,
  val issues: List<ExternalConnectorIssue>,
)

data class ExternalConnectorDiscoveryUiState(
  val isScanning: Boolean = false,
  val result: ExternalConnectorDiscoveryResult? = null,
  val cachedToolLists: List<ExternalConnectorToolCacheMetadata> = emptyList(),
  val discoveredConnectorSnapshots: List<ExternalConnectorDiscoverySnapshot> = emptyList(),
)

data class ExternalConnectorApproval(
  val packageName: String,
  val connectorId: String,
  val signerSha256: String,
  val enabled: Boolean,
)

enum class ExternalConnectorStatus {
  DISCOVERED,
  APPROVAL_REQUIRED,
  CONNECTING,
  CONNECTED,
  ENABLED,
  DISABLED,
  ERROR,
  TRUST_CHANGED,
}
