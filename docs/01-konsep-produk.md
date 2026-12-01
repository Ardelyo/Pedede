# 01 — Konsep Produk

> Nama kerja: **Pedede** (Pengorganisir Dokumentasi). Aplikasi Android dengan agen AI yang berjalan **sepenuhnya di perangkat**. Agen ini menyusun foto dan video dari galeri pengguna menjadi timeline, kategori, atau struktur folder yang diminta pengguna. Pengguna cukup menentukan rentang waktu, lalu proses berjalan otomatis.

## 1. Masalah

- Setelah acara, liputan, atau perjalanan, galeri berisi ratusan sampai ribuan file yang tercampur dengan screenshot, meme WhatsApp, dan foto lain.
- Seksi dokumentasi (panitia, OSIS, organisasi, NGO, kantor) harus memilah manual untuk **lampiran LPJ**, laporan kegiatan, atau arsip.
- Videografer dan dokumenter harus menonton ulang semua klip untuk membuat *bin* (interview, b-roll, drone, dll.) sebelum mulai mengedit.
- Aplikasi galeri bawaan (Google Photos dan sejenisnya) hanya menyediakan pengelompokan generik, sering butuh cloud, dan tidak bisa diberi perintah seperti "pisahkan per lomba" atau "per sesi rundown".

## 2. Proposisi nilai

> "Pilih rentang waktu. Pedede menyusun dokumentasinya. Semua di HP, tanpa upload."

1. **Otomatis**: berjalan sesuai jadwal atau saat acara berlangsung, tanpa perlu dibuka.
2. **Bisa diperintah**: preset (timeline, kategori, laporan kegiatan, bin video) atau perintah bebas dalam Bahasa Indonesia.
3. **Privat**: model AI berjalan lokal. Internet hanya dipakai untuk mengunduh model, sekali saja.
4. **Aman**: file asli tidak pernah dipindah tanpa persetujuan. Hasil bisa dibatalkan (*undo*).
5. **Hasil yang siap dipakai**: album, folder salinan, laporan PDF, shot log CSV, dan proyek untuk editor video (FCPXML).

## 3. Persona

| Persona | Contoh | Kebutuhan utama | Resep utama |
|---|---|---|---|
| **Seksi Dokumentasi** | Panitia 17 Agustus, OSIS, organisasi kampus, staf humas | Folder per agenda/rundown, foto terbaik, PDF lampiran LPJ | Laporan Kegiatan |
| **Videografer / Dokumenter** | Pembuat konten, jurnalis, film dokumenter | Bin per scene: interview, b-roll, drone, crowd; shot log | Bin Video |
| **Event profesional** | Fotografer pernikahan dengan HP sebagai kamera kedua | Urutan akad → resepsi → sesi foto | Timeline + Kustom |
| **Pengguna harian** | Liburan keluarga, wisata | Album per hari dan lokasi, buang duplikat | Timeline |

## 4. Konsep inti

### 4.1 Proyek
Satu **Proyek** = rentang waktu + resep + mode output + jadwal. Contoh: "HUT RI RT 05, 17 Agustus 2026, 06.00–22.00, resep Laporan Kegiatan, output album + PDF".

### 4.2 Rentang waktu (target waktu)
- **Tetap**: tanggal/jam mulai dan selesai.
- **Relatif**: "hari ini", "kemarin", "7 hari terakhir", "akhir pekan lalu".
- **Bergulir (rolling)**: misalnya setiap hari pukul 22.00, proses media hari itu.
- **Mode Acara (live)**: tekan *Mulai* saat acara dimulai dan *Selesai* saat berakhir. Media baru diproses bertahap selama HP sedang diisi daya, atau setelah acara selesai.

### 4.3 Resep (struktur output)
| Resep | Struktur folder | Contoh |
|---|---|---|
| **Timeline** | Hari → Sesi → Scene | `Sab 17 Agu / 07.10 Upacara – Lapangan / Barisan` |
| **Kategori** | Kategori → (opsional) Hari | `Orang`, `Makanan`, `Pemandangan`, `Dokumen` |
| **Laporan Kegiatan** | Agenda rundown → foto terbaik | `01 Pembukaan`, `02 Lomba Balap Karung`, `03 Penutupan` |
| **Bin Video** | Hari → Lokasi → Jenis shot | `Interview`, `B-roll Jalan`, `Drone`, `Crowd`, `Detail` |
| **Kustom (perintah agen)** | Ditentukan dari perintah | "Kelompokkan per lomba, pisahkan foto pemenang" |

Pengguna bisa mengimpor **rundown** (teks/tempel dari WhatsApp) untuk resep Laporan Kegiatan. Agen akan mencocokkan sesi dengan agenda berdasarkan jam dan isi.

### 4.4 Alur kerja agen (singkat)
`Perintah/Resep → Rencana (JSON) → Eksekusi bertahap → Usulan (dry-run) → Review → Terapkan → Jurnal undo`

Detail lengkap ada di [04-ai-agentic.md](04-ai-agentic.md).

## 5. User stories (prioritas)

**Wajib (MVP)**
- US-01: Sebagai pengguna, saya memilih rentang waktu dan melihat media saya tersusun per hari dan sesi dalam waktu kurang dari 10 detik (tanpa AI).
- US-02: Saya melihat usulan scene per sesi lengkap dengan nama folder otomatis, lalu bisa menggeser item, menggabung, memecah, dan mengganti nama.
- US-03: Saya menerapkan hasil sebagai album di dalam aplikasi tanpa mengubah file asli.
- US-04: Saya mengaktifkan jadwal otomatis ("setiap hari 22.00") dan menerima notifikasi saat usulan siap.
- US-05: Duplikat dan burst ditandai, dan foto terbaik dipilih otomatis.
- US-06: Screenshot dan media WhatsApp bisa dikecualikan dengan satu toggle.

**Penting (v1.0)**
- US-07: Saya mengetik perintah bebas ("pisahkan interview dan b-roll per lokasi") dan agen menyusun rencananya.
- US-08: Saya mengekspor salinan ke folder `Pictures/Pedede/<Proyek>/…`, atau memindahkan file dengan undo.
- US-09: Saya membuat PDF *Laporan Dokumentasi Kegiatan* dan shot log CSV.
- US-10: Saya mencari "drone di pantai" atau "orang memegang piala" secara semantik.
- US-11: Koreksi saya (memindahkan item) membuat pengelompokan berikutnya lebih tepat.

**Nanti**
- US-12: Ekspor FCPXML / proyek untuk editor desktop.
- US-13: Mode multi-perangkat (gabungkan media dari HP teman lewat Nearby Share / folder bersama).
- US-14: Deteksi orang (cluster wajah lokal, opt-in) untuk folder per tokoh.

## 6. Non-goals
- Tidak ada cloud processing dan tidak ada akun.
- Bukan editor foto/video.
- Tidak menghapus file secara otomatis. Penghapusan duplikat selalu manual dan masuk ke Sampah sistem.
- Tidak melakukan pengenalan identitas wajah (siapa orangnya) pada versi awal.

## 7. Metrik keberhasilan (hipotesis, diuji di M0/M6)
| Metrik | Target awal |
|---|---|
| Item yang perlu dipindah manual setelah usulan | ≤ 15% |
| Waktu proses 1.000 foto (HP kelas menengah, saat mengisi daya) | ≤ 10 menit |
| Puncak RAM proses AI | ≤ 900 MB (tier B) |
| Konsumsi baterai per 1.000 foto | ≤ 5% |
| Retensi minggu ke-4 untuk persona dokumentasi | ≥ 30% |

Angka di atas adalah target desain, bukan hasil pengukuran. Semuanya divalidasi di prototipe M0 dan beta M6.
