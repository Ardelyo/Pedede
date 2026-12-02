package id.pedede.core.organize

import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionizerTest {
    private fun ids(s: List<SessionDraft>) = s.map { it.itemIds }

    @Test fun emptyInputGivesNoSessions() = assertEquals(emptyList<SessionDraft>(), Sessionizer.split(emptyList()))

    @Test fun gapOver45MinutesSplits() = assertEquals(
        listOf(listOf(1L, 2L), listOf(3L)),
        ids(Sessionizer.split(listOf(item(1, 0), item(2, 44 * MIN), item(3, (44 + 46) * MIN)))),
    )

    @Test fun exactly45MinutesDoesNotSplit() =
        assertEquals(1, Sessionizer.split(listOf(item(1, 0), item(2, 45 * MIN))).size)

    @Test fun geoJumpWithGapSplits() {
        val a = GeoPoint(-6.2000, 106.8166); val b = GeoPoint(-6.2300, 106.8166)
        assertEquals(2, Sessionizer.split(listOf(item(1, 0, a), item(2, 11 * MIN, b))).size)
    }

    @Test fun geoJumpWithoutEnoughGapDoesNotSplit() = assertEquals(
        1, Sessionizer.split(listOf(item(1, 0, GeoPoint(-6.20, 106.8166)), item(2, 5 * MIN, GeoPoint(-6.23, 106.8166)))).size,
    )

    @Test fun geoJumpComparesWithLastItemThatHasGeo() {
        val a = GeoPoint(-6.20, 106.8166); val b = GeoPoint(-6.23, 106.8166)
        val s = Sessionizer.split(listOf(item(1, 0, a), item(2, 5 * MIN), item(3, 16 * MIN, b)))
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), ids(s))
    }

    @Test fun identicalTimestampsStayInOneSessionStableOrder() = assertEquals(
        listOf(listOf(1L, 2L, 3L)), ids(Sessionizer.split(listOf(item(3, 1000), item(1, 1000), item(2, 1000)))),
    )

    @Test fun boundsAndCentroid() {
        val s = Sessionizer.split(listOf(item(1, 0, GeoPoint(-6.0, 106.0)), item(2, 10 * MIN, GeoPoint(-6.2, 106.2)), item(3, 20 * MIN)))
        assertEquals(0L, s[0].startUtcMs); assertEquals(20 * MIN, s[0].endUtcMs)
        assertEquals(-6.1, s[0].centroid!!.lat, 1e-9); assertEquals(106.1, s[0].centroid!!.lon, 1e-9)
    }

    @Test fun haversineKnownDistance() =
        assertEquals(3335.8, haversineMeters(GeoPoint(-6.20, 106.8166), GeoPoint(-6.23, 106.8166)), 5.0)
}

class DHashAndBurstTest {
    @Test fun gradientHashIsAllOnes() = assertEquals(-1L, DHash.fromGray9x8(IntArray(72) { 255 - (it % 9) * 10 }))

    @Test fun flatHashIsZero() = assertEquals(0L, DHash.fromGray9x8(IntArray(72) { 128 }))

    @Test fun hammingCountsBits() = assertEquals(3, DHash.hamming(0b1011L, 0b0000L))

    @Test fun nearDuplicatesWithinTenSecondsGroup() = assertEquals(
        mapOf(1L to 1L, 2L to 1L, 3L to 1L),
        BurstGrouper.group(listOf(item(1, 0, hash = 0L), item(2, 4_000, hash = 0b111L), item(3, 8_000, hash = 0b1111L))),
    )

    @Test fun similarButFarApartInTimeDoNotGroup() =
        assertTrue(BurstGrouper.group(listOf(item(1, 0, hash = 0L), item(2, 11_000, hash = 0L))).isEmpty())

    @Test fun differentImagesDoNotGroup() =
        assertTrue(BurstGrouper.group(listOf(item(1, 0, hash = 0L), item(2, 1_000, hash = 0b1111111L))).isEmpty())

    @Test fun videosAndMissingHashesAreIgnored() = assertTrue(
        BurstGrouper.group(
            listOf(item(1, 0), item(2, 500), item(3, 600, type = MediaType.VIDEO, hash = 0L), item(4, 700, type = MediaType.VIDEO, hash = 0L)),
        ).isEmpty(),
    )

    @Test fun inputOrderDoesNotMatter() = assertEquals(
        mapOf(1L to 1L, 2L to 1L), BurstGrouper.group(listOf(item(2, 4_000, hash = 0b111L), item(1, 0, hash = 0L))),
    )
}
