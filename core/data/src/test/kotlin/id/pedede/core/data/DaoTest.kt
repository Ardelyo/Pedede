package id.pedede.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DaoTest {
    private lateinit var db: PedeDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PedeDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun media(id: Long, t: Long, geo: GeoPoint? = null) = MediaItem(
        id, "content://media/$id", MediaType.IMAGE, Origin.CAMERA, t, 420, TimeSource.EXIF_OFFSET, null, geo,
        "Pixel", "Camera", 10, 0x5L, null,
    ).toEntity(dateModifiedSec = 99)

    @Test fun inRangeIsHalfOpenAndSorted() = runTest {
        db.mediaDao().upsert(listOf(media(3, 3000), media(2, 2000), media(1, 1000)))
        assertEquals(listOf(1L, 2L), db.mediaDao().inRange(1000, 3000).map { it.id })
    }

    @Test fun upsertReplacesOnSameId() = runTest {
        db.mediaDao().upsert(listOf(media(1, 1000)))
        db.mediaDao().upsert(listOf(media(1, 5000)))
        assertEquals(listOf(5000L), db.mediaDao().byIds(listOf(1)).map { it.takenAtUtcMs })
    }

    @Test fun entityRoundTripPreservesTimeSourceAndGeo() = runTest {
        db.mediaDao().upsert(listOf(media(7, 1000, GeoPoint(-6.2, 106.8))))
        val back = db.mediaDao().byIds(listOf(7)).single().toDomain()
        assertEquals(TimeSource.EXIF_OFFSET, back.timeSource)
        assertEquals(GeoPoint(-6.2, 106.8), back.geo)
        assertEquals(0x5L, back.dHash)
        assertNull(back.burstGroupId)
    }

    @Test fun replaceForProjectDeletesOldSessions() = runTest {
        val pid = db.projectDao().insert(ProjectEntity(name = "P", rangeStartUtc = 0, rangeEndUtc = 1, createdAt = 1))
        db.sessionDao().replaceForProject(pid, listOf(SessionEntity(projectId = pid, startUtc = 0, endUtc = 1, lat = null, lon = null, itemIdsCsv = "1,2")))
        db.sessionDao().replaceForProject(pid, listOf(SessionEntity(projectId = pid, startUtc = 5, endUtc = 6, lat = null, lon = null, itemIdsCsv = "3")))
        val s = db.sessionDao().observe(pid).first()
        assertEquals(listOf(listOf(3L)), s.map { it.itemIds() })
    }

    @Test fun projectStatusAndCountsUpdate() = runTest {
        val pid = db.projectDao().insert(ProjectEntity(name = "P", rangeStartUtc = 0, rangeEndUtc = 1, createdAt = 1))
        db.projectDao().finish(pid, ProjectStatus.READY, itemCount = 12, sessionCount = 3, error = null)
        val p = db.projectDao().get(pid)!!
        assertEquals(ProjectStatus.READY to 12, p.status to p.itemCount)
        assertEquals(1, db.projectDao().observeAll().first().size)
    }
}
