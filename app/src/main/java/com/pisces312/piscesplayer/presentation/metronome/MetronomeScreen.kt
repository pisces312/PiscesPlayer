package com.pisces312.piscesplayer.presentation.metronome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ripple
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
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
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MetronomeScreen(
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    viewModel: MetronomeViewModel = hiltViewModel(),
) {
    val bpm by viewModel.bpm.collectAsStateWithLifecycle()
    val saved by viewModel.savedBpms.collectAsStateWithLifecycle(initialValue = emptyList())
    val presets by viewModel.presetOrder.collectAsStateWithLifecycle(initialValue = TempoPreset.defaultOrder)
    val phase by viewModel.phase.collectAsStateWithLifecycle()
    val tick by viewModel.tick.collectAsStateWithLifecycle()
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val fullMessage = stringResource(R.string.metronome_saved_full)
    val failureMessage = stringResource(R.string.metronome_playback_failed)
    val undoLabel = stringResource(R.string.metronome_undo)
    val context = LocalContext.current
    LaunchedEffect(viewModel, failureMessage) {
        viewModel.failure.collect { playerViewModel.sendToast(failureMessage) }
    }
    var editBpm by rememberSaveable { mutableStateOf(false) }
    val names = stringArrayResource(R.array.metronome_tempo_names)
    val meanings = stringArrayResource(R.array.metronome_tempo_meanings)
    val ranges = stringArrayResource(R.array.metronome_tempo_ranges)
    val value = bpm

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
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
            Modifier.fillMaxSize().padding(padding)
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
                        preset?.let { "${names[it.ordinal]} · ${meanings[it.ordinal]}" }
                            ?: stringResource(R.string.metronome_custom),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val buttonPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                Button(onClick = viewModel::togglePlayback, modifier = Modifier.weight(1f), contentPadding = buttonPadding) {
                    Text(stringResource(if (phase == MetronomeEngine.Phase.STOPPED) R.string.metronome_start else R.string.metronome_stop), maxLines = 1)
                }
                FilledTonalButton(onClick = { viewModel.tap(System.nanoTime()) }, modifier = Modifier.weight(1f), contentPadding = buttonPadding) {
                    Text(stringResource(R.string.metronome_tap), maxLines = 1)
                }
                FilledTonalButton(onClick = {
                    viewModel.saveBpm { accepted ->
                        if (!accepted) playerViewModel.sendToast(fullMessage)
                        scope.launch { pager.animateScrollToPage(1) }
                    }
                }, modifier = Modifier.weight(1f), contentPadding = buttonPadding) {
                    Text(stringResource(R.string.metronome_save), maxLines = 1)
                }
            }

            Text(stringResource(R.string.metronome_library), style = MaterialTheme.typography.titleMedium)
            PrimaryTabRow(selectedTabIndex = pager.currentPage) {
                Tab(selected = pager.currentPage == 0, onClick = { scope.launch { pager.animateScrollToPage(0) } },
                    text = { Text(stringResource(R.string.metronome_presets)) })
                Tab(selected = pager.currentPage == 1, onClick = { scope.launch { pager.animateScrollToPage(1) } },
                    text = { Text(stringResource(R.string.metronome_saved, saved.size)) })
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f),
                verticalAlignment = Alignment.Top) { page ->
                if (page == 0) {
                    TempoCards(presets, columns = 2, key = { it.name }, onReorder = viewModel::reorderPresets) { entry, drag, interaction, dragging ->
                        TempoCard(
                            onClick = { viewModel.playBpm(entry.bpm) },
                            modifier = Modifier.fillMaxWidth(),
                            dragModifier = drag,
                            interactionSource = interaction,
                            containerColor = when {
                                dragging -> MaterialTheme.colorScheme.tertiaryContainer
                                entry.bpm == value -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                        ) {
                            Column(Modifier.fillMaxWidth().padding(9.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(names[entry.ordinal], Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(entry.bpm.toString(), style = MaterialTheme.typography.labelLarge)
                                }
                                Text(meanings[entry.ordinal], style = MaterialTheme.typography.bodySmall,
                                    minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(ranges[entry.ordinal], style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (saved.isEmpty()) {
                    Text(stringResource(R.string.metronome_saved_empty), Modifier.padding(8.dp))
                } else {
                    TempoCards(saved, columns = 1, key = { it }, onReorder = viewModel::reorderSaved) { speed, drag, interaction, dragging ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TempoCard(
                                onClick = { viewModel.playBpm(speed) },
                                modifier = Modifier.weight(1f),
                                dragModifier = drag,
                                interactionSource = interaction,
                                containerColor = when {
                                    dragging -> MaterialTheme.colorScheme.tertiaryContainer
                                    speed == value -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.secondaryContainer
                                },
                            ) {
                                Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.metronome_bpm_value, speed), style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            RemoveTempoButton(speed, onClick = {
                                viewModel.removeBpm(speed) { deleted ->
                                    scope.launch {
                                        val result = snackbar.showSnackbar(
                                            message = context.getString(R.string.metronome_removed, deleted.bpm),
                                            actionLabel = undoLabel,
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Long,
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            viewModel.restoreBpm(deleted) { restored ->
                                                if (!restored) playerViewModel.sendToast(fullMessage)
                                            }
                                        }
                                    }
                                }
                            })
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
                    supportingText = { Text(stringResource(R.string.metronome_bpm_range, TempoPreset.MIN_BPM, TempoPreset.MAX_BPM)) }) },
                confirmButton = { TextButton(enabled = entered != null, onClick = {
                    entered?.let { viewModel.setBpm(it) }
                    editBpm = false
                }) { Text(stringResource(android.R.string.ok)) } },
                dismissButton = { TextButton(onClick = { editBpm = false }) { Text(stringResource(android.R.string.cancel)) } },
            )
        }
    }
}

@Composable
internal fun TempoCard(
    onClick: () -> Unit,
    modifier: Modifier,
    dragModifier: Modifier,
    interactionSource: MutableInteractionSource,
    containerColor: Color,
    content: @Composable () -> Unit,
) {
    // Material3's clickable Surface adds a ChildSemanticsNode that can traverse
    // ancestors after detachment when the lazy grid reuses items during a drag.
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = containerColor)) {
        Box(dragModifier.fillMaxWidth().clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            role = Role.Button,
            onClick = onClick,
        )) { content() }
    }
}

@Composable
internal fun RemoveTempoButton(bpm: Int, onClick: () -> Unit) {
    // Material3 IconButton adds the same ChildSemanticsNode inside lazy items.
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Close, stringResource(R.string.metronome_remove, bpm))
    }
}

@Composable
internal fun <T> TempoCards(
    entries: List<T>,
    columns: Int,
    key: (T) -> Any,
    onReorder: (List<T>) -> Unit,
    content: @Composable (T, Modifier, MutableInteractionSource, Boolean) -> Unit,
) {
    // Update drag positions synchronously, and write just the completed order to DataStore.
    var order by remember(entries) { mutableStateOf(entries) }
    val haptics = LocalHapticFeedback.current
    val earlierLabel = stringResource(R.string.metronome_move_earlier)
    val laterLabel = stringResource(R.string.metronome_move_later)
    val gridState = rememberLazyGridState()
    val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        val fromIndex = order.indexOfFirst { key(it) == from.key }
        val toIndex = order.indexOfFirst { key(it) == to.key }
        if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
            order = order.moved(fromIndex, toIndex)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        state = gridState,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(order, key = { _, entry -> key(entry) }) { index, entry ->
            val itemKey = key(entry)
            ReorderableItem(reorderState, itemKey) { dragging ->
                val interaction = remember { MutableInteractionSource() }
                val canMoveLater = index < order.lastIndex
                val move: (Int) -> Boolean = { offset ->
                    val from = order.indexOfFirst { key(it) == itemKey }
                    val to = from + offset
                    if (from >= 0 && to in order.indices) {
                        order = order.moved(from, to)
                        onReorder(order)
                        true
                    } else false
                }
                val dragModifier = Modifier.longPressDraggableHandle(
                    onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragStopped = { if (order != entries) onReorder(order) },
                    interactionSource = interaction,
                ).semantics {
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(earlierLabel) { move(-1) })
                        if (canMoveLater) add(CustomAccessibilityAction(laterLabel) { move(1) })
                    }
                }
                content(entry, dragModifier, interaction, dragging)
            }
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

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
