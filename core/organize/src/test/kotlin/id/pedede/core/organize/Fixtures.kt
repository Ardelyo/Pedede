package id.pedede.core.organize

import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.RawMedia
import id.pedede.core.model.TimeSource
import java.time.Instant

fun utc(s: String): Long = Instant.parse(s).toEpochMilli()

const val MIN = 60_000L

fun raw(
    name: String = "x.jpg",
    type: MediaType = MediaType.IMAGE,
    exif: String? = null,
    offset: String? = null,
    videoUtc: Long? = null,
    takenMs: Long? = null,
    addedSec: Long = 0,
    modifiedSec: Long = 0,
    bucket: String = "Camera",
) = RawMedia(
    id = 1, uri = "content://media/1", type = type, displayName = name, bucket = bucket, sizeBytes = 1, width = 1,
    height = 1, durationMs = null, exifDateTimeOriginal = exif, exifOffsetTimeOriginal = offset,
    videoCreationTimeUtcMs = videoUtc, mediaStoreDateTakenMs = takenMs, dateAddedSec = addedSec,
    dateModifiedSec = modifiedSec, geo = null, cameraModel = null,
)

fun item(id: Long, t: Long, geo: GeoPoint? = null, type: MediaType = MediaType.IMAGE, hash: Long? = null) = MediaItem(
    id = id, uri = "content://media/$id", type = type, origin = Origin.CAMERA, takenAtUtcMs = t, tzOffsetMin = 420,
    timeSource = TimeSource.EXIF_OFFSET, durationMs = null, geo = geo, cameraModel = null, bucket = "Camera",
    sizeBytes = 1, dHash = hash, burstGroupId = null,
)
