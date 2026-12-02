# Pedede M1 — Fondasi & Timeline tanpa AI: Rencana Implementasi

> **Status: diimplementasikan 2 Des 2026** (`dist/pedede-0.1.0-m1.apk`). Penyimpangan dari rencana:
> - DI manual (`AppContainer`) sebagai pengganti Hilt, dan JUnit 4 sebagai pengganti JUnit 5, supaya build lebih sederhana. Perilaku tidak berubah.
> - Filter proyek disimpan sebagai kolom Boolean, bukan JSON (tanpa kotlinx.serialization).
> - `CreateToTimelineTest` instrumented belum bisa dijalankan karena lingkungan build tidak punya KVM untuk emulator. Sebagai gantinya ada `ScreensRenderTest` (Robolectric, grafis native, Room asli) yang merender 4 layar dan menyimpan screenshot ke `docs/screenshots/`.
> - Pengujian manual di HP asli (akses parsial, MediaStore sungguhan, build R8) **belum dilakukan**.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** APK Android yang membaca media dari galeri dalam rentang waktu pilihan pengguna, menentukan waktu yang benar, menandai burst/duplikat, dan menampilkannya sebagai timeline Hari → Sesi. Belum memakai AI.

**Architecture:** Algoritma murni Kotlin/JVM ada di `:core:organize` (diuji cepat dengan JUnit). Akses Android (MediaStore, EXIF, Bitmap) ada di `:core:media`, persistensi di `:core:data` (Room), dan UI Compose di `:app`. Use case `OrganizeTimeline` merangkai scan → resolve waktu → burst → sesi → simpan.

**Tech Stack:** Kotlin 2.x, Gradle version catalog, Jetpack Compose M3, Hilt, Room, Coroutines, androidx.exifinterface, JUnit 5, Robolectric, Compose UI Test.

**Spec:** `docs/01-konsep-produk.md`, `docs/03-arsitektur.md` §2–§7, `docs/04-ai-agentic.md` §3.1–§3.2, §3.5 (burst).

## Global Constraints

- `minSdk 29`, `targetSdk 36`, `compileSdk 36`; package `id.pedede`.
- `:core:model` dan `:core:organize` adalah modul **JVM murni**, tanpa dependensi Android.
- Waktu disimpan sebagai `takenAtUtcMs: Long` beserta `timeSource: TimeSource`. Tampilan memakai zona waktu perangkat.
- Default Sessionizer: `gapMinutes = 45`, `geoJumpMeters = 2000.0`, `geoJumpMinGapMinutes = 10`.
- Burst: dHash 64-bit, `hamming ≤ 6` **dan** `|Δt| ≤ 10_000 ms`.
- Kueri MediaStore memakai buffer ±12 jam di sekitar rentang. Filter akhir memakai `takenAtUtcMs` hasil resolver: `start ≤ t < end`.
- Tidak boleh meminta `MANAGE_EXTERNAL_STORAGE`. File asli tidak boleh diubah di M1.
- Teks UI dalam Bahasa Indonesia (`values/strings.xml`) dengan padanan Inggris (`values-en`).

## Review Focus

1. **Video MP4 `creation_time` adalah UTC, foto EXIF tanpa offset adalah waktu lokal.** Video dan foto pada detik yang sama harus berdampingan di timeline (pengguna di WIB/UTC+7). Tes: `TimestampResolverTest.videoUtcAndPhotoLocalAlign` (Task 2).
2. **Media WhatsApp tanpa EXIF** (`IMG-20261201-WA0001.jpg`) harus jatuh pada tanggal di nama file, bukan tanggal unduh. Tes: `whatsappFilenameUsesDateFromNameAndTimeFromAdded` (Task 2).
3. **Item di tepi rentang** karena perbedaan zona waktu: foto 23.30 WIB pada 30 Nov tidak boleh masuk proyek "1 Des". Tes: `OrganizeTimelineTest.filtersByResolvedTimeNotMediaStoreTime` (Task 6).
4. **Akses parsial Android 14** (pengguna hanya memilih sebagian foto): aplikasi tidak crash dan menampilkan banner. Tes: `PermissionStateTest.partialAccessIsUsable` (Task 8).
5. **Banyak item dengan timestamp identik** (burst kamera, foto hasil ekspor) harus memiliki urutan stabil dan tidak memicu sesi baru. Tes: `SessionizerTest.identicalTimestampsStayInOneSessionStableOrder` (Task 3).

---

### Task 1: Scaffold multi-modul + tipe domain

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle.properties`
- Create: `core/model/build.gradle.kts`, `core/model/src/main/kotlin/id/pedede/core/model/Media.kt`
- Create: `core/organize/build.gradle.kts`, `core/media/build.gradle.kts`, `core/data/build.gradle.kts`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/id/pedede/PedeApp.kt`, `app/src/main/kotlin/id/pedede/MainActivity.kt`
- Create: `.gitignore`, `.github/workflows/ci.yml`
- Test: `core/model/src/test/kotlin/id/pedede/core/model/MediaTest.kt`

**Interfaces:**
- Produces (`id.pedede.core.model`):
  ```kotlin
  enum class MediaType { IMAGE, VIDEO }
  enum class Origin { CAMERA, WHATSAPP, SCREENSHOT, DOWNLOAD, OTHER }
  enum class TimeSource { EXIF_OFFSET, EXIF_LOCAL, VIDEO_UTC, FILENAME_LOCAL, FILENAME_UTC, FILENAME_DATE_ONLY, MEDIASTORE, MODIFIED }
  data class GeoPoint(val lat: Double, val lon: Double)
  data class RawMedia(            // keluaran scanner sebelum resolusi waktu
      val id: Long, val uri: String, val type: MediaType, val displayName: String,
      val bucket: String, val sizeBytes: Long, val width: Int, val height: Int, val durationMs: Long?,
      val exifDateTimeOriginal: String?, val exifOffsetTimeOriginal: String?,
      val videoCreationTimeUtcMs: Long?, val mediaStoreDateTakenMs: Long?,
      val dateAddedSec: Long, val dateModifiedSec: Long,
      val geo: GeoPoint?, val cameraModel: String?)
  data class MediaItem(
      val id: Long, val uri: String, val type: MediaType, val origin: Origin,
      val takenAtUtcMs: Long, val tzOffsetMin: Int?, val timeSource: TimeSource,
      val durationMs: Long?, val geo: GeoPoint?, val cameraModel: String?,
      val bucket: String, val sizeBytes: Long, val dHash: Long?, val burstGroupId: Long?)
  data class TimeRange(val startUtcMs: Long, val endUtcMs: Long) { fun contains(t: Long): Boolean } // start ≤ t < end
  val TimeSource.isWeak: Boolean // true untuk MEDIASTORE, MODIFIED, FILENAME_DATE_ONLY
  ```

- [ ] **Step 1: Write the failing test**
```kotlin
class MediaTest {
    @Test fun rangeIsHalfOpen() {
        val r = TimeRange(1_000, 2_000)
        assertTrue(r.contains(1_000)); assertTrue(r.contains(1_999)); assertFalse(r.contains(2_000))
    }
    @Test fun weakSources() {
        assertTrue(TimeSource.MODIFIED.isWeak); assertTrue(TimeSource.FILENAME_DATE_ONLY.isWeak)
        assertFalse(TimeSource.EXIF_OFFSET.isWeak); assertFalse(TimeSource.VIDEO_UTC.isWeak)
    }
}
```
- [ ] **Step 2: Run** `./gradlew :core:model:test` → FAIL (unresolved reference `TimeRange`).
- [ ] **Step 3: Implement** the types in `Media.kt`. Wire modules in `settings.gradle.kts` (`:app`, `:core:model`, `:core:organize`, `:core:media`, `:core:data`). `:core:model` and `:core:organize` use `kotlin("jvm")`. CI runs `./gradlew test lint assembleDebug`. `MainActivity` shows an empty Compose `Scaffold` for now.
- [ ] **Step 4: Run** `./gradlew :core:model:test assembleDebug` → PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `git commit -m "chore: scaffold modules and core domain types"`

---

### Task 2: `TimestampResolver` dan `OriginClassifier`

**Files:**
- Create: `core/organize/src/main/kotlin/id/pedede/core/organize/TimestampResolver.kt`, `.../OriginClassifier.kt`
- Test: `core/organize/src/test/kotlin/id/pedede/core/organize/TimestampResolverTest.kt`, `.../OriginClassifierTest.kt`

**Interfaces:**
- Consumes: `RawMedia`, `TimeSource`, `Origin` (Task 1)
- Produces:
  ```kotlin
  data class ResolvedTime(val utcMs: Long, val tzOffsetMin: Int?, val source: TimeSource)
  class TimestampResolver(private val deviceZone: java.time.ZoneId) {
      fun resolve(raw: RawMedia): ResolvedTime
  }
  object OriginClassifier { fun classify(displayName: String, bucket: String): Origin }
  ```
- Priority order (dari 04 §3.1): EXIF+offset → EXIF lokal → video UTC → nama file (`IMG_/VID_yyyyMMdd_HHmmss` lokal; `PXL_yyyyMMdd_HHmmssSSS` UTC; `IMG-/VID-yyyyMMdd-WA` hanya tanggal + jam dari `dateAddedSec` di zona perangkat; `Screenshot_yyyyMMdd-HHmmss` lokal) → `mediaStoreDateTakenMs` → `dateModifiedSec`.
- Format EXIF: `"yyyy:MM:dd HH:mm:ss"`; offset `"+07:00"`. String EXIF rusak (`"0000:00:00 00:00:00"`, kosong) dilewati, bukan dilempar sebagai error.

- [ ] **Step 1: Write the failing tests** (zona perangkat `Asia/Jakarta`)
```kotlin
private val r = TimestampResolver(ZoneId.of("Asia/Jakarta"))
private fun utc(s: String) = Instant.parse(s).toEpochMilli()

@Test fun exifWithOffset() = assertEquals(
    ResolvedTime(utc("2026-12-01T07:30:00Z"), 420, TimeSource.EXIF_OFFSET),
    r.resolve(raw(exif = "2026:12:01 14:30:00", offset = "+07:00")))
@Test fun exifLocalUsesDeviceZone() = assertEquals(utc("2026-12-01T07:30:00Z"),
    r.resolve(raw(exif = "2026:12:01 14:30:00")).utcMs)
@Test fun videoUtcAndPhotoLocalAlign() {
    val photo = r.resolve(raw(exif = "2026:12:01 14:30:00"))
    val video = r.resolve(raw(type = VIDEO, videoUtc = utc("2026-12-01T07:30:00Z")))
    assertEquals(photo.utcMs, video.utcMs); assertEquals(TimeSource.VIDEO_UTC, video.source)
}
@Test fun pixelFilenameIsUtc() = assertEquals(
    ResolvedTime(utc("2026-12-01T07:30:00.123Z"), 0, TimeSource.FILENAME_UTC),
    r.resolve(raw(name = "PXL_20261201_073000123.jpg")))
@Test fun whatsappFilenameUsesDateFromNameAndTimeFromAdded() {
    val res = r.resolve(raw(name = "IMG-20261201-WA0001.jpg", addedSec = utc("2026-12-03T02:00:00Z") / 1000))
    assertEquals(utc("2026-12-01T02:00:00Z"), res.utcMs) // tanggal dari nama, jam 09.00 WIB dari DATE_ADDED
    assertEquals(TimeSource.FILENAME_DATE_ONLY, res.source)
}
@Test fun corruptExifFallsThrough() = assertEquals(TimeSource.FILENAME_LOCAL,
    r.resolve(raw(exif = "0000:00:00 00:00:00", name = "IMG_20261201_143000.jpg")).source)
@Test fun lastResortIsModified() = assertEquals(TimeSource.MODIFIED, r.resolve(raw(name = "x.jpg")).source)
```
`OriginClassifierTest`: `"IMG-20261201-WA0001.jpg"` atau bucket `"WhatsApp Images"` → `WHATSAPP`; bucket `"Screenshots"` → `SCREENSHOT`; bucket `"Camera"` → `CAMERA`; bucket `"Download"` → `DOWNLOAD`; lainnya → `OTHER`.

- [ ] **Step 2: Run** `./gradlew :core:organize:test --tests '*TimestampResolverTest*' --tests '*OriginClassifierTest*'` → FAIL.
- [ ] **Step 3: Implement** with `java.time` (`LocalDateTime.parse` + `DateTimeFormatter`). Each filename pattern is one precompiled `Regex`, tried in order. Put the `raw(...)` test builder in `core/organize/src/test/.../Fixtures.kt` (shared with later tasks).
- [ ] **Step 4: Run** the same command → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat(organize): resolve capture time and origin from metadata"`

---

### Task 3: `Sessionizer`

**Files:**
- Create: `core/organize/src/main/kotlin/id/pedede/core/organize/Sessionizer.kt`, `.../Geo.kt`
- Test: `core/organize/src/test/kotlin/id/pedede/core/organize/SessionizerTest.kt`

**Interfaces:**
- Consumes: `MediaItem`, `GeoPoint`
- Produces:
  ```kotlin
  data class SessionConfig(val gapMinutes: Int = 45, val geoJumpMeters: Double = 2000.0, val geoJumpMinGapMinutes: Int = 10)
  data class SessionDraft(val startUtcMs: Long, val endUtcMs: Long, val itemIds: List<Long>, val centroid: GeoPoint?)
  object Sessionizer { fun split(items: List<MediaItem>, config: SessionConfig = SessionConfig()): List<SessionDraft> }
  fun haversineMeters(a: GeoPoint, b: GeoPoint): Double
  ```
- Item diurutkan dengan `(takenAtUtcMs, id)` agar stabil. Lompatan geo dibandingkan dengan **item terakhir yang punya geo** di sesi berjalan. Centroid = rata-rata lat/lon item yang punya geo, atau `null`.

- [ ] **Step 1: Write the failing tests**
```kotlin
@Test fun emptyInputGivesNoSessions() = assertEquals(emptyList<SessionDraft>(), Sessionizer.split(emptyList()))
@Test fun gapOver45MinutesSplits() {
    val s = Sessionizer.split(listOf(item(1, t = 0), item(2, t = min(44)), item(3, t = min(44 + 46))))
    assertEquals(listOf(listOf(1L, 2L), listOf(3L)), s.map { it.itemIds })
}
@Test fun exactly45MinutesDoesNotSplit() = assertEquals(1, Sessionizer.split(listOf(item(1, t = 0), item(2, t = min(45)))).size)
@Test fun geoJumpWithGapSplits() {
    val a = GeoPoint(-6.2000, 106.8166); val b = GeoPoint(-6.2300, 106.8166) // ±3,3 km
    assertEquals(2, Sessionizer.split(listOf(item(1, 0, a), item(2, min(11), b))).size)
}
@Test fun geoJumpWithoutEnoughGapDoesNotSplit() =
    assertEquals(1, Sessionizer.split(listOf(item(1, 0, GeoPoint(-6.20, 106.8166)), item(2, min(5), GeoPoint(-6.23, 106.8166)))).size)
@Test fun identicalTimestampsStayInOneSessionStableOrder() {
    val s = Sessionizer.split(listOf(item(3, 1000), item(1, 1000), item(2, 1000)))
    assertEquals(listOf(listOf(1L, 2L, 3L)), s.map { it.itemIds })
}
@Test fun haversineKnownDistance() = assertEquals(3335.8, haversineMeters(GeoPoint(-6.20, 106.8166), GeoPoint(-6.23, 106.8166)), 5.0)
```
- [ ] **Step 2: Run** `./gradlew :core:organize:test --tests '*SessionizerTest*'` → FAIL.
- [ ] **Step 3: Implement** a single linear pass after sorting. A gap equal to the threshold does **not** split (strict `>`).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat(organize): split media into time/location sessions"`

---

### Task 4: dHash + `BurstGrouper`

**Files:**
- Create: `core/organize/src/main/kotlin/id/pedede/core/organize/DHash.kt`, `.../BurstGrouper.kt`
- Create: `core/media/src/main/kotlin/id/pedede/core/media/BitmapGray.kt` (adaptor Android: `Bitmap` → `IntArray` grayscale 9×8)
- Test: `core/organize/src/test/kotlin/id/pedede/core/organize/DHashTest.kt`, `.../BurstGrouperTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  object DHash {
      fun fromGray9x8(gray: IntArray): Long        // 72 nilai 0..255, baris demi baris; bit=1 jika kiri > kanan
      fun hamming(a: Long, b: Long): Int
  }
  object BurstGrouper {
      fun group(items: List<MediaItem>, maxHamming: Int = 6, maxDeltaMs: Long = 10_000): Map<Long, Long> // itemId → burstGroupId (= id item pertama di grup)
  }
  fun android.graphics.Bitmap.toGray9x8(): IntArray   // :core:media, skala ke 9×8 lalu luminance 0.299R+0.587G+0.114B
  ```
- Hanya item `IMAGE` dengan `dHash != null` yang dikelompokkan. Pembandingan dilakukan dengan anggota terakhir grup berjalan (berantai), diurutkan menurut waktu. Item tanpa pasangan tidak muncul di map.

- [ ] **Step 1: Write the failing tests**
```kotlin
@Test fun gradientHashIsAllOnes() = assertEquals(-1L, DHash.fromGray9x8(IntArray(72) { 255 - (it % 9) * 10 }))
@Test fun hammingCountsBits() = assertEquals(3, DHash.hamming(0b1011L, 0b0000L))
@Test fun nearDuplicatesWithinTenSecondsGroup() {
    val m = BurstGrouper.group(listOf(img(1, t = 0, h = 0L), img(2, t = 4_000, h = 0b111L), img(3, t = 8_000, h = 0b1111L)))
    assertEquals(mapOf(1L to 1L, 2L to 1L, 3L to 1L), m)
}
@Test fun similarButFarApartInTimeDoNotGroup() = assertTrue(BurstGrouper.group(listOf(img(1, 0, 0L), img(2, 11_000, 0L))).isEmpty())
@Test fun differentImagesDoNotGroup() = assertTrue(BurstGrouper.group(listOf(img(1, 0, 0L), img(2, 1_000, 0b1111111L))).isEmpty())
@Test fun videosAreIgnored() = assertTrue(BurstGrouper.group(listOf(vid(1, 0), vid(2, 500))).isEmpty())
```
- [ ] **Step 2: Run** `./gradlew :core:organize:test --tests '*DHashTest*' --tests '*BurstGrouperTest*'` → FAIL.
- [ ] **Step 3: Implement** `DHash`, `BurstGrouper`, and `toGray9x8` (`Bitmap.createScaledBitmap(this, 9, 8, true)` + `getPixels`).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat(organize): perceptual hash and burst grouping"`

---

### Task 5: Room DB (`:core:data`)

**Files:**
- Create: `core/data/src/main/kotlin/id/pedede/core/data/PedeDatabase.kt`, `.../entity/{MediaEntity,ProjectEntity,SessionEntity}.kt`, `.../dao/{MediaDao,ProjectDao,SessionDao}.kt`, `.../Converters.kt`, `.../di/DataModule.kt`
- Test: `core/data/src/test/kotlin/id/pedede/core/data/DaoTest.kt` (Robolectric, Room in-memory)

**Interfaces:**
- Consumes: domain types (Task 1), `SessionDraft` (Task 3)
- Produces:
  ```kotlin
  enum class RecipeId { TIMELINE, CATEGORY, EVENT_REPORT, VIDEO_BINS, CUSTOM }
  enum class RangeKind { FIXED, RELATIVE, ROLLING, LIVE }
  enum class ProjectStatus { DRAFT, SCANNING, READY, FAILED }
  data class Filters(val camera: Boolean = true, val whatsapp: Boolean = false, val screenshot: Boolean = false,
                     val photo: Boolean = true, val video: Boolean = true)
  @Entity(tableName = "media") data class MediaEntity(/* kolom = MediaItem + dateModifiedSec, indexedAt */)
  @Entity(tableName = "project") data class ProjectEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
      val recipe: RecipeId, val rangeStartUtc: Long, val rangeEndUtc: Long, val rangeKind: RangeKind,
      val filtersJson: String, val status: ProjectStatus, val createdAt: Long)
  @Entity(tableName = "session") data class SessionEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
      val projectId: Long, val startUtc: Long, val endUtc: Long, val lat: Double?, val lon: Double?, val itemIdsCsv: String)
  interface MediaDao { suspend fun upsert(items: List<MediaEntity>); suspend fun inRange(start: Long, end: Long): List<MediaEntity>
                       suspend fun modifiedMap(ids: List<Long>): Map<Long, Long> /* id → dateModifiedSec */ }
  interface ProjectDao { suspend fun insert(p: ProjectEntity): Long; fun observeAll(): Flow<List<ProjectEntity>>
                         suspend fun get(id: Long): ProjectEntity?; suspend fun setStatus(id: Long, s: ProjectStatus) }
  interface SessionDao { suspend fun replaceForProject(projectId: Long, sessions: List<SessionEntity>)
                         fun observe(projectId: Long): Flow<List<SessionEntity>> }
  fun MediaEntity.toDomain(): MediaItem; fun MediaItem.toEntity(dateModifiedSec: Long): MediaEntity
  ```
- Index pada `media.takenAtUtcMs`. Skema DB versi 1 diekspor ke `core/data/schemas/` (`exportSchema = true`).

- [ ] **Step 1: Write the failing tests:** `inRangeIsHalfOpenAndSorted` (3 item di t=1000/2000/3000, `inRange(1000, 3000)` → id [1, 2] berurutan); `upsertReplacesOnSameId`; `replaceForProjectDeletesOldSessions`; `entityRoundTripPreservesTimeSourceAndGeo`.
- [ ] **Step 2: Run** `./gradlew :core:data:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement** entities, DAOs (`@Upsert`, `@Transaction` for `replaceForProject`), converters (enums by name; `Filters` via kotlinx.serialization), and the Hilt module.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat(data): room schema for media, projects, sessions"`

---

### Task 6: `MediaScanner` + use case `OrganizeTimeline`

**Files:**
- Create: `core/media/src/main/kotlin/id/pedede/core/media/MediaScanner.kt`, `.../ExifReader.kt`, `.../VideoProbe.kt`, `.../ThumbHasher.kt`
- Create: `app/src/main/kotlin/id/pedede/domain/OrganizeTimeline.kt`
- Test: `core/media/src/test/kotlin/id/pedede/core/media/MediaScannerTest.kt` (Robolectric, `FakeMediaProvider`); `app/src/test/kotlin/id/pedede/domain/OrganizeTimelineTest.kt`

**Interfaces:**
- Consumes: `RawMedia`, `TimestampResolver`, `OriginClassifier`, `BurstGrouper`, `DHash`, `Sessionizer`, DAO (Task 1–5)
- Produces:
  ```kotlin
  interface MediaSource { suspend fun query(range: TimeRange, bufferMs: Long = 12 * 3_600_000L): List<RawMedia> }
  class MediaScanner(private val resolver: ContentResolver, private val exif: ExifReader, private val video: VideoProbe) : MediaSource
  interface ThumbHashSource { suspend fun dHash(uri: String): Long? }     // ThumbHasher: loadThumbnail(256px) → toGray9x8 → DHash
  data class TimelineResult(val sessions: List<SessionDraft>, val items: List<MediaItem>, val weakTimeCount: Int)
  class OrganizeTimeline(private val source: MediaSource, private val hasher: ThumbHashSource,
                         private val resolver: TimestampResolver, private val mediaDao: MediaDao,
                         private val sessionDao: SessionDao, private val projectDao: ProjectDao) {
      suspend operator fun invoke(projectId: Long, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): TimelineResult
  }
  ```
- `MediaScanner` meng-query `MediaStore.Files` (`MEDIA_TYPE` image/video) dengan `DATE_TAKEN` **atau** `DATE_ADDED*1000` di dalam rentang ± buffer. Untuk GPS, gunakan `MediaStore.setRequireOriginal` hanya jika `ACCESS_MEDIA_LOCATION` diberikan.
- `OrganizeTimeline` urutannya: query → resolve → classify → **filter berdasarkan `takenAtUtcMs` dan `Filters` proyek** → dHash hanya untuk item baru/berubah (`modifiedMap`) → burst → sessionize → `mediaDao.upsert` + `sessionDao.replaceForProject` → status `READY` (atau `FAILED` jika ada exception, lalu exception dilempar ulang).

- [ ] **Step 1: Write the failing tests**
  - `MediaScannerTest.mapsCursorColumnsToRawMedia` (satu baris palsu → semua field `RawMedia` terisi, termasuk `bucket` dari `BUCKET_DISPLAY_NAME`).
  - `MediaScannerTest.queryIncludesBuffer` (selection args = `start − 12h`, `end + 12h`).
  - `OrganizeTimelineTest.filtersByResolvedTimeNotMediaStoreTime`: proyek 1 Des 00.00–24.00 WIB. Item A punya `mediaStoreDateTaken` 1 Des 00.10 WIB tetapi EXIF+offset 30 Nov 23.30 WIB → **tidak** termasuk. Item B punya EXIF 1 Des 08.00 → termasuk.
  - `OrganizeTimelineTest.respectsOriginFilters`: dengan `whatsapp=false`, `IMG-20261201-WA0001.jpg` dikecualikan.
  - `OrganizeTimelineTest.hashesOnlyChangedItems`: run kedua tanpa perubahan → `FakeThumbHashSource.calls == 0`.
  - `OrganizeTimelineTest.marksProjectFailedOnError`.
- [ ] **Step 2: Run** `./gradlew :core:media:testDebugUnitTest :app:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement** scanner, `ExifReader` (`ExifInterface(inputStream)` → `TAG_DATETIME_ORIGINAL`, `TAG_OFFSET_TIME_ORIGINAL`, `latLong`, `TAG_MODEL`), `VideoProbe` (`MediaMetadataRetriever.METADATA_KEY_DATE` → UTC ms, `METADATA_KEY_LOCATION`, `METADATA_KEY_DURATION`), `ThumbHasher`, and the use case. Hash on `Dispatchers.IO` with parallelism 4.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat: scan MediaStore and build timeline sessions for a project"`

---

### Task 7: UI Proyek & Timeline

**Files:**
- Create: `app/src/main/kotlin/id/pedede/ui/projects/{ProjectsScreen,ProjectsViewModel}.kt`, `.../create/{CreateProjectScreen,CreateProjectViewModel,RangePresets}.kt`, `.../timeline/{TimelineScreen,TimelineViewModel,TimelineUi}.kt`, `.../nav/PedeNavHost.kt`
- Create: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-en/strings.xml`
- Test: `app/src/test/kotlin/id/pedede/ui/create/RangePresetsTest.kt`, `app/src/test/kotlin/id/pedede/ui/timeline/TimelineUiTest.kt`, `app/src/androidTest/kotlin/id/pedede/ui/CreateToTimelineTest.kt`

**Interfaces:**
- Consumes: `ProjectDao`, `SessionDao`, `MediaDao`, `OrganizeTimeline`
- Produces:
  ```kotlin
  enum class RangePreset { TODAY, YESTERDAY, LAST_7_DAYS, CUSTOM }
  fun RangePreset.toRange(now: java.time.ZonedDateTime): TimeRange   // TODAY = [00.00 hari ini, 00.00 besok) zona lokal
  data class DayGroup(val date: java.time.LocalDate, val sessions: List<SessionUi>)
  data class SessionUi(val sessionId: Long, val title: String /* "07.10–08.45 · 32 item" */, val thumbs: List<String>,
                       val count: Int, val weakTimeCount: Int, val burstHidden: Int)
  fun groupByDay(sessions: List<SessionEntity>, items: Map<Long, MediaItem>, zone: java.time.ZoneId): List<DayGroup>
  ```
- Sesi yang melewati tengah malam dimasukkan ke hari **tanggal mulainya**. Burst diciutkan menjadi 1 thumbnail dengan badge "+N". Item `timeSource.isWeak` dihitung untuk chip "Perlu dicek".
- Layar Buat Proyek mengikuti wireframe di `docs/02-ux-flow.md` §4, tanpa pilihan resep selain Timeline (resep lain dinonaktifkan dengan label "Segera").

- [ ] **Step 1: Write the failing tests**
  - `RangePresetsTest`: `TODAY` pada `2026-12-01T15:00+07:00` → `[2026-11-30T17:00Z, 2026-12-01T17:00Z)`; `LAST_7_DAYS` → mulai `2026-11-25T00:00+07:00`.
  - `TimelineUiTest.sessionCrossingMidnightBelongsToStartDay`, `TimelineUiTest.burstCollapsedToOneThumb`, `TimelineUiTest.titleFormatsLocalTime` (`"07.10–08.45 · 32 item"`).
  - `CreateToTimelineTest` (instrumented, `FakeMediaSource` lewat Hilt test module): pilih "Hari ini" → "Mulai susun" → timeline menampilkan header hari dan ≥ 1 kartu sesi.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement** screens and ViewModels (`StateFlow<UiState>`). The live item count on Create Project calls `MediaSource.query` (debounced 300 ms). Thumbnails load via Coil from `content://` URIs.
- [ ] **Step 4: Run** `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest` → PASS.
- [ ] **Step 5: Commit** `git commit -m "feat(ui): projects, create-project range picker and day/session timeline"`

---

### Task 8: Izin & onboarding minimal

**Files:**
- Create: `app/src/main/kotlin/id/pedede/ui/onboarding/{OnboardingScreen,PermissionState}.kt`
- Modify: `app/src/main/AndroidManifest.xml` (izin), `.../nav/PedeNavHost.kt` (start destination berdasarkan izin)
- Test: `app/src/test/kotlin/id/pedede/ui/onboarding/PermissionStateTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  enum class MediaAccess { FULL, PARTIAL, NONE }
  object PermissionState {
      fun mediaPermissionsFor(sdk: Int): List<String>   // 33+: READ_MEDIA_IMAGES, READ_MEDIA_VIDEO (+ READ_MEDIA_VISUAL_USER_SELECTED di 34+); 29–32: READ_EXTERNAL_STORAGE
      fun evaluate(sdk: Int, granted: Set<String>): MediaAccess
  }
  ```
- Manifest: `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_VISUAL_USER_SELECTED`, `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`), `ACCESS_MEDIA_LOCATION`, `POST_NOTIFICATIONS`. Jangan tambahkan `MANAGE_EXTERNAL_STORAGE` atau `INTERNET` di M1.
- `PARTIAL` → aplikasi tetap bisa dipakai, dengan banner "Akses terbatas: hanya foto yang Anda pilih" dan tombol "Pilih lagi".

- [ ] **Step 1: Write the failing tests:** `fullAccessOn34` (images + video granted → FULL); `partialAccessIsUsable` (hanya `READ_MEDIA_VISUAL_USER_SELECTED` di sdk 34 → PARTIAL); `legacyOn30` (`READ_EXTERNAL_STORAGE` → FULL); `noneWhenNothingGranted`; `permissionsListPerSdk` (29, 33, 34).
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*PermissionStateTest*'` → FAIL.
- [ ] **Step 3: Implement** `PermissionState` and the 3-card onboarding with `rememberLauncherForActivityResult(RequestMultiplePermissions)`.
- [ ] **Step 4: Run** → PASS. Lalu cek manual di emulator API 34: berikan akses parsial → buat proyek → timeline hanya berisi foto terpilih, banner tampil.
- [ ] **Step 5: Commit** `git commit -m "feat: media permission onboarding with partial-access support"`

---

## Selesai M1 bila
- `./gradlew test lint assembleDebug` hijau di CI.
- Di HP fisik dengan ±1.000 media pada rentang pilihan, timeline tampil dalam < 10 detik pada run kedua (setelah dHash ter-cache). Catat angka run pertama.
- Rencana M2 (pemahaman isi) ditulis setelah hasil M0 memutuskan dimensi embedding dan parameter clustering.
