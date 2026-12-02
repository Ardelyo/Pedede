package id.pedede.core.model

enum class MediaType { IMAGE, VIDEO }

enum class Origin { CAMERA, WHATSAPP, SCREENSHOT, DOWNLOAD, OTHER }

enum class TimeSource {
    EXIF_OFFSET, EXIF_LOCAL, VIDEO_UTC, FILENAME_LOCAL, FILENAME_UTC, FILENAME_DATE_ONLY, MEDIASTORE, MODIFIED;

    /** Time that is probably right on the day but may be wrong by hours; shown in "Perlu dicek". */
    val isWeak: Boolean get() = this == MEDIASTORE || this == MODIFIED || this == FILENAME_DATE_ONLY
}

data class GeoPoint(val lat: Double, val lon: Double)

/** One gallery row before capture-time resolution (MediaStore + EXIF/video metadata). */
data class RawMedia(
    val id: Long,
    val uri: String,
    val type: MediaType,
    val displayName: String,
    val bucket: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val exifDateTimeOriginal: String?,
    val exifOffsetTimeOriginal: String?,
    val videoCreationTimeUtcMs: Long?,
    val mediaStoreDateTakenMs: Long?,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val geo: GeoPoint?,
    val cameraModel: String?,
)

data class MediaItem(
    val id: Long,
    val uri: String,
    val type: MediaType,
    val origin: Origin,
    val takenAtUtcMs: Long,
    val tzOffsetMin: Int?,
    val timeSource: TimeSource,
    val durationMs: Long?,
    val geo: GeoPoint?,
    val cameraModel: String?,
    val bucket: String,
    val sizeBytes: Long,
    val dHash: Long?,
    val burstGroupId: Long?,
)

/** Half-open interval [startUtcMs, endUtcMs). */
data class TimeRange(val startUtcMs: Long, val endUtcMs: Long) {
    fun contains(t: Long): Boolean = t >= startUtcMs && t < endUtcMs
}
