package id.pedede.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import id.pedede.AppContainer
import id.pedede.R
import id.pedede.core.data.ProjectEntity
import id.pedede.core.data.ProjectStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

class ProjectsViewModel(private val c: AppContainer) : ViewModel() {
    val projects = c.db.projectDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val progress = c.progress

    suspend fun quickStart(preset: RangePreset, label: String): Long {
        val zone = ZoneId.systemDefault()
        val range = preset.toRange(ZonedDateTime.now(zone))
        return c.createAndRun(ProjectEntity(name = label, rangeStartUtc = range.startUtcMs, rangeEndUtc = range.endUtcMs,
            createdAt = System.currentTimeMillis()))
    }
}

fun projectLabel(base: String, startUtc: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    "$base · " + DateTimeFormatter.ofPattern("d MMM").format(Instant.ofEpochMilli(startUtc).atZone(zone))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(container: AppContainer, onCreate: () -> Unit, onOpen: (Long) -> Unit) {
    val vm: ProjectsViewModel = viewModel { ProjectsViewModel(container) }
    val projects by vm.projects.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(container.mediaAccess()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = container.mediaAccess() }
    val pickMore = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = container.mediaAccess()
    }
    val todayLabel = stringResource(R.string.preset_today)
    val yesterdayLabel = stringResource(R.string.preset_yesterday)

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.projects_title)) }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onCreate, icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(stringResource(R.string.new_project)) })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (access == MediaAccess.PARTIAL) item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.partial_banner), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { pickMore.launch(PermissionState.mediaPermissionsFor(Build.VERSION.SDK_INT).toTypedArray()) }) {
                            Text(stringResource(R.string.partial_more))
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = {
                        scope.launch {
                            val r = RangePreset.TODAY.toRange(ZonedDateTime.now())
                            onOpen(vm.quickStart(RangePreset.TODAY, projectLabel(todayLabel, r.startUtcMs)))
                        }
                    }, label = { Text(stringResource(R.string.quick_today)) }, leadingIcon = { Icon(Icons.Outlined.Today, null) })
                    AssistChip(onClick = {
                        scope.launch {
                            val r = RangePreset.YESTERDAY.toRange(ZonedDateTime.now())
                            onOpen(vm.quickStart(RangePreset.YESTERDAY, projectLabel(yesterdayLabel, r.startUtcMs)))
                        }
                    }, label = { Text(stringResource(R.string.quick_yesterday)) }, leadingIcon = { Icon(Icons.Outlined.History, null) })
                }
            }
            if (projects.isEmpty()) item {
                Text(stringResource(R.string.projects_empty), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.bodyLarge)
            }
            items(projects, key = { it.id }) { p -> ProjectCard(p, progress[p.id]) { onOpen(p.id) } }
        }
    }
}

@Composable
private fun ProjectCard(p: ProjectEntity, progress: Pair<Int, Int>?, onClick: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val fmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    val start = Instant.ofEpochMilli(p.rangeStartUtc).atZone(zone).toLocalDate()
    val end = Instant.ofEpochMilli(p.rangeEndUtc - 1).atZone(zone).toLocalDate()
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium)
            Text(if (start == end) fmt.format(start) else "${fmt.format(start)} – ${fmt.format(end)}",
                style = MaterialTheme.typography.bodySmall)
            Text(statusText(p), style = MaterialTheme.typography.bodyMedium,
                color = if (p.status == ProjectStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (p.status == ProjectStatus.SCANNING) {
                val (d, t) = progress ?: (0 to 0)
                if (t > 0) LinearProgressIndicator(progress = { d.toFloat() / t }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun statusText(p: ProjectEntity): String = when (p.status) {
    ProjectStatus.DRAFT -> stringResource(R.string.status_draft)
    ProjectStatus.SCANNING -> stringResource(R.string.status_scanning)
    ProjectStatus.READY -> stringResource(R.string.status_ready, p.itemCount, p.sessionCount)
    ProjectStatus.FAILED -> stringResource(R.string.status_failed, p.errorMessage ?: "?")
}
