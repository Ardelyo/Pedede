package id.pedede.core.media

import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaType
import id.pedede.core.model.TimeRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaScannerTest {
    private val fakeReader = object : MetadataReader {
        override fun exif(uri: Uri) = ExifData("2026:12:01 14:30:00", "+07:00", GeoPoint(-6.2, 106.8), "Pixel 11")
        override fun video(uri: Uri) = VideoData(1_796_110_200_000, null, 6000)
    }

    private fun cursor() = MatrixCursor(MediaScanner.PROJECTION).apply {
        addRow(arrayOf<Any?>(42L, "IMG_20261201_143000.jpg", "Camera", 1234L, 4000, 3000, null, 1_796_110_200_000L,
            1_764_574_300L, 1_764_574_400L, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE))
        addRow(arrayOf<Any?>(43L, "VID_20261201_143500.mp4", "Camera", 99L, 1920, 1080, 6000L, null,
            1_764_574_500L, 1_764_574_600L, MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO))
    }

    @Test fun mapsCursorColumnsToRawMedia() {
        val rows = MediaScanner.readAll(cursor(), fakeReader)
        val img = rows[0]
        assertEquals(42L, img.id)
        assertEquals(MediaType.IMAGE, img.type)
        assertEquals("Camera", img.bucket)
        assertEquals("IMG_20261201_143000.jpg", img.displayName)
        assertEquals(4000 to 3000, img.width to img.height)
        assertEquals(1_796_110_200_000L, img.mediaStoreDateTakenMs)
        assertEquals("2026:12:01 14:30:00" to "+07:00", img.exifDateTimeOriginal to img.exifOffsetTimeOriginal)
        assertEquals(GeoPoint(-6.2, 106.8), img.geo)
        assertEquals("Pixel 11", img.cameraModel)
        assertEquals("content://media/external/images/media/42", img.uri)
        val vid = rows[1]
        assertEquals(MediaType.VIDEO, vid.type)
        assertEquals(1_796_110_200_000L, vid.videoCreationTimeUtcMs)
        assertEquals(6000L, vid.durationMs)
        assertEquals(null, vid.mediaStoreDateTakenMs)
        assertEquals("content://media/external/video/media/43", vid.uri)
    }

    @Test fun queryIncludesTwelveHourBuffer() {
        val (sel, args) = MediaScanner.selection(TimeRange(100_000_000L, 200_000_000L), 12 * 3_600_000L)
        val lo = 100_000_000L - 43_200_000L; val hi = 200_000_000L + 43_200_000L
        assertEquals(true, sel.contains("datetaken"))
        assertArrayEquals(arrayOf("$lo", "$hi", "${lo / 1000}", "${hi / 1000}"), args)
    }

    @Test fun parsesRetrieverDateAndIso6709() {
        assertEquals(1_796_110_200_000L, VideoMeta.parseDate("20261201T073000.000Z"))
        assertEquals(null, VideoMeta.parseDate("19040101T000000.000Z"))
        assertEquals(GeoPoint(-6.2, 106.8166), VideoMeta.parseLocation("-06.2000+106.8166/"))
    }

    @Test fun grayFromArgbUsesLuminance() {
        val px = IntArray(72) { 0xFFFFFFFF.toInt() }.also { it[0] = 0xFF000000.toInt() }
        val g = grayFromArgb(px)
        assertEquals(0, g[0]); assertEquals(255, g[1])
    }
}
