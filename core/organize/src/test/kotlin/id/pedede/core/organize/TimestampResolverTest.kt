package id.pedede.core.organize

import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class TimestampResolverTest {
    private val r = TimestampResolver(ZoneId.of("Asia/Jakarta"))

    @Test fun exifWithOffset() = assertEquals(
        ResolvedTime(utc("2026-12-01T07:30:00Z"), 420, TimeSource.EXIF_OFFSET),
        r.resolve(raw(exif = "2026:12:01 14:30:00", offset = "+07:00")),
    )

    @Test fun exifLocalUsesDeviceZone() {
        val res = r.resolve(raw(exif = "2026:12:01 14:30:00"))
        assertEquals(utc("2026-12-01T07:30:00Z"), res.utcMs)
        assertEquals(TimeSource.EXIF_LOCAL, res.source)
    }

    @Test fun videoUtcAndPhotoLocalAlign() {
        val photo = r.resolve(raw(exif = "2026:12:01 14:30:00"))
        val video = r.resolve(raw(name = "v.mp4", type = MediaType.VIDEO, videoUtc = utc("2026-12-01T07:30:00Z")))
        assertEquals(photo.utcMs, video.utcMs)
        assertEquals(TimeSource.VIDEO_UTC, video.source)
    }

    @Test fun pixelFilenameIsUtc() = assertEquals(
        ResolvedTime(utc("2026-12-01T07:30:00.123Z"), 0, TimeSource.FILENAME_UTC),
        r.resolve(raw(name = "PXL_20261201_073000123.jpg")),
    )

    @Test fun androidCameraFilenameIsLocal() {
        val res = r.resolve(raw(name = "VID_20261201_143000.mp4", type = MediaType.VIDEO))
        assertEquals(utc("2026-12-01T07:30:00Z"), res.utcMs)
        assertEquals(TimeSource.FILENAME_LOCAL, res.source)
    }

    @Test fun whatsappFilenameUsesDateFromNameAndTimeFromAdded() {
        val res = r.resolve(raw(name = "IMG-20261201-WA0001.jpg", addedSec = utc("2026-12-03T02:00:00Z") / 1000))
        assertEquals(utc("2026-12-01T02:00:00Z"), res.utcMs) // date from name, 09.00 WIB from DATE_ADDED
        assertEquals(TimeSource.FILENAME_DATE_ONLY, res.source)
    }

    @Test fun screenshotFilenameIsLocal() =
        assertEquals(utc("2026-12-01T07:30:00Z"), r.resolve(raw(name = "Screenshot_20261201-143000.png")).utcMs)

    @Test fun corruptExifFallsThrough() = assertEquals(
        TimeSource.FILENAME_LOCAL,
        r.resolve(raw(exif = "0000:00:00 00:00:00", name = "IMG_20261201_143000.jpg")).source,
    )

    @Test fun mediaStoreBeforeModified() {
        val res = r.resolve(raw(name = "x.jpg", takenMs = 1_700_000_000_000, modifiedSec = 1))
        assertEquals(1_700_000_000_000, res.utcMs)
        assertEquals(TimeSource.MEDIASTORE, res.source)
    }

    @Test fun lastResortIsModified() {
        val res = r.resolve(raw(name = "x.jpg", modifiedSec = 1_700_000_000))
        assertEquals(1_700_000_000_000, res.utcMs)
        assertEquals(TimeSource.MODIFIED, res.source)
    }
}

class OriginClassifierTest {
    @Test fun classifies() {
        assertEquals(Origin.WHATSAPP, OriginClassifier.classify("IMG-20261201-WA0001.jpg", "Pictures"))
        assertEquals(Origin.WHATSAPP, OriginClassifier.classify("a.jpg", "WhatsApp Images"))
        assertEquals(Origin.SCREENSHOT, OriginClassifier.classify("Screenshot_20261201-143000.png", "Pictures"))
        assertEquals(Origin.SCREENSHOT, OriginClassifier.classify("a.jpg", "Screenshots"))
        assertEquals(Origin.CAMERA, OriginClassifier.classify("a.jpg", "Camera"))
        assertEquals(Origin.CAMERA, OriginClassifier.classify("PXL_20261201_073000123.jpg", "x"))
        assertEquals(Origin.DOWNLOAD, OriginClassifier.classify("a.jpg", "Download"))
        assertEquals(Origin.OTHER, OriginClassifier.classify("a.jpg", "misc"))
    }
}
