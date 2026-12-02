package id.pedede

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import id.pedede.core.data.PedeDatabase
import id.pedede.core.media.AndroidMetadataReader
import id.pedede.core.media.MediaScanner
import id.pedede.core.media.MediaSource
import id.pedede.core.media.ThumbHasher
import id.pedede.core.organize.TimestampResolver
import id.pedede.domain.OrganizeTimeline
import java.time.ZoneId

/** Manual dependency injection (the M1 plan named Hilt; a container keeps the build simpler). */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val db: PedeDatabase by lazy { PedeDatabase.create(app) }
    val mediaSource: MediaSource by lazy {
        MediaScanner(app.contentResolver, AndroidMetadataReader(app.contentResolver) {
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
        })
    }
    val organizeTimeline: OrganizeTimeline by lazy {
        OrganizeTimeline(mediaSource, ThumbHasher(app.contentResolver), TimestampResolver(ZoneId.systemDefault()),
            db.mediaDao(), db.sessionDao(), db.projectDao())
    }
}
