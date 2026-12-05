package io.github.hafefrock.mcpbase.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hafefrock.mcpbase.McpBaseApplication

/** Baris pengaturan token dan domain untuk Cloudflare Named Tunnel (alamat tetap). */
@Composable
fun NamedTunnelSettingsRow() {
  val context = LocalContext.current
  val store =
    remember(context) {
      (context.applicationContext as McpBaseApplication).container.namedTunnelSettingsStore
    }
  val settings by store.settings.collectAsState()
  val colorScheme = MaterialTheme.colorScheme
  var showDialog by remember { mutableStateOf(false) }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 56.dp)
        .clickable { showDialog = true }
        .padding(horizontal = 16.dp, vertical = 14.dp)
        .testTag("settings_named_tunnel_row"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = "Token dan domain",
      style = MaterialTheme.typography.bodyLarge,
      color = colorScheme.onSurface,
      modifier = Modifier.padding(end = 16.dp),
    )
    Text(
      text = if (settings.isComplete) settings.hostname else "Belum diisi",
      style = MaterialTheme.typography.bodyMedium,
      color = if (settings.isComplete) colorScheme.primary else colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }

  if (showDialog) {
    var tokenDraft by remember { mutableStateOf("") }
    var hostDraft by remember(settings.hostname) { mutableStateOf(settings.hostname) }
    val hasSavedToken = settings.token.isNotBlank()
    val canSave = hostDraft.isNotBlank() && (tokenDraft.isNotBlank() || hasSavedToken)

    AlertDialog(
      onDismissRequest = { showDialog = false },
      containerColor = colorScheme.surface,
      titleContentColor = colorScheme.onSurface,
      textContentColor = colorScheme.onSurfaceVariant,
      title = { Text("Token dan domain") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedTextField(
            value = tokenDraft,
            onValueChange = { tokenDraft = it },
            label = { Text("Token tunnel") },
            placeholder = {
              Text(
                if (hasSavedToken) "Tersimpan. Kosongkan untuk tetap memakainya."
                else "Tempel token dari dasbor Cloudflare"
              )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("named_tunnel_token_input"),
          )
          OutlinedTextField(
            value = hostDraft,
            onValueChange = { hostDraft = it },
            label = { Text("Alamat domain") },
            placeholder = { Text("mcp.domainmu.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("named_tunnel_host_input"),
          )
          Text(
            text = "Alamat domain harus sama dengan Public Hostname yang kamu atur di Cloudflare. " +
              "Matikan lalu nyalakan lagi server agar pengaturan baru dipakai.",
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
          )
          if (hasSavedToken || settings.hostname.isNotBlank()) {
            TextButton(
              onClick = {
                store.clear()
                showDialog = false
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("named_tunnel_clear_button"),
            ) {
              Text("Hapus token dan domain", color = colorScheme.error)
            }
          }
          Spacer(modifier = Modifier.height(0.dp))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text("Batal", color = colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        TextButton(
          enabled = canSave,
          onClick = {
            store.save(tokenDraft.ifBlank { null }, hostDraft)
            showDialog = false
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("named_tunnel_save_button"),
        ) {
          Text("Simpan", color = if (canSave) colorScheme.primary else colorScheme.onSurfaceVariant)
        }
      },
    )
  }
}
