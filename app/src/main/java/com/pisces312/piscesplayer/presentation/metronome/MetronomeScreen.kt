package com.pisces312.piscesplayer.presentation.metronome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.metronome.MetronomeEngine
import com.pisces312.piscesplayer.data.metronome.TempoPreset
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MetronomeScreen(
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    viewModel: MetronomeViewModel = hiltViewModel(),
) {
    val bpm by viewModel.bpm.collectAsStateWithLifecycle()
    val saved by viewModel.savedBpms.collectAsStateWithLifecycle(initialValue = emptyList())
    val phase by viewModel.phase.collectAsStateWithLifecycle()
    val tick by viewModel.tick.collectAsStateWithLifecycle()
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val fullMessage = stringResource(R.string.metronome_saved_full)
    val failureMessage = stringResource(R.string.metronome_playback_failed)
    LaunchedEffect(viewModel, failureMessage) {
        viewModel.failure.collect { playerViewModel.sendToast(failureMessage) }
    }
    var editBpm by rememberSaveable { mutableStateOf(false) }
    var glossary by rememberSaveable { mutableStateOf(false) }
    val names = stringArrayResource(R.array.metronome_tempo_names)
    val meanings = stringArrayResource(R.array.metronome_tempo_meanings)
    val ranges = stringArrayResource(R.array.metronome_tempo_ranges)
    val value = bpm

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.music_learning_metronome_title)) },
            navigationIcon = { IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.metronome_back))
            } },
        )
    }) { padding ->
        if (value == null) return@Scaffold
        val preset = TempoPreset.forBpm(value)
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.metronome_bpm), style = MaterialTheme.typography.labelMedium)
                    Text(
                        value.toString(),
                        Modifier.clickable(onClickLabel = stringResource(R.string.metronome_enter_bpm)) { editBpm = true },
                        style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                    TempoRuler(value, { viewModel.setBpm(it, persist = false) }, viewModel::persistBpm)
                    BeatIndicator(tick)
                    Text(
                        preset?.let { "${names[it.glossaryIndex]} · ${meanings[it.glossaryIndex]}" }
                            ?: stringResource(R.string.metronome_custom),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = viewModel::togglePlayback, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (phase == MetronomeEngine.Phase.STOPPED) R.string.metronome_start else R.string.metronome_stop))
                }
                FilledTonalButton(onClick = { viewModel.tap(System.nanoTime()) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.metronome_tap))
                }
                FilledTonalButton(onClick = {
                    viewModel.saveBpm { accepted ->
                        if (!accepted) playerViewModel.sendToast(fullMessage)
                        scope.launch { pager.animateScrollToPage(1) }
                    }
                }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.metronome_save)) }
            }

            Text(stringResource(R.string.metronome_library), style = MaterialTheme.typography.titleMedium)
            PrimaryTabRow(selectedTabIndex = pager.currentPage) {
                Tab(selected = pager.currentPage == 0, onClick = { scope.launch { pager.animateScrollToPage(0) } },
                    text = { Text(stringResource(R.string.metronome_presets)) })
                Tab(selected = pager.currentPage == 1, onClick = { scope.launch { pager.animateScrollToPage(1) } },
                    text = { Text(stringResource(R.string.metronome_saved, saved.size)) })
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                verticalAlignment = Alignment.Top) { page ->
                if (page == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TempoPreset.common.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { entry ->
                                    val target = requireNotNull(entry.bpm)
                                    Card(
                                        onClick = { viewModel.setBpm(target) }, modifier = Modifier.weight(1f),
                                        colors = CardDefaults.cardColors(containerColor = if (entry == preset)
                                            MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(9.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(names[entry.glossaryIndex], style = MaterialTheme.typography.labelLarge)
                                                Text(target.toString(), style = MaterialTheme.typography.labelLarge)
                                            }
                                            Text(meanings[entry.glossaryIndex], style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                        TextButton(onClick = { glossary = !glossary }) {
                            Text(stringResource(if (glossary) R.string.metronome_hide_glossary else R.string.metronome_glossary))
                        }
                        if (glossary) names.forEachIndexed { index, name ->
                            Text("$name · ${meanings[index]} · ${ranges[index]}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (saved.isEmpty()) Text(stringResource(R.string.metronome_saved_empty), Modifier.padding(8.dp))
                        saved.forEach { speed ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FilledTonalButton(onClick = { viewModel.setBpm(speed) }, modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.metronome_bpm_value, speed))
                                }
                                IconButton(onClick = { viewModel.removeBpm(speed) }) {
                                    Icon(Icons.Rounded.Close, stringResource(R.string.metronome_remove, speed))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (editBpm) {
            var input by rememberSaveable { mutableStateOf(value.toString()) }
            val entered = input.toIntOrNull()?.takeIf { it in TempoPreset.MIN_BPM..TempoPreset.MAX_BPM }
            AlertDialog(
                onDismissRequest = { editBpm = false },
                title = { Text(stringResource(R.string.metronome_enter_bpm)) },
                text = { OutlinedTextField(value = input, onValueChange = { input = it.filter(Char::isDigit).take(3) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("30–300 BPM") }) },
                confirmButton = { TextButton(enabled = entered != null, onClick = {
                    entered?.let { viewModel.setBpm(it) }
                    editBpm = false
                }) { Text(stringResource(android.R.string.ok)) } },
                dismissButton = { TextButton(onClick = { editBpm = false }) { Text(stringResource(android.R.string.cancel)) } },
            )
        }
    }
}

private val TempoPreset.glossaryIndex: Int
    get() = when (this) {
        TempoPreset.LARGO -> 2
        TempoPreset.LARGHETTO -> 4
        TempoPreset.ADAGIO -> 5
        TempoPreset.ANDANTE -> 6
        TempoPreset.MODERATO -> 8
        TempoPreset.ALLEGRO -> 10
        TempoPreset.PRESTO -> 12
        TempoPreset.PRESTISSIMO -> 13
    }

@Composable
private fun TempoRuler(bpm: Int, onChange: (Int) -> Unit, onCommit: () -> Unit) {
    val current by rememberUpdatedState(bpm)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    val label = stringResource(R.string.metronome_enter_bpm)
    val ink = MaterialTheme.colorScheme.onSecondaryContainer
    val primary = MaterialTheme.colorScheme.primary
    val textMeasurer = rememberTextMeasurer()
    val range = TempoPreset.MIN_BPM..TempoPreset.MAX_BPM
    Canvas(Modifier.fillMaxWidth().height(52.dp)
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(bpm.toFloat(), range.first.toFloat()..range.last.toFloat(),
                range.last - range.first - 1)
            setProgress { change(it.roundToInt()); commit(); true }
        }
        .pointerInput(Unit) {
            var position = 0f
            detectHorizontalDragGestures(
                onDragStart = { position = current.toFloat() },
                onDragEnd = { commit() },
                onDragCancel = { commit() },
            ) { _, amount ->
                position = (position - amount / 7.dp.toPx()).coerceIn(range.first.toFloat(), range.last.toFloat())
                val next = position.roundToInt()
                if (next != current) change(next)
            }
        }) {
        val spacing = 7.dp.toPx()
        val center = size.width / 2
        for (tick in range) {
            val x = center + (tick - bpm) * spacing
            if (x !in 0f..size.width) continue
            val major = tick % 10 == 0
            drawLine(ink, Offset(x, 5.dp.toPx()), Offset(x, if (major) 20.dp.toPx() else 12.dp.toPx()))
            if (major) {
                val text = textMeasurer.measure(tick.toString(), TextStyle(color = ink, fontSize = 11.sp))
                drawText(text, topLeft = Offset(x - text.size.width / 2, 26.dp.toPx()))
            }
        }
        drawLine(primary, Offset(center, 1.dp.toPx()), Offset(center, 23.dp.toPx()), strokeWidth = 3.dp.toPx())
    }
}

@Composable
private fun BeatIndicator(tick: Long?) {
    var lit by remember { mutableStateOf(false) }
    val active = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.outline
    LaunchedEffect(tick) {
        lit = false
        if (tick != null) {
            while (System.nanoTime() < tick) withFrameNanos {}
            if (System.nanoTime() - tick < 100_000_000L) {
                lit = true
                delay(75)
                lit = false
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.height(12.dp).fillMaxWidth()) { drawCircle(if (lit) active else idle, radius = if (lit) 6.dp.toPx() else 3.dp.toPx()) }
    }
}
