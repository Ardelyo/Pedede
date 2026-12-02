package id.pedede.core.organize

import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaItem
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class SessionConfig(val gapMinutes: Int = 45, val geoJumpMeters: Double = 2000.0, val geoJumpMinGapMinutes: Int = 10)

data class SessionDraft(val startUtcMs: Long, val endUtcMs: Long, val itemIds: List<Long>, val centroid: GeoPoint?)

fun haversineMeters(a: GeoPoint, b: GeoPoint): Double {
    val r = 6_371_008.8
    val la1 = Math.toRadians(a.lat); val la2 = Math.toRadians(b.lat)
    val dLa = la2 - la1; val dLo = Math.toRadians(b.lon - a.lon)
    val h = sin(dLa / 2) * sin(dLa / 2) + cos(la1) * cos(la2) * sin(dLo / 2) * sin(dLo / 2)
    return 2 * r * asin(sqrt(h))
}

/** Time/location sessions (docs/04 §3.2). A gap equal to the threshold does not split. */
object Sessionizer {
    private const val MIN_MS = 60_000L

    fun split(items: List<MediaItem>, config: SessionConfig = SessionConfig()): List<SessionDraft> {
        val groups = mutableListOf<MutableList<MediaItem>>()
        var lastGeo: GeoPoint? = null
        for (it in items.sortedWith(compareBy({ it.takenAtUtcMs }, { it.id }))) {
            val prev = groups.lastOrNull()?.last()
            var new = prev == null
            if (prev != null) {
                val gap = it.takenAtUtcMs - prev.takenAtUtcMs
                new = gap > config.gapMinutes * MIN_MS
                val g = it.geo; val lg = lastGeo
                if (!new && g != null && lg != null && gap > config.geoJumpMinGapMinutes * MIN_MS &&
                    haversineMeters(g, lg) > config.geoJumpMeters
                ) new = true
            }
            if (new) { groups.add(mutableListOf()); lastGeo = null }
            groups.last().add(it)
            it.geo?.let { g -> lastGeo = g }
        }
        return groups.map { g ->
            val pts = g.mapNotNull { it.geo }
            val c = if (pts.isEmpty()) null else GeoPoint(pts.sumOf { it.lat } / pts.size, pts.sumOf { it.lon } / pts.size)
            SessionDraft(g.first().takenAtUtcMs, g.last().takenAtUtcMs, g.map { it.id }, c)
        }
    }
}
