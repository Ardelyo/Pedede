package id.pedede.ui

import android.Manifest
import id.pedede.core.data.SessionEntity
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeRange
import id.pedede.core.model.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private fun utc(s: String) = Instant.parse(s).toEpochMilli()
private val WIB = ZoneId.of("Asia/Jakarta")

class RangePresetsTest {
    private val now = ZonedDateTime.parse("2026-12-01T15:00+07:00[Asia/Jakarta]")

    @Test fun today() = assertEquals(TimeRange(utc("2026-11-30T17:00:00Z"), utc("2026-12-01T17:00:00Z")), RangePreset.TODAY.toRange(now))
    @Test fun yesterday() = assertEquals(TimeRange(utc("2026-11-29T17:00:00Z"), utc("2026-11-30T17:00:00Z")), RangePreset.YESTERDAY.toRange(now))
    @Test fun last7DaysIncludesToday() = assertEquals(utc("2026-11-24T17:00:00Z"), RangePreset.LAST_7_DAYS.toRange(now).startUtcMs)
    @Test fun customDays() = assertEquals(
        TimeRange(utc("2026-08-16T17:00:00Z"), utc("2026-08-18T17:00:00Z")),
        customRange(LocalDate.of(2026, 8, 17), LocalDate.of(2026, 8, 18), WIB),
    )
}

class TimelineUiTest {
    private fun item(id: Long, t: Long, burst: Long? = null, src: TimeSource = TimeSource.EXIF_OFFSET) = MediaItem(
        id, "content://media/$id", MediaType.IMAGE, Origin.CAMERA, t, 420, src, null, null, null, "Camera", 1, 0, burst)

    private fun session(id: Long, start: Long, end: Long, ids: List<Long>) =
        SessionEntity(id = id, projectId = 1, startUtc = start, endUtc = end, lat = null, lon = null, itemIdsCsv = ids.joinToString(","))

    @Test fun sessionCrossingMidnightBelongsToStartDay() {
        val s = session(1, utc("2026-12-01T16:30:00Z"), utc("2026-12-01T17:30:00Z"), listOf(1, 2)) // 23.30–00.30 WIB
        val items = listOf(item(1, s.startUtc), item(2, s.endUtc)).associateBy { it.id }
        val days = groupByDay(listOf(s), items, WIB)
        assertEquals(listOf(LocalDate.of(2026, 12, 1)), days.map { it.date })
    }

    @Test fun burstCollapsedToOneThumb() {
        val s = session(1, utc("2026-12-01T01:00:00Z"), utc("2026-12-01T01:00:05Z"), listOf(1, 2, 3, 4))
        val items = listOf(item(1, s.startUtc, 1), item(2, s.startUtc + 1000, 1), item(3, s.startUtc + 2000, 1), item(4, s.endUtc)).associateBy { it.id }
        val ui = groupByDay(listOf(s), items, WIB).single().sessions.single()
        assertEquals(listOf("content://media/1", "content://media/4"), ui.thumbs.map { it.uri })
        assertEquals(3, ui.thumbs.first().burstSize)
        assertEquals(4, ui.count)
        assertEquals(2, ui.burstHidden)
    }

    @Test fun timeRangeFormatsLocalTime() {
        val s = session(1, utc("2026-12-01T00:10:00Z"), utc("2026-12-01T01:45:00Z"), listOf(1))
        val ui = groupByDay(listOf(s), mapOf(1L to item(1, s.startUtc)), WIB).single().sessions.single()
        assertEquals("07.10–08.45", ui.timeRange)
    }

    @Test fun weakTimesAreCounted() {
        val s = session(1, 0, 1, listOf(1, 2))
        val items = mapOf(1L to item(1, 0, src = TimeSource.MODIFIED), 2L to item(2, 1))
        assertEquals(1, groupByDay(listOf(s), items, WIB).single().sessions.single().weakTimeCount)
    }

    @Test fun missingItemsAreSkipped() {
        val s = session(1, 0, 1, listOf(1, 99))
        assertEquals(1, groupByDay(listOf(s), mapOf(1L to item(1, 0)), WIB).single().sessions.single().count)
    }
}

class PermissionStateTest {
    private val img = Manifest.permission.READ_MEDIA_IMAGES
    private val vid = Manifest.permission.READ_MEDIA_VIDEO
    private val sel = Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    private val legacy = Manifest.permission.READ_EXTERNAL_STORAGE

    @Test fun fullAccessOn34() = assertEquals(MediaAccess.FULL, PermissionState.evaluate(34, setOf(img, vid, sel)))
    @Test fun partialAccessIsUsable() = assertEquals(MediaAccess.PARTIAL, PermissionState.evaluate(34, setOf(sel)))
    @Test fun imagesOnlyIsPartial() = assertEquals(MediaAccess.PARTIAL, PermissionState.evaluate(33, setOf(img)))
    @Test fun legacyOn30() = assertEquals(MediaAccess.FULL, PermissionState.evaluate(30, setOf(legacy)))
    @Test fun noneWhenNothingGranted() = assertEquals(MediaAccess.NONE, PermissionState.evaluate(34, emptySet()))
    @Test fun permissionsListPerSdk() {
        assertEquals(listOf(legacy), PermissionState.mediaPermissionsFor(29))
        assertEquals(listOf(img, vid), PermissionState.mediaPermissionsFor(33))
        assertEquals(listOf(img, vid, sel), PermissionState.mediaPermissionsFor(34))
    }
}
