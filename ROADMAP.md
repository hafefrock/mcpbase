# McpBase — Roadmap

Dokumen ini merencanakan pengembangan **McpBase**: satu konektor MCP di HP Android yang melayani banyak aplikasi lewat satu endpoint dan satu tunnel.

Pembaruan terakhir: 6 Desember 2026.

## Tujuan Utama

> Satu konektor, banyak aplikasi. Aplikasi baru bisa disambungkan tanpa membongkar kode McpBase.

Perumpamaannya:

| Peran | Dalam sistem |
|---|---|
| Toko | McpBase (loket, tunnel, token, saklar on/off) |
| Koki | AI (Claude dan lainnya) |
| Dapur | Aplikasi buatan sendiri (tempat tool sebenarnya bekerja) |
| Pintu dapur | Bound service di tiap aplikasi |
| Menu | Daftar tool dari tiap aplikasi |

Prinsip:

1. Pekerjaan nyata selalu terjadi di aplikasi pemilik tool, karena datanya ada di sana.
2. McpBase tidak menyimpan logika aplikasi lain.
3. Menambah aplikasi = menambah pintu di aplikasi itu, bukan mengubah McpBase.
4. Semua gratis dan berjalan dari HP.

---

## Fase 1 — Rapikan Fondasi

Tujuan: dasar yang bersih sebelum fitur besar.

- [x] Port bawaan `8765` dapat diubah melalui parameter `serverPort` di `McpBaseContainer`; cara konfigurasinya dicatat di README.
- [x] README diperbarui agar sesuai dengan kode aktual, termasuk daftar aplikasi MCP, contoh `NotesMcpApp`, penggunaan `./gradlew`, Quick Settings, permission, keamanan, dan konfigurasi port.
- [x] Sisa kerangka AI Studio yang tidak digunakan dibersihkan: plugin `google-services`, Secrets Gradle Plugin, konfigurasi passthrough Google Services, dependency scaffolding Firebase/Credential Manager, serta `.env.example` dengan `GEMINI_API_KEY`.

**Status:** selesai di branch `dev` pada commit `7650031`.

---

## Fase 2 — Ketahanan Server

Tujuan: satu aplikasi yang macet atau error tidak boleh merusak balasan server. Ini syarat sebelum aplikasi eksternal disambungkan.

- [ ] Bungkus pemanggilan tool dengan try/catch di `McpJsonRpcHandler` / `AppRegistry`, lalu kembalikan galat JSON-RPC yang rapi.
- [ ] Terapkan batas waktu panggilan di level registry untuk semua aplikasi.
- [ ] Seragamkan format galat: tool tidak ada, aplikasi mati, argumen salah, dan waktu habis.
- [ ] Gunakan pesan galat berbahasa Indonesia yang konsisten.
- [ ] Putuskan sikap terhadap batch JSON-RPC.

**Selesai bila:** exception di dalam tool menghasilkan galat JSON-RPC yang jelas, dan tool yang macet berhenti setelah batas waktu.

---

## Fase 3 — Konektor Aplikasi Eksternal (inti)

Tujuan: aplikasi lain tersambung ke McpBase lewat bound service, tanpa mengubah kode McpBase untuk tiap aplikasi.

### 3.1 Persiapan di kode yang ada

- [ ] Jadikan `McpApp.tools` dinamis supaya daftar tool bisa diperbarui.
- [ ] Tambahkan `AppRegistry.unregister()`.
- [ ] Kabarkan perubahan daftar tool ke klien melalui `listChanged`.
- [ ] Hubungkan tombol "Tambah aplikasi" di tab Aplikasi.

### 3.2 Kontrak "pintu"

- [ ] Tetapkan nama aksi pengenal bersama, misalnya `com.hafefrock.mcpbase.TOOLS`.
- [ ] Tetapkan dua fungsi wajib: `listTools()` dan `callTool(nama, argumen)`.
- [ ] Tetapkan format data JSON yang sama dengan format tool MCP.
- [ ] Gunakan format galat seragam dari Fase 2.

### 3.3 Penyambung umum di McpBase

- [ ] Buat `ExternalMcpApp` yang dapat dipakai ulang untuk setiap aplikasi eksternal.
- [ ] Implementasikan penemuan otomatis melalui `PackageManager`.
- [ ] Simpan daftar tool dari aplikasi dalam cache.
- [ ] Daftarkan otomatis ke `AppRegistry.register()` saat aplikasi ditemukan.
- [ ] Aplikasi baru muncul dalam keadaan mati dan aktif setelah pengguna menyalakan.
- [ ] Tangani aplikasi yang mati, macet, atau tidak bisa dihidupkan.

### 3.4 Aturan nama

- [ ] Tentukan cara mencegah awalan ganda pada nama tool (`<id>_<nama tool>`).

**Selesai bila:** satu aplikasi uji muncul di tab Aplikasi tanpa mengedit kode McpBase, dan satu tool bisa dipanggil dari AI sampai hasilnya kembali.

---

## Fase 4 — Paket Pemula untuk Aplikasi Baru

Tujuan: menyambungkan aplikasi berikutnya cukup dengan menyalin pola.

- [ ] Sediakan kerangka bound service yang siap disalin.
- [ ] Tambahkan contoh pendaftaran di manifest.
- [ ] Tambahkan contoh pemetaan nama tool ke fungsi yang sudah ada.
- [ ] Tambahkan panduan "Cara menyambungkan aplikasi" di README.
- [ ] Pertimbangkan modul/library bersama bila aplikasi sudah lebih dari dua.

**Selesai bila:** aplikasi baru bisa disambungkan dengan menyalin satu file dan satu entri manifest.

---

## Fase 5 — Aplikasi Pertama

Tujuan: membuktikan alur dengan aplikasi buatan sendiri yang sudah memiliki banyak tool.

- [ ] Tentukan repo aplikasi pertama.
- [ ] Inventarisasi tool yang cocok menjadi tool MCP.
- [ ] Buat bound service yang membungkus fungsi yang sudah ada tanpa mengubah isi fungsinya.
- [ ] Uji dari AI: daftar tool, panggil tool, dan galat.
- [ ] Catat tool yang berbahaya atau berat untuk Fase 6.

**Selesai bila:** AI bisa memakai tool aplikasi tersebut lewat McpBase dari ujung ke ujung.

---

## Fase 6 — Keamanan dan Kontrol

Tujuan: aman walau aplikasi yang tersambung bertambah banyak.

- [ ] Tambahkan saklar per tool, terutama untuk Termux dan tool yang mengubah file atau pengaturan.
- [ ] Tambahkan konfirmasi di layar untuk aksi berisiko.
- [ ] Perluas log request agar mencatat aplikasi dan tool tanpa menyimpan isi sensitif.
- [ ] Tambahkan dialog konfirmasi saat rotasi token dan tombol cabut akses yang jelas.
- [ ] Tambahkan batas laju panggilan dan pembatasan percobaan token yang gagal.
- [ ] Batasi aplikasi yang boleh disambungkan melalui izin tanda tangan atau daftar putih paket.
- [ ] Perluas `SensitiveScreenGuard` bila ada tool baru yang menyentuh layar.
- [ ] Pertimbangkan validasi header `Origin` pada endpoint.

**Selesai bila:** aplikasi asing tidak bisa memberi tool ke AI tanpa persetujuan pengguna, dan tool berbahaya tidak berjalan tanpa konfirmasi.

---

## Fase 7 — Pengalaman Pemakaian

- [ ] Tampilkan status koneksi tiap aplikasi di tab Aplikasi.
- [ ] Tampilkan daftar tool tiap aplikasi beserta tombol uji panggil.
- [ ] Tampilkan jumlah aplikasi aktif pada notifikasi layanan.

---

## Fase 8 — Uji dan Rilis

- [ ] Tambahkan unit test untuk registry dan penyambung umum.
- [ ] Uji manual alur lengkap: AI → tunnel → McpBase → aplikasi.
- [ ] Gunakan satu sumber untuk nomor versi dan tambahkan catatan rilis.
- [ ] Buat workflow rilis untuk APK release bertanda tangan dan GitHub Releases.
- [ ] Putuskan konfigurasi `isMinifyEnabled` untuk build release.

---

## Ide Lanjutan

- Notifikasi dari aplikasi ke AI.
- Resource MCP dari aplikasi selain tool.
- Tool yang berjalan lama dengan laporan kemajuan.
- Dukungan lebih dari satu penyedia tunnel aktif sekaligus.
- Mode PC/LAN untuk klien di jaringan yang sama.

---

## Risiko dan Keputusan Terbuka

| Hal | Catatan |
|---|---|
| Android membatasi layanan latar | Beberapa HP mematikan layanan untuk menghemat baterai; perlu panduan pengecualian baterai di README. |
| Aplikasi target harus bisa dihidupkan | Bound service menghidupkan aplikasi saat dipanggil, tetapi pekerjaan berat bisa tertunda. |
| Bentrok port | Port server dapat dikonfigurasi; aplikasi lain yang memiliki server sendiri harus memakai port berbeda. |
| Aplikasi asing memakai pengenal yang sama | Diatasi dengan izin tanda tangan dan status awal mati. |
| Waktu habis untuk tool lama | Batas waktu ditangani di Fase 2; mekanisme kemajuan masuk ide lanjutan. |
| Izin luas di manifest | `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `WRITE_SETTINGS`, dan `PACKAGE_USAGE_STATS` perlu dijaga lewat saklar dan konfirmasi. |
| Nama final pengenal pintu | Diputuskan di Fase 3.2. |
| Repo aplikasi pertama | Diputuskan di Fase 5. |

---

## Urutan Pengerjaan yang Disarankan

1. Fase 1 selesai.
2. Fase 2 untuk ketahanan server.
3. Fase 3 sebagai inti konektor.
4. Fase 5 dikerjakan berdampingan dengan Fase 3 sebagai bahan uji.
5. Fase 4 setelah polanya terbukti.
6. Fase 6 sebelum menyambungkan aplikasi ketiga dan seterusnya.
7. Fase 7 dan 8 menyusul.
