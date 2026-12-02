# 05 — Roadmap, Risiko, Privasi & Pengujian

## 1. Roadmap (estimasi untuk 1 developer Android full-time)

| Milestone | Durasi | Hasil yang bisa dipakai | Kriteria selesai |
|---|---|---|---|
| **M0 — Spike & Prototipe Python** | 2 minggu | Skrip laptop: EXIF timeline → EmbeddingGemma 2 → cluster → label zero-shot pada footage asli | Pairwise F1 ≥ 0,7 pada ≥ 2 acara; parameter τ/α/β/γ dan dimensi (128/256) diputuskan; benchmark model di 1 HP lewat AI Edge Gallery / sampel LiteRT-LM. **Status: prototipe selesai, dan benchmark sintetis lolos ([prototype/RESULTS.md](../prototype/RESULTS.md)). Masih terbuka: uji pada ≥ 2 acara asli dan benchmark di HP.** |
| **M1 — Fondasi & Timeline tanpa AI** | 3–4 minggu | APK: izin, scan MediaStore, resolusi waktu, sesi, burst/duplikat, UI proyek dan timeline | Rentang 1.000 item tersusun per hari/sesi dalam < 10 detik; uji unit `:core:organize` hijau ([rencana implementasi](superpowers/plans/2026-12-01-pedede-m1-fondasi-timeline.md)). **Status: APK 0.1.0-m1 jadi, dengan 64 tes hijau. Uji di HP asli dan target < 10 detik belum diukur.** |
| **M2 — Pemahaman isi** | 4 minggu | ModelManager (unduh + SHA-256), LiteRtEmbedder, ShotDetector, SceneClusterer, ZeroShotLabeler, BestShotRanker, Review UI, album virtual | Proyek nyata menghasilkan usulan dengan ≤ 20% item perlu dipindah; puncak RAM sesuai tier |
| **M3 — Otomatisasi** | 3 minggu | Jadwal rolling, Mode Acara, ContentObserver, checkpoint/resume, termal, notifikasi | Proses 2.000 item selesai meski dimatikan paksa 3× di tengah jalan; lolos uji di Xiaomi + Samsung + Oppo |
| **M4 — Agen** | 4 minggu | IntentParser (LLM + formulir), PlanValidator, tool registry, penamaan LLM, ask_user, RundownMatcher, belajar dari koreksi | ≥ 85% dari 50 perintah uji menghasilkan Plan valid; fallback formulir selalu tersedia |
| **M5 — Output** | 3 minggu | Salin ke folder, pindah + undo, XMP, PDF laporan, CSV shot log, cari semantik | Undo memulihkan 100% pemindahan pada uji 500 file; PDF lolos review persona Seksi Dokumentasi |
| **M6 — Hardening & Beta** | 3 minggu | Tier A/B/C, aksesibilitas, deklarasi izin Play, beta tertutup 30–50 pengguna | Crash-free ≥ 99,5%; metrik di 01 §7 diukur |
| **Nanti** | — | FCPXML, multi-perangkat, cluster wajah opt-in, SQLCipher, iOS | — |

Total ±22–25 minggu. M1 bisa dirilis sebagai "Timeline Organizer" untuk validasi pasar lebih awal.

## 2. Risiko & mitigasi

| # | Risiko | Dampak | Mitigasi |
|---|---|---|---|
| R1 | Kualitas cluster untuk footage dokumenter (lokasi sama, momen berbeda) belum terbukti | Inti produk | M0 dengan data asli sebelum menulis Android; bobot waktu β dan kendala kontiguitas; Review UI yang cepat |
| R2 | Ukuran unduhan model (EmbeddingGemma 2 + Gemma 4 E2B ±2,6 GB) | Pengguna kuota terbatas batal | Embedder wajib, LLM opsional; unduh hanya lewat Wi-Fi; mode Timeline tanpa model; jalur AICore (tanpa unduh) bila tersedia |
| R3 | OEM mematikan proses latar (MIUI/HyperOS, ColorOS, FuntouchOS) | Jadwal gagal | Checkpoint per batch; proses berjalan saat charging dan saat aplikasi dibuka; panduan whitelist per merek; notifikasi "lanjutkan" |
| R4 | ML Kit Embeddings / AICore masih preview | Jalur NPU belum bisa diandalkan | Default LiteRT-LM; ML Kit di balik interface `Embedder` dan feature flag |
| R5 | Tool-calling Gemma 4 E2B kurang stabil di sebagian GPU | Perintah bebas gagal | Argumen sedikit, validator + 1× retry, fallback formulir, uji per keluarga GPU (Adreno/Mali/Xclipse) |
| R6 | Kebijakan Play untuk izin foto/video luas | Penolakan rilis | Deklarasi fungsi inti; dukung akses parsial; jangan minta izin yang tidak dipakai |
| R7 | Zona waktu & metadata hilang (WhatsApp, video UTC, PXL UTC) | Urutan timeline salah | `TimestampResolver` dengan sumber eksplisit + tab "Perlu dicek" + tes khusus (lihat rencana M1) |
| R8 | Lisensi model (MobileCLIP2 `apple-amlr`; cek ulang lisensi Gemma 4) | Hukum | Review lisensi di M0; default hanya model Apache 2.0 |
| R9 | Panas & baterai | Ulasan buruk | Constraint charging, thermal listener, batch adaptif, estimasi baterai ditampilkan |
| R10 | Pemindahan file merusak struktur galeri pengguna | Kepercayaan | Default album virtual; pindah hanya lewat dialog sistem + jurnal undo; penghapusan selalu ke Sampah |

## 3. Privasi (janji produk)
- Semua analisis gambar, video, dan audio dilakukan di perangkat. **Tidak ada upload media, embedding, atau metadata.**
- Jaringan hanya dipakai untuk unduhan model (URL tetap, diverifikasi hash). Aplikasi menampilkan penghitung byte jaringan.
- Embedding diperlakukan sebagai data sensitif: disimpan di penyimpanan internal, ikut terhapus saat aplikasi di-uninstall, dan bisa dihapus manual.
- Tidak ada pengenalan identitas wajah. Cluster wajah (nanti) bersifat opt-in, lokal, dan tanpa nama default.
- Halaman "Data Safety" di Play: tidak mengumpulkan dan tidak membagikan data.

## 4. Strategi pengujian
| Lapisan | Alat | Cakupan |
|---|---|---|
| Algoritma (`:core:organize`) | JUnit 5 + Kotest assertions (JVM) | TimestampResolver, Sessionizer, BurstGrouper, SceneClusterer, Labeler, Ranker, RundownMatcher; dataset regresi 200 item |
| Android data | Robolectric + Room in-memory | MediaScanner dengan `ContentProvider` palsu, DAO, migrasi |
| ML | Instrumented test di perangkat fisik | Embedder: determinisme, dimensi, cosine teks-gambar yang masuk akal; benchmark RAM/latensi (Macrobenchmark) |
| Agen | JVM, dengan `FakeLlmEngine` yang memutar ulang respons rekaman | Validator, retry, fallback; 50 perintah emas (golden) untuk uji LLM nyata di perangkat |
| UI | Compose UI test + screenshot test (Roborazzi) | Review: seret, gabung, pecah, undo |
| Ketahanan | Skrip `adb` | Kill paksa di tengah proses, rotasi, mode hemat daya, akses parsial |
| Perangkat | Matriks minimal | Pixel (Tensor), Samsung A-series (Exynos/Mali), Xiaomi Redmi (Snapdragon/Adreno atau Helio/Mali), Oppo/Vivo |

## 5. Pertanyaan terbuka (diputuskan di M0)
1. ~~Dimensi embedding 128 atau 256~~ → **256** (M0: 128/256 sama di benchmark, 768 tidak lebih baik; 128 untuk tier C).
2. ~~Anggaran token visi~~ → **70** sebagai default (6× lebih cepat dari 280, akurasi setara di benchmark). Latensi di HP masih harus diukur.
3. Apakah embedding video native (chunk 58 frame) lebih baik daripada rata-rata keyframe untuk shot pendek?
4. Apakah sinyal audio cukup untuk membedakan interview dan b-roll di tier A?
5. Monetisasi: gratis untuk Timeline, berbayar sekali (atau langganan ringan) untuk Laporan PDF, Bin Video, dan perintah agen?
