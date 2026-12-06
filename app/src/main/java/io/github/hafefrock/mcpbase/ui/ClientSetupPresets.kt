package io.github.hafefrock.mcpbase.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

enum class ClientSetupPreset(val label: String) {
  CLAUDE("Claude"),
  CHATGPT("ChatGPT"),
  GEMINI("Gemini"),
  GENERIC_JSON("JSON umum"),
}

object ClientSetupFormatter {
  fun normalizeBaseUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim().trimEnd('/')
    return trimmed.ifEmpty { "http://127.0.0.1:8765" }
  }

  fun format(preset: ClientSetupPreset, publicUrl: String, token: String): String {
    val baseUrl = normalizeBaseUrl(publicUrl)
    return when (preset) {
      ClientSetupPreset.CLAUDE ->
        "URL: $baseUrl/mcp\nHeader: Authorization: Bearer $token"
      // Hanya URL polos (tanpa awalan "URL:" atau catatan) supaya bisa langsung ditempel ke kolom
      // URL server MCP di ChatGPT. Petunjuk "No authentication" ada di subtitle baris preset.
      ClientSetupPreset.CHATGPT -> "$baseUrl/mcp/$token"
      ClientSetupPreset.GEMINI ->
        "URL: $baseUrl/mcp/$token\nCatatan: Tambahkan lewat Gemini web, Connected Apps"
      ClientSetupPreset.GENERIC_JSON ->
        buildJsonObject {
          putJsonObject("mcpServers") {
            putJsonObject("mcpbase") {
              put("url", "$baseUrl/mcp")
              putJsonObject("headers") {
                put("Authorization", "Bearer $token")
              }
            }
          }
        }.toString()
    }
  }
}

object SensitiveClipboard {
  private const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"

  fun copySensitive(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    val sensitiveKey =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ClipDescription.EXTRA_IS_SENSITIVE
      } else {
        EXTRA_IS_SENSITIVE_COMPAT
      }
    clip.description.extras = PersistableBundle().apply { putBoolean(sensitiveKey, true) }
    clipboard.setPrimaryClip(clip)
  }

  fun copyPlain(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
  }
}
