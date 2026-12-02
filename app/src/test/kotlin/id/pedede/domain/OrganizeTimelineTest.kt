package id.pedede.domain

import id.pedede.core.data.MediaDao
import id.pedede.core.data.MediaEntity
import id.pedede.core.data.ProjectDao
import id.pedede.core.data.ProjectEntity
import id.pedede.core.data.ProjectStatus
import id.pedede.core.data.SessionDao
import id.pedede.core.data.SessionEntity
import id.pedede.core.media.MediaSource
import id.pedede.core.media.ThumbHashSource
import id.pedede.core.model.MediaType
import id.pedede.core.model.RawMedia
import id.pedede.core.model.TimeRange
import id.pedede.core.organize.TimestampResolver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

private fun utc(s: String) = Instant.parse(s).toEpochMilli()

class FakeMediaSource(var rows: List<RawMedia>) : MediaSource {
    var lastRange: TimeRange? = null
    var fail = false
    override suspend fun query(range: TimeRange, bufferMs: Long): List<RawMedia> {
        if (fail) error("boom")
        lastRange = range; return rows
    }
}

class FakeHasher : ThumbHashSource {
    var calls = 0
    override suspend fun dHash(uri: String): Long? { calls++; return 0L }
}

class FakeMediaDao : MediaDao {
    val rows = linkedMapOf<Long, MediaEntity>()
    override suspend fun upsert(items: List<MediaEntity>) { items.forEach { rows[it.id] = it } }
    override suspend fun inRange(start: Long, end: Long) = rows.values.filter { it.takenAtUtcMs in start until end }
    override suspend fun byIds(ids: List<Long>) = ids.mapNotNull { rows[it] }
}

class FakeProjectDao(p: ProjectEntity) : ProjectDao {
    val state = MutableStateFlow(p)
    override suspend fun insert(p: ProjectEntity) = p.id.also { state.value = p }
    override fun observeAll(): Flow<List<ProjectEntity>> = state.map { listOf(it) }
    override suspend fun get(id: Long) = state.value
    override fun observe(id: Long): Flow<ProjectEntity?> = state
    override suspend fun setStatus(id: Long, status: ProjectStatus) { state.value = state.value.copy(status = status) }
    override suspend fun finish(id: Long, status: ProjectStatus, itemCount: Int, sessionCount: Int, error: String?) {
        state.value = state.value.copy(status = status, itemCount = itemCount, sessionCount = sessionCount, errorMessage = error)
    }
    override suspend fun delete(id: Long) {}
}

class FakeSessionDao : SessionDao {
    val state = MutableStateFlow<List<SessionEntity>>(emptyList())
    override suspend fun deleteForProject(projectId: Long) { state.value = emptyList() }
    override suspend fun insertAll(sessions: List<SessionEntity>) { state.value = state.value + sessions }
    override fun observe(projectId: Long): Flow<List<SessionEntity>> = state
}

class OrganizeTimelineTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    // project: 1 Dec 2026 00:00 - 2 Dec 00:00 WIB
    private val project = ProjectEntity(id = 1, name = "Hari ini", rangeStartUtc = utc("2026-11-30T17:00:00Z"),
        rangeEndUtc = utc("2026-12-01T17:00:00Z"), createdAt = 0)

    private fun raw(id: Long, name: String, exif: String? = null, offset: String? = "+07:00", takenMs: Long? = null,
                    bucket: String = "Camera", modified: Long = 1, type: MediaType = MediaType.IMAGE) = RawMedia(
        id, "content://media/$id", type, name, bucket, 1, 1, 1, null, exif, offset, null, takenMs, 0, modified, null, null)

    private fun build(rows: List<RawMedia>, p: ProjectEntity = project): Triple<OrganizeTimeline, FakeHasher, Pair<FakeProjectDao, FakeSessionDao>> {
        val hasher = FakeHasher(); val pd = FakeProjectDao(p); val sd = FakeSessionDao()
        val uc = OrganizeTimeline(FakeMediaSource(rows), hasher, TimestampResolver(zone), FakeMediaDao(), sd, pd)
        return Triple(uc, hasher, pd to sd)
    }

    @Test fun filtersByResolvedTimeNotMediaStoreTime() = runTest {
        val a = raw(1, "a.jpg", exif = "2026:11:30 23:30:00", takenMs = utc("2026-11-30T17:10:00Z")) // MediaStore says 1 Dec 00.10
        val b = raw(2, "b.jpg", exif = "2026:12:01 08:00:00")
        val (uc, _, _) = build(listOf(a, b))
        assertEquals(listOf(2L), uc(1).items.map { it.id })
    }

    @Test fun respectsOriginFilters() = runTest {
        val wa = raw(3, "IMG-20261201-WA0001.jpg", bucket = "WhatsApp Images", exif = "2026:12:01 09:00:00")
        val cam = raw(4, "IMG_20261201_090000.jpg", exif = "2026:12:01 09:00:00")
        val (uc, _, _) = build(listOf(wa, cam))
        assertEquals(listOf(4L), uc(1).items.map { it.id })
        val (uc2, _, _) = build(listOf(wa, cam), project.copy(includeWhatsapp = true))
        assertEquals(setOf(3L, 4L), uc2(1).items.map { it.id }.toSet())
    }

    @Test fun groupsIntoSessionsAndPersists() = runTest {
        val rows = listOf(raw(1, "1.jpg", exif = "2026:12:01 08:00:00"), raw(2, "2.jpg", exif = "2026:12:01 08:10:00"),
            raw(3, "3.jpg", exif = "2026:12:01 13:00:00"))
        val (uc, _, daos) = build(rows)
        val res = uc(1)
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), res.sessions.map { it.itemIds })
        assertEquals(listOf("1,2", "3"), daos.second.state.value.map { it.itemIdsCsv })
        assertEquals(ProjectStatus.READY, daos.first.state.value.status)
        assertEquals(3, daos.first.state.value.itemCount)
    }

    @Test fun hashesOnlyChangedItems() = runTest {
        val rows = listOf(raw(1, "1.jpg", exif = "2026:12:01 08:00:00"), raw(2, "v.mp4", exif = null, takenMs = utc("2026-12-01T02:00:00Z"), type = MediaType.VIDEO))
        val hasher = FakeHasher(); val dao = FakeMediaDao()
        val uc = OrganizeTimeline(FakeMediaSource(rows), hasher, TimestampResolver(zone), dao, FakeSessionDao(), FakeProjectDao(project))
        uc(1)
        assertEquals(1, hasher.calls) // videos are not hashed
        uc(1)
        assertEquals(1, hasher.calls)
    }

    @Test fun countsWeakTimes() = runTest {
        val rows = listOf(raw(1, "x.jpg", exif = null, takenMs = utc("2026-12-01T02:00:00Z")))
        val (uc, _, _) = build(rows)
        assertEquals(1, uc(1).weakTimeCount)
    }

    @Test fun marksProjectFailedOnError() = runTest {
        val src = FakeMediaSource(emptyList()).apply { fail = true }
        val pd = FakeProjectDao(project)
        val uc = OrganizeTimeline(src, FakeHasher(), TimestampResolver(zone), FakeMediaDao(), FakeSessionDao(), pd)
        val r = runCatching { uc(1) }
        assertTrue(r.isFailure)
        assertEquals(ProjectStatus.FAILED, pd.state.value.status)
        assertEquals("boom", pd.state.value.errorMessage)
    }
}
