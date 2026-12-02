package id.pedede.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import id.pedede.AppContainer
import id.pedede.R
import id.pedede.core.data.ProjectEntity
import id.pedede.core.data.ProjectStatus
import id.pedede.core.data.toDomain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class TimelineState(val project: ProjectEntity? = null, val days: List<DayGroup> = emptyList(), val loaded: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(private val c: AppContainer, private val projectId: Long) : ViewModel() {
    val progress = c.progress
    val state = combine(c.db.projectDao().observe(projectId), c.db.sessionDao().observe(projectId)) { p, s -> p to s }
        .mapLatest { (p, sessions) ->
            if (p == null || p.status != ProjectStatus.READY) return@mapLatest TimelineState(p, emptyList(), p?.status == ProjectStatus.READY)
            val ids = sessions.flatMap { it.itemIds() }
            val items = ids.chunked(500).flatMap { c.db.mediaDao().byIds(it) }.map { it.toDomain() }.associateBy { it.id }
            TimelineState(p, groupByDay(sessions, items, ZoneId.systemDefault()), true)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimelineState())

    fun rerun() = c.run(projectId)

    suspend fun delete() = c.db.projectDao().delete(projectId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(container: AppContainer, projectId: Long, onBack: () -> Unit) {
    val vm: TimelineViewModel = viewModel(key = "timeline-$projectId") { TimelineViewModel(container, projectId) }
    val st by vm.state.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val p = st.project

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(p?.name ?: "") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                IconButton(onClick = vm::rerun, enabled = p?.status != ProjectStatus.SCANNING) {
                    Icon(Icons.Outlined.Refresh, stringResource(R.string.rerun))
                }
                IconButton(onClick = { scope.launch { vm.delete(); onBack() } }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (p != null) {
                Text("${formatRange(id.pedede.core.model.TimeRange(p.rangeStartUtc, p.rangeEndUtc))} · ${statusText(p)}",
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
            }
            when {
                p == null -> Unit
                p.status == ProjectStatus.SCANNING || p.status == ProjectStatus.DRAFT -> {
                    val (d, t) = progress[projectId] ?: (0 to 0)
                    Text(stringResource(R.string.timeline_processing), Modifier.padding(16.dp))
                    if (t > 0) LinearProgressIndicator(progress = { d.toFloat() / t }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                }
                st.loaded && st.days.isEmpty() -> Text(stringResource(R.string.timeline_empty), Modifier.padding(16.dp))
                else -> TimelineList(st.days)
            }
        }
    }
}

@Composable
private fun TimelineList(days: List<DayGroup>) {
    val dayFmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
    var n = 0
    val numbered = days.map { d -> d to d.sessions.map { s -> (++n) to s } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        numbered.forEach { (day, sessions) ->
            item(key = "day-${day.date}") {
                Text(dayFmt.format(day.date), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp))
            }
            items(sessions, key = { "s-${it.second.sessionId}" }) { (index, s) -> SessionCard(index, s) }
        }
    }
}

@Composable
private fun SessionCard(index: Int, s: SessionUi) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.session_title, index, s.timeRange), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.session_count, s.count), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (s.weakTimeCount > 0 || s.burstHidden > 0) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.weakTimeCount > 0) AssistChip(onClick = {}, label = { Text(stringResource(R.string.weak_chip, s.weakTimeCount)) })
                if (s.burstHidden > 0) AssistChip(onClick = {}, label = { Text(stringResource(R.string.burst_chip, s.burstHidden)) })
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(s.thumbs, key = { it.itemId }) { t ->
                    Box(Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).clickable {
                        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), if (t.isVideo) "video/*" else "image/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        try { ctx.startActivity(intent) } catch (_: ActivityNotFoundException) {}
                    }) {
                        AsyncImage(model = t.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                        if (t.isVideo) Icon(Icons.Filled.PlayCircle, null, tint = Color.White, modifier = Modifier.align(Alignment.Center))
                        if (t.burstSize > 1) Text("×${t.burstSize}", color = Color.White, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0x99000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp))
                    }
                }
            }
        }
    }
}
