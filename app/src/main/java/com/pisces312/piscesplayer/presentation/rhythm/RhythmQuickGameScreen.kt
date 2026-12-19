/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PixelPlayerOSS (rhythm game quick-start dialog flow).
 */
package com.pisces312.piscesplayer.presentation.rhythm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmChartMeta
import com.pisces312.piscesplayer.data.rhythm.LatencyRouteKind
import com.pisces312.piscesplayer.data.rhythm.RhythmLatencyStore
import com.pisces312.piscesplayer.data.rhythm.RhythmRepository
import com.pisces312.piscesplayer.presentation.navigation.Screen
import com.pisces312.piscesplayer.presentation.navigation.navigateSafelyReplacing
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/**
 * Quick start behind the song picker's game icon and the song-info game button.
 *
 * Two orderings over the same flow (2026-11-24 design):
 * - [Screen.RhythmQuick.DIFFICULTY_PREPARE] (song picker icon): prepare the missing charts
 *   first — wave progress bar — then pop the rung chooser;
 * - [Screen.RhythmQuick.DIFFICULTY_PICK] (song-info button): pop the chooser first and prepare
 *   after a rung is picked;
 * - [Screen.RhythmQuick.DIFFICULTY_EASY] / [DIFFICULTY_HARD]: prepare and start that rung.
 *
 * Cancelling a preparation deletes the charts this run created ([RhythmQuickPlay]); a missing
 * target rung is an error with retry, never a silent difficulty swap.「自定义难度」opens the
 * full chart setup page.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RhythmQuickGameScreen(
    songId: String,
    difficulty: String,
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
) {
    val song by playerViewModel.observeSong(songId)
        .collectAsStateWithLifecycle(initialValue = null)
    RhythmQuickGameContent(
        song = song,
        difficulty = difficulty,
        playerViewModel = playerViewModel,
        onDismiss = { navController.popBackStack() },
        onStart = { chartId ->
            navController.navigateSafelyReplacing(
                Screen.RhythmGame.createRoute(songId, chartId),
                Screen.RhythmQuick.route,
            )
        },
        onManage = {
            navController.navigateSafelyReplacing(
                Screen.RhythmSetup.createRoute(songId),
                Screen.RhythmQuick.route,
            )
        },
    )
}

@Composable
internal fun PlayerRhythmQuickDialog(
    song: Song,
    playerViewModel: PlayerViewModel,
    onDismiss: () -> Unit,
    onStart: (String) -> Unit,
) {
    RhythmQuickGameContent(
        song = song,
        difficulty = Screen.RhythmQuick.DIFFICULTY_PREPARE,
        playerViewModel = playerViewModel,
        onDismiss = onDismiss,
        onStart = onStart,
        onManage = null,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RhythmQuickGameContent(
    song: Song?,
    difficulty: String,
    playerViewModel: PlayerViewModel,
    onDismiss: () -> Unit,
    onStart: (String) -> Unit,
    onManage: (() -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { RhythmRepository(context.applicationContext) }
    val fromPlayer = onManage == null
    // Three fields drive the flow: what to start (null = prepare only, then show the chooser),
    // whether a run is in flight and the last failure.
    var targetKey by rememberSaveable {
        mutableStateOf(
            when (difficulty) {
                Screen.RhythmQuick.DIFFICULTY_EASY,
                Screen.RhythmQuick.DIFFICULTY_HARD,
                -> difficulty
                else -> null
            },
        )
    }
    var working by rememberSaveable {
        mutableStateOf(difficulty != Screen.RhythmQuick.DIFFICULTY_PICK)
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var retryTick by rememberSaveable { mutableStateOf(0) }
    var phase by remember { mutableStateOf<RhythmQuickPhase?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var prepared by remember { mutableStateOf<RhythmQuickCharts?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var calibratingChartId by rememberSaveable { mutableStateOf<String?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    val preparing = working || (fromPlayer && prepared == null && error == null && calibratingChartId == null)

    fun dismiss() {
        if (cancelling) return
        if (calibratingChartId != null) {
            calibratingChartId = null
            return
        }
        if (job?.isActive == true) {
            cancelling = true
            val running = job
            scope.launch {
                running?.cancelAndJoin()
                onDismiss()
            }
        } else {
            onDismiss()
        }
    }

    fun start(chart: RhythmChartMeta) {
        if (fromPlayer && RhythmLatencyStore.resolve(context).shouldPromptForCalibration) {
            calibratingChartId = chart.chartId
        } else {
            onStart(chart.chartId)
        }
    }

    fun choose(key: String) {
        val chart = prepared?.target(key)
        if (fromPlayer && chart != null) {
            start(chart)
        } else {
            error = null
            targetKey = key
            working = true
        }
    }

    DisposableEffect(Unit) {
        onDispose { job?.cancel() }
    }

    LaunchedEffect(song, targetKey, preparing, retryTick) {
        if (!preparing) return@LaunchedEffect
        val current = song ?: return@LaunchedEffect
        if (job?.isActive == true) return@LaunchedEffect
        job = scope.launch {
            try {
                val charts = prepared ?: RhythmQuickPlay(context, repository)
                    .ensure(current) { p, f ->
                        phase = p
                        progress = f
                    }
                    .also {
                        check(!fromPlayer || (it.easy != null && it.hard != null)) {
                            context.getString(R.string.rhythm_quick_no_chart)
                        }
                        prepared = it
                    }
                val key = targetKey
                if (key == null) {
                    // Prepare-only run: hand over to the chooser.
                    working = false
                } else {
                    val target = charts.target(key)
                        ?: throw IllegalArgumentException(
                            context.getString(R.string.rhythm_quick_no_chart),
                        )
                    start(target)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
                working = false
            }
        }
    }

    val content: @Composable () -> Unit = {
        val calibrationTarget = calibratingChartId
        if (calibrationTarget != null) {
            val setting = remember(calibrationTarget) { RhythmLatencyStore.resolve(context) }
            RhythmCalibrationOverlay(
                currentOffsetMs = setting.offsetMs,
                currentSigmaMs = setting.sigmaMs,
                playerViewModel = playerViewModel,
                onApplied = { _, _, _ -> onStart(calibrationTarget) },
                onDismiss = { calibratingChartId = null },
                onUseDefault = {
                    val active = RhythmLatencyStore.resolve(context)
                    if (active.device.kind == LatencyRouteKind.BLUETOOTH && !active.hasRecord) {
                        RhythmLatencyStore.useDefault(context, active.device)
                    }
                    onStart(calibrationTarget)
                },
            )
        } else if (!(fromPlayer && preparing && phase == null)) {
            RhythmQuickGameCard(
                song = song,
                fromPlayer = fromPlayer,
                working = preparing,
                cancelling = cancelling,
                phase = phase,
                progress = progress,
                error = error,
                onDismiss = ::dismiss,
                onRetry = {
                    error = null
                    phase = null
                    progress = 0f
                    working = true
                    retryTick++
                },
                onChoose = ::choose,
                onManage = onManage,
            )
        }
    }
    if (fromPlayer) {
        Dialog(
            onDismissRequest = ::dismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
            content = content,
        )
    } else {
        content()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RhythmQuickGameCard(
    song: Song?,
    fromPlayer: Boolean,
    working: Boolean,
    cancelling: Boolean,
    phase: RhythmQuickPhase?,
    progress: Float,
    error: String?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onChoose: (String) -> Unit,
    onManage: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (fromPlayer) Color.Transparent else Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            shape = RoundedCornerShape(28.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when {
                    error != null -> {
                        Text(
                            text = stringResource(R.string.rhythm_quick_failed, error.orEmpty()),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onDismiss) {
                                Text(stringResource(R.string.cancel))
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = onRetry) {
                                Text(stringResource(R.string.rhythm_quick_retry))
                            }
                        }
                    }

                    working -> {
                        Text(
                            text = stringResource(R.string.rhythm_quick_preparing),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(
                                when (phase) {
                                    RhythmQuickPhase.DERIVING -> R.string.rhythm_quick_phase_derive
                                    else -> R.string.rhythm_quick_phase_analyze
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (phase == RhythmQuickPhase.ANALYZING) {
                            LinearWavyProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(enabled = !cancelling, onClick = onDismiss) {
                                Text(stringResource(R.string.cancel))
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.rhythm_quick_pick_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = song?.title.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.rhythm_quick_pick_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        QuickDifficultyRow(
                            label = stringResource(if (fromPlayer) R.string.rhythm_quick_normal else R.string.rhythm_quick_easy),
                            onClick = { onChoose(Screen.RhythmQuick.DIFFICULTY_EASY) },
                        )
                        QuickDifficultyRow(
                            label = stringResource(R.string.rhythm_quick_hard),
                            onClick = { onChoose(Screen.RhythmQuick.DIFFICULTY_HARD) },
                        )
                        if (onManage != null) {
                            TextButton(onClick = onManage) {
                                Text(stringResource(R.string.rhythm_quick_manage))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One Easy/Hard option row of the quick dialog. */
@Composable
private fun QuickDifficultyRow(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.SportsEsports,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
