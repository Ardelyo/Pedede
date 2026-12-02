package id.pedede.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import id.pedede.AppContainer
import id.pedede.R
import id.pedede.core.data.ProjectEntity
import id.pedede.core.model.TimeRange
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

data class Filters(
    val camera: Boolean = true, val whatsapp: Boolean = false, val screenshot: Boolean = false,
    val other: Boolean = true, val photo: Boolean = true, val video: Boolean = true,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class CreateProjectViewModel(private val c: AppContainer) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    val preset = MutableStateFlow(RangePreset.TODAY)
    val custom = MutableStateFlow<Pair<LocalDate, LocalDate>?>(null)
    val filters = MutableStateFlow(Filters())

    fun range(): TimeRange = when (val p = preset.value) {
        RangePreset.CUSTOM -> custom.value?.let { customRange(it.first, it.second, zone) } ?: p.toRange(ZonedDateTime.now(zone))
        else -> p.toRange(ZonedDateTime.now(zone))
    }

    /** null while counting. */
    val count = combine(preset, custom, filters) { _, _, f -> range() to f }
        .debounce(300)
        .flatMapLatest { (r, f) -> flow { emit(null); emit(runCatching { c.previewCount(r, entity("", r, f)) }.getOrDefault(0)) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun entity(name: String, r: TimeRange, f: Filters) = ProjectEntity(
        name = name, rangeStartUtc = r.startUtcMs, rangeEndUtc = r.endUtcMs, includeCamera = f.camera,
        includeWhatsapp = f.whatsapp, includeScreenshot = f.screenshot, includeOther = f.other, includePhoto = f.photo,
        includeVideo = f.video, createdAt = System.currentTimeMillis(),
    )

    suspend fun start(name: String): Long = range().let { c.createAndRun(entity(name, it, filters.value)) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateProjectScreen(container: AppContainer, onBack: () -> Unit, onStarted: (Long) -> Unit) {
    val vm: CreateProjectViewModel = viewModel { CreateProjectViewModel(container) }
    val preset by vm.preset.collectAsStateWithLifecycle()
    val filters by vm.filters.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var nameEdited by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    val presetLabels = mapOf(
        RangePreset.TODAY to stringResource(R.string.preset_today),
        RangePreset.YESTERDAY to stringResource(R.string.preset_yesterday),
        RangePreset.LAST_7_DAYS to stringResource(R.string.preset_7d),
        RangePreset.CUSTOM to stringResource(R.string.preset_custom),
    )
    val custom by vm.custom.collectAsStateWithLifecycle()
    LaunchedEffect(preset, custom) {
        if (!nameEdited) name = projectLabel(presetLabels.getValue(preset), vm.range().startUtcMs)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.create_title)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(name, { name = it; nameEdited = true }, label = { Text(stringResource(R.string.create_name)) },
                singleLine = true, modifier = Modifier.fillMaxWidth())

            Text(stringResource(R.string.create_when), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RangePreset.entries.forEach { p ->
                    FilterChip(selected = preset == p, onClick = {
                        if (p == RangePreset.CUSTOM) showPicker = true else vm.preset.value = p
                    }, label = { Text(presetLabels.getValue(p)) })
                }
            }
            Text(formatRange(vm.range()), style = MaterialTheme.typography.bodyMedium)

            Text(stringResource(R.string.create_recipe), style = MaterialTheme.typography.titleSmall)
            RecipeRow(stringResource(R.string.recipe_timeline), selected = true, enabled = true)
            listOf(R.string.recipe_category, R.string.recipe_report, R.string.recipe_bins, R.string.recipe_agent).forEach {
                RecipeRow("${stringResource(it)} · ${stringResource(R.string.soon)}", selected = false, enabled = false)
            }

            Text(stringResource(R.string.create_include), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filters.camera, { vm.filters.value = filters.copy(camera = !filters.camera) }, { Text(stringResource(R.string.inc_camera)) })
                FilterChip(filters.whatsapp, { vm.filters.value = filters.copy(whatsapp = !filters.whatsapp) }, { Text(stringResource(R.string.inc_whatsapp)) })
                FilterChip(filters.screenshot, { vm.filters.value = filters.copy(screenshot = !filters.screenshot) }, { Text(stringResource(R.string.inc_screenshot)) })
                FilterChip(filters.other, { vm.filters.value = filters.copy(other = !filters.other) }, { Text(stringResource(R.string.inc_other)) })
                FilterChip(filters.photo, { vm.filters.value = filters.copy(photo = !filters.photo) }, { Text(stringResource(R.string.inc_photo)) })
                FilterChip(filters.video, { vm.filters.value = filters.copy(video = !filters.video) }, { Text(stringResource(R.string.inc_video)) })
            }

            Text(count?.let { stringResource(R.string.create_count, it) } ?: stringResource(R.string.create_counting),
                style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = { scope.launch { onStarted(vm.start(name.ifBlank { presetLabels.getValue(preset) })) } },
                enabled = count != null && count!! > 0,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.create_start)) }
        }
    }

    if (showPicker) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(enabled = state.selectedStartDateMillis != null, onClick = {
                    val s = state.selectedStartDateMillis!!
                    val e = state.selectedEndDateMillis ?: s
                    vm.custom.value = utcDay(s) to utcDay(e)
                    vm.preset.value = RangePreset.CUSTOM
                    showPicker = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DateRangePicker(state, Modifier.weight(1f)) }
    }
}

/** The M3 date picker reports midnight UTC of the chosen calendar day. */
private fun utcDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun RecipeRow(label: String, selected: Boolean, enabled: Boolean) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = {}),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, Modifier.padding(start = 8.dp),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}

fun formatRange(r: TimeRange, zone: ZoneId = ZoneId.systemDefault()): String {
    val f = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
    val a = Instant.ofEpochMilli(r.startUtcMs).atZone(zone).toLocalDate()
    val b = Instant.ofEpochMilli(r.endUtcMs - 1).atZone(zone).toLocalDate()
    return if (a == b) f.format(a) else "${f.format(a)} – ${f.format(b)}"
}
