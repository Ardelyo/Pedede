package id.pedede.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import id.pedede.core.model.GeoPoint
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeSource
import kotlinx.coroutines.flow.Flow

enum class RecipeId { TIMELINE, CATEGORY, EVENT_REPORT, VIDEO_BINS, CUSTOM }
enum class RangeKind { FIXED, RELATIVE, ROLLING, LIVE }
enum class ProjectStatus { DRAFT, SCANNING, READY, FAILED }

@Entity(tableName = "media", indices = [Index("takenAtUtcMs")])
data class MediaEntity(
    @PrimaryKey val id: Long,
    val uri: String,
    val type: MediaType,
    val origin: Origin,
    val takenAtUtcMs: Long,
    val tzOffsetMin: Int?,
    val timeSource: TimeSource,
    val durationMs: Long?,
    val lat: Double?,
    val lon: Double?,
    val cameraModel: String?,
    val bucket: String,
    val sizeBytes: Long,
    val dHash: Long?,
    val burstGroupId: Long?,
    val dateModifiedSec: Long,
)

@Entity(tableName = "project")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val recipe: RecipeId = RecipeId.TIMELINE,
    val rangeStartUtc: Long,
    val rangeEndUtc: Long,
    val rangeKind: RangeKind = RangeKind.FIXED,
    val includeCamera: Boolean = true,
    val includeWhatsapp: Boolean = false,
    val includeScreenshot: Boolean = false,
    val includeOther: Boolean = true,
    val includePhoto: Boolean = true,
    val includeVideo: Boolean = true,
    val status: ProjectStatus = ProjectStatus.DRAFT,
    val itemCount: Int = 0,
    val sessionCount: Int = 0,
    val errorMessage: String? = null,
    val createdAt: Long,
)

@Entity(tableName = "session", indices = [Index("projectId")])
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val startUtc: Long,
    val endUtc: Long,
    val lat: Double?,
    val lon: Double?,
    val itemIdsCsv: String,
) {
    fun itemIds(): List<Long> = if (itemIdsCsv.isEmpty()) emptyList() else itemIdsCsv.split(',').map { it.toLong() }
}

@Dao
interface MediaDao {
    @Upsert suspend fun upsert(items: List<MediaEntity>)

    @Query("SELECT * FROM media WHERE takenAtUtcMs >= :start AND takenAtUtcMs < :end ORDER BY takenAtUtcMs, id")
    suspend fun inRange(start: Long, end: Long): List<MediaEntity>

    /** Callers pass at most ~500 ids per call (SQLite variable limit on API 29). */
    @Query("SELECT * FROM media WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MediaEntity>
}

@Dao
interface ProjectDao {
    @Insert suspend fun insert(p: ProjectEntity): Long

    @Query("SELECT * FROM project ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM project WHERE id = :id")
    suspend fun get(id: Long): ProjectEntity?

    @Query("SELECT * FROM project WHERE id = :id")
    fun observe(id: Long): Flow<ProjectEntity?>

    @Query("UPDATE project SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: ProjectStatus)

    @Query("UPDATE project SET status = :status, itemCount = :itemCount, sessionCount = :sessionCount, errorMessage = :error WHERE id = :id")
    suspend fun finish(id: Long, status: ProjectStatus, itemCount: Int, sessionCount: Int, error: String?)

    @Query("DELETE FROM project WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface SessionDao {
    @Query("DELETE FROM session WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: Long)

    @Insert suspend fun insertAll(sessions: List<SessionEntity>)

    @Transaction
    suspend fun replaceForProject(projectId: Long, sessions: List<SessionEntity>) {
        deleteForProject(projectId)
        insertAll(sessions)
    }

    @Query("SELECT * FROM session WHERE projectId = :projectId ORDER BY startUtc")
    fun observe(projectId: Long): Flow<List<SessionEntity>>
}

@Database(entities = [MediaEntity::class, ProjectEntity::class, SessionEntity::class], version = 1, exportSchema = true)
abstract class PedeDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun projectDao(): ProjectDao
    abstract fun sessionDao(): SessionDao

    companion object {
        fun create(context: Context): PedeDatabase =
            Room.databaseBuilder(context, PedeDatabase::class.java, "pedede.db").build()
    }
}

fun MediaEntity.toDomain() = MediaItem(
    id = id, uri = uri, type = type, origin = origin, takenAtUtcMs = takenAtUtcMs, tzOffsetMin = tzOffsetMin,
    timeSource = timeSource, durationMs = durationMs, geo = if (lat != null && lon != null) GeoPoint(lat, lon) else null,
    cameraModel = cameraModel, bucket = bucket, sizeBytes = sizeBytes, dHash = dHash, burstGroupId = burstGroupId,
)

fun MediaItem.toEntity(dateModifiedSec: Long) = MediaEntity(
    id = id, uri = uri, type = type, origin = origin, takenAtUtcMs = takenAtUtcMs, tzOffsetMin = tzOffsetMin,
    timeSource = timeSource, durationMs = durationMs, lat = geo?.lat, lon = geo?.lon, cameraModel = cameraModel,
    bucket = bucket, sizeBytes = sizeBytes, dHash = dHash, burstGroupId = burstGroupId, dateModifiedSec = dateModifiedSec,
)
