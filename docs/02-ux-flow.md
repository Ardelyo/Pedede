# 02 — UX & Alur Layar

Prinsip: **otomatis secara default, tetapi selalu bisa ditinjau**. Pengguna tidak pernah dipaksa memahami AI. Yang mereka lihat hanyalah folder, foto, dan tombol.

## 1. Peta layar

```
Onboarding ──► Beranda (Proyek) ──► Buat Proyek ──► Proses ──► Review Usulan ──► Terapkan/Ekspor
                   │                                                  ▲
                   ├──► Cari (semantik)                               │
                   ├──► Notifikasi "Usulan siap" ─────────────────────┘
                   └──► Pengaturan (Model, Privasi, Baterai, Data)
```

## 2. Onboarding (sekali)
1. **Nilai**: 3 kartu (Otomatis · Privat · Aman/undo).
2. **Izin**:
   - Foto & video, akses penuh (`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`). Jika pengguna hanya memilih sebagian (Android 14+), aplikasi tetap berjalan pada media yang dipilih dan menampilkan banner "Akses terbatas".
   - Lokasi dalam foto (`ACCESS_MEDIA_LOCATION`) untuk nama tempat. Opsional.
   - Notifikasi (`POST_NOTIFICATIONS`).
3. **Cek perangkat**: aplikasi mendeteksi RAM, GPU/NPU, dan ketersediaan AICore, lalu menetapkan tier A/B/C (lihat 04).
4. **Unduh model** (hanya lewat Wi-Fi secara default, dengan ukuran tertera). Pengguna boleh menunda. Mode Timeline tetap bisa dipakai tanpa model.
5. **Pilih kebutuhan utama** (persona) untuk menentukan resep default.
6. **Optimasi baterai**: panduan khusus per merek (Xiaomi/MIUI-HyperOS, Oppo/ColorOS, Vivo, Samsung) agar jadwal otomatis tidak dimatikan sistem.

## 3. Beranda
- Daftar **Proyek** dengan status: `Terjadwal`, `Memproses 42%`, `Usulan siap (3 perlu dicek)`, `Selesai`.
- FAB **+ Proyek baru**.
- Kartu cepat: "Rapikan hari ini", "Rapikan kemarin", "Mulai Mode Acara".
- Bilah cari: "Cari di galeri… (mis. 'drone di pantai')".

## 4. Buat Proyek (satu layar, bertahap)
```
┌────────────────────────────────────┐
│ Nama proyek: [HUT RI RT 05      ]  │
│                                    │
│ Kapan?                             │
│ (Hari ini)(Kemarin)(7 hari)        │
│ (Rentang khusus)(Mode Acara)       │
│ 17 Agu 2026 06.00 → 17 Agu 22.00   │
│                                    │
│ Susun sebagai                      │
│ ○ Timeline   ○ Kategori            │
│ ● Laporan Kegiatan  ○ Bin Video    │
│ ○ Minta ke agen: [ketik perintah…] │
│   [+ Tempel rundown]               │
│                                    │
│ Sertakan: ☑ Kamera ☐ WhatsApp      │
│           ☐ Screenshot ☑ Video     │
│                                    │
│ Otomatis: [Sekali ▾]               │
│ Hasil: ☑ Album ☐ Salin ke folder   │
│        ☐ PDF laporan ☐ Shot log    │
│                                    │
│ ~1.240 item ditemukan · est. 8 mnt │
│          [ Mulai susun ]           │
└────────────────────────────────────┘
```
- Jumlah item dan estimasi waktu diperbarui langsung dari kueri MediaStore.
- Untuk "Minta ke agen", agen menampilkan **ringkasan rencana** dalam bahasa biasa sebelum mulai, misalnya: "Saya akan: 1) membagi per sesi, 2) mencocokkan dengan 6 agenda rundown, 3) memilih 5 foto terbaik per agenda. Lanjut?"

## 5. Proses
- Tahapan dengan centang: `Membaca waktu & lokasi` → `Memotong video` → `Memahami isi` → `Mengelompokkan` → `Memberi nama`.
- Pratinjau timeline muncul sejak tahap 1, karena tahap ini tidak butuh AI.
- Tombol **Jalankan di latar** (notifikasi progres) dan **Jeda**.
- Proses otomatis jeda saat HP terlalu panas atau baterai < 20% tanpa charger, lalu dilanjutkan dari checkpoint.

## 6. Review Usulan (layar terpenting)
```
┌ HUT RI RT 05 ─────────── [Terapkan] ┐
│ Timeline | Folder | Perlu dicek (3) │
│─────────────────────────────────────│
│ ▼ 01 Pembukaan & Upacara   07.10 ◉  │
│   ▣▣▣▣▣▣ +18          92% yakin    │
│ ▼ 02 Lomba Balap Karung    09.30 ◉  │
│   ▣▣▣▣ +40   ★ 5 terbaik           │
│ ▼ 03 Lomba Makan Kerupuk   10.45 ◐  │
│   ▣▣▣ +22    61% · cek?            │
│ ▸ Lainnya (7)                       │
└─────────────────────────────────────┘
```
Interaksi:
- **Seret** item atau multi-pilih ke folder lain. Ini tercatat sebagai koreksi, yang dipakai agen untuk belajar (04 §7).
- **Gabung / Pecah** folder (pecah: pilih titik potong di timeline).
- **Ganti nama** folder. Opsi "Saran nama lain" memanggil LLM bila tersedia.
- Tab **Perlu dicek**: item atau folder dengan keyakinan rendah ditampilkan sebagai kartu yang bisa digeser kanan (terima) atau kiri (pindah).
- Badge: ◉ yakin, ◐ ragu, ★ foto terbaik, ⧉ duplikat/burst.
- Video tampil sebagai potongan shot dengan durasi. Tap untuk memutar dari titik shot.

## 7. Terapkan / Ekspor
| Opsi | Efek | Default |
|---|---|---|
| Album di Pedede | Virtual, tanpa mengubah file | ✅ |
| Salin ke folder | `Pictures/Pedede/<Proyek>/<Folder>/` (ruang penyimpanan ditampilkan) | ☐ |
| Pindahkan file | Lewat dialog izin sistem, dengan jurnal undo 30 hari | ☐ (disembunyikan di "Lanjutan") |
| Sidecar XMP + manifest JSON | Untuk Lightroom/arsip | ☐ |
| PDF Laporan Dokumentasi | Sampul, ringkasan, foto terbaik per agenda, keterangan | ☐ |
| Shot log CSV | Nama file, waktu, durasi, folder, label, keterangan | ☐ |
| ZIP untuk dibagikan | Hasil per folder | ☐ |

Setelah diterapkan, muncul snackbar **"Diterapkan · Urungkan"**, dan riwayat bisa dibatalkan dari halaman proyek.

## 8. Cari
- Kotak cari semantik (teks → embedding) dengan filter rentang waktu, jenis, dan proyek.
- Hasil video melompat ke shot yang cocok.

## 9. Pengaturan
- **Model**: tier aktif, model terunduh dan ukurannya, hapus/unduh ulang, "Gunakan AICore bila tersedia".
- **Agen**: aktifkan LLM (penamaan & perintah bebas), bahasa nama folder (ID/EN), gaya nama ("01 Pembukaan" vs "Pembukaan – 07.10").
- **Otomatis**: hanya saat mengisi daya, hanya saat idle, batas suhu.
- **Privasi**: indikator "0 byte dikirim" (penghitung jaringan per aplikasi), hapus indeks/embedding, ekspor data.
- **Data**: ukuran indeks, bersihkan cache thumbnail.

## 10. Bahasa & aksesibilitas
- UI dalam Bahasa Indonesia (default) dan Inggris. Label folder bisa diatur terpisah.
- Semua aksi seret punya alternatif lewat menu "Pindahkan ke…" untuk TalkBack.
- Kontras M3, dukungan teks besar, dan tidak ada informasi yang hanya disampaikan lewat warna (badge memakai ikon + teks).

## 11. Notifikasi
- "Usulan *HUT RI RT 05* siap — 124 item di 8 folder, 3 perlu dicek." → membuka Review.
- "Mode Acara aktif — 56 media baru sejak 09.00." (notifikasi berkelanjutan, bisa disembunyikan).
- "Proses dijeda: HP panas. Dilanjutkan otomatis."
