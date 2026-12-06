# McpBase External Connector Contract v1

Status: kontrak publik v1. McpBase menyediakan discovery, approval signer, binding AIDL, validasi descriptor, dan adapter umum; integrasi aktual tetap memerlukan connector pihak ketiga yang mengikuti kontrak ini.

## 1. Identitas dan discovery

Action service resmi adalah `com.hafefrock.mcpbase.MCP_TOOL_SERVICE`. Satu package hanya boleh menerbitkan satu service connector untuk satu `connector_id`.

`connector_id` adalah ID publik stabil milik produk connector, bukan package name. Bentuknya harus cocok dengan `^[a-z][a-z0-9-]{0,47}$`: huruf ASCII kecil di awal, lalu huruf kecil/angka/tanda hubung; underscore dicadangkan sebagai pemisah nama tool. Jangan mengubah ID setelah connector dirilis.

Package name harus berupa application ID Android huruf kecil, misalnya `com.example.notesconnector`, cocok dengan `^[a-z][a-z0-9]*(\.[a-z][a-z0-9_]*)+$`. McpBase mengambil package dari `PackageManager`, bukan mempercayai package name yang ditulis di metadata.

Semua metadata berikut wajib berada pada elemen `<service>` dan dibaca sebagai deklarasi yang belum tepercaya sampai verifikasi package/signature selesai:

| Metadata key | Tipe / isi | Aturan |
|---|---|---|
| `com.hafefrock.mcpbase.connector.ID` | string | `connector_id` sesuai pola di atas |
| `com.hafefrock.mcpbase.connector.APP_NAME` | string | nama package/aplikasi pemilik tool, maks. 128 byte UTF-8 |
| `com.hafefrock.mcpbase.connector.CONTRACT_VERSION` | integer/string angka | versi major kontrak; v1 adalah `1` |
| `com.hafefrock.mcpbase.connector.DISPLAY_NAME` | string | nama tampilan, maks. 256 byte UTF-8 |
| `com.hafefrock.mcpbase.connector.CAPABILITIES` | CSV string | capability dipisah koma, mis. `tools,status,tool-list-changed,cancel` |
| `com.hafefrock.mcpbase.connector.REQUIRES_APPROVAL` | boolean | wajib; default aman `true`; metadata `false` tidak menggantikan persetujuan pengguna |

Contoh deklarasi connector (nama kelas dan ID hanya contoh):

```xml
<service
    android:name=".mcp.McpToolsService"
    android:exported="true">
    <intent-filter>
        <action android:name="com.hafefrock.mcpbase.MCP_TOOL_SERVICE" />
    </intent-filter>
    <meta-data android:name="com.hafefrock.mcpbase.connector.ID" android:value="notes" />
    <meta-data android:name="com.hafefrock.mcpbase.connector.APP_NAME" android:value="com.example.notesconnector" />
    <meta-data android:name="com.hafefrock.mcpbase.connector.CONTRACT_VERSION" android:value="1" />
    <meta-data android:name="com.hafefrock.mcpbase.connector.DISPLAY_NAME" android:value="Notes Connector" />
    <meta-data android:name="com.hafefrock.mcpbase.connector.CAPABILITIES" android:value="tools,status,tool-list-changed,cancel" />
    <meta-data android:name="com.hafefrock.mcpbase.connector.REQUIRES_APPROVAL" android:value="true" />
</service>
```

Dua package yang mengiklankan `connector_id` yang sama adalah konflik: McpBase harus menolak keduanya sebagai ambigu, bukan memilih salah satu berdasarkan urutan query. Dua descriptor tool yang menghasilkan nama publik sama juga ditolak seluruhnya untuk connector tersebut.

## 2. Bound service API dan lifecycle

AIDL sumber kontrak berada di `app/src/main/aidl/io/github/hafefrock/mcpbase/connector/`. Connector dapat menyalin tiga interface AIDL ini; tidak perlu bergantung pada source atau model internal McpBase.

`IMcpConnector` menetapkan:

- `getContractVersion()` — wajib, mengembalikan major version `1`.
- `listTools()` — wajib, mengembalikan JSON object descriptor di bawah.
- `callTool(requestId, toolName, argumentsJson, callback)` — wajib; memulai satu operasi asynchronous dan segera kembali. Hasil akhir dikirim sekali ke callback.
- `cancelTool(requestId)` — mengembalikan `true` jika pembatalan diterima. Connector harus berusaha menghentikan pekerjaan yang masih berjalan dan membersihkan resource; hasil operasi yang sudah menimbulkan efek samping mungkin tidak dapat dibalik.
- `getStatus()` — capability opsional `status`; bila tidak didukung, kembalikan string kosong.
- `registerToolListListener()` / `unregisterToolListListener()` — capability opsional `tool-list-changed`; bila tidak didukung, implementasikan sebagai no-op. Callback hanya memberi sinyal invalidasi; consumer mengambil ulang `listTools()`.

`requestId` dibuat consumer, unik selama ada request aktif, dan harus dikembalikan persis oleh callback. `toolName` pada Binder adalah nama lokal tanpa prefix publik. `argumentsJson` selalu JSON object UTF-8. Callback membawa satu `resultJson` envelope.

Consumer harus mencari service menggunakan action resmi, memvalidasi metadata dan package, lalu bind ke `ComponentName` eksplisit hasil discovery. Lakukan `bindService`/pemanggilan Binder di luar main thread. Lepas listener dan `unbindService` ketika connector dinonaktifkan atau lifecycle consumer berakhir. Gunakan `IBinder.linkToDeath`; saat binder mati, tandai connector offline, selesaikan request yang menunggu sebagai `APP_UNAVAILABLE`, lalu reconnect dengan backoff terbatas (1, 2, 4, 8, lalu maksimum 30 detik). Jangan mengulang otomatis tool yang memiliki efek samping.

## 3. Format data JSON dan batas ukuran

Semua string JSON dikodekan UTF-8. Batas dihitung dari byte UTF-8, bukan jumlah karakter. Connector harus membatasi jumlah descriptor paling banyak 128. Batas payload v1:

| Payload | Maksimum |
|---|---:|
| Seluruh JSON hasil `listTools()` (descriptor dan schema) | 64 KiB |
| `argumentsJson` | 64 KiB |
| `resultJson`, termasuk `structuredContent` dan content | 256 KiB |
| JSON `getStatus()` | 8 KiB |

Batas tersebut sengaja di bawah transaction ceiling Binder yang dibagi antar-argument; jangan mengirim file atau bytes binary melalui Binder.

JSON v1 dibatasi hingga 64 tingkat nesting untuk mencegah payload rekursif menghabiskan stack parser. Kedalaman schema `inputSchema` dibatasi 32 tingkat dan keyword `pattern` dibatasi 1.024 karakter.

### 3.1 `listTools()`

```json
{
  "contractVersion": 1,
  "tools": [
    {
      "name": "list-notes",
      "description": "Mengambil daftar catatan.",
      "inputSchema": {
        "type": "object",
        "properties": {"query": {"type": "string"}},
        "additionalProperties": false
      }
    }
  ]
}
```

`name` harus lokal, tidak kosong, paling banyak 64 karakter, lalu dinormalisasi ke lowercase dengan locale-independent rules. Pola setelah normalisasi: `^[a-z][a-z0-9_-]{0,63}$`. Nama dengan prefix tepat `${connector_id}_` ditolak—connector mengirim nama lokal, McpBase yang menambahkan prefix sekali. Nama yang berbeda sebelum normalisasi tetapi sama setelah normalisasi menyebabkan collision dan daftar connector ditolak. `description` adalah plain text. `inputSchema` harus JSON Schema object dengan root `type: "object"`; schema yang tidak valid/terlalu besar ditolak, tidak diteruskan ke client.

Implementasi validator McpBase v1 menerima subset keyword JSON Schema yang umum (`type`, `properties`, `required`, `additionalProperties`, `items`, enum/const, batas numerik/string/array/object, `pattern`, `format`, dan komposisi `allOf`/`anyOf`/`oneOf`/`not`). Keyword yang tidak didukung dan `$ref` ditolak seluruhnya agar schema yang belum tervalidasi tidak diterbitkan; connector sebaiknya mengirim schema mandiri tanpa referensi eksternal.

Tool descriptor dipetakan ke MCP `tools/list` dengan nama publik `<connector_id>_<tool_name>`. Contoh `notes_list-notes`. Connector tidak boleh memasukkan `connector_id` ke nama lokal.

### 3.2 Argumen, hasil, data terstruktur, dan binary reference

`argumentsJson` adalah object argumen mentah, misalnya `{"query":"rapat"}`. Connector wajib memvalidasi argumen sendiri; input invalid tidak boleh menjalankan operasi.

Callback `onToolResult` mengembalikan JSON object berikut:

```json
{
  "content": [{"type": "text", "text": "2 catatan ditemukan."}],
  "structuredContent": {"count": 2, "notes": []},
  "isError": false
}
```

`content` wajib berupa array (array kosong diperbolehkan). v1 mengizinkan:

- `text`: `{ "type": "text", "text": "..." }`.
- data JSON terstruktur: `structuredContent` object opsional. Bila client MCP yang dinegosiasikan belum mendukungnya, server dapat menghilangkannya dan mempertahankan representasi teks yang setara.
- referensi binary/resource: `{ "type": "resource_link", "uri": "content://<authority>/<opaque-id>", "name": "report.pdf", "mimeType": "application/pdf" }`. Bytes tidak dikirim melalui Binder. Connector harus memberi McpBase akses baca URI secara eksplisit/terbatas, menggunakan content provider yang aman dan URI opaque; `file://`, path filesystem absolut, dan URL yang memuat credential dilarang. URI harus berumur cukup untuk dibaca oleh MCP client, dan izin dapat dicabut setelah pemakaian.

Hasil gagal menggunakan `isError: true`, pesan aman pada `content`, dan opsional objek `error`:

```json
{
  "content": [{"type": "text", "text": "Aplikasi gagal menjalankan tool."}],
  "isError": true,
  "error": {"code": "APP_EXCEPTION", "message": "Aplikasi gagal menjalankan tool."}
}
```

Kode stabil v1: `INVALID_ARGUMENTS`, `TOOL_NOT_FOUND`, `APP_UNAVAILABLE`, `TIMEOUT`, `APP_EXCEPTION`, `INTERNAL_ERROR`. Jangan mengirim stack trace, token, password, isi file privat, atau exception message mentah. McpBase memetakan kegagalan dispatch ke error JSON-RPC fase 1; `isError` dari hasil tool tetap menjadi `isError` pada hasil `tools/call` MCP. Error envelope `error` tidak menggantikan `content` dan `isError`; envelope itu hanya metadata diagnostik kontrak dan tidak diteruskan ke MCP client.

### 3.3 `getStatus()`

Jika capability `status` didukung, return JSON seperti `{"available":true,"appVersion":"1.2.3","contractVersion":1}`. `available` wajib boolean; `appVersion` harus berasal dari versi aplikasi yang terpasang. Jangan memasukkan data pengguna atau rahasia ke status.

### 3.4 Snapshot cache descriptor

Consumer boleh menyimpan descriptor tool yang sudah lolos verifikasi identitas Binder, pemeriksaan kontrak, dan parsing schema. Simpan package, connector ID, fingerprint signer, contract version, versi aplikasi dari `PackageManager`, waktu pengambilan, jumlah tool, dan descriptor yang tervalidasi. Snapshot ini hanya untuk riwayat/diagnostik; jangan gunakan untuk mengisi registry atau menjawab `tools/list`/`tools/call` setelah proses dimulai ulang atau connector offline. Hubungkan ulang dan ambil descriptor live yang tervalidasi sebelum tool diekspos. Hapus snapshot saat persetujuan dicabut, package di-uninstall, atau package/signer berubah.

### 3.5 Riwayat discovery connector

McpBase menyimpan metadata terbatas untuk connector yang lolos discovery live dari `PackageManager`: ID connector, package, nama tampilan, nama service, versi, contract version, fingerprint signer, dan waktu pertama/terakhir terlihat. Riwayat dibatasi hingga 128 identitas dan dapat mempertahankan entri lama ketika signer berubah. Riwayat bersifat pasif: tidak digunakan sebagai daftar kandidat live, bukti trust, approval, atau sumber registrasi. Connector harus ditemukan kembali dan identitasnya diverifikasi sebelum pengguna dapat menyetujuinya atau mengaktifkannya.

### 3.6 Notifikasi perubahan daftar tool MCP

Untuk protocol versions yang didukung McpBase sampai `2025-11-25`, server mengiklankan `capabilities.tools.listChanged: true`. Client yang meminta `Accept: text/event-stream` dapat membuka `GET /mcp` atau `GET /mcp/{token}` menggunakan autentikasi yang sama. Stream mengirim `notifications/tools/list_changed` ketika daftar tool aktif atau descriptor yang diterbitkan berubah; perubahan detail aplikasi yang tidak mengubah daftar tool tidak memicu notifikasi. Stream mengirim comment keep-alive dan ditutup ketika koneksi client/server berakhir. Versi protokol yang memakai `subscriptions/listen` belum didukung.

## 4. Versi dan kompatibilitas

`contractVersion` adalah major integer. Versi 1 menggunakan AIDL package `io.github.hafefrock.mcpbase.connector`. Perubahan aditif yang mempertahankan semantik dapat tetap di major 1; consumer wajib mengabaikan field JSON yang tidak dikenal. Perubahan yang menghapus/mengubah arti method, field wajib, atau callback memerlukan major baru dan interface AIDL baru atau negosiasi eksplisit. Consumer yang tidak mengenali major harus menolak bind/use tool dan menunjukkan alasan aman, bukan menebak.

Connector melaporkan versi pada `getContractVersion()` dan payload `listTools()`. Kedua nilai harus sama dan didukung consumer; ketidakcocokan membuat connector tidak tersedia.

## 5. Model keamanan dan trust

- **Tidak menggunakan signature-level permission lintas aplikasi pada v1.** Connector pihak ketiga umumnya ditandatangani dengan sertifikat berbeda dari McpBase; permission `signature` akan membuat integrasi umum mustahil. AIDL bukan batas trust.
- **Development:** implementasi memakai verifikasi SHA-256 signer serta approval pengguna per-install; package baru tidak otomatis dipercaya.
- **Production:** gunakan allowlist per-install yang terbentuk hanya setelah pengguna memilih connector dan memberi persetujuan eksplisit. Simpan pasangan package name + SHA-256 fingerprint signer. Pergantian package signer membatalkan trust dan pilihan aktif; package baru tidak otomatis dipercaya.
- Selalu validasi package service aktual, `connector_id`, metadata, contract version, signer, jumlah tool, schema, dan batas byte sebelum mengaktifkan. Ambil `versionName`/`versionCode` dari `PackageManager`, bukan metadata/status connector; gunakan versi aplikasi untuk identifikasi kompatibilitas/update, bukan sebagai bukti trust. Jangan percaya `APP_NAME`, capability, `REQUIRES_APPROVAL`, status, atau descriptor sebelum verifikasi.
- Connector ditemukan dalam keadaan nonaktif. Metadata `REQUIRES_APPROVAL=false` tidak dapat mengaktifkannya atau meniadakan persetujuan pengguna.
- Binding menggunakan component eksplisit dan hanya dilakukan setelah verifikasi. Connector disarankan memeriksa UID/package caller pada tiap Binder entry point dan membatasi akses ke package McpBase serta signer release/debug yang diketahui; jangan mengandalkan implicit intent sebagai autentikasi.
- McpBase menjalankan connector failure isolation, timeout, dan cancellation sesuai fase 1; jangan pernah meneruskan exception internal atau payload sensitif ke request log.

## 6. Keputusan penamaan dan duplikasi

ID connector dilarang berisi underscore karena `_` menjadi pemisah publik. Tool lokal boleh menggunakan underscore/hyphen dan dinormalisasi menjadi lowercase ASCII. Server selalu membuat nama publik `<connector_id>_<tool_name>`. Prefix exact milik connector yang sudah muncul pada nama lokal ditolak, bukan didobel atau diam-diam dipotong. Collision setelah normalisasi, collision nama publik dengan tool lain, dan connector ID duplikat ditolak secara deterministik; tidak ada kebijakan “last writer wins”.

## 7. File referensi

- AIDL: `app/src/main/aidl/io/github/hafefrock/mcpbase/connector/`.
- Konstanta dan validasi referensi: `app/src/main/java/io/github/hafefrock/mcpbase/connector/McpConnectorContract.kt`.
- Consumer/discovery/adapter Binder berada pada Fase 3 dan masih harus diverifikasi terhadap connector pihak ketiga yang kompatibel.
