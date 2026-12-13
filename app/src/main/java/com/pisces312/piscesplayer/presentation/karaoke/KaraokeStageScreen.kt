package com.pisces312.piscesplayer.presentation.karaoke

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.karaoke.KaraokeStageNotice
import com.pisces312.piscesplayer.data.karaoke.KaraokeStagePhase
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSongState
import com.pisces312.piscesplayer.data.stems.StemStage
import com.pisces312.piscesplayer.presentation.components.failureLabelRes
import com.pisces312.piscesplayer.presentation.components.OptimizedAlbumArt
import com.pisces312.piscesplayer.presentation.components.StemModelSetupDialog
import com.pisces312.piscesplayer.presentation.components.StemProgress
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

internal val KaraokeStageBackground = Color(0xFF15131D)
private val StageColors = darkColorScheme(
    primary = Color(0xFFFFD2A8),
    onPrimary = Color(0xFF3D2416),
    secondary = Color(0xFFCDBCFB),
    secondaryContainer = Color(0xFF3E3156),
    onSecondaryContainer = Color(0xFFF3E9FF),
    surface = KaraokeStageBackground,
    surfaceContainer = Color(0xFF262031),
    surfaceContainerHigh = Color(0xFF342A41),
    onSurface = Color(0xFFFFF5EF),
    onSurfaceVariant = Color(0xFFD5C7D6),
    error = Color(0xFFFFA9AD),
)

@Composable
internal fun KaraokeStageScreen(
    playerViewModel: PlayerViewModel,
    songId: String?,
    startMs: Long,
    onBack: () -> Unit,
) {
    val session = playerViewModel.karaokeStage
    val state by session.state.collectAsStateWithLifecycle()
    val player by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val songs by playerViewModel.allSongsFlow.collectAsStateWithLifecycle()
    val playerUiState = playerViewModel.playerUiState.collectAsStateWithLifecycle()
    val loadingLibrary by remember(playerUiState) {
        derivedStateOf { playerUiState.value.isLoadingInitialSongs }
    }
    val separation = playerViewModel.stemSeparation
    val song = remember(songId, songs, player.currentSong) {
        songId?.let { id -> player.currentSong?.takeIf { it.id == id } ?: songs.firstOrNull { it.id == id } }
    }
    val eligible = song?.takeIf(separation::supports)
    val stems = if (eligible == null) null else {
        remember(separation, eligible) { separation.observe(eligible) }
            .collectAsStateWithLifecycle(initialValue = null).value
    }
    val sessionSong = state.song?.takeIf { it.id == songId }
    val isReview = state.phase == KaraokeStagePhase.REVIEW || state.phase == KaraokeStagePhase.EXPORTING ||
        (sessionSong == null && state.phase == KaraokeStagePhase.FINISHING && state.draft != null)
    var showMix by rememberSaveable { mutableStateOf(true) }
    var leaving by remember { mutableStateOf(false) }

    LaunchedEffect(eligible?.contentUriString, stems?.result, isReview) {
        val result = stems?.result
        val phase = session.state.value.phase
        if (!isReview && phase != KaraokeStagePhase.REVIEW && phase != KaraokeStagePhase.EXPORTING &&
            eligible != null && result != null
        ) {
            session.open(eligible, result, startMs)
        }
    }
    LaunchedEffect(session, songId) {
        if (songId == null) session.openDraft()
    }
    val view = LocalView.current
    val activity = LocalActivity.current
    DisposableEffect(session, view, activity) {
        val previousKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
            if (!leaving && activity?.isChangingConfigurations != true) session.leave()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.interrupt() }

    val back: () -> Unit = {
        when {
            state.phase == KaraokeStagePhase.EXPORTING -> session.cancelExport()
            isReview && songId != null -> session.closeDraft()
            else -> {
                leaving = true
                session.leave()
                onBack()
            }
        }
    }
    BackHandler(onBack = back)

    MaterialTheme(colorScheme = StageColors) {
        Surface(Modifier.fillMaxSize(), color = KaraokeStageBackground, contentColor = StageColors.onSurface) {
            Box(Modifier.fillMaxSize()) {
                StageBackdrop(song)
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.auth_cd_back))
                        }
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                if (isReview) stringResource(R.string.karaoke_review) else song?.title
                                    ?: stringResource(R.string.karaoke_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitle = if (isReview) state.draft?.songTitle else song?.displayArtist
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    subtitle,
                                    color = StageColors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            if ((!isReview && sessionSong != null) || (isReview && state.draft?.legacyMix == false)) {
                                IconButton(onClick = { showMix = !showMix }, enabled = !state.phase.locksMix) {
                                    Icon(Icons.Rounded.Tune, stringResource(R.string.karaoke_tuning))
                                }
                            }
                        }
                    }

                    val notice = state.notice
                    if (notice != null) StageNotice(notice, session::clearError)
                    if (songId != null && sessionSong == null && !isReview && state.draft != null) {
                        TextButton(
                            onClick = session::openDraft,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text(stringResource(R.string.karaoke_latest_draft))
                        }
                    }

                    when {
                        isReview || sessionSong != null -> KaraokeConsole(
                            playerViewModel = playerViewModel,
                            session = session,
                            state = state,
                            song = sessionSong,
                            showMix = showMix,
                        )
                        songId == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.karaoke_no_draft))
                        }
                        eligible != null -> KaraokePreparation(eligible, stems, separation)
                        song == null && loadingLibrary -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        else -> Box(
                            Modifier.fillMaxSize().padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(R.string.karaoke_unsupported), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

private val KaraokeStagePhase.locksMix
    get() = this != KaraokeStagePhase.READY && this != KaraokeStagePhase.REVIEW

@Composable
private fun BoxScope.StageBackdrop(song: Song?) {
    val cover = song?.albumArtUriString
    if (cover != null) {
        OptimizedAlbumArt(
            uri = cover,
            title = song.title,
            modifier = Modifier.matchParentSize().alpha(0.36f),
        )
    }
    Box(
        Modifier.matchParentSize().background(
            Brush.verticalGradient(
                0f to Color(0xFF25192F).copy(alpha = 0.72f),
                0.48f to KaraokeStageBackground.copy(alpha = 0.75f),
                0.85f to KaraokeStageBackground,
            )
        )
    )
}

@Composable
private fun StageNotice(notice: KaraokeStageNotice, dismiss: () -> Unit) {
    val message = when (notice) {
        KaraokeStageNotice.PLAYBACK_FAILED -> R.string.karaoke_playback_failed
        KaraokeStageNotice.PITCH_FAILED -> R.string.karaoke_pitch_failed
        KaraokeStageNotice.CAPTURE_FAILED -> R.string.karaoke_capture_failed
        KaraokeStageNotice.ROUTE_UNSUPPORTED -> R.string.karaoke_route_unsupported
        KaraokeStageNotice.EXPORT_FAILED -> R.string.karaoke_export_failed
        KaraokeStageNotice.EXPORTED -> R.string.karaoke_exported
        KaraokeStageNotice.SAVED_UNCOMPRESSED -> R.string.karaoke_saved_uncompressed
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(16.dp),
        color = StageColors.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(message), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = dismiss) { Text(stringResource(R.string.cd_close)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KaraokePreparation(song: Song, state: StemSongState?, separation: StemSeparation) {
    var showModelSetup by rememberSaveable(song.id) { mutableStateOf(false) }
    var startFailed by remember(song.id) { mutableStateOf(false) }
    val task = state?.runningTask
    val failed = state?.task?.stage == StemStage.FAILED
    val busy = state?.anotherSongRunning == true

    StemModelSetupDialog(
        song = song.takeIf { showModelSetup },
        separation = separation,
        onDismiss = { showModelSetup = false },
        onFolderSelected = { target, folder ->
            showModelSetup = false
            startFailed = !separation.start(target, folder)
        },
        onModelReady = { target ->
            showModelSetup = false
            startFailed = !separation.start(target)
        },
    )
    Box(Modifier.fillMaxSize().padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when {
                state == null || state.result != null -> CircularProgressIndicator()
                task != null -> {
                    Text(stringResource(R.string.karaoke_preparing), style = MaterialTheme.typography.headlineSmall)
                    StemProgress(task) { separation.cancel(song) }
                }
                else -> {
                    Text(stringResource(R.string.karaoke_prepare), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        stringResource(when {
                            busy || startFailed -> R.string.stem_busy
                            failed -> state.task?.failureLabelRes ?: R.string.stem_failed
                            else -> R.string.karaoke_prepare_detail
                        }),
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        enabled = !busy,
                        onClick = {
                            startFailed = false
                            if (state.modelInstalled) startFailed = !separation.start(song)
                            else showModelSetup = true
                        },
                    ) {
                        Text(stringResource(if (failed) R.string.stem_retry else R.string.karaoke_prepare))
                    }
                }
            }
        }
    }
}
