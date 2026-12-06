# Connector Starter Kit

Dokumen ini adalah paket pemula untuk membuat aplikasi Android yang menyediakan tool ke McpBase melalui External Connector Contract v1. Template sengaja tidak bergantung pada source atau library internal McpBase: salin AIDL dari `src/main/aidl/`, salin service contoh, lalu ganti metadata dan implementasi tool.

## Isi template

- `src/main/aidl/` — tiga interface AIDL kontrak v1.
- `src/main/java/.../McpBoundService.kt` — base `Service` yang mengelola Binder, callback sekali, cancellation, dan listener perubahan daftar tool.
- `src/main/java/.../ExampleConnectorService.kt` — connector notes kecil dengan tool `ping` dan `echo`.
- `AndroidManifest.xml.example` — deklarasi service dan metadata discovery.

Template adalah source fixture yang dapat disalin ke aplikasi connector; ia tidak ikut dikompilasi sebagai bagian APK McpBase.

## Langkah cepat

1. Buat application ID Android yang stabil, misalnya `com.example.notesconnector`.
2. Salin isi `docs/connector-template/src/main/aidl/` ke source AIDL aplikasi Anda.
3. Salin `McpBoundService.kt` dan implementasikan `toolDescriptors()` serta `executeTool()`.
4. Salin deklarasi service pada `AndroidManifest.xml.example`, ganti `connector_id`, nama package, dan label.
5. Pastikan connector default hanya menyediakan tool yang aman dan tetap memerlukan persetujuan pengguna McpBase.
6. Build/install aplikasi connector bersama McpBase, tekan **Tambah aplikasi**, verifikasi package dan fingerprint signer, lalu beri persetujuan.

## Permission dan trust

Kontrak v1 tidak memakai signature-level permission lintas aplikasi karena connector dapat ditandatangani oleh sertifikat yang berbeda dari McpBase. Deklarasi service tetap `android:exported="true"` agar dapat ditemukan dan dibind; trust ditegakkan oleh verifikasi package + SHA-256 signer serta persetujuan eksplisit di McpBase. Jika aplikasi Anda memiliki permission internal sendiri, tambahkan permission tersebut untuk API internal aplikasi, bukan sebagai pengganti approval connector.

## Checklist implementor

- [ ] `connector_id` stabil, lowercase, tanpa underscore, dan tidak sama dengan connector lain.
- [ ] Nama tool yang dikirim Binder lokal; jangan menambahkan prefix connector.
- [ ] Argumen divalidasi ulang di connector sebelum operasi dijalankan.
- [ ] Error dikembalikan sebagai `isError: true` dengan pesan aman; jangan kirim stack trace, token, password, atau path privat.
- [ ] Operasi asynchronous mengirim tepat satu callback untuk setiap request yang diterima.
- [ ] `cancelTool()` menghentikan pekerjaan yang belum selesai bila memungkinkan dan tidak mengulang operasi write secara otomatis.
- [ ] `getStatus()` tidak mengandung data pengguna atau rahasia.
- [ ] `registerToolListListener()` dipanggil hanya bila daftar tool benar-benar berubah.
- [ ] Service melakukan pemeriksaan caller/package tambahan bila tool bersifat sensitif.
- [ ] Test mencakup argumen valid/invalid, tool tidak dikenal, cancellation, service disconnect, dan payload yang melewati batas.

## Siklus hidup dan reconnect

McpBase melakukan bind eksplisit setelah discovery, verifikasi signer, dan persetujuan pengguna. Connector tidak boleh menganggap Binder selalu hidup: request dapat dibatalkan, service dapat mati, dan proses dapat dibuat ulang Android. Simpan state pekerjaan secara terbatas, lepaskan executor pada `onDestroy()`, dan biarkan McpBase melakukan discovery/bind ulang. Jangan melakukan retry otomatis untuk operasi yang memiliki efek samping.

Untuk detail ukuran payload, trust, descriptor JSON, dan kompatibilitas versi, lihat [External Connector Contract v1](EXTERNAL_CONNECTOR_CONTRACT.md).
