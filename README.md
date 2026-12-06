# McpBase

Pondasi server **Model Context Protocol (MCP)** lokal untuk Android (`minSdk 26`, Kotlin + Jetpack Compose + Material 3) yang melayani banyak aplikasi melalui **satu endpoint** Streamable HTTP (`127.0.0.1:8765`) beserta lapisan tunnel publik.

## Struktur Paket

Seluruh kode sumber berada di `app/src/main/java/io/github/hafefrock/mcpbase/`:

- `server/` — Server HTTP Ktor CIO (hanya `127.0.0.1:8765`), negosiasi `protocolVersion`, router JSON-RPC 2.0 (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`), batas body 1 MB (`413`), `/health`, serta ring buffer log request 200 entri dengan path tersamar.
- `auth/` — Lapisan `AuthGate` terpisah (`BearerAndPathAuthGate`) yang mendukung header `Authorization: Bearer <token>` dan path `/mcp/{token}`, token acak 32 byte berawalan `mb_` dalam `EncryptedSharedPreferences`, perbandingan `MessageDigest.isEqual`, dan penolakan token lewat query string.
- `apps/` — Interface `McpApp`, `AppRegistry` untuk menggabungkan tools berawalan `<id>_`, dan contoh `DemoMcpApp` (`demo_ping`, `demo_echo`).
- `tunnel/` — Abstraksi `TunnelProvider`, `ManualTunnelProvider`, `SshTunnelProvider` (`sshj` ke `localhost.run` dengan reconnect backoff & parser URL `.lhr.life`), `CloudflareTunnelProvider` (quick tunnel `cloudflared`) dan `ZrokTunnelProvider` (`zrok2` dengan nama reserved sehingga alamat publik tetap; token akun dan nama diisi di Pengaturan, disimpan terenkripsi), keduanya menjalankan program yang dibundel di APK sebagai `libcloudflared.so` / `libzrok2.so` dengan reconnect backoff, serta `TunnelRegistry` (DataStore).
- `service/` — `McpForegroundService` (`foregroundServiceType="specialUse"`) yang mengelola siklus hidup server & tunnel sekaligus memperbarui notifikasi. Layanan ini juga memantau jaringan bawaan (`NetworkRestartPolicy`, `NetworkMonitor`) dan memulai ulang tunnel saat internet kembali setelah putus, saat jaringan berpindah (misalnya Wi-Fi ke data seluler), atau saat tunnel berstatus Error ketika jaringan tersedia.
- `ui/` — Antarmuka Material 3 tema gelap dengan 3 tab (`Beranda`, `Aplikasi`, `Pengaturan`), bottom sheet salin pengaturan klien MCP, dan layar log request.

## Cara Build dan Menjalankan Test

Pastikan Android SDK dan JDK 17+ tersedia, lalu jalankan dari direktori root proyek:

```bash
# Build APK debug
gradle :app:assembleDebug

# Jalankan seluruh unit test JVM
gradle :app:testDebugUnitTest
```

> Catatan: Jangan simpan API key atau rahasia di dalam kode sumber. File `.env`, `local.properties`, dan keystore sudah dikecualikan di `.gitignore`.

## Cara Menambah `McpApp` Baru

1. Buat satu file Kotlin baru di `app/src/main/java/io/github/hafefrock/mcpbase/apps/`, misalnya `NotesMcpApp.kt`, yang mengimplementasikan `McpApp`:

```kotlin
package io.github.hafefrock.mcpbase.apps

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class NotesMcpApp(initialActive: Boolean = true) : McpApp {
  override val id: String = "notes"
  override val name: String = "Notes"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> = listOf(
    McpToolDefinition(
      name = "list",
      description = "Mengambil daftar catatan.",
      inputSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {}
      },
    )
  )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "list" -> McpToolResult(listOf(McpToolContent(text = "Catatan 1")))
      else -> McpToolResult(listOf(McpToolContent(text = "Tool tidak dikenal")), isError = true)
    }
  }
}
```

2. Daftarkan instance aplikasi tersebut di `McpBaseContainer.kt`:

```kotlin
val appRegistry: AppRegistry = AppRegistry(
  initialApps = listOf(DemoMcpApp(), NotesMcpApp()),
)
```

Setelah terdaftar, tools akan otomatis diekspos di `tools/list` sebagai `notes_list` saat aktif, dan muncul di tab **Aplikasi**.

## Cara Menambah `TunnelProvider` Baru

1. Buat kelas baru di `app/src/main/java/io/github/hafefrock/mcpbase/tunnel/` yang mengimplementasikan `TunnelProvider`:

```kotlin
package io.github.hafefrock.mcpbase.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CustomTunnelProvider : TunnelProvider {
  override val id: String = "custom"
  override val displayName: String = "Custom Tunnel"

  private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
  override val state: StateFlow<TunnelState> = _state.asStateFlow()

  override suspend fun start(localPort: Int) {
    _state.value = TunnelState.Starting
    // Jalankan proses/koneksi tunnel ke 127.0.0.1:$localPort lalu emit Running(publicUrl)
  }

  override suspend fun stop() {
    // Hentikan tunnel dan kembalikan ke Idle
    _state.value = TunnelState.Idle
  }
}
```

2. Tambahkan instance provider tersebut ke `tunnelRegistry` di `McpBaseContainer.kt`:

```kotlin
val tunnelRegistry = TunnelRegistry(
  providers = listOf(
    manualTunnelProvider,
    sshTunnelProvider,
    cloudflareTunnelProvider,
    zrokTunnelProvider,
    CustomTunnelProvider(),
  ),
  prefsStore = tunnelPreferencesStore,
)
```

Provider baru akan langsung tersedia di dropdown **Pengaturan -> TUNNEL -> Penyedia** dan tersimpan otomatis di DataStore.
