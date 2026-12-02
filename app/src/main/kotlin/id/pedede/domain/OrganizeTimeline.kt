package id.pedede.domain

import id.pedede.core.data.MediaDao
import id.pedede.core.data.MediaEntity
import id.pedede.core.data.ProjectDao
import id.pedede.core.data.ProjectEntity
import id.pedede.core.data.ProjectStatus
import id.pedede.core.data.SessionDao
import id.pedede.core.data.SessionEntity
import id.pedede.core.data.toEntity
import id.pedede.core.media.MediaSource
import id.pedede.core.media.ThumbHashSource
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeRange
import id.pedede.core.organize.BurstGrouper
import id.pedede.core.organize.OriginClassifier
import id.pedede.core.organize.SessionDraft
import id.pedede.core.organize.Sessionizer
import id.pedede.core.organize.TimestampResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class TimelineResult(val sessions: List<SessionDraft>, val items: List<MediaItem>, val weakTimeCount: Int)

/** Scan → resolve capture time → filter → dHash (new/changed only) → bursts → sessions → persist. No AI. */
class OrganizeTimeline(
    private val source: MediaSource,
    private val hasher: ThumbHashSource,
    private val resolver: TimestampResolver,
    private val mediaDao: MediaDao,
    private val sessionDao: SessionDao,
    private val projectDao: ProjectDao,
) {
    suspend operator fun invoke(projectId: Long, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): TimelineResult {
        val project = projectDao.get(projectId) ?: error("project $projectId not found")
        projectDao.setStatus(projectId, ProjectStatus.SCANNING)
        try {
            val range = TimeRange(project.rangeStartUtc, project.rangeEndUtc)
            val raws = source.query(range)
            val modified = raws.associate { it.id to it.dateModifiedSec }
            var items = raws.map { r ->
                val t = resolver.resolve(r)
                MediaItem(
                    id = r.id, uri = r.uri, type = r.type, origin = OriginClassifier.classify(r.displayName, r.bucket),
                    takenAtUtcMs = t.utcMs, tzOffsetMin = t.tzOffsetMin, timeSource = t.source, durationMs = r.durationMs,
                    geo = r.geo, cameraModel = r.cameraModel, bucket = r.bucket, sizeBytes = r.sizeBytes, dHash = null,
                    burstGroupId = null,
                )
            }.filter { range.contains(it.takenAtUtcMs) && project.accepts(it) }

            val known: Map<Long, MediaEntity> = items.map { it.id }.chunked(500)
                .flatMap { mediaDao.byIds(it) }.associateBy { it.id }
            val images = items.filter { it.type == MediaType.IMAGE }
            var done = 0
            val gate = Semaphore(4)
            val hashes: Map<Long, Long?> = coroutineScope {
                images.map { it ->
                    async {
                        val prev = known[it.id]
                        val h = if (prev != null && prev.dateModifiedSec == modified[it.id] && prev.dHash != null) prev.dHash
                        else gate.withPermit { hasher.dHash(it.uri) }
                        synchronized(this@OrganizeTimeline) { done++; onProgress(done, images.size) }
                        it.id to h
                    }
                }.awaitAll().toMap()
            }
            items = items.map { if (it.type == MediaType.IMAGE) it.copy(dHash = hashes[it.id]) else it }
            val bursts = BurstGrouper.group(items)
            items = items.map { it.copy(burstGroupId = bursts[it.id]) }
            val sessions = Sessionizer.split(items)

            mediaDao.upsert(items.map { it.toEntity(modified[it.id] ?: 0) })
            sessionDao.replaceForProject(projectId, sessions.map {
                SessionEntity(projectId = projectId, startUtc = it.startUtcMs, endUtc = it.endUtcMs, lat = it.centroid?.lat,
                    lon = it.centroid?.lon, itemIdsCsv = it.itemIds.joinToString(","))
            })
            projectDao.finish(projectId, ProjectStatus.READY, items.size, sessions.size, null)
            return TimelineResult(sessions, items.sortedWith(compareBy({ it.takenAtUtcMs }, { it.id })),
                items.count { it.timeSource.isWeak })
        } catch (e: CancellationException) {
            projectDao.finish(projectId, ProjectStatus.DRAFT, 0, 0, null)
            throw e
        } catch (e: Exception) {
            projectDao.finish(projectId, ProjectStatus.FAILED, 0, 0, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }
}

fun ProjectEntity.accepts(it: MediaItem): Boolean {
    val originOk = when (it.origin) {
        Origin.CAMERA -> includeCamera
        Origin.WHATSAPP -> includeWhatsapp
        Origin.SCREENSHOT -> includeScreenshot
        Origin.DOWNLOAD, Origin.OTHER -> includeOther
    }
    val typeOk = if (it.type == MediaType.IMAGE) includePhoto else includeVideo
    return originOk && typeOk
}
