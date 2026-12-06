# McpBase — Roadmap Pengembangan Menyeluruh

Dokumen ini adalah roadmap baru berdasarkan audit repository `hafefrock/mcpbase` pada branch `dev` per 6 Desember 2026.

> Versi awal dokumen ini dibuat di luar repository. Salinan ini menjadi roadmap aktif repository dan mencatat progres Fase 1 pada branch `dev` per 6 Desember 2026.

## 1. Visi Produk

McpBase adalah satu konektor MCP di Android yang menyediakan satu endpoint dan satu tunnel untuk mengakses berbagai aplikasi melalui tool MCP.

Tujuan arsitektur akhirnya:

- McpBase mengelola server MCP, autentikasi, tunnel, daftar aplikasi, status koneksi, dan kontrol pengguna.
- Aplikasi pemilik data tetap menyimpan logika dan datanya sendiri.
- Aplikasi eksternal tersambung melalui bound service dengan kontrak yang terdokumentasi.
- Aplikasi baru dapat ditemukan dan diaktifkan tanpa mengubah source McpBase.
- Tool berbahaya hanya tersedia dan berjalan setelah persetujuan pengguna yang sesuai.
- Semua kegagalan aplikasi eksternal terisolasi dan tidak menjatuhkan server utama.

## 2. Kondisi Saat Ini

### 2.1 Hal yang sudah tersedia

- Server HTTP MCP berbasis Ktor CIO.
- Endpoint `/mcp` dan `/mcp/{token}`.
- Dukungan JSON-RPC untuk `initialize`, `ping`, `tools/list`, dan `tools/call`.
- Aplikasi MCP bawaan: Demo, Notes, Device, Files, Screen, Termux, dan Installed Apps.
- Registrasi aplikasi dan aktivasi/nonaktivasi pada level aplikasi.
- Token acak dengan encrypted storage Android.
- Rotasi token dengan dialog konfirmasi.
- Ring buffer request log dengan masking token pada path.
- Foreground service untuk server dan tunnel.
- Tunnel manual, SSH/localhost.run, Cloudflare, dan zrok.
- Perlindungan awal untuk layar bank dan kolom password melalui `SensitiveScreenGuard`.
- Test server, autentikasi, token, built-in apps, tunnel, permission, dan UI tertentu.
- Workflow CI untuk build APK, test, serta binary tunnel.

### 2.2 Kekurangan utama

- Belum ada kontrol dan persetujuan granular per tool.
- Belum ada rate limiting atau pembatasan percobaan token gagal.
- Belum ada workflow release signed APK dan GitHub Releases.
- Nomor versi masih berada di lebih dari satu sumber.
- Belum ada aplikasi connector pihak ketiga untuk validasi end-to-end.
- Test/build Android tidak dapat dijalankan di sandbox ini karena Android SDK tidak tersedia; `javac` juga tidak tersedia untuk assemble.

## 3. Prinsip Teknis dan Keamanan

1. **Isolasi kegagalan:** aplikasi atau tool yang error tidak boleh merusak response server.
2. **Batas waktu wajib:** semua tool eksternal harus memiliki timeout dan pembatalan yang jelas.
3. **Least privilege:** aplikasi dan tool hanya aktif jika pengguna mengaktifkannya.
4. **Persetujuan eksplisit:** operasi berisiko harus meminta konfirmasi sesuai kebijakan.
5. **Tidak mencatat rahasia:** request log tidak boleh menyimpan token, payload sensitif, password, atau isi file.
6. **Kontrak stabil:** perubahan kontrak connector harus memiliki versi dan kompatibilitas.
7. **Default aman:** aplikasi eksternal ditemukan dalam keadaan nonaktif.
8. **Kompatibilitas Android:** bound service harus mengikuti pembatasan background execution dan lifecycle Android.
9. **Observabilitas:** status koneksi, error, timeout, dan versi connector harus terlihat di UI/log yang aman.
10. **Rilis dapat direproduksi:** versi, signing, artifact, dan catatan rilis harus berasal dari proses yang jelas.

---

# Fase 1 — Ketahanan Server dan Model Error

## Tujuan

Memastikan satu tool yang macet, melempar exception, atau tidak tersedia tidak membuat server gagal merespons dengan benar.

## Pekerjaan

### 1.1 Model hasil dispatch

- [x] Definisikan model error terpusat, misalnya:
  - `TOOL_NOT_FOUND`
  - `APP_NOT_FOUND`
  - `APP_INACTIVE`
  - `INVALID_ARGUMENTS`
  - `TIMEOUT`
  - `APP_UNAVAILABLE`
  - `APP_EXCEPTION`
  - `INTERNAL_ERROR`
- [x] Pisahkan error yang aman ditampilkan ke client dari detail exception internal.
- [x] Tetapkan kode JSON-RPC yang konsisten.
- [x] Gunakan pesan user-facing berbahasa Indonesia secara konsisten.
- [x] Jangan mengirim stack trace atau data sensitif ke client.

### 1.2 Proteksi pemanggilan tool

- [x] Bungkus `app.callTool()` dalam boundary exception.
- [x] Tangani `CancellationException` dengan benar dan jangan mengubahnya menjadi error biasa jika request dibatalkan.
- [x] Tangani exception runtime, exception IPC, dan binder failure.
- [x] Pastikan satu request gagal tidak mengganggu request berikutnya.

### 1.3 Timeout

- [x] Tambahkan timeout global di level `AppRegistry`.
- [x] Tetapkan nilai default yang masuk akal.
- [x] Sediakan timeout khusus untuk kategori tool berat bila diperlukan.
- [x] Pastikan timeout membatalkan coroutine dan/atau memutus operasi IPC yang sedang menunggu.
- [x] Bedakan error timeout dari error aplikasi.
- [x] Catat durasi dan status timeout pada request log.

### 1.4 Batch JSON-RPC

- [x] Putuskan apakah batch JSON-RPC didukung.
- [x] Jika tidak didukung, tolak array JSON dengan error yang jelas dan dokumentasikan.
- [x] Jika didukung, batasi jumlah item dan terapkan isolasi per item.
- [x] Tambahkan test untuk object tunggal, batch kosong, batch campuran, dan notification.

### 1.5 Test wajib

- [x] Tool mengembalikan hasil sukses.
- [x] Tool melempar exception.
- [x] Tool melebihi timeout.
- [x] App inactive.
- [x] Tool tidak ditemukan.
- [x] Argumen invalid.
- [x] Request dibatalkan.
- [x] Banyak request paralel dengan satu tool gagal.
- [x] Response JSON-RPC tetap valid untuk seluruh kasus.

## Kriteria selesai

Exception tool menghasilkan error JSON-RPC yang aman dan konsisten. Tool yang macet berhenti setelah timeout. Test kasus normal dan gagal berjalan lulus.

**Status verifikasi (6 Desember 2026):** Implementasi dan test fase 1 sudah ditambahkan. Unit test belum dapat dijalankan karena Android SDK tidak tersedia di sandbox; kriteria kelulusan test masih menunggu verifikasi di lingkungan yang memiliki SDK.

---

# Fase 2 — Kontrak Konektor Aplikasi Eksternal

## Tujuan

Menetapkan kontrak resmi agar aplikasi Android lain dapat menyediakan tool ke McpBase tanpa McpBase mengetahui logika internal aplikasi tersebut.

## Pekerjaan

### 2.1 Identitas dan discovery

- [x] Tetapkan action intent resmi, misalnya `com.hafefrock.mcpbase.MCP_TOOL_SERVICE`.
- [x] Tetapkan metadata manifest untuk:
  - connector ID;
  - nama aplikasi;
  - versi kontrak;
  - nama tampilan;
  - capability;
  - status membutuhkan persetujuan.
- [x] Tetapkan aturan package name dan connector ID.
- [x] Tentukan cara menangani ID duplikat.

### 2.2 Bound service API

- [x] Tetapkan fungsi wajib `listTools()`.
- [x] Tetapkan fungsi wajib `callTool(toolName, arguments)`.
- [x] Tetapkan fungsi opsional `getStatus()` atau health check.
- [x] Tetapkan fungsi opsional untuk perubahan daftar tool.
- [x] Tentukan mekanisme callback atau invalidasi cache.
- [x] Tentukan lifecycle bind, unbind, reconnect, dan death recipient.

### 2.3 Format data

- [x] Gunakan format descriptor tool yang setara dengan format MCP.
- [x] Tetapkan schema JSON input.
- [x] Tetapkan format hasil teks, JSON, binary reference, dan error.
- [x] Tetapkan ukuran maksimum descriptor, argumen, dan hasil.
- [x] Tetapkan versi kontrak dan aturan backward compatibility.
- [x] Tetapkan encoding UTF-8 dan batas ukuran IPC.

### 2.4 Keamanan kontrak

- [x] Tentukan apakah connector dibatasi signature-level permission.
- [x] Tentukan package allowlist untuk mode development dan production.
- [x] Verifikasi package name, signing certificate, dan versi aplikasi.
- [x] Jangan mempercayai metadata dari aplikasi yang tidak lolos verifikasi.
- [x] Tetapkan default semua connector baru dalam keadaan nonaktif.

### 2.5 Penamaan tool

- [x] Tetapkan format publik `<connector_id>_<tool_name>`.
- [x] Tolak connector ID yang mengandung separator reserved.
- [x] Normalisasi nama tool secara konsisten.
- [x] Tangani tool eksternal yang sudah memiliki prefix.
- [x] Tolak collision setelah nama publik dibentuk.

## Kriteria selesai

Kontrak dapat diimplementasikan oleh aplikasi Android terpisah tanpa bergantung pada source internal McpBase, dan seluruh format error serta tool dapat dipetakan ke MCP.

**Status Fase 2 (6 Desember 2026):** Kontrak AIDL v1, spesifikasi implementor eksternal, aturan identity/trust/versi/naming, validasi payload, pemetaan `structuredContent` dan `resource_link` ke respons MCP, serta test unit/integrasi telah ditambahkan. `:app:testDebugUnitTest` berhenti sebelum kompilasi karena Android SDK tidak tersedia. `:app:assembleDebug` juga belum dapat diverifikasi: toolchain JDK yang tersedia tidak memiliki Java compiler (`javac`). Jalankan kembali test dan build pada lingkungan yang memiliki Android SDK dan JDK lengkap. Discovery dan adapter runtime tetap menjadi Fase 3.

---

# Fase 3 — Registry Dinamis dan Adapter Eksternal

Status implementasi: registry dinamis, adapter, cache descriptor pasif, riwayat discovery, dan notifikasi `tools/list_changed` sudah diimplementasikan. GitHub Actions lulus pada commit `481888d`, termasuk `assembleDebug` dan `testDebugUnitTest`. Uji end-to-end dengan aplikasi connector pihak ketiga belum dilakukan.

## Tujuan

Membuat McpBase mampu menemukan, mendaftarkan, menghubungkan, dan menghapus aplikasi eksternal secara umum.

## Pekerjaan

### 3.1 Registry

- [x] Jadikan daftar tool dapat diperbarui secara aman.
- [x] Tambahkan `AppRegistry.unregister()`.
- [x] Tambahkan state koneksi aplikasi.
- [x] Bedakan app terdaftar, app tersedia, app terhubung, app aktif, dan app error.
- [x] Gunakan StateFlow atau mekanisme observable yang konsisten.
- [x] Publikasikan perubahan daftar tool/revision secara observable.
- [x] Aktifkan `listChanged` pada protocol versions yang didukung dan kirim notifikasi melalui authenticated SSE stream.

Catatan: `GET /mcp` dan `GET /mcp/{token}` membuka SSE jika client meminta `text/event-stream`; perubahan revision daftar tool mengirim `notifications/tools/list_changed`. `tools/listChanged` diiklankan. Transport versi yang lebih baru dengan `subscriptions/listen` belum diimplementasikan.

### 3.2 `ExternalMcpApp`

- [x] Buat adapter umum yang mengimplementasikan `McpApp`.
- [x] Adapter harus mengelola binder connection.
- [x] Adapter harus melakukan discovery/list tools.
- [x] Adapter harus meneruskan `callTool()` melalui kontrak eksternal.
- [x] Adapter harus menerapkan timeout Fase 1.
- [x] Adapter harus menerjemahkan binder failure ke error model terpusat.
- [x] Adapter harus mendeteksi service disconnect.
- [x] Adapter harus mencoba reconnect dengan backoff terbatas.

### 3.3 Discovery `PackageManager`

- [x] Cari service berdasarkan action resmi.
- [x] Validasi metadata manifest.
- [x] Verifikasi package dan signature.
- [x] Hindari duplikasi connector.
- [x] Simpan snapshot historis connector yang pernah ditemukan; riwayat tidak dipakai untuk discovery live, trust, approval, atau registrasi.
- [x] Hapus atau tandai connector yang sudah di-uninstall.

### 3.4 Cache dan persistensi

- [x] Simpan snapshot daftar tool tervalidasi dengan timestamp dan versi connector.
- [x] Jangan mengekspos cache lama jika connector tidak tervalidasi.
- [x] Simpan status enable/disable pengguna.
- [x] Pulihkan pilihan pengguna setelah restart aplikasi.
- [x] Perbarui snapshot setelah descriptor live tervalidasi; perubahan versi atau identitas tidak membuat cache lama aktif.

Catatan: snapshot hanya ditampilkan sebagai riwayat waktu/versi/jumlah tool. Isinya tidak digunakan untuk registry, `tools/list`, atau `tools/call`; connector harus diverifikasi dan memberikan descriptor live yang valid terlebih dahulu.

### 3.5 UI tombol tambah aplikasi

- [x] Hubungkan tombol “Tambah aplikasi” ke discovery.
- [x] Tampilkan aplikasi yang ditemukan.
- [x] Tampilkan package, versi, fingerprint signer, capabilities, jumlah tool tervalidasi, dan status.
- [x] Sediakan detail capabilities dan risiko eksekusi connector.
- [x] Minta persetujuan pengguna sebelum connector aktif.
- [x] Tampilkan alasan jika connector ditolak atau gagal diverifikasi.

### 3.6 Penanganan failure

- [x] Aplikasi mati.
- [x] Service tidak dapat dibind.
- [x] Binder mati di tengah request.
- [x] Daftar tool invalid.
- [x] Tool tidak merespons.
- [x] Versi kontrak tidak didukung.
- [x] Package/signature tidak cocok.

## Kriteria selesai

Belum ditandai selesai: kode berhasil dibuild dan unit test lulus di GitHub Actions, tetapi belum diuji end-to-end dengan aplikasi connector eksternal yang kompatibel. Validasi build lokal terhalang Android SDK yang tidak tersedia; JDK sandbox juga tidak menyediakan `javac` untuk assemble.

---

# Fase 4 — Paket Pemula untuk Pengembang Aplikasi

Status implementasi: starter kit source-only sudah ditambahkan pada `docs/connector-template/` dan panduannya berada di `docs/CONNECTOR_STARTER_KIT.md`. Template mencakup AIDL v1, base bound service, contoh tool, metadata manifest, validasi argumen, error aman, cancellation, status, dan listener perubahan tool. Template belum menjadi modul Gradle terpisah; validasi build dan uji end-to-end dilakukan ketika aplikasi connector pertama dibuat.

## Tujuan

Menyediakan pola resmi agar aplikasi lain dapat menambahkan connector dengan usaha minimal.

## Pekerjaan

- [x] Sediakan template `McpBoundService`.
- [x] Sediakan contoh binder atau interface IPC.
- [x] Sediakan contoh deklarasi service pada manifest.
- [x] Sediakan contoh metadata connector.
- [x] Sediakan contoh `listTools()`.
- [x] Sediakan contoh pemetaan nama tool ke fungsi aplikasi.
- [x] Sediakan contoh validasi argumen.
- [x] Sediakan contoh error result.
- [x] Sediakan contoh permission signature.
- [x] Sediakan contoh status service dan reconnect.
- [x] Sediakan README “Cara menyambungkan aplikasi”.
- [x] Sediakan checklist keamanan untuk pembuat connector.
- [ ] Evaluasi modul/library bersama setelah minimal dua aplikasi menggunakan kontrak.
- [x] Sediakan test fixture atau fake connector untuk pengembangan lokal.

## Kriteria selesai

Pengembang dapat membuat connector baru dengan menyalin template service, menambahkan satu entri manifest, dan mendefinisikan mapping tool tanpa mengubah McpBase.

---

# Fase 5 — Aplikasi Eksternal Pertama

## Tujuan

Membuktikan arsitektur connector melalui satu aplikasi buatan sendiri yang memiliki beberapa tool nyata.

## Pekerjaan

### 5.1 Pemilihan aplikasi

- [ ] Tetapkan repository aplikasi pertama.
- [ ] Pastikan aplikasi memiliki ownership source dan izin yang jelas.
- [ ] Dokumentasikan package name dan signing key development.
- [ ] Dokumentasikan alasan aplikasi dipilih.

### 5.2 Inventarisasi tool

- [ ] Daftar semua fungsi kandidat.
- [ ] Klasifikasikan read-only, write, destructive, network, dan long-running.
- [ ] Tandai tool yang membutuhkan permission khusus.
- [ ] Tetapkan tool yang tidak boleh diekspos.
- [ ] Tetapkan schema dan contoh argumen.

### 5.3 Implementasi service

- [ ] Tambahkan bound service.
- [ ] Gunakan kontrak Fase 2.
- [ ] Bungkus fungsi aplikasi yang sudah ada tanpa duplikasi logika.
- [ ] Tambahkan validasi input.
- [ ] Tambahkan timeout dan cancellation.
- [ ] Tambahkan test service langsung.

### 5.4 Uji end-to-end

- [ ] Service ditemukan oleh McpBase.
- [ ] Connector muncul dalam daftar.
- [ ] Connector dapat diaktifkan/dimatikan.
- [ ] `tools/list` menampilkan tool dengan nama publik yang benar.
- [ ] Tool read-only berhasil.
- [ ] Tool write berhasil setelah kontrol keamanan.
- [ ] Error argumen kembali dengan format benar.
- [ ] Service mati menghasilkan error aman.
- [ ] Tool timeout menghasilkan error timeout.
- [ ] AI client dapat memakai tool dari ujung ke ujung.

## Kriteria selesai

AI dapat menjalankan tool aplikasi eksternal pertama melalui alur nyata: AI → tunnel atau endpoint → McpBase → bound service → aplikasi pemilik tool → hasil kembali ke AI.

---

# Fase 6 — Keamanan Granular dan Kontrol Pengguna

## Tujuan

Memastikan aplikasi eksternal dan tool berisiko tidak dapat digunakan tanpa persetujuan serta kontrol pengguna yang memadai.

## Pekerjaan

### 6.1 Kontrol per tool

- [ ] Tambahkan saklar per tool.
- [ ] Sediakan default disabled untuk tool berisiko.
- [ ] Simpan pilihan pengguna secara persisten.
- [ ] Terapkan perubahan tanpa restart server bila memungkinkan.
- [ ] Pastikan tool disabled tidak muncul atau menghasilkan error yang konsisten.

### 6.2 Kategori risiko

- [ ] Tandai tool read-only.
- [ ] Tandai tool yang menulis file.
- [ ] Tandai tool yang mengubah pengaturan.
- [ ] Tandai tool yang menjalankan command.
- [ ] Tandai tool yang mengontrol UI.
- [ ] Tandai tool destruktif.
- [ ] Tandai tool yang mengakses data sensitif.

### 6.3 Konfirmasi aksi

- [ ] Tambahkan confirmation UI untuk aksi berisiko.
- [ ] Tampilkan nama aplikasi, tool, dan ringkasan aksi.
- [ ] Tampilkan target file/setting secara aman.
- [ ] Jangan menampilkan password atau token penuh.
- [ ] Tentukan apakah persetujuan berlaku sekali, sesi, atau permanen.
- [ ] Sediakan pembatalan yang aman.
- [ ] Tangani kasus aplikasi berada di background.

### 6.4 Autentikasi dan akses

- [ ] Pertahankan encrypted token storage.
- [ ] Tambahkan dialog konfirmasi rotasi token.
- [ ] Tambahkan tombol “Cabut semua akses”.
- [ ] Pastikan rotasi membatalkan token lama.
- [ ] Tambahkan rate limiting.
- [ ] Tambahkan backoff untuk token gagal.
- [ ] Hindari perbedaan response yang membantu brute force.
- [ ] Evaluasi session binding bila dibutuhkan.

### 6.5 Connector trust

- [x] Gunakan allowlist per-install berbasis package + SHA-256 signer dengan persetujuan eksplisit; signature-level permission bukan mekanisme v1.
- [x] Tampilkan fingerprint signer kepada pengguna.
- [x] Tolak package atau signer yang berubah sampai ditinjau dan disetujui ulang.
- [x] Simpan keputusan trust dan status aktif secara persisten.
- [x] Sediakan pencabutan trust per aplikasi.

### 6.6 Request log aman

- [ ] Tambahkan connector ID dan tool name.
- [ ] Jangan mencatat isi argumen sensitif.
- [ ] Masking token pada path dan header.
- [ ] Tambahkan kategori status: success, error, timeout, denied.
- [ ] Tambahkan batas ukuran dan retensi.
- [ ] Sediakan tombol hapus log.
- [ ] Dokumentasikan bahwa log lokal bukan audit forensik penuh.

### 6.7 Screen guard

- [ ] Pertahankan masking password.
- [ ] Pertahankan blokir aplikasi bank.
- [ ] Tambahkan daftar kategori aplikasi sensitif yang dapat diperbarui.
- [ ] Tambahkan test untuk variasi package dan label.
- [ ] Pastikan tool baru tidak melewati guard.

### 6.8 Network

- [ ] Evaluasi validasi header `Origin`.
- [ ] Dokumentasikan risiko tunnel publik.
- [ ] Batasi endpoint health jika diperlukan.
- [ ] Pastikan server tidak bind ke `0.0.0.0` tanpa persetujuan eksplisit.
- [ ] Uji kebocoran token pada log, error, URL, dan tunnel.

## Kriteria selesai

Connector asing tidak dapat menambahkan tool tanpa persetujuan pengguna. Tool berbahaya tidak berjalan tanpa kontrol yang sesuai. Percobaan token gagal dan request berulang dibatasi.

---

# Fase 7 — Pengalaman Pemakaian

## Tujuan

Membuat status connector, tool, risiko, dan tindakan pengguna mudah dipahami.

## Pekerjaan

### 7.1 Tab Aplikasi

- [ ] Tampilkan aplikasi bawaan dan eksternal dengan pembeda yang jelas.
- [ ] Tampilkan status: ditemukan, menghubungkan, terhubung, offline, error, disabled.
- [ ] Tampilkan package dan versi.
- [ ] Tampilkan status trust/signature.
- [ ] Tampilkan jumlah tool.
- [ ] Tampilkan timestamp sinkronisasi terakhir.
- [ ] Tampilkan alasan error yang aman.

### 7.2 Detail aplikasi

- [ ] Tampilkan daftar tool.
- [ ] Tampilkan deskripsi dan schema ringkas.
- [ ] Tampilkan kategori risiko.
- [ ] Sediakan saklar per tool.
- [ ] Sediakan tombol uji panggil dengan input yang aman.
- [ ] Sediakan tombol reconnect.
- [ ] Sediakan tombol cabut akses.
- [ ] Sediakan tautan ke permission Android bila diperlukan.

### 7.3 Notifikasi service

- [ ] Tampilkan jumlah aplikasi aktif.
- [ ] Tampilkan jumlah tool yang tersedia.
- [ ] Tampilkan status server.
- [ ] Tampilkan status tunnel.
- [ ] Jangan tampilkan token atau data sensitif.
- [ ] Pastikan notifikasi tetap ringkas dan berguna.

### 7.4 Aksesibilitas dan pesan

- [ ] Gunakan string resource untuk seluruh pesan user-facing.
- [ ] Pastikan error penting diterjemahkan ke bahasa Indonesia.
- [ ] Tambahkan content description dan testTag yang relevan.
- [ ] Uji tampilan pada layar kecil dan besar.

## Kriteria selesai

Pengguna dapat mengetahui aplikasi apa yang terhubung, tool apa yang aktif, apa risikonya, serta dapat menguji, menonaktifkan, atau mencabut akses tanpa membaca log teknis.

---

# Fase 8 — Pengujian Menyeluruh

## Tujuan

Memastikan fitur server, connector, keamanan, UI, dan lifecycle Android dapat dirilis dengan keyakinan yang cukup.

## Pekerjaan

### 8.1 Unit test

- [ ] Registry register/unregister.
- [ ] Collision nama app/tool.
- [ ] Dynamic tools.
- [ ] App activation.
- [ ] Error mapping.
- [ ] Exception handling.
- [ ] Timeout.
- [ ] Cancellation.
- [ ] Batch JSON-RPC atau penolakan batch.
- [ ] Connector metadata validation.
- [ ] Cache invalidation.
- [ ] Signature/allowlist policy.
- [ ] Rate limiter.
- [ ] Token masking.
- [ ] SensitiveScreenGuard.

### 8.2 Integration test

- [ ] Fake bound service.
- [ ] Discovery PackageManager.
- [ ] Bind dan unbind.
- [ ] Service disconnect.
- [ ] Binder death.
- [ ] Reconnect.
- [ ] Tool list refresh.
- [ ] Mcp server ke fake external app.

### 8.3 Instrumentation/UI test

- [ ] Tombol tambah aplikasi.
- [ ] Enable/disable aplikasi.
- [ ] Enable/disable tool.
- [ ] Dialog konfirmasi aksi.
- [ ] Rotasi token.
- [ ] Cabut akses.
- [ ] Detail connector.
- [ ] Error dan timeout di UI.
- [ ] Notifikasi jumlah aplikasi.

### 8.4 Manual end-to-end

- [ ] Instal McpBase.
- [ ] Instal aplikasi connector.
- [ ] Discovery.
- [ ] Persetujuan pengguna.
- [ ] Aktivasi connector.
- [ ] Konfigurasi token.
- [ ] Konfigurasi tunnel.
- [ ] Hubungkan AI client.
- [ ] Daftar tool.
- [ ] Panggil tool.
- [ ] Uji error.
- [ ] Uji timeout.
- [ ] Cabut akses.
- [ ] Uninstall connector.
- [ ] Uji pemulihan setelah reboot.

### 8.5 Device matrix

- [ ] Android versi minimum proyek.
- [ ] Android versi target.
- [ ] Perangkat dengan pembatasan battery optimization.
- [ ] Perangkat tanpa Google Play services bila relevan.
- [ ] Layar kecil dan besar.
- [ ] Bahasa Indonesia dan fallback locale.
- [ ] Jaringan berubah atau terputus.

## Kriteria selesai

Test otomatis utama lulus dan terdapat evidence manual end-to-end yang dapat direproduksi.

---

# Fase 9 — Versi, CI, dan Rilis

## Tujuan

Menyediakan proses rilis APK yang konsisten, dapat diaudit, dan mudah dipakai pengguna.

## Pekerjaan

### 9.1 Sumber versi

- [ ] Pilih satu sumber nomor versi.
- [ ] Turunkan `versionCode`, `versionName`, dan `McpProtocol.SERVER_VERSION` dari sumber tersebut.
- [ ] Tambahkan validasi agar versi tidak berbeda.
- [ ] Tambahkan release notes per versi.

### 9.2 Build release

- [ ] Dokumentasikan keputusan `isMinifyEnabled`.
- [ ] Jika minify aktif, tambahkan keep rules untuk Ktor, serialization, binder, dan reflection.
- [ ] Jika minify nonaktif, dokumentasikan alasannya.
- [ ] Pastikan release build reproducible.
- [ ] Pastikan debug secret dan keystore tidak masuk repository.

### 9.3 Signing

- [ ] Simpan signing credential di GitHub Actions Secrets.
- [ ] Buat workflow signed APK release.
- [ ] Pastikan artifact tidak dapat ditimpa secara tidak sengaja.
- [ ] Publikasikan checksum.
- [ ] Dokumentasikan fingerprint signing.

### 9.4 GitHub Releases

- [ ] Jalankan workflow berdasarkan tag versi.
- [ ] Build test sebelum publish.
- [ ] Upload APK release.
- [ ] Upload checksum.
- [ ] Upload release notes.
- [ ] Tandai pre-release atau stable.
- [ ] Simpan artifact test report.

### 9.5 CI wajib

- [ ] Lint.
- [ ] Unit test.
- [ ] Instrumentation/UI test jika tersedia.
- [ ] Build debug.
- [ ] Build release.
- [ ] Validasi version consistency.
- [ ] Validasi `git diff --check`.
- [ ] Verifikasi workflow tunnel.

## Kriteria selesai

Tag versi menghasilkan signed APK dan catatan rilis melalui workflow yang dapat direproduksi, dengan seluruh test dan pemeriksaan versi lulus.

---

# Fase 10 — Dokumentasi dan Operasional

## Tujuan

Membuat proyek dapat dipelihara dan digunakan tanpa pengetahuan internal pengembang.

## Pekerjaan

- [ ] Perbarui README sesuai arsitektur connector final.
- [ ] Pisahkan panduan pengguna dan panduan pengembang.
- [ ] Dokumentasikan permission Android.
- [ ] Dokumentasikan risiko Files, Screen, Device, dan Termux.
- [ ] Dokumentasikan cara membuat connector.
- [ ] Dokumentasikan format kontrak dan versi.
- [ ] Dokumentasikan troubleshooting service mati.
- [ ] Dokumentasikan battery optimization.
- [ ] Dokumentasikan tunnel publik dan keamanan token.
- [ ] Dokumentasikan cara mencabut akses.
- [ ] Dokumentasikan compatibility matrix.
- [ ] Tambahkan CHANGELOG.
- [ ] Tambahkan SECURITY.md untuk pelaporan kerentanan.
- [ ] Tambahkan contoh fake connector.

## Kriteria selesai

Pengguna, pengembang connector, dan maintainer dapat memahami cara memakai, mengembangkan, menguji, merilis, dan mengamankan McpBase dari dokumentasi repository.

---

# 4. Urutan Prioritas Implementasi

Urutan yang direkomendasikan:

1. Fase 1 — Ketahanan Server dan Model Error.
2. Fase 2 — Kontrak Konektor Aplikasi Eksternal.
3. Fase 3 — Registry Dinamis dan Adapter Eksternal.
4. Fase 5 — Aplikasi Eksternal Pertama sebagai proof of concept.
5. Fase 4 — Paket Pemula setelah kontrak terbukti.
6. Fase 6 — Keamanan Granular dan Kontrol Pengguna.
7. Fase 7 — Pengalaman Pemakaian.
8. Fase 8 — Pengujian Menyeluruh.
9. Fase 9 — Versi, CI, dan Rilis.
10. Fase 10 — Dokumentasi dan Operasional.

Fase 4 sengaja dikerjakan setelah kontrak dan adapter terbukti agar template tidak dibangun di atas API yang masih berubah.

# 5. Definition of Done Global

Roadmap dianggap tercapai jika seluruh kondisi berikut terpenuhi:

- Aplikasi eksternal dapat ditemukan tanpa perubahan source McpBase.
- Connector baru default-nya nonaktif dan memerlukan persetujuan pengguna.
- Tool dapat ditampilkan, diaktifkan, dinonaktifkan, dan diuji dari UI.
- Tool yang error atau macet tidak menjatuhkan server.
- Timeout, exception, dan unavailable state menghasilkan error aman.
- Tool berisiko meminta konfirmasi sesuai kebijakan.
- Token, request payload, password, dan data sensitif tidak bocor ke log.
- Rate limiting dan kontrol autentikasi tersedia.
- Test registry, connector, security, UI, dan end-to-end tersedia.
- Satu sumber versi digunakan untuk aplikasi, protocol, dan release.
- GitHub Actions dapat menghasilkan signed APK dan GitHub Release.
- README dan dokumentasi connector sesuai dengan implementasi aktual.

# 6. Risiko yang Harus Dipantau

| Risiko | Dampak | Mitigasi |
|---|---|---|
| Android mematikan service di background | Connector atau server terputus | Foreground service, reconnect, panduan battery optimization |
| Binder mati saat tool berjalan | Request menggantung atau gagal | Timeout, cancellation, death recipient, error mapping |
| Aplikasi asing tidak tepercaya | Tool berbahaya masuk ke daftar MCP | Signature permission, allowlist, default disabled, approval UI |
| Tool menghasilkan data terlalu besar | IPC atau server kehabisan resource | Batas ukuran, pagination, streaming/artefak |
| Token bocor melalui URL/tunnel | Akses tidak sah | Header Authorization, masking, rotasi, rate limiting |
| Tool write/command terlalu kuat | Kerusakan data atau perangkat | Per-tool switch, confirmation, kategori risiko |
| Perubahan kontrak mematahkan connector | Konektor lama tidak berfungsi | Contract version, compatibility policy, test fixture |
| Cache tool kedaluwarsa | AI melihat tool yang salah | Versi, timestamp, invalidation, refresh |
| Release signing tidak konsisten | Update gagal atau tidak tepercaya | Satu keystore, secret management, checksum |
| Environment CI tidak lengkap | Test/build gagal tanpa terdeteksi | SDK/JDK setup eksplisit dan health check workflow |

# 7. Status Awal untuk Perencanaan

| Area | Status awal |
|---|---|
| Server MCP dasar | Tersedia |
| Aplikasi bawaan | Tersedia |
| Autentikasi token | Tersedia sebagian |
| Request log masking | Tersedia sebagian |
| Screen sensitive guard | Tersedia sebagian |
| Ketahanan exception/timeout | Belum |
| Kontrak bound service | Belum |
| Discovery aplikasi eksternal | Belum |
| Adapter external app | Belum |
| UI connector | Belum |
| Kontrol per tool | Belum |
| Rate limiting | Belum |
| Package trust policy | Belum |
| Test connector | Belum |
| Manual E2E evidence | Belum terverifikasi |
| Signed release workflow | Belum |
| Single source version | Belum |
| Dokumentasi connector | Belum |
