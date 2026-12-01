# 04 — Desain AI & Agen (On-Device)

## 1. Prinsip
1. **AI hanya di tempat yang perlu.** Waktu, lokasi, dan duplikat diolah dengan metadata dan algoritma klasik. AI dipakai untuk memahami isi gambar.
2. **Embedding dulu, LLM belakangan.** Pengelompokan dan pelabelan dikerjakan di ruang vektor yang sama, tanpa LLM. LLM bersifat opsional dan hanya dipakai untuk: menerjemahkan perintah bebas menjadi rencana, memberi nama atau deskripsi folder, dan bertanya balik bila ambigu.
3. **Agen terkendali, bukan agen bebas.** LLM tidak pernah menyentuh file secara langsung. LLM hanya menghasilkan **Plan JSON** yang divalidasi. Semua aksi dijalankan oleh *tool* deterministik, dan hasilnya selalu berupa *dry-run* (usulan) sebelum diterapkan.
4. **Satu model besar di memori pada satu waktu.** Embedder dan LLM tidak pernah dimuat bersamaan.

## 2. Model & runtime (status per 1 Des 2026)

| Peran | Model utama | Runtime | Status yang diverifikasi |
|---|---|---|---|
| Embedding multimodal | **EmbeddingGemma 2** (740M param total, Apache 2.0) | LiteRT-LM `.litertlm` (CPU/GPU) atau MediaPipe Tasks *Universal Embedder* | Rilis 6 Okt 2026. Paket pra-kuantisasi tersedia di `litert-community/embeddinggemma-2-740m-litert-lm`. Mendukung teks, gambar, video, dan audio. Konteks 8K token (hingga 58 frame video atau 29 gambar). MRL 768 → 512/256/128 dim. RAM ~191 MB (teks saja) dan ~567 MB (multimodal penuh) di Pixel 11 Pro. |
| Embedding (jalur akselerasi) | EmbeddingGemma 2 lewat **ML Kit GenAI Embeddings API** | AICore (NPU, atau CPU XNNPACK sebagai fallback) | **Preview / `1.0.0-alpha1`**. Hanya teks dan gambar. Batas 256 token (1 gambar = 140 token). Output 768 dim. Memerlukan AICore Developer Preview, jadi **belum bisa diandalkan untuk pengguna umum**. Dirancang sebagai jalur opsional di balik interface. |
| LLM agen (tier A/B) | **Gemma 4 E2B** (atau E4B di tier A) | LiteRT-LM (GPU OpenCL/CPU), function calling native | Build E2B ±2,59 GB. Sekitar 52 token/detik di Galaxy S26 Ultra (GPU). Ada laporan komunitas soal *tool-calling* yang kurang stabil di GPU Mali, jadi skema argumen dibuat kecil dan ada retry. |
| LLM agen (jalur sistem) | Gemini Nano (berbasis Gemma 4) lewat **ML Kit GenAI Prompt API** / AICore | AICore | Jalur yang direkomendasikan Google untuk produksi di perangkat yang mendukung. Tidak perlu unduhan oleh aplikasi. |
| Embedding ringan (tier C) | MobileCLIP2-S0 (encoder gambar 11,4M param) | LiteRT | ⚠️ Lisensi `apple-amlr`, bukan Apache. Wajib dicek legal sebelum dikirim. Alternatif: EmbeddingGemma 2 di CPU dengan 128 dim dan batch kecil. |
| Pendukung | ML Kit Face Detection, Text Recognition | Bundled | Sinyal "ada wajah", "dokumen/teks" |

**Ukuran encoder & video (terverifikasi di M0):** model card Hugging Face `google/embeddinggemma-2` mencantumkan pemuatan modular: teks saja 270M, teks + visi **440M**, teks + audio 570M, penuh 740M. Saat prototipe dimuat dengan `config_kwargs={"audio_config": None}`, jumlah parameternya terukur **439M**. Konfigurasi prosesor video memakai `fps: 1` secara default, dan prosesor gambar memakai `max_soft_tokens: 280`, yang bisa diturunkan ke 70. Lihat [hasil M0](../prototype/RESULTS.md).

## 3. Pipeline AI per tahap

### 3.1 Waktu (tanpa AI): `TimestampResolver`
Urutan prioritas sumber waktu:
1. EXIF `DateTimeOriginal` + `OffsetTimeOriginal` → UTC pasti.
2. EXIF `DateTimeOriginal` tanpa offset → dianggap waktu lokal perangkat (zona waktu saat ini, ditandai `EXIF_LOCAL`).
3. Video `creation_time` (QuickTime/MP4) → **UTC** sesuai spesifikasi, lalu dikonversi.
4. Pola nama file:
   - `IMG_20261201_143000*`, `VID_20261201_143000*` → waktu lokal.
   - `PXL_20261201_073000123*` → **UTC** (konvensi Pixel).
   - `IMG-20261201-WA0001*`, `VID-20261201-WA0001*` → hanya tanggal (WhatsApp menghapus EXIF), jam diambil dari `DATE_ADDED`.
   - `Screenshot_20261201-143000*` → waktu lokal.
5. `MediaStore.DATE_TAKEN` → 6. `DATE_MODIFIED`.

Setiap item menyimpan `timeSource`. UI menandai item dengan sumber waktu lemah (5–6) di tab "Perlu dicek".

### 3.2 Sesi (tanpa AI): `Sessionizer`
Item diurutkan menurut waktu. Sesi baru dimulai bila salah satu syarat terpenuhi:
- jeda waktu > `gapMinutes` (default **45**); atau
- lompatan lokasi > `geoJumpMeters` (default **2.000 m**) dengan jeda > `geoJumpMinGapMinutes` (default **10**).

Mode adaptif (opsional): `gap = clamp(4 × median jeda harian, 20, 120) menit`. Nama sesi = jam mulai + nama tempat dari gazetteer offline.

### 3.3 Video → shot: `ShotDetector`
1. Ambil frame kecil (160 px) pada 2 fps lewat `MediaMetadataRetriever.getScaledFrameAtTime` (batch).
2. Hitung histogram HSV 16×4×4 per frame dan jarak chi-square antar frame berurutan.
3. Batas shot terdeteksi bila jarak > `max(median + 3·MAD·1,4826, 0,3)` (adaptif per video dan robust: potongan shot tidak ikut menaikkan ambang) dan shot ≥ 1,0 detik.
4. Keyframe per shot: frame tengah. Untuk shot > 10 detik, ambil juga 1 keyframe per 5 detik (maksimal 8 keyframe).
5. Embedding shot = rata-rata embedding keyframe (dinormalisasi). Untuk mode video penuh di EmbeddingGemma 2, gunakan chunk ≤ 58 frame per panggilan.
6. (Opsional, tier A) Embedding audio per shot. Kemiripan dengan prompt "seseorang berbicara dalam wawancara" ditambah adanya wajah stabil menghasilkan sinyal **Interview**.

### 3.4 Embedding: `Embedder`
```kotlin
interface Embedder : AutoCloseable {
  val modelSig: String              // mis. "embeddinggemma2-740m-int4@256"
  val dim: Int                      // setelah MRL truncation
  suspend fun embedImages(bitmaps: List<Bitmap>): List<FloatArray>
  suspend fun embedTexts(texts: List<String>, task: TextTask = TextTask.QUERY): List<FloatArray>
}
// Implementasi: LiteRtEmbedder (default), MlKitEmbedder (bila AICore + preview tersedia),
//               MobileClipEmbedder (tier C, bila lisensi lolos), FakeEmbedder (tes)
```
- Input gambar: thumbnail sisi panjang 768 px dengan **anggaran token visi 70** (`max_soft_tokens`). Di M0, anggaran 70 sekitar 6× lebih cepat daripada default 280, dengan embedding yang masih ~0,985 mirip (cos).
- Simpan **256 dim** (MRL), L2-normalisasi, kuantisasi int8 per vektor (`scale = max|v| / 127`).
- Batch 16–32 dan maksimal 2 batch di memori sekaligus.
- `modelSig` wajib disimpan. Bila model berganti, lakukan reindex (embedding beda versi tidak bisa dibandingkan).

### 3.5 Pengelompokan scene: `SceneClusterer`
Di dalam setiap sesi (n biasanya < 500, jadi O(n²) aman):

```
d(i,j) = α·(1 − cos(e_i, e_j)) + β·min(1, |t_i − t_j| / T) + γ·min(1, geo(i,j) / G)
default: α = 0.70, β = 0.20, γ = 0.10, T = 30 menit, G = 500 m
```
- **Agglomerative clustering, average linkage**, berhenti pada jarak `τ`. τ **wajib dikalibrasi per embedder**: EmbeddingGemma 2 (70 token, 256 dim) → **τ = 0,18, min_size = 3**; baseline histogram warna → 0,35. Nilai 0,35 membuat EmbeddingGemma menggabung 27 scene menjadi 7 folder.
- **Kendala kontiguitas (mode Timeline/Laporan):** hanya cluster yang bersebelahan dalam waktu yang boleh digabung, sehingga hasilnya tetap berupa potongan kronologis. Mode Kategori/Bin mematikan kendala ini dan mengizinkan penggabungan lintas sesi.
- Burst/duplikat (dHash Hamming ≤ 6 dan Δt ≤ 10 detik) diciutkan menjadi satu wakil sebelum clustering, lalu anggotanya dikembalikan setelahnya.
- Cluster dengan < 3 item yang menempel pada cluster tetangga (d < τ × 1,3) digabung. Sisanya masuk "Lainnya" per sesi.

### 3.6 Pelabelan zero-shot: `ZeroShotLabeler`
- **Label bank** per resep, misalnya Bin Video: `interview`, `b-roll jalan`, `b-roll alam`, `drone/aerial`, `crowd`, `detail/close-up`, `makanan`, `dokumen/teks`, `panggung`, `kendaraan`.
- Setiap label punya 3–5 template prompt ID dan EN, misalnya *"foto udara dari drone di atas {x}"* / *"an aerial drone shot"*. Embedding teks dirata-rata menjadi **prototipe label**.
- Skor cluster = cos(centroid, prototipe). Label diterima bila skor ≥ `θ_abs` dan selisih dengan peringkat 2 ≥ `θ_margin`. Jika tidak, folder diberi nama berbasis waktu/tempat, misalnya "Sesi 09.30 – Balai RT".
- ⚠️ **Temuan M0:** skor teks↔gambar berkumpul di rentang sempit (~0,70–0,80), dan label tertentu ("drone") terlalu sering menang, misalnya pada foto pulau dari laut atau pelabuhan. Label zero-shot baru layak dipakai sebagai **saran nama**, bukan struktur folder, sampai ada kalibrasi: normalisasi skor per label terhadap rata-rata galeri, template yang lebih spesifik, dan dataset uji berlabel.
- Sinyal non-AI menimpa label: banyak teks hasil OCR → `dokumen`; asal screenshot → `screenshot`; drone (model kamera DJI) → `drone/aerial`.

### 3.7 Foto terbaik: `BestShotRanker`
`skor = 0,4·ketajaman + 0,2·eksposur + 0,2·(wajah terbuka & tidak blur) + 0,2·kedekatan ke centroid`. Ambil top-k per folder (default 5) dengan diversitas (MMR, λ = 0,7) agar tidak memilih lima foto yang hampir sama.

### 3.8 Pencocokan rundown: `RundownMatcher` (resep Laporan Kegiatan)
1. Parse rundown (`07.00–07.30 Upacara`, `09.00 Lomba balap karung`, dan sejenisnya) dengan regex, atau dengan LLM bila formatnya bebas.
2. Hitung biaya penugasan sesi/cluster ke agenda: `biaya = 0,6·jarak waktu ternormalisasi + 0,4·(1 − cos(centroid, embedding teks agenda))`.
3. Selesaikan dengan pemrograman dinamis yang menjaga urutan (urutan agenda monoton terhadap waktu). Agenda tanpa media ditandai "Tidak ada dokumentasi".

## 4. Lapisan agen

### 4.1 Arsitektur
```
User input (resep / perintah / rundown)
        │
        ▼
 IntentParser ──(tanpa LLM)── Formulir resep → Plan
        │(dengan LLM)
        ▼
 LLM + function calling → Plan JSON ──► PlanValidator (skema + batas + izin)
        │                                    │ gagal → 1× retry dengan pesan error → fallback formulir
        ▼                                    ▼
 PlanExecutor menjalankan Tool satu per satu (cache, checkpoint, progres)
        │
        ▼
 Proposal (dry-run) ──► Review UI ──► Applier (jurnal + undo)
        ▲                                │
        └──── Koreksi pengguna ──────────┘ (prototipe label & constraint)
```

### 4.2 Tool registry (argumen sengaja dibuat sedikit)
| Tool | Argumen | Fungsi |
|---|---|---|
| `select_media` | `range`, `include[]` (camera/whatsapp/screenshot/video/photo) | Ambil kandidat |
| `split_sessions` | `gap_minutes?` | Sesi waktu/lokasi |
| `group_scenes` | `mode` (chronological/category), `granularity` (coarse/normal/fine) | Clustering |
| `label_groups` | `labels[]?` (custom), `language` | Zero-shot |
| `match_rundown` | `rundown_text` | Agenda ↔ sesi |
| `pick_best` | `per_group` | Foto terbaik |
| `filter_groups` | `keep_labels[]` / `drop_labels[]` | Mis. "hanya interview" |
| `name_groups` | `style` (numbered/time/descriptive) | LLM/template |
| `ask_user` | `question`, `options[]` | Klarifikasi |
| `propose` | — | Bentuk Proposal (selalu langkah terakhir) |

Tool yang **tidak** tersedia bagi LLM: hapus, pindah, salin. Aksi materialisasi hanya bisa dipicu dari tombol UI.

### 4.3 Skema Plan (contoh)
Perintah: *"Pisahkan footage interview dan b-roll per lokasi, abaikan screenshot, minggu lalu"*
```json
{
  "version": 1,
  "range": {"kind": "relative", "value": "last_week"},
  "steps": [
    {"tool": "select_media", "args": {"include": ["camera", "video", "photo"]}},
    {"tool": "split_sessions", "args": {}},
    {"tool": "group_scenes", "args": {"mode": "category", "granularity": "normal"}},
    {"tool": "label_groups", "args": {"labels": ["interview", "b-roll"], "language": "id"}},
    {"tool": "name_groups", "args": {"style": "descriptive"}},
    {"tool": "propose", "args": {}}
  ],
  "structure": ["location", "label"],
  "summary_id": "Footage minggu lalu dipisah per lokasi, lalu interview vs b-roll."
}
```
`PlanValidator` memeriksa: tool dikenal, argumen sesuai skema, `propose` ada di akhir, rentang ≤ 366 hari, jumlah langkah ≤ 12.

### 4.4 Prompt sistem (ringkas, untuk Gemma 4 / Gemini Nano)
```
Kamu adalah perencana untuk aplikasi pengorganisir galeri. Kamu TIDAK melihat foto.
Ubah permintaan pengguna menjadi pemanggilan tool secara berurutan.
Selalu akhiri dengan propose(). Jika rentang waktu atau tujuan tidak jelas, panggil ask_user().
Tanggal hari ini: {today}, zona waktu: {tz}. Label yang tersedia: {label_bank}.
```

### 4.5 Penamaan & deskripsi (S7)
Input untuk LLM per cluster (teks saja, murah): jam mulai–selesai, nama tempat, 3 label teratas beserta skor, jumlah foto/video, teks OCR singkat (≤ 80 karakter, misalnya spanduk "LOMBA BALAP KARUNG"), dan agenda rundown yang cocok.
Output: `{"title": "Lomba Balap Karung", "description": "Peserta anak-anak di lapangan RT 05, 09.30–10.15."}`
- Tier A boleh menyertakan 1 thumbnail representatif (Gemma 4 mendukung input gambar). Hasilnya lebih akurat tetapi lebih lambat.
- Tanpa LLM: template `"{label} – {jam} · {tempat}"`. Bila OCR menemukan teks spanduk yang dominan, teks itu yang dipakai.

## 5. Tier perangkat

| Tier | Kriteria | Embedding | LLM | Fitur |
|---|---|---|---|---|
| **A** | RAM ≥ 8 GB dan GPU OpenCL/NPU, atau AICore tersedia | EmbeddingGemma 2 (visi + audio), 256 dim | Gemini Nano (AICore) atau Gemma 4 E4B/E2B | Semua, termasuk sinyal audio interview dan nama berbasis gambar |
| **B** | RAM 6–8 GB | EmbeddingGemma 2 (visi), 256 dim | Gemma 4 E2B, dimuat setelah embedder ditutup | Semua kecuali audio |
| **C** | RAM ≤ 4–6 GB | EmbeddingGemma 2 CPU 128 dim, batch 8 (atau MobileCLIP2-S0 bila lisensi lolos) | Tidak ada, hanya template | Timeline, kategori, laporan; perintah bebas lewat formulir |

Tier ditetapkan dari `ActivityManager.MemoryInfo.totalMem`, cek GPU delegate, dan status AICore, lalu dikalibrasi dengan **benchmark 20 gambar** saat onboarding. Pengguna boleh menurunkan tier.

## 6. Anggaran memori & waktu (target, divalidasi di M0/M6)
| Tahap | Puncak RAM (tier B) | Waktu per 1.000 foto |
|---|---|---|
| S0–S2 | < 80 MB | < 10 detik |
| S3 shot (per 10 menit video) | < 150 MB | ~30–60 detik |
| S4 embedding | ~600–700 MB | estimasi 2–6 menit (belum diukur di HP) |
| S5–S6 | < 100 MB | < 5 detik |
| S7 LLM E2B (setelah embedder ditutup) | ~3 GB | ~1–2 detik per cluster |

Satu-satunya angka performa resmi untuk visi adalah 37,3 ms per gambar di GPU MacBook M5 Pro. Angka untuk HP **harus diukur sendiri**.

## 7. Belajar dari koreksi (tanpa training)
- Saat pengguna memindahkan item ke folder berlabel L, embedding item disimpan sebagai **contoh positif** L (per pengguna).
- Prototipe label baru: `p_L = normalize(0,6·p_teks + 0,4·mean(contoh positif))`, dengan maksimal 50 contoh terbaru per label.
- Label kustom buatan pengguna ("Lomba Panjat Pinang") langsung menjadi prototipe dari nama + contoh.
- Pada proyek yang sama, item yang dikoreksi dikunci (`userOverride = true`) dan tidak dipindahkan oleh proses ulang.
- Fine-tuning (LoRA) di perangkat **di luar cakupan** v1.

## 8. Evaluasi kualitas
- **Dataset uji internal**: 3–5 acara nyata (±2.000 item, termasuk video) dengan ground truth scene dan label buatan tangan, ditambah set yang sengaja "kotor" (WhatsApp, screenshot, zona waktu campur).
- **Metrik**: pairwise F1 dan Adjusted Rand Index untuk cluster vs ground truth; akurasi label top-1; persentase item yang perlu dipindah; ketepatan pencocokan rundown; waktu, RAM, dan baterai per 1.000 item.
- **Regresi**: dataset kecil (200 item, embedding sudah dihitung) dijalankan di CI terhadap `:core:organize` agar perubahan parameter tidak diam-diam menurunkan kualitas.
