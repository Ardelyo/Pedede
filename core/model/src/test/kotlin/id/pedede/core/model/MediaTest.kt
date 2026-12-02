package id.pedede.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTest {
    @Test fun rangeIsHalfOpen() {
        val r = TimeRange(1_000, 2_000)
        assertTrue(r.contains(1_000)); assertTrue(r.contains(1_999)); assertFalse(r.contains(2_000))
    }

    @Test fun weakSources() {
        assertTrue(TimeSource.MODIFIED.isWeak); assertTrue(TimeSource.FILENAME_DATE_ONLY.isWeak)
        assertTrue(TimeSource.MEDIASTORE.isWeak)
        assertFalse(TimeSource.EXIF_OFFSET.isWeak); assertFalse(TimeSource.VIDEO_UTC.isWeak)
    }
}
