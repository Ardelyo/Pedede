package id.pedede.core.media

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaType
import id.pedede.core.model.RawMedia
import id.pedede.core.model.TimeRange
import id.pedede.core.organize.DHash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Gallery query, so the use case can be tested without MediaStore. */
interface MediaSource {
    suspend fun query(range: TimeRange, bufferMs: Long = 12 * 3_600_000L): List<RawMedia>
}

/** Perceptual hash of a gallery item's thumbnail; null when it cannot be decoded. */
interface ThumbHashSource {
    suspend fun dHash(uri: String): Long?
}

data class ExifData(val dateTimeOriginal: String?, val offset: String?, val geo: GeoPoint?, val model: String?)
data class VideoData(val creationUtcMs: Long?, val geo: GeoPoint?, val durationMs: Long?)

interface MetadataReader {
    fun exif(uri: Uri): ExifData?
    fun video(uri: Uri): VideoData?
}

class MediaScanner(private val resolver: ContentResolver, private val reader: MetadataReader) : MediaSource {

    override suspend fun query(range: TimeRange, bufferMs: Long): List<RawMedia> = withContext(Dispatchers.IO) {
        val (sel, args) = selection(range, bufferMs)
        resolver.query(MediaStore.Files.getContentUri("external"), PROJECTION, sel, args, null)
            ?.use { readAll(it, reader) } ?: emptyList()
    }

    companion object {
        val PROJECTION = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )

        /** Images and videos whose DATE_TAKEN (ms) or DATE_ADDED (s) falls in the range ± buffer. */
        fun selection(range: TimeRange, bufferMs: Long): Pair<String, Array<String>> {
            val lo = range.startUtcMs - bufferMs
            val hi = range.endUtcMs + bufferMs
            val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}," +
                "${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}) AND " +
                "((${MediaStore.MediaColumns.DATE_TAKEN} BETWEEN ? AND ?) OR (${MediaStore.MediaColumns.DATE_ADDED} BETWEEN ? AND ?))"
            return sel to arrayOf("$lo", "$hi", "${lo / 1000}", "${hi / 1000}")
        }

        fun readAll(c: Cursor, reader: MetadataReader): List<RawMedia> {
            val out = ArrayList<RawMedia>(c.count)
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val iMod = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val isVideo = c.getInt(iType) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = ContentUris.withAppendedId(base, id)
                val exif = if (isVideo) null else runCatching { reader.exif(uri) }.getOrNull()
                val video = if (isVideo) runCatching { reader.video(uri) }.getOrNull() else null
                out += RawMedia(
                    id = id,
                    uri = uri.toString(),
                    type = if (isVideo) MediaType.VIDEO else MediaType.IMAGE,
                    displayName = c.getString(iName) ?: "",
                    bucket = c.getString(iBucket) ?: "",
                    sizeBytes = c.getLong(iSize),
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    durationMs = if (c.isNull(iDur)) video?.durationMs else c.getLong(iDur),
                    exifDateTimeOriginal = exif?.dateTimeOriginal,
                    exifOffsetTimeOriginal = exif?.offset,
                    videoCreationTimeUtcMs = video?.creationUtcMs,
                    mediaStoreDateTakenMs = if (c.isNull(iTaken)) null else c.getLong(iTaken).takeIf { it > 0 },
                    dateAddedSec = c.getLong(iAdded),
                    dateModifiedSec = c.getLong(iMod),
                    geo = exif?.geo ?: video?.geo,
                    cameraModel = exif?.model,
                )
            }
            return out
        }
    }
}

object VideoMeta {
    private val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val iso6709 = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

    /** MediaMetadataRetriever METADATA_KEY_DATE, e.g. "20261201T073000.000Z" (UTC). Pre-2000 dates are bogus. */
    fun parseDate(s: String?): Long? {
        if (s == null || s.length < 15) return null
        val dt = runCatching { LocalDateTime.parse(s.substring(0, 15), fmt) }.getOrNull() ?: return null
        if (dt.year < 2000) return null
        return dt.toInstant(ZoneOffset.UTC).toEpochMilli()
    }

    fun parseLocation(s: String?): GeoPoint? {
        val m = s?.let { iso6709.find(it) } ?: return null
        val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
        return if (lat == 0.0 && lon == 0.0) null else GeoPoint(lat, lon)
    }
}

class AndroidMetadataReader(
    private val resolver: ContentResolver,
    private val canReadLocation: () -> Boolean,
) : MetadataReader {
    override fun exif(uri: Uri): ExifData? {
        val src = if (canReadLocation()) runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri) else uri
        return resolver.openInputStream(src)?.use { stream ->
            val e = ExifInterface(stream)
            ExifData(
                dateTimeOriginal = e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME),
                offset = e.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_OFFSET_TIME),
                geo = e.latLong?.let { GeoPoint(it[0], it[1]) }?.takeIf { it.lat != 0.0 || it.lon != 0.0 },
                model = e.getAttribute(ExifInterface.TAG_MODEL)?.trim(),
            )
        }
    }

    override fun video(uri: Uri): VideoData? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(resolverContext(uri))
            VideoData(
                creationUtcMs = VideoMeta.parseDate(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)),
                geo = VideoMeta.parseLocation(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)),
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
            )
        } catch (_: Exception) {
            null
        } finally {
            r.release()
        }
    }

    private fun resolverContext(uri: Uri) = resolver.openFileDescriptor(uri, "r")!!.fileDescriptor
}

/** ARGB pixels (9×8) to luminance 0..255. */
fun grayFromArgb(px: IntArray): IntArray = IntArray(px.size) {
    val c = px[it]
    val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
    (0.299 * r + 0.587 * g + 0.114 * b + 0.5).toInt().coerceIn(0, 255)
}

fun Bitmap.toGray9x8(): IntArray {
    val small = Bitmap.createScaledBitmap(this, 9, 8, true)
    val px = IntArray(72)
    small.getPixels(px, 0, 9, 0, 0, 9, 8)
    return grayFromArgb(px)
}

class ThumbHasher(private val resolver: ContentResolver) : ThumbHashSource {
    override suspend fun dHash(uri: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = resolver.loadThumbnail(Uri.parse(uri), Size(256, 256), null)
            DHash.fromGray9x8(bmp.toGray9x8()).also { bmp.recycle() }
        }.getOrNull()
    }
}
