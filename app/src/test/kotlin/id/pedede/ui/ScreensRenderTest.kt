package id.pedede.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import id.pedede.AppContainer
import id.pedede.core.data.ProjectEntity
import id.pedede.core.data.ProjectStatus
import id.pedede.core.data.SessionEntity
import id.pedede.core.data.toEntity
import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType
import id.pedede.core.model.Origin
import id.pedede.core.model.TimeSource
import id.pedede.ui.theme.PedeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.TimeZone

/** Renders the real screens (real Room DB, no MediaStore) and saves screenshots to docs/screenshots/. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "in-rID-w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var c: AppContainer

    @Before fun setUp() {
        Locale.setDefault(Locale.forLanguageTag("id-ID"))
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Jakarta"))
        c = AppContainer(ApplicationProvider.getApplicationContext())
    }

    private fun utc(s: String) = Instant.parse(s).toEpochMilli()

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = File(System.getProperty("user.dir")!!).resolve("../docs/screenshots").apply { mkdirs() }
        // captureToImage() waits for a frame commit that never comes under Robolectric's paused looper; draw directly.
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(dir, "m1-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(): Long = runBlocking {
        val pid = c.db.projectDao().insert(ProjectEntity(name = "HUT RI RT 05 · 17 Agu", rangeStartUtc = utc("2026-08-16T17:00:00Z"),
            rangeEndUtc = utc("2026-08-17T17:00:00Z"), status = ProjectStatus.READY, itemCount = 9, sessionCount = 3, createdAt = 1))
        fun m(id: Long, t: String, burst: Long? = null, type: MediaType = MediaType.IMAGE, src: TimeSource = TimeSource.EXIF_OFFSET) =
            MediaItem(id, "content://media/external/images/media/$id", type, Origin.CAMERA, utc(t), 420, src, null, null, "Pixel 11",
                "Camera", 1, 0, burst)
        val items = listOf(
            m(1, "2026-08-17T00:10:00Z"), m(2, "2026-08-17T00:30:00Z", 2), m(3, "2026-08-17T00:30:01Z", 2), m(4, "2026-08-17T00:30:02Z", 2),
            m(5, "2026-08-17T01:45:00Z", type = MediaType.VIDEO),
            m(6, "2026-08-17T04:30:00Z"), m(7, "2026-08-17T04:50:00Z", src = TimeSource.FILENAME_DATE_ONLY),
            m(8, "2026-08-17T09:00:00Z"), m(9, "2026-08-17T09:20:00Z"),
        )
        c.db.mediaDao().upsert(items.map { it.toEntity(1) })
        c.db.sessionDao().replaceForProject(pid, listOf(
            SessionEntity(projectId = pid, startUtc = utc("2026-08-17T00:10:00Z"), endUtc = utc("2026-08-17T01:45:00Z"), lat = null, lon = null, itemIdsCsv = "1,2,3,4,5"),
            SessionEntity(projectId = pid, startUtc = utc("2026-08-17T04:30:00Z"), endUtc = utc("2026-08-17T04:50:00Z"), lat = null, lon = null, itemIdsCsv = "6,7"),
            SessionEntity(projectId = pid, startUtc = utc("2026-08-17T09:00:00Z"), endUtc = utc("2026-08-17T09:20:00Z"), lat = null, lon = null, itemIdsCsv = "8,9"),
        ))
        pid
    }

    @Test fun onboarding() {
        rule.setContent { PedeTheme { OnboardingScreen(onGranted = {}) } }
        rule.onNodeWithText("Izinkan akses foto & video").assertExists()
        rule.onNodeWithText("File asli tidak dipindah, diubah, atau dihapus.").assertExists()
        shot("1-onboarding")
    }

    @Test fun projects() {
        seed()
        rule.setContent { PedeTheme { ProjectsScreen(c, onCreate = {}, onOpen = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("HUT RI RT 05 · 17 Agu") > 0 }
        rule.onNodeWithText("9 item · 3 sesi").assertExists()
        shot("2-projects")
    }

    @Test fun createProject() {
        rule.setContent { PedeTheme { CreateProjectScreen(c, onBack = {}, onStarted = {}) } }
        rule.onNodeWithText("Timeline (hari → sesi)").assertExists()
        rule.onNodeWithText("Laporan kegiatan · segera").assertExists()
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("0 item ditemukan") > 0 }
        shot("3-create")
    }

    @Test fun timeline() {
        val pid = seed()
        rule.setContent { PedeTheme { TimelineScreen(c, pid, onBack = {}) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Sesi 1 · 07.10–08.45") > 0 }
        rule.onNodeWithText("Sesi 2 · 11.30–11.50").assertExists()
        rule.onNodeWithText("2 burst digabung").assertExists()
        rule.onNodeWithText("1 perlu dicek").assertExists()
        shot("4-timeline")
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String) =
    onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
