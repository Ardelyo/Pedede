package id.pedede

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import id.pedede.core.data.PedeDatabase
import id.pedede.core.data.ProjectEntity
import id.pedede.core.media.AndroidMetadataReader
import id.pedede.core.media.MediaScanner
import id.pedede.core.media.MediaSource
import id.pedede.core.media.ThumbHasher
import id.pedede.core.model.MediaItem
import id.pedede.core.model.TimeRange
import id.pedede.core.organize.OriginClassifier
import id.pedede.core.organize.TimestampResolver
import id.pedede.domain.OrganizeTimeline
import id.pedede.domain.accepts
import id.pedede.ui.MediaAccess
import id.pedede.ui.PermissionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** Manual dependency injection (the M1 plan named Hilt; a small container keeps the build simpler). */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    /** Outlives screens, so leaving the timeline does not cancel a running scan. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: PedeDatabase by lazy { PedeDatabase.create(app) }
    private val resolver get() = TimestampResolver(ZoneId.systemDefault())

    val mediaSource: MediaSource by lazy {
        MediaScanner(app.contentResolver, AndroidMetadataReader(app.contentResolver) {
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
        })
    }

    private val organizeTimeline: OrganizeTimeline by lazy {
        OrganizeTimeline(mediaSource, ThumbHasher(app.contentResolver), resolver, db.mediaDao(), db.sessionDao(), db.projectDao())
    }

    private val _progress = MutableStateFlow<Map<Long, Pair<Int, Int>>>(emptyMap())
    val progress: StateFlow<Map<Long, Pair<Int, Int>>> = _progress

    fun mediaAccess(): MediaAccess {
        val granted = PermissionState.mediaPermissionsFor(Build.VERSION.SDK_INT)
            .filter { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }.toSet()
        return PermissionState.evaluate(Build.VERSION.SDK_INT, granted)
    }

    suspend fun createAndRun(p: ProjectEntity): Long {
        val id = db.projectDao().insert(p)
        run(id)
        return id
    }

    fun run(projectId: Long) {
        appScope.launch {
            runCatching {
                organizeTimeline(projectId) { done, total -> _progress.update { it + (projectId to (done to total)) } }
            }
            _progress.update { it - projectId }
        }
    }

    /** Items that a project with these filters would contain (for the live count on the create screen). */
    suspend fun previewCount(range: TimeRange, filters: ProjectEntity): Int {
        val r = resolver
        return mediaSource.query(range).count { raw ->
            val t = r.resolve(raw)
            val item = MediaItem(raw.id, raw.uri, raw.type, OriginClassifier.classify(raw.displayName, raw.bucket), t.utcMs,
                t.tzOffsetMin, t.source, raw.durationMs, raw.geo, raw.cameraModel, raw.bucket, raw.sizeBytes, null, null)
            range.contains(t.utcMs) && filters.accepts(item)
        }
    }
}
