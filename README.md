# Pedede

**Agen AI on-device untuk menyusun dokumentasi foto & video.** Pilih rentang waktu, dan Pedede menyusun galeri Anda menjadi timeline, kategori, laporan kegiatan, atau bin video sesuai permintaan. Semua diproses di HP, tanpa upload.

> Status (2 Des 2026): konsep ✅ · prototipe M0 (Python) ✅ · **aplikasi Android M1 ✅: menyusun galeri menjadi timeline Hari → Sesi, belum memakai AI**. Pemahaman isi foto (EmbeddingGemma 2) masuk di M2.

## Coba APK-nya

1. Unduh [`dist/pedede-0.1.0-m1.apk`](dist/pedede-0.1.0-m1.apk) (3,3 MB, Android 10+). SHA-256 ada di file `.sha256`.
2. Buka di HP dan izinkan "Instal dari sumber tidak dikenal". APK ini ditandatangani dengan kunci debug, jadi hanya untuk uji coba (sideload), bukan untuk Play Store.
3. Beri izin foto & video, lalu ketuk **Rapikan hari ini** atau **Proyek baru**.

Fitur M1: pilih rentang waktu (hari ini, kemarin, 7 hari, rentang khusus), filter kamera/WhatsApp/screenshot/foto/video, hitungan item live, timeline per hari dan sesi, burst digabung, penanda waktu yang meragukan, ketuk untuk membuka foto/video, susun ulang, hapus proyek. File asli tidak pernah diubah, dan aplikasi **tidak punya izin internet**.

## Build sendiri

```bash
# JDK 17+ dan Android SDK (platform 36, build-tools 36.1.0); tulis sdk.dir di local.properties
./gradlew test lintDebug assembleRelease      # APK: app/build/outputs/apk/release/
```
CI GitHub Actions (`.github/workflows/android.yml`) menjalankan hal yang sama dan mengunggah APK sebagai artifact.

| Modul | Isi | Tes |
|---|---|---|
| `core/model` | Tipe domain | 2 |
| `core/organize` | TimestampResolver, Sessionizer, DHash, BurstGrouper (JVM murni) | 28 |
| `core/media` | Scanner MediaStore, EXIF, metadata video, hash thumbnail | 4 (Robolectric) |
| `core/data` | Room (media, proyek, sesi) | 5 (Robolectric) |
| `app` | Use case OrganizeTimeline, UI Compose, izin | 25 (termasuk render 4 layar) |

Screenshot layar (dirender oleh tes): [onboarding](docs/screenshots/m1-1-onboarding.png) · [proyek](docs/screenshots/m1-2-projects.png) · [proyek baru](docs/screenshots/m1-3-create.png) · [timeline](docs/screenshots/m1-4-timeline.png)

## Dokumen

| # | Dokumen | Isi |
|---|---|---|
| 01 | [Konsep Produk](docs/01-konsep-produk.md) | Masalah, persona, resep, rentang waktu otomatis, user stories, non-goals, metrik |
| 02 | [UX & Alur Layar](docs/02-ux-flow.md) | Onboarding, buat proyek, proses, review usulan, ekspor, cari, pengaturan |
| 03 | [Arsitektur Teknis](docs/03-arsitektur.md) | Modul, tech stack, model data Room, pipeline & caching, background, izin, format output |
| 04 | [Desain AI & Agen](docs/04-ai-agentic.md) | Model (EmbeddingGemma 2, Gemma 4, ML Kit), algoritma sesi/shot/cluster/label, tool & Plan JSON, tier perangkat, evaluasi |
| 05 | [Roadmap, Risiko, Privasi & Pengujian](docs/05-roadmap-risiko.md) | Milestone M0–M6, risiko & mitigasi, janji privasi, strategi tes |
| M0 | [Prototipe Python](prototype/README.md) · [Hasil](prototype/RESULTS.md) | Pipeline lengkap di laptop dengan EmbeddingGemma 2, evaluasi F1/ARI, tuning parameter, benchmark kecepatan |
| M1 | [Rencana Implementasi M1](docs/superpowers/plans/2026-12-01-pedede-m1-fondasi-timeline.md) | 8 task TDD: scaffold → waktu → sesi → burst → Room → scanner → UI → izin |

## Ringkasan arsitektur

```
Rentang waktu + Resep/Perintah
   → Metadata (waktu, GPS, asal)           [tanpa AI]
   → Sesi waktu/lokasi + burst/duplikat     [tanpa AI]
   → Potong video jadi shot                 [klasik]
   → Embedding EmbeddingGemma 2 (lokal)     [AI]
   → Cluster scene + label zero-shot        [ruang vektor, tanpa LLM]
   → (opsional) Gemma 4 / Gemini Nano: rencana dari perintah, nama folder
   → Usulan → Review → Terapkan (album / salin / pindah+undo / PDF / CSV)
```
