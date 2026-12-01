# Pedede

**Agen AI on-device untuk menyusun dokumentasi foto & video.** Pilih rentang waktu, dan Pedede menyusun galeri Anda menjadi timeline, kategori, laporan kegiatan, atau bin video sesuai permintaan. Semua diproses di HP, tanpa upload.

> Status: **konsep selesai, prototipe M0 (Python) berjalan** (Desember 2026). Aplikasi Android belum dimulai.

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
