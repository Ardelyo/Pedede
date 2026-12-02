# Pedede — Prototipe M0 (Python, laptop)

Prototipe ini menjalankan langkah 1–4 dari rencana di laptop: **waktu & sesi (tanpa AI) → potong video jadi shot → embedding EmbeddingGemma 2 → cluster scene → label zero-shot → foto terbaik**. Tujuannya membuktikan bahwa pengelompokan cukup akurat dan mengalibrasi parameter sebelum kode Android ditulis.

File asli **tidak pernah dipindah atau diubah**. Hasilnya berupa usulan: pohon folder di terminal, `proposal.html`, `pedede-manifest.json`, `shotlog.csv`, dan opsional folder berisi symlink atau salinan.

Hasil pengukuran ada di **[RESULTS.md](RESULTS.md)**.

## Instalasi

Butuh Python ≥ 3.11 dan `ffmpeg`/`ffprobe`. Model diunduh otomatis dari Hugging Face saat pertama dipakai (±1,5 GB, Apache 2.0, tidak di-gate).

```bash
cd prototype
python3 -m venv .venv
.venv/bin/pip install torch torchvision --index-url https://download.pytorch.org/whl/cpu   # atau build CUDA
.venv/bin/pip install -e ".[ml,dev,bench]" "sentence-transformers[image]"
.venv/bin/pytest            # 70 tes, tanpa model (cepat)
```

## Pakai pada footage Anda

```bash
# Usulan timeline untuk satu hari (zona waktu Asia/Jakarta), dengan symlink per folder
.venv/bin/pedede-proto organize /path/ke/DCIM \
    --start 2026-08-17T06:00 --end 2026-08-17T22:00 \
    --out out/hut-ri --materialize symlink

# Resep lain: video_bins (interview/b-roll/drone…), category (orang/makanan/…)
.venv/bin/pedede-proto organize /path/ke/footage --recipe video_bins --out out/bins

# Tanpa AI (baseline histogram warna). Berguna untuk membandingkan
.venv/bin/pedede-proto organize /path/ke/DCIM --embedder colorhist
```

Opsi penting: `--include-whatsapp`, `--include-screenshots`, `--gap 45` (menit pemisah sesi), `--tau 0.18` (ambang cluster), `--min-size 3`, `--vision-tokens 70` (70/140/280), `--dim 256` (128/256/512/768), `--threads 4`. Embedding di-cache di `.pedede_cache/`, jadi run kedua jauh lebih cepat.

## Mengukur akurasi pada acara Anda sendiri (paling penting)

1. Salin satu acara ke folder baru, lalu **susun manual** per scene: `acara/01_upacara/…`, `acara/02_lomba_karung/…`. Nama folder bebas. Prototipe tidak membacanya saat mengelompokkan.
2. Jalankan:
   ```bash
   .venv/bin/pedede-proto evaluate acara/            # F1/ARI model vs baseline "waktu saja"
   .venv/bin/pedede-proto tune acara/                # cari τ / β / min_size terbaik
   ```
3. Untuk menghindari overfitting, tuning di acara A lalu evaluasi di acara B dengan `--tau` dan `--min-size` hasil tuning.

## Benchmark yang disertakan

Repo belum punya footage asli, jadi `scripts/make_landmark_benchmark.py` membuat "hari dokumentasi sintetis" dari **foto asli** Google Landmarks v2 (Hugging Face): 3 sesi × 8 scene berurutan, burst, satu video slideshow per sesi, ditambah media WhatsApp dan screenshot sebagai pengganggu. Waktunya sintetis. Gambar tidak di-commit (`demo_data/` di-gitignore).

```bash
.venv/bin/python scripts/make_landmark_benchmark.py demo_data/landmarks_gt
.venv/bin/python scripts/make_landmark_benchmark.py demo_data/landmarks_holdout --seed 11
scripts/run_m0_experiments.sh        # semua angka di RESULTS.md
```

## Struktur kode (dipetakan ke modul Android di docs/03)

| File | Isi | Modul Android |
|---|---|---|
| `timestamps.py` | Urutan sumber waktu, pola nama file (PXL = UTC, WhatsApp = tanggal saja) | `:core:organize` TimestampResolver |
| `sessions.py` | Pemisah sesi waktu/lokasi | Sessionizer |
| `burst.py` | dHash 64-bit + grup burst | DHash, BurstGrouper |
| `shots.py` | Deteksi potongan shot (histogram HSV, median+MAD), keyframe | ShotDetector |
| `cluster.py` | Jarak gabungan konten/waktu/tempat, agglomerative kontigu | SceneClusterer |
| `labels.py` | Bank label ID/EN + zero-shot | ZeroShotLabeler |
| `best.py` | Ketajaman, eksposur, MMR | BestShotRanker |
| `embed.py` | EmbeddingGemma 2 (sentence-transformers), baseline histogram, cache | `:core:ml` Embedder |
| `pipeline.py` | Orkestrasi S0–S6 | `:core:agent` PlanExecutor (tanpa LLM) |
| `report.py`, `evaluate.py`, `cli.py` | Output, metrik, CLI | `:core:output` |
