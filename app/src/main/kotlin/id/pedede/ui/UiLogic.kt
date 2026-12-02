package id.pedede.ui

import android.Manifest
import id.pedede.core.data.SessionEntity
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.TimeRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class RangePreset { TODAY, YESTERDAY, LAST_7_DAYS, CUSTOM }

/** Whole local days. TODAY = [00.00 today, 00.00 tomorrow). LAST_7_DAYS includes today. */
fun RangePreset.toRange(now: ZonedDateTime): TimeRange {
    val today = now.toLocalDate()
    return when (this) {
        RangePreset.TODAY, RangePreset.CUSTOM -> customRange(today, today, now.zone)
        RangePreset.YESTERDAY -> today.minusDays(1).let { customRange(it, it, now.zone) }
        RangePreset.LAST_7_DAYS -> customRange(today.minusDays(6), today, now.zone)
    }
}

/** Inclusive first..last local day. */
fun customRange(first: LocalDate, last: LocalDate, zone: ZoneId) = TimeRange(
    first.atStartOfDay(zone).toInstant().toEpochMilli(),
    last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
)

data class ThumbUi(val itemId: Long, val uri: String, val isVideo: Boolean, val burstSize: Int)

data class SessionUi(
    val sessionId: Long,
    val timeRange: String, // "07.10–08.45"
    val thumbs: List<ThumbUi>,
    val count: Int,
    val weakTimeCount: Int,
    val burstHidden: Int,
)

data class DayGroup(val date: LocalDate, val sessions: List<SessionUi>)

private val HM = DateTimeFormatter.ofPattern("HH.mm")

private fun local(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone)

/** Day headers → session cards. A session crossing midnight stays under its start day; bursts collapse to one thumb. */
fun groupByDay(sessions: List<SessionEntity>, items: Map<Long, MediaItem>, zone: ZoneId): List<DayGroup> {
    val ui = sessions.sortedBy { it.startUtc }.map { s ->
        val members = s.itemIds().mapNotNull { items[it] }.sortedWith(compareBy({ it.takenAtUtcMs }, { it.id }))
        val burstSizes = members.mapNotNull { it.burstGroupId }.groupingBy { it }.eachCount()
        val thumbs = members.filter { it.burstGroupId == null || it.burstGroupId == it.id }.map {
            ThumbUi(it.id, it.uri, it.type == MediaType.VIDEO, it.burstGroupId?.let { g -> burstSizes[g] } ?: 1)
        }
        val start = local(s.startUtc, zone)
        s to SessionUi(
            sessionId = s.id,
            timeRange = "${HM.format(start)}–${HM.format(local(s.endUtc, zone))}",
            thumbs = thumbs,
            count = members.size,
            weakTimeCount = members.count { it.timeSource.isWeak },
            burstHidden = members.size - thumbs.size,
        )
    }
    return ui.groupBy { (s, _) -> local(s.startUtc, zone).toLocalDate() }
        .map { (date, list) -> DayGroup(date, list.map { it.second }) }
}

enum class MediaAccess { FULL, PARTIAL, NONE }

object PermissionState {
    fun mediaPermissionsFor(sdk: Int): List<String> = when {
        sdk >= 34 -> listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        sdk >= 33 -> listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun evaluate(sdk: Int, granted: Set<String>): MediaAccess {
        if (sdk < 33) return if (Manifest.permission.READ_EXTERNAL_STORAGE in granted) MediaAccess.FULL else MediaAccess.NONE
        val img = Manifest.permission.READ_MEDIA_IMAGES in granted
        val vid = Manifest.permission.READ_MEDIA_VIDEO in granted
        return when {
            img && vid -> MediaAccess.FULL
            img || vid || (sdk >= 34 && Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in granted) -> MediaAccess.PARTIAL
            else -> MediaAccess.NONE
        }
    }
}
