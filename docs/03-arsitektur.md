# 03 — Arsitektur Teknis

## 1. Gambaran besar

```
┌───────────────────────── UI (Jetpack Compose, M3) ─────────────────────────┐
│ onboarding · projects · review · search · settings                         │
└───────────────▲──────────────────────────────────────────────▲─────────────┘
                │ StateFlow (ViewModel)                        │
┌───────────────┴───────────── core:agent ─────────────────────┴─────────────┐
│ IntentParser → PlanValidator → PlanExecutor(Tools) → Proposal → Applier    │
└──────▲──────────────▲───────────────▲───────────────▲───────────────▲──────┘
       │              │               │               │               │
 core:media     core:organize     core:ml          core:output     core:data
 (EXIF, video   (sesi, burst,     (Embedder,       (album, salin,  (Room, repo
  frames, shot,  cluster, label,   LlmEngine,       XMP, PDF, CSV,  MediaStore,
  dHash, blur)   ranking) JVM      ModelManager)    FCPXML, undo)   checkpoint)
       ▲                                ▲
       │                                │
  MediaStore / ContentObserver     LiteRT-LM · MediaPipe Tasks · ML Kit GenAI (AICore)
       ▲
 WorkManager (jadwal, constraint charging/idle, foreground saat proses panjang)
```

## 2. Tech stack

| Area | Pilihan | Catatan |
|---|---|---|
| Bahasa | Kotlin 2.x, Coroutines/Flow | |
| UI | Jetpack Compose, Material 3, Navigation Compose | |
| DI | Hilt | |
| DB | Room (SQLite) | Metadata, proyek, cluster, jurnal |
| Vektor | BLOB int8 di Room + brute-force cosine (MVP) | 10.000 × 256 dim int8 ≈ 2,5 MB, cukup untuk dipindai di memori. Upgrade ke `sqlite-vec` atau AppSearch bila indeks > 50.000 item. |
| Background | WorkManager (`CoroutineWorker`, `setForeground`) | Constraint: charging, idle, battery-not-low |
| Gambar | Coil 3 (thumbnail), `ContentResolver.loadThumbnail` | |
| Video | `MediaMetadataRetriever` (`getFramesAtIndex`, `getScaledFrameAtTime`), Media3 ExoPlayer untuk pemutaran | |
| EXIF | `androidx.exifinterface` | `DateTimeOriginal`, `OffsetTimeOriginal`, GPS, model |
| AI runtime | LiteRT-LM (`.litertlm`), MediaPipe Tasks (Universal Embedder), ML Kit GenAI (opsional) | Lihat 04 |
| ML pendukung | ML Kit Face Detection, Text Recognition (bundled, on-device) | Sinyal "ada wajah/dokumen" |
| PDF | `android.graphics.pdf.PdfDocument` | Tanpa library eksternal |
| Geocoding | Gazetteer offline (GeoNames `cities15000` dipangkas ke Indonesia + dunia, ±2–4 MB) | `android.location.Geocoder` opsional karena bisa butuh jaringan |
| SDK | `minSdk 29`, `targetSdk 36`, `compileSdk 36` | API 29 untuk scoped storage dan `ACCESS_MEDIA_LOCATION`, API 30+ untuk `createWriteRequest` (pindah file) |

## 3. Modul Gradle

```
:app                      // Application, navigasi, Hilt entry
:core:model               // tipe domain murni Kotlin (MediaItem, Session, Cluster, Plan…)
:core:organize            // algoritma murni JVM: TimestampResolver, Sessionizer, BurstGrouper,
                          //   SceneClusterer, ZeroShotLabeler, BestShotRanker, RundownMatcher
:core:media               // Android: MediaScanner, ExifReader, VideoProbe, ShotDetector, DHash, BlurScore
:core:ml                  // Embedder, LlmEngine (interface + impl), ModelManager, DeviceTier
:core:agent               // IntentParser, Plan schema, PlanExecutor, Tool registry, Proposal
:core:output              // AlbumWriter, FolderExporter, MoveWithUndo, XmpWriter, PdfReport, CsvShotLog, FcpXml
:core:data                // Room DB, DAO, repository, checkpoint store
:feature:onboarding  :feature:projects  :feature:review  :feature:search  :feature:settings
```

Aturan: `:core:organize` dan `:core:model` **tidak boleh** bergantung pada Android SDK. Semua algoritma inti bisa diuji dengan unit test JVM yang cepat dan dituning dengan data dari prototipe Python M0.

## 4. Model data (Room)

```kotlin
@Entity MediaItem(
  @PrimaryKey id: Long,            // MediaStore _ID
  uri: String, type: MediaType,    // IMAGE | VIDEO
  takenAtUtcMs: Long,              // hasil TimestampResolver
  tzOffsetMin: Int?,               // bila diketahui
  timeSource: TimeSource,          // EXIF_OFFSET | EXIF_LOCAL | VIDEO_UTC | FILENAME | MEDIASTORE | MODIFIED
  durationMs: Long?, width: Int, height: Int, sizeBytes: Long,
  lat: Double?, lon: Double?, cameraModel: String?,
  bucket: String,                  // DCIM/Camera, WhatsApp Images, Screenshots…
  origin: Origin,                  // CAMERA | WHATSAPP | SCREENSHOT | DOWNLOAD | OTHER
  dHash: Long?, blurScore: Float?, exposureScore: Float?,
  dateModifiedSec: Long,           // untuk deteksi perubahan
  indexedAt: Long?
)
@Entity VideoShot(id, mediaId, startMs, endMs, keyframeMs, motionScore: Float, hasSpeech: Boolean?)
@Entity Embedding(ownerType: OwnerType /*MEDIA|SHOT|LABEL*/, ownerId: Long, modelSig: String,
                  dim: Int, vector: ByteArray /*int8*/, scale: Float)   // PK (ownerType, ownerId, modelSig)
@Entity Project(id, name, recipe: RecipeId, rangeStartUtc, rangeEndUtc, rangeKind: RangeKind,
                schedule: String? /*RRULE sederhana*/, filters: Filters /*JSON*/, outputs: Outputs /*JSON*/,
                planJson: String?, status: ProjectStatus, rundownText: String?)
@Entity Session(id, projectId, startUtc, endUtc, placeName: String?, lat: Double?, lon: Double?, agendaId: Long?)
@Entity Cluster(id, projectId, sessionId: Long?, parentId: Long?, order: Int, title: String,
                labelKey: String?, confidence: Float, description: String?, centroid: ByteArray?)
@Entity Assignment(clusterId, ownerType, ownerId, score: Float, isBest: Boolean, userOverride: Boolean)
@Entity Correction(id, projectId, ownerType, ownerId, fromClusterId, toClusterId, toLabelKey: String?, ts)
@Entity Journal(id, projectId, action: JournalAction, payloadJson, undoJson, appliedAt, undoneAt: Long?)
@Entity Checkpoint(projectId, stage: Stage, cursor: String, updatedAt)
```

## 5. Pipeline eksekusi & caching

| Tahap | Input → Output | Biaya | Cache key |
|---|---|---|---|
| S0 Ingest | MediaStore (rentang ± 12 jam buffer zona waktu) → `MediaItem` | Murah | `id + dateModifiedSec` |
| S1 Kualitas | thumbnail 256 px → dHash, blur, exposure | Murah | sama |
| S2 Sesi | `MediaItem[]` → `Session[]` | Sangat murah | dihitung ulang setiap kali |
| S3 Shot video | video → `VideoShot[]` | Sedang | `id + dateModifiedSec` |
| S4 Embedding | thumbnail/keyframe → `Embedding` | Mahal | `owner + modelSig` |
| S5 Cluster | embedding + waktu + lokasi → `Cluster[]` | Murah | per proyek |
| S6 Label & ranking | cluster → label, foto terbaik | Murah | per proyek |
| S7 LLM (opsional) | ringkasan cluster → judul/deskripsi | Sedang | hash input |
| S8 Materialisasi | Proposal → album/salin/pindah/laporan | Tergantung output | jurnal |

- Embedding bersifat **global per media**, bukan per proyek. Proyek yang rentangnya tumpang tindih tidak menghitung ulang.
- Setiap tahap menulis `Checkpoint` per batch (32 item), sehingga proses yang dimatikan OEM bisa dilanjutkan.
- Inkremental: `ContentObserver` pada `MediaStore.Images/Video` menandai item baru, lalu Worker hanya memproses delta. Sesi dan cluster dihitung ulang, karena tahap ini murah, tetapi **koreksi pengguna dipertahankan** sebagai *constraint* (item yang dipindah pengguna tetap di folder pilihannya).

## 6. Penjadwalan & background

- **Sekali**: `OneTimeWorkRequest` yang dijalankan langsung (expedited bila diizinkan) dengan `setForeground` tipe `dataSync`, ditambah notifikasi progres.
- **Rolling harian**: `PeriodicWorkRequest` 24 jam dengan `initialDelay` ke jam yang dipilih. Constraint default: `requiresCharging=true`, `requiresDeviceIdle=false`, `requiresBatteryNotLow=true`.
- **Mode Acara**: `ContentObserver` aktif selama aplikasi atau notifikasi berjalan. Tahap murah (S0–S2) dijalankan langsung; tahap mahal ditunda sampai charging atau sampai *Selesai* ditekan.
- **Batas Android**: Android 15 membatasi foreground service `dataSync` sekitar 6 jam per 24 jam. Pipeline harus bisa dilanjutkan dan tidak boleh bergantung pada satu sesi panjang. Verifikasi aturan terbaru saat implementasi.
- **Termal**: `PowerManager.addThermalStatusListener`. Pada `THERMAL_STATUS_MODERATE`, ukuran batch diperkecil dan jeda ditambahkan. Pada `SEVERE` ke atas, proses dijeda dan checkpoint disimpan.

## 7. Akses penyimpanan & izin

| Kebutuhan | Izin/API |
|---|---|
| Baca foto/video | `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` (API 33+); `READ_EXTERNAL_STORAGE` (API 29–32) |
| Akses parsial | `READ_MEDIA_VISUAL_USER_SELECTED` (API 34+), ditangani dengan baik |
| GPS di EXIF | `ACCESS_MEDIA_LOCATION` + `MediaStore.setRequireOriginal(uri)` |
| Salin ke folder | `MediaStore.insert` dengan `RELATIVE_PATH=Pictures/Pedede/...` (tanpa izin tambahan) |
| Pindah file | `MediaStore.createWriteRequest` (API 30+), dialog sistem, lalu update `RELATIVE_PATH` |
| Hapus duplikat | `MediaStore.createTrashRequest` (ke Sampah, bisa dipulihkan) |
| **Tidak dipakai** | `MANAGE_EXTERNAL_STORAGE` |

> ⚠️ Kebijakan Google Play tentang izin foto & video: aplikasi yang memakai akses luas harus menunjukkan bahwa akses itu adalah fungsi inti. Pengorganisir galeri termasuk kasus yang dibenarkan, tetapi deklarasinya harus disiapkan di Play Console. Cek ulang kebijakan terbaru sebelum rilis.

## 8. Format output

- **Manifest JSON** per proyek (`pedede-manifest.json`): versi skema, proyek, rentang, plan, folder → daftar URI + waktu + label + skor. Sumber kebenaran untuk ekspor lain.
- **XMP sidecar** (`IMG_1234.xmp`): `dc:subject` (label), `xmp:Label` (folder), `lr:hierarchicalSubject` (`Pedede|Proyek|Folder`).
- **CSV shot log**: `file,folder,start,end,durasi,label,keyakinan,lokasi,keterangan`.
- **PDF Laporan**: A4, sampul, ringkasan (tanggal, lokasi, jumlah), satu halaman per agenda berisi grid 2×3 foto terbaik + keterangan.
- **FCPXML** (nanti): event per folder, keyword per label, marker per shot.

## 9. Keamanan data lokal
- DB Room di penyimpanan internal aplikasi. Opsi enkripsi dengan SQLCipher di versi lanjutan.
- Tidak ada SDK analitik pihak ketiga secara default. Crash report hanya opt-in, tanpa nama file atau path.
- Satu-satunya akses jaringan adalah unduhan model dari URL yang ditandatangani dan diverifikasi dengan SHA-256. Izin `INTERNET` diperlukan untuk ini, jadi aplikasi menampilkan penghitung byte yang dikirim/diterima agar transparan.
