package id.pedede.core.organize

import id.pedede.core.model.Origin
import id.pedede.core.model.RawMedia
import id.pedede.core.model.TimeSource
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class ResolvedTime(val utcMs: Long, val tzOffsetMin: Int?, val source: TimeSource)

/** Capture-time resolution; priority order from docs/04-ai-agentic.md §3.1. */
class TimestampResolver(private val deviceZone: ZoneId) {
    private val exifFmt = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    private val nameFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    private val dayFmt = DateTimeFormatter.ofPattern("yyyyMMdd")

    fun resolve(raw: RawMedia): ResolvedTime {
        parseExif(raw.exifDateTimeOriginal)?.let { local ->
            parseOffset(raw.exifOffsetTimeOriginal)?.let { off ->
                val ms = local.toInstant(ZoneOffset.ofTotalSeconds(off * 60)).toEpochMilli()
                return ResolvedTime(ms, off, TimeSource.EXIF_OFFSET)
            }
            val zdt = local.atZone(deviceZone)
            return ResolvedTime(zdt.toInstant().toEpochMilli(), zdt.offset.totalSeconds / 60, TimeSource.EXIF_LOCAL)
        }
        raw.videoCreationTimeUtcMs?.takeIf { it > 0 }?.let { return ResolvedTime(it, null, TimeSource.VIDEO_UTC) }

        val name = raw.displayName
        PIXEL.find(name)?.let { m ->
            parseName(m.groupValues[1] + m.groupValues[2])?.let { local ->
                val ms = local.toInstant(ZoneOffset.UTC).toEpochMilli() + (m.groupValues[3].toLongOrNull() ?: 0)
                return ResolvedTime(ms, 0, TimeSource.FILENAME_UTC)
            }
        }
        for (pat in LOCAL_PATTERNS) {
            val m = pat.find(name) ?: continue
            val local = parseName(m.groupValues[1] + m.groupValues[2]) ?: break
            val zdt = local.atZone(deviceZone)
            return ResolvedTime(zdt.toInstant().toEpochMilli(), zdt.offset.totalSeconds / 60, TimeSource.FILENAME_LOCAL)
        }
        WHATSAPP.find(name)?.let { m ->
            runCatching { LocalDate.parse(m.groupValues[1], dayFmt) }.getOrNull()?.let { day ->
                val tod = if (raw.dateAddedSec > 0) Instant.ofEpochSecond(raw.dateAddedSec).atZone(deviceZone).toLocalTime()
                else LocalTime.NOON
                val zdt = day.atTime(tod).atZone(deviceZone)
                return ResolvedTime(zdt.toInstant().toEpochMilli(), zdt.offset.totalSeconds / 60, TimeSource.FILENAME_DATE_ONLY)
            }
        }
        raw.mediaStoreDateTakenMs?.takeIf { it > 0 }?.let { return ResolvedTime(it, null, TimeSource.MEDIASTORE) }
        return ResolvedTime(raw.dateModifiedSec * 1000, null, TimeSource.MODIFIED)
    }

    private fun parseExif(s: String?): LocalDateTime? {
        if (s.isNullOrBlank() || s.length < 19) return null
        return runCatching { LocalDateTime.parse(s.trim().substring(0, 19), exifFmt) }.getOrNull()
    }

    private fun parseName(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s, nameFmt) }.getOrNull()

    private fun parseOffset(s: String?): Int? {
        val m = s?.let { OFFSET.matchEntire(it.trim()) } ?: return null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        return sign * (m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt())
    }

    companion object {
        private val OFFSET = Regex("""([+-])(\d{2}):?(\d{2})""")
        internal val PIXEL = Regex("""^PXL_(\d{8})_(\d{6})(\d{3})?""")
        internal val LOCAL_PATTERNS = listOf(
            Regex("""^(?:IMG|VID)_(\d{8})_(\d{6})"""),
            Regex("""^Screenshot_(\d{8})-(\d{6})"""),
        )
        internal val WHATSAPP = Regex("""^(?:IMG|VID|AUD|PTT)-(\d{8})-WA\d+""", RegexOption.IGNORE_CASE)
    }
}

object OriginClassifier {
    fun classify(displayName: String, bucket: String): Origin {
        val b = bucket.lowercase()
        return when {
            TimestampResolver.WHATSAPP.containsMatchIn(displayName) || "whatsapp" in b -> Origin.WHATSAPP
            displayName.lowercase().startsWith("screenshot") || "screenshot" in b -> Origin.SCREENSHOT
            b == "camera" || b == "dcim" || TimestampResolver.PIXEL.containsMatchIn(displayName) ||
                TimestampResolver.LOCAL_PATTERNS[0].containsMatchIn(displayName) -> Origin.CAMERA
            "download" in b -> Origin.DOWNLOAD
            else -> Origin.OTHER
        }
    }
}
