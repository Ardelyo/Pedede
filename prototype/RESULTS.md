# Hasil M0: Prototipe Python (1 Desember 2026)

**Ringkasan:** Pipeline sesi → shot → EmbeddingGemma 2 → cluster berhasil memisahkan scene yang berurutan dalam satu sesi, sesuatu yang tidak bisa dilakukan dengan waktu saja. Pada benchmark sintetis, EmbeddingGemma 2 mencapai **F1 0,97–1,00** dibanding **0,67–0,79** untuk baseline tanpa AI dan **0,17** untuk pemisahan waktu saja. Label zero-shot **belum layak** dijadikan struktur folder. Kecepatan di HP **belum diukur**.

## Lingkungan
- CPU 4 core (tanpa GPU), RAM 15 GB, PyTorch 2.15 CPU, **float32**, sentence-transformers 6.3, transformers 5.24.
- Model: `google/embeddinggemma-2` (revisi `f9972ac`). Dimuat tanpa encoder audio (`config_kwargs={"audio_config": None}`), terukur **439M parameter**.
- Ini **bukan** runtime HP. Di Android, model berjalan sebagai LiteRT-LM INT4/INT8 di GPU/NPU. Angka kecepatan dan RAM di bawah hanya untuk perbandingan relatif.

## Benchmark
`scripts/make_landmark_benchmark.py`: foto **asli** dari Google Landmarks v2 mini (Hugging Face), dengan waktu **sintetis**.
- 3 sesi × 8 scene, ditambah 1 scene video per sesi, sehingga **27 scene**, 119 file, dan 123 *leaf* (foto + shot video).
- Antar-scene hanya terpaut 3–8 menit, jadi waktu saja tidak bisa memisahkannya. Ada burst (2 duplikat mirip di setiap scene ke-3), satu video slideshow 3 shot per sesi, serta 1 gambar WhatsApp dan 1 screenshot yang harus otomatis dikecualikan.
- Set **tuning** (`seed 7`) dan set **uji terpisah** (`seed 11`) memakai tempat yang berbeda.

**Keterbatasan:** benchmark ini lebih **mudah** daripada acara nyata, karena setiap scene adalah tempat yang berbeda. Kasus tersulit di dokumentasi nyata, yaitu tempat sama dengan momen berbeda (misalnya lomba 1 dan lomba 2 di lapangan yang sama), **belum diuji**. Itulah sebabnya langkah berikutnya adalah 2 acara asli yang disusun manual.

## Akurasi pengelompokan (pairwise F1 / ARI)

| Konfigurasi | τ terbaik | Tuning F1 | Uji terpisah F1 | Folder (uji) |
|---|---|---|---|---|
| Waktu saja (1 folder per sesi) | – | 0,174 | 0,174 | 3 / 27 |
| Histogram warna (tanpa AI) | 0,35 | 0,786 | 0,673 | 27 / 27 |
| EmbeddingGemma 2 · 70 token · 128 dim | 0,12 | 0,970 | **1,000** | 27 / 27 |
| **EmbeddingGemma 2 · 70 token · 256 dim (default)** | **0,18** | 0,970 | **1,000** | 27 / 27 |
| EmbeddingGemma 2 · 70 token · 768 dim | 0,18 | 0,970 | 0,981 | 28 / 27 |
| EmbeddingGemma 2 · 280 token · 256 dim | 0,22 | 1,000 | 1,000 | 27 / 27 |

β = 0,2 dan min_size = 3 untuk semua baris EmbeddingGemma. Baseline histogram pada data uji memakai β default 0,2 (bukan 0,3 hasil tuning).

**Peringatan kalibrasi:** dengan τ = 0,35 (default awal di rencana), EmbeddingGemma 2 hanya menghasilkan **7 folder untuk 27 scene** (F1 0,36), karena jarak kosinusnya jauh lebih rapat daripada histogram warna. τ wajib dikalibrasi per model, dimensi, dan anggaran token.

## Kecepatan & memori (32 foto, 4 thread, float32 CPU)

| Anggaran token visi | ms/foto | foto/detik | RSS puncak |
|---|---|---|---|
| **70** | **757** | 1,32 | 3,1 GB |
| 140 | 1.703 | 0,59 | 3,3 GB |
| 280 (default model) | 4.342 | 0,23 | 3,8 GB |

- Embedding pada anggaran 70 tetap ~0,985 mirip (cos) dengan anggaran 280 pada gambar uji.
- Proyeksi CPU laptop ini: 1.000 foto × 0,76 detik ≈ **12,6 menit**, di atas target 10 menit. Burst yang digabung akan mengurangi jumlah ini. Di HP, model berjalan di GPU/NPU dengan INT4/INT8. Google menyebut ~567 MB RAM untuk model multimodal penuh di Pixel 11 Pro, tetapi angka itu belum kami ukur sendiri.
- RSS 3 GB di sini karena float32 PyTorch. Ini tidak mewakili HP.

## Keputusan untuk M1/M2
1. **Dimensi 256** sebagai default. 128 sama baiknya di benchmark ini, tetapi model card memperingatkan 128 "menurunkan kualitas multimodal secara signifikan". Karena itu 128 hanya untuk tier C.
2. **Anggaran 70 token** sebagai default (6× lebih cepat). Anggaran 140/280 dipakai untuk tier A atau untuk menghitung ulang cluster yang "ragu".
3. **τ = 0,18, β = 0,2, min_size = 3** untuk EmbeddingGemma 2 @ 70/256. Untuk 280 token, τ = 0,22. Nilai ini dipakai sebagai default awal, lalu dikalibrasi ulang dengan acara nyata.
4. Deteksi shot memakai **median + 3·MAD** (bukan μ + 3σ), supaya potongan shot tidak ikut menaikkan ambang.
5. Gambar bisa dikirim langsung sebagai list PIL ke `SentenceTransformer.encode`. Prompt teks label memakai `prompt_name="SearchQuery"`.

## Label zero-shot: belum memadai
Pemeriksaan visual pada data uji: "b-roll jalan" untuk Times Square dan "detail" untuk interior/relief gereja sudah tepat. Namun "drone" juga dipilih untuk pulau yang difoto dari laut dan untuk pelabuhan, padahal itu bukan foto udara. Skor teks↔gambar berkumpul di rentang sempit (0,71–0,80), dan 8 dari 27 folder tidak mendapat label (selisih < 0,01).
→ Label dipakai sebagai **saran nama** saja. Butuh: dataset berlabel, normalisasi skor per label, template yang lebih spesifik, dan opsional penamaan oleh LLM (M4).

## Fakta yang terverifikasi di M0
- Pemuatan modular: teks + visi = 439M parameter (model card: 440M). Total model 740M.
- Prosesor video default `fps: 1`. Prosesor gambar default `max_soft_tokens: 280`, bisa diubah saat runtime.
- Model terbuka (tidak di-gate), Apache 2.0, ukuran unduhan 1,53 GB (BF16 safetensors).

## Belum dikerjakan di M0
- [ ] Uji pada **≥ 2 acara asli** yang disusun manual (`pedede-proto evaluate` / `tune`). Ini kriteria M0 yang paling penting dan masih terbuka.
- [ ] Benchmark di **HP** (LiteRT-LM `.litertlm` lewat AI Edge Gallery atau sampel LiteRT-LM): latensi, RAM, panas.
- [ ] Evaluasi resep `video_bins`/`category` dan akurasi label (butuh label ground truth).
- [ ] Sinyal audio untuk interview, dan perbandingan embedding video native vs rata-rata keyframe.

## Reproduksi
```bash
cd prototype
.venv/bin/pytest                                   # 70 tes
.venv/bin/python scripts/make_landmark_benchmark.py demo_data/landmarks_gt
.venv/bin/python scripts/make_landmark_benchmark.py demo_data/landmarks_holdout --seed 11
scripts/run_m0_experiments.sh                      # tabel di atas (~35 menit di CPU 4 core)
```
