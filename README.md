# McpBase

McpBase adalah fondasi server **Model Context Protocol (MCP)** lokal untuk Android. Aplikasi ini menjalankan satu server Streamable HTTP berbasis Ktor pada `127.0.0.1:8765` secara default, mengekspos beberapa aplikasi MCP melalui satu endpoint, dan menyediakan pilihan tunnel agar endpoint tersebut dapat diakses dari luar perangkat.

McpBase memang dirancang untuk otomasi perangkat yang kuat. Dengan izin dan konfigurasi yang sesuai, MCP client dapat membaca/menulis file, membaca serta mengontrol UI Android, membuka aplikasi, mengakses informasi perangkat, menjalankan perintah melalui Termux, dan menggunakan tunnel publik. Kemampuan tersebut adalah bagian inti dari desain aplikasi, bukan fitur sampingan.

## Fitur utama

- Server MCP Streamable HTTP lokal pada `127.0.0.1:8765` secara default, dengan port yang dapat diubah dari composition root.
- JSON-RPC MCP dengan dukungan `initialize`, `notifications/initialized`, `ping`, `tools/list`, dan `tools/call`.
- Satu endpoint untuk banyak aplikasi MCP dengan penamaan tool `<app_id>_<tool_name>`.
- Autentikasi melalui header `Authorization: Bearer <token>` atau token pada path `/mcp/{token}`.
- Token acak berawalan `mb_`, disimpan menggunakan encrypted storage Android, dan dapat dibuat ulang dari Pengaturan.
- Batas ukuran request body 1 MiB dan ring buffer log request lokal dengan path yang disamarkan.
- Foreground service untuk menjaga server dan tunnel tetap aktif saat aplikasi berada di latar belakang.
- Pemantauan perubahan koneksi dan restart tunnel ketika jaringan berubah atau kembali tersedia.
- Tunnel manual, SSH ke `localhost.run`, Cloudflare Quick Tunnel, dan zrok.
- Antarmuka Compose Material 3 dengan tab Beranda, Aplikasi, Pengaturan, dan log request.

## MCP apps bawaan

Aplikasi MCP didaftarkan di `McpBaseContainer.kt` dan dapat diaktifkan atau dinonaktifkan dari tab **Aplikasi**. Tool hanya diekspos ketika app terkait aktif dan prasyaratnya tersedia.

### Demo (`demo`)

Contoh app sederhana untuk pengujian integrasi MCP, termasuk tool seperti `demo_ping` dan `demo_echo`.

### Notes (`notes`)

Catatan lokal yang disimpan ke file JSON di private app storage. Cocok sebagai contoh app yang memiliki state persisten.

### Device (`device`)

Menyediakan informasi dan kontrol perangkat yang didukung aplikasi, seperti informasi baterai, perangkat, jaringan, volume, brightness, dan screen timeout. Ketersediaan operasi tertentu bergantung pada versi Android dan izin yang diberikan.

### Files (`files`)

Membaca, menulis, dan membuat daftar file melalui salah satu dari dua root yang dipilih pengguna:

- **SAF folder**: folder yang dipilih melalui Android Storage Access Framework.
- **Device storage**: penyimpanan perangkat ketika izin All Files Access tersedia.

Tool Files memvalidasi path relatif dan menolak path absolut maupun segmen `.` dan `..` untuk mencegah keluar dari root yang dipilih. Operasi write adalah kemampuan yang disengaja; jangan aktifkan app ini jika MCP client tidak boleh memodifikasi file.

### Screen (`screen`)

Dengan Accessibility Service aktif, app ini dapat:

- membaca hierarki UI yang sedang terlihat;
- membaca teks, label, view ID, bounds, dan status interaktif;
- melakukan tap berdasarkan teks, content description, view ID, atau koordinat;
- memasukkan teks ke field yang sesuai;
- melakukan scroll;
- menjalankan aksi global seperti Back, Home, Recents, Notifications, dan Quick Settings;
- membuka aplikasi lain.

Kemampuan ini memang ditujukan untuk otomasi Android dan dapat berinteraksi dengan aplikasi lain sesuai izin accessibility yang diberikan.

### Termux (`termux`)

Mengirim perintah ke Termux melalui `com.termux.RUN_COMMAND`. Dukungan mencakup:

- menjalankan command melalui `bash -lc`;
- menjalankan executable dengan argument terpisah;
- menjalankan script;
- menentukan working directory;
- menunggu stdout, stderr, exit code, dan timeout;
- memasang package melalui alur Termux yang disediakan aplikasi.

Fitur ini memang dimaksudkan untuk eksekusi perintah perangkat melalui Termux. Gunakan hanya dengan MCP client yang Anda percaya.

### Installed Apps (`installed_apps`)

Menampilkan aplikasi yang tersedia untuk dijalankan dan membantu membuka aplikasi berdasarkan nama tampilan atau package name.

## Arsitektur paket

Seluruh kode utama berada di `app/src/main/java/io/github/hafefrock/mcpbase/`:

- `server/` — server HTTP Ktor CIO, routing MCP, JSON-RPC handler, `/health`, batas body, dan request log.
- `auth/` — `AuthGate`, bearer/path authentication, token generator, encrypted token store, dan masking token.
- `apps/` — interface `McpApp`, `AppRegistry`, app bawaan, bridge Android, SAF storage, accessibility service, dan Termux bridge.
- `tunnel/` — `TunnelProvider`, registry, preferences, SSH/Cloudflare/zrok provider, parser URL, reconnect policy, dan penyimpanan kredensial zrok terenkripsi.
- `service/` — foreground service, quick settings tile, network monitor, network restart policy, dan service preferences.
- `ui/` — layar Compose, client setup presets, view model, request log, serta tema cyberpunk.

## Endpoint HTTP

Server lokal menggunakan port `8765` secara default. Port diteruskan sebagai parameter tervalidasi ke `McpBaseContainer`, sehingga konfigurasi aplikasi dapat menggantinya tanpa mengubah routing MCP atau tunnel provider.

Untuk mengganti port, ubah construction root di `McpBaseApplication.kt`:

```kotlin
container = McpBaseContainer(this, serverPort = 9876)
```

Nilai port harus berada pada rentang `1..65535`. Jika tidak diberikan, aplikasi tetap menggunakan `8765`. Tunnel provider menerima port aktual dari state server, sehingga tunnel tetap diarahkan ke port yang dipilih.

| Method | Path | Auth | Keterangan |
|---|---|---|---|
| `GET` | `/health` | Tidak | Health check sederhana yang mengembalikan status server aktif. |
| `POST` | `/mcp` | Bearer header | Endpoint MCP utama. |
| `POST` | `/mcp/{token}` | Token path | Alternatif endpoint MCP dengan token pada path. |
| `GET` | `/mcp` atau `/mcp/{token}` | Tidak relevan | Mengembalikan `405 Method Not Allowed`; MCP menggunakan `POST`. |

Token melalui query string seperti `?token=...` atau `?access_token=...` ditolak. Untuk mengurangi kemungkinan token muncul pada log proxy atau tunnel, gunakan header `Authorization` jika client mendukungnya.

### JSON-RPC dan ketahanan tool

Setiap request MCP harus berupa satu objek JSON-RPC. Batch berupa array—termasuk batch kosong—belum didukung dan ditolak sebagai `Invalid Request` (`-32600`, HTTP 400); kirim setiap request sebagai POST terpisah. Error dispatch tool memakai kode JSON-RPC yang stabil dan pesan aman berbahasa Indonesia: input/tool/app tidak valid atau app nonaktif memakai `-32602`, kegagalan aplikasi/timeout memakai `-32000`, dan kesalahan internal tak terduga memakai `-32603`. Detail exception internal tidak dikirim ke client.

Registry memberi setiap pemanggilan tool batas waktu default 30 detik. Aplikasi dapat menentukan timeout khusus; tool Termux yang menerima `timeout_seconds` mempertahankan batas tool tersebut hingga 300 detik. Timeout membatalkan coroutine yang menunggu, tetapi tidak menjamin operasi yang sudah diteruskan ke aplikasi lain dapat dibatalkan atau dibalik. Periksa hasil operasi ber-efek-samping sebelum mengulanginya.

Log request lokal mencatat durasi, status HTTP, dan outcome (`Berhasil`, `Gagal`, atau `Waktu habis`) tanpa menyimpan argumen tool maupun detail exception.

`/health` tidak memerlukan autentikasi karena ditujukan untuk health check. Ketika tunnel publik aktif, endpoint tersebut juga dapat terlihat dari URL publik.

## Keamanan dan model penggunaan

McpBase sengaja memberikan kemampuan otomasi yang luas. Perlakukan MCP client dan URL tunnel sebagai akses administratif ke perangkat.

### Rekomendasi penggunaan

1. Gunakan token yang dibuat aplikasi dan jangan membagikannya di chat, issue, screenshot, atau repository.
2. Pilih MCP client yang Anda percaya sebelum mengaktifkan `Files`, `Screen`, atau `Termux`.
3. Gunakan header `Authorization: Bearer <token>` jika memungkinkan, bukan token pada URL path.
4. Aktifkan hanya app MCP dan permission yang benar-benar diperlukan.
5. Hentikan server atau tunnel ketika tidak digunakan.
6. Jika token dicurigai bocor, gunakan **Buat ulang token**. Token lama akan tidak berlaku.
7. Ingat bahwa token pada URL path dapat tercatat oleh proxy, tunnel provider, atau log pihak ketiga meskipun log internal aplikasi sudah melakukan masking.
8. Jangan mengekspos tunnel ke internet umum tanpa memahami bahwa request yang lolos autentikasi dapat membaca/menulis file, mengontrol UI, atau menjalankan command sesuai app yang aktif.

## Permission Android

Beberapa fitur memerlukan izin khusus dan tidak aktif sebelum izin diberikan:

- `INTERNET` dan `ACCESS_NETWORK_STATE` — server, tunnel, dan pemantauan jaringan.
- `FOREGROUND_SERVICE` dan `FOREGROUND_SERVICE_SPECIAL_USE` — menjaga server/tunnel berjalan sebagai foreground service.
- `POST_NOTIFICATIONS` — notifikasi status service pada versi Android yang memerlukannya.
- `MANAGE_EXTERNAL_STORAGE` — akses device storage untuk app `files` ketika mode All Files Access dipilih.
- Storage Access Framework — akses ke folder yang dipilih pengguna tanpa memberikan akses seluruh storage.
- `BIND_ACCESSIBILITY_SERVICE` — membaca dan mengontrol UI untuk app `screen`.
- `PACKAGE_USAGE_STATS` — informasi penggunaan aplikasi tertentu pada app `device`.
- `WRITE_SETTINGS` — operasi pengaturan perangkat tertentu seperti brightness atau screen timeout.
- `QUERY_ALL_PACKAGES` — menemukan aplikasi yang terpasang untuk app `installed_apps`.
- `com.termux.permission.RUN_COMMAND` — mengirim command ke Termux untuk app `termux`.

Android tetap meminta persetujuan pengguna untuk permission khusus melalui layar pengaturan sistem. Cabut permission tersebut dari Pengaturan Android jika fitur terkait tidak lagi diperlukan.

## Tunnel

Provider yang tersedia:

- **Manual** — memakai URL publik yang Anda masukkan sendiri.
- **SSH / localhost.run** — reverse forwarding melalui SSH dengan reconnect dan parser URL `.lhr.life`.
- **Cloudflare** — menjalankan `cloudflared` yang dibundel di APK sebagai `libcloudflared.so`.
- **zrok** — menjalankan `zrok2` yang dibundel di APK sebagai `libzrok2.so`, dengan reserved name agar alamat publik tetap.

Kredensial zrok disimpan secara terenkripsi. Tunnel diarahkan ke server lokal pada `127.0.0.1:<port>` sesuai konfigurasi; server tidak bind langsung ke `0.0.0.0`.

## Prasyarat development

- Android SDK dengan platform/build tools yang sesuai dengan `compileSdk` pada `app/build.gradle.kts`.
- JDK 17 atau lebih baru untuk menjalankan Gradle/Android Gradle Plugin.
- JDK lengkap yang menyediakan `javac`, bukan hanya Java runtime.
- `ANDROID_HOME` atau konfigurasi SDK Android yang valid.
- Perangkat/emulator Android untuk menjalankan aplikasi secara nyata.

Proyek ini tidak lagi menggunakan plugin Gradle `google-services` atau Secrets Gradle Plugin, dan tidak memerlukan `.env.example` maupun `GEMINI_API_KEY`. Konfigurasi lokal seperti `local.properties`, `.env`, dan keystore tetap tidak boleh di-commit.

## Build dan test

Jalankan dari root repository:

```bash
# Build APK debug
./gradlew :app:assembleDebug

# Jalankan unit test JVM
./gradlew :app:testDebugUnitTest

# Lihat daftar task Gradle
./gradlew tasks
```

Jika Android SDK tidak terdeteksi, atur `ANDROID_HOME` atau buat `local.properties` yang berisi path SDK lokal, misalnya:

```properties
sdk.dir=/path/ke/Android/Sdk
```

File `local.properties`, `.env`, dan keystore tidak boleh di-commit. Periksa `.gitignore` sebelum menambahkan file konfigurasi lokal.

## Menjalankan dan mengonfigurasi aplikasi

1. Build dan pasang APK debug pada perangkat Android.
2. Buka McpBase dan berikan permission yang diperlukan oleh fitur yang ingin digunakan.
3. Pilih app MCP yang ingin diaktifkan pada tab **Aplikasi**.
4. Pada tab **Pengaturan**, periksa token dan pilih tunnel jika client berada di luar perangkat.
5. Jalankan server dari Beranda.
6. Salin konfigurasi client dari bottom sheet konfigurasi MCP.
7. Uji koneksi menggunakan `/health`, lalu gunakan endpoint MCP dengan autentikasi.

Untuk integrasi Termux, pastikan Termux terpasang dari sumber yang kompatibel, permission `RUN_COMMAND` tersedia, dan konfigurasi Termux mengizinkan external apps sesuai kebutuhan integrasi.

## Menambah `McpApp` baru

1. Buat file Kotlin di `app/src/main/java/io/github/hafefrock/mcpbase/apps/` yang mengimplementasikan `McpApp`.
2. Gunakan ID yang unik dan stabil. Nama tool yang diekspos akan menjadi `<id>_<tool_name>`.
3. Definisikan `McpToolDefinition` dengan schema input yang ketat.
4. Validasi semua argument di `callTool` dan kembalikan `isError = true` untuk input tidak valid.
5. Daftarkan instance di `McpBaseContainer.kt`.
6. Tambahkan unit test untuk input valid, input invalid, state, dan operasi yang memiliki efek samping.

Untuk kontrak aplikasi Android eksternal (AIDL v1, metadata manifest, format JSON, batas payload, trust, dan penamaan tool), lihat [Spesifikasi External Connector v1](docs/EXTERNAL_CONNECTOR_CONTRACT.md). Discovery dan adapter Binder Fase 3 sudah tersedia, tetapi uji end-to-end dengan aplikasi connector terpisah masih menjadi pekerjaan lanjutan.

Untuk membuat connector pertama tanpa menyalin implementasi internal McpBase, gunakan [Connector Starter Kit](docs/CONNECTOR_STARTER_KIT.md). Paket tersebut berisi salinan AIDL v1, base `McpBoundService`, contoh `ping`/`echo`, metadata manifest, validasi argumen, error aman, cancellation, dan panduan lifecycle.

Contoh minimal:

```kotlin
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
        put("additionalProperties", false)
      },
    ),
  )

  override suspend fun callTool(
    toolName: String,
    arguments: JsonObject?,
  ): McpToolResult {
    return when (toolName) {
      "list" -> McpToolResult(listOf(McpToolContent(text = "Catatan 1")))
      else -> McpToolResult(
        listOf(McpToolContent(text = "Tool tidak dikenal")),
        isError = true,
      )
    }
  }
}
```

## Menambah `TunnelProvider` baru

1. Buat kelas di `app/src/main/java/io/github/hafefrock/mcpbase/tunnel/` yang mengimplementasikan `TunnelProvider`.
2. Kelola state `Idle`, `Starting`, `Running`, dan `Error` secara konsisten.
3. Pastikan proses/koneksi dihentikan pada `stop()` dan coroutine dapat dibatalkan.
4. Jangan menulis credential atau token ke log.
5. Tambahkan provider ke `tunnelRegistry` di `McpBaseContainer.kt`.
6. Tambahkan unit test untuk URL parser, start/stop, reconnect, error, dan redaction credential.

## Struktur test

Test berada di `app/src/test/java/io/github/hafefrock/mcpbase/` dan mencakup antara lain:

- `McpServerTest`
- `EncryptedTokenStoreRecoveryTest`
- `CloudflareUrlParserTest`
- `LhrLifeHostParserTest`
- `NetworkRestartPolicyTest`
- `SensitiveScreenGuardTest`
- `TunnelTest`
- `ZrokTunnelTest`
- `BuiltInAppsTest`
- `AppRegistryResilienceTest`

Sebelum membuat pull request, jalankan unit test dan verifikasi working tree:

```bash
./gradlew :app:testDebugUnitTest

git status --short
```

## Lisensi dan kontribusi

Periksa file lisensi repository dan lisensi binary/dependency yang dibundel sebelum mendistribusikan APK. Saat menambahkan app atau provider, sertakan dokumentasi permission, dampak keamanan, validasi input, dan test yang relevan.
