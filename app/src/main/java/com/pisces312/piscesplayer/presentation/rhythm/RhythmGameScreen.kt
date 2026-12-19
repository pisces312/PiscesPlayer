/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work, adapted in 2026 from the author's local RhythmChartLab prototype
 * (four-lane gameplay screen: HUD, judgement feedback, pause and result overlays).
 */
package com.pisces312.piscesplayer.presentation.rhythm

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.offline.CloudOfflineRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmAudioClock
import com.pisces312.piscesplayer.data.rhythm.RhythmChartSettings
import com.pisces312.piscesplayer.data.rhythm.RhythmDriftKind
import com.pisces312.piscesplayer.data.rhythm.RhythmDriftRecorder
import com.pisces312.piscesplayer.data.rhythm.RhythmDriftReport
import com.pisces312.piscesplayer.data.rhythm.RhythmLatencyStore
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.rhythm.RhythmRepository
import com.pisces312.piscesplayer.data.rhythm.RhythmUiPreferences
import com.pisces312.piscesplayer.data.rhythm.RhythmUiStyle
import com.pisces312.piscesplayer.data.rhythm.delayAfterTap
import com.pisces312.piscesplayer.presentation.gameshare.GameResultShareSheet
import com.pisces312.piscesplayer.presentation.gameshare.ShareSong
import com.pisces312.piscesplayer.presentation.gameshare.toShareResult
import io.github.pisces312.inference.pcm.RhythmPcmAudio
import io.github.pisces312.rhythm.RhythmJudgement
import io.github.pisces312.rhythm.RhythmJudgementEvent
import io.github.pisces312.rhythm.RhythmSessionResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** m:ss.d at 100ms granularity, monospace-width so the HUD time does not wiggle. */
internal fun formatHudClock(ms: Double): String {
    val tenths = (ms.coerceAtLeast(0.0) / 100).roundToLong()
    return String.format(Locale.US, "%d:%02d.%d", tenths / 600, tenths / 10 % 60, tenths % 10)
}

private val GAME_BACKGROUND = Color(0xFF0D0F17)
private val HUD_TEXT = Color(0xFFE9EDF7)
private val HUD_SECONDARY = Color(0xFF9DA6BA)
private val HUD_ACCENT = Color(0xFF78C8FF)
private val CARD_BACKGROUND = Color(0xFF1B202C)
private val DANGER_TEXT = Color(0xFFFF8A9B)
private const val PLAYBACK_TIMEOUT_MS = 3_000L

/**
 * Four-lane gameplay screen. The shared player is paused on entry and resumed on
 * dispose only if it was playing; gameplay uses its own AudioTrack clock.
 *
 * Judgements are produced by [RhythmPlaySession] (pure logic, injected clock) and rendered by
 * [RhythmPlayfield]; this file only wires them together and owns the run lifecycle.
 */
@Composable
fun RhythmGameScreen(
    songId: String,
    chartId: String,
    playerViewModel: com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    // Application context: the repository outlives the Activity scope.
    val repository = remember { RhythmRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var session by remember { mutableStateOf<RhythmPlaySession?>(null) }
    var audioClock by remember { mutableStateOf<RhythmAudioClock?>(null) }
    // Held so leaving the screen can cancel a still-running MIDI render instead of burning
    // CPU synthesizing a song nobody is listening to any more.
    var pcmStream by remember { mutableStateOf<RhythmPcmAudio?>(null) }
    var chartSettings by remember { mutableStateOf(RhythmChartSettings.DEFAULT) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var playbackIssue by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<RhythmSessionResult?>(null) }
    var shareSong by remember(songId, chartId) { mutableStateOf<ShareSong?>(null) }
    var completedRun by remember { mutableStateOf(false) }
    var personalBest by remember { mutableStateOf<Boolean?>(null) }
    var showResultShare by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var inputReady by remember { mutableStateOf(false) }
    var outroPlaying by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(3) }
    var frameTick by remember { mutableLongStateOf(0L) }
    // Song time sampled once per frame by the loop; the playfield renders from this so notes,
    // judgement and feedback all agree on a single instant instead of each re-reading the clock.
    var songMs by remember { mutableDoubleStateOf(0.0) }
    var runId by remember { mutableIntStateOf(0) }
    var seekTargetMs by remember(session, runId) { mutableStateOf<Double?>(null) }
    var shouldResumePlayer by remember { mutableStateOf(false) }

    // Judgement feedback is one-shot: an event is shown, then aged out by the frame loop.
    var judgementFeedback by remember { mutableStateOf<RhythmTimedJudgement?>(null) }
    var hitEffects by remember { mutableStateOf<List<RhythmHitEffect>>(emptyList()) }
    // Misses get their own short-lived effects (the neon lane flash needs them); the classic
    // playfield never reads this list, so the classic path is unchanged.
    var missEffects by remember { mutableStateOf<List<RhythmHitEffect>>(emptyList()) }
    var feedbackId by remember { mutableLongStateOf(0L) }
    var effectNowNanos by remember { mutableLongStateOf(System.nanoTime()) }
    // Global game settings are read once on entry.
    val uiPreferences = remember { RhythmUiPreferences(context.applicationContext) }
    val neonStyle = remember { uiPreferences.uiStyle == RhythmUiStyle.NEON }
    val lowMotion = remember { uiPreferences.lowMotion }
    val endTiming = remember { uiPreferences.endTiming }
    val touchTracker = remember(session, runId) { RhythmLaneTouchTracker() }
    val inputTimeline = remember(session, runId) { RhythmInputTimeline() }
    // Per-run clock diagnostics: the loop feeds it one sample per frame, the result screen shows
    // the auto-classified drift, and both pause and result screens can export the raw trace.
    var driftRecorder by remember(session, runId) { mutableStateOf(RhythmDriftRecorder()) }
    var driftReport by remember { mutableStateOf<RhythmDriftReport?>(null) }
    // Non-null while the pause-screen log viewer dialog is open; holds the full diagnostics text.
    var diagnosticsLogText by remember { mutableStateOf<String?>(null) }

    val cloudUnavailableMessage = stringResource(R.string.rhythm_cloud_not_supported)
    val chartMissingMessage = stringResource(R.string.rhythm_chart_missing)
    val songMissingMessage = stringResource(R.string.rhythm_song_missing)

    fun presentJudgement(event: RhythmJudgementEvent?) {
        if (event == null || event.judgement == RhythmJudgement.EMPTY) return
        val nowNanos = System.nanoTime()
        feedbackId += 1
        judgementFeedback = RhythmTimedJudgement(feedbackId, event, nowNanos)
        if (event.judgement != RhythmJudgement.MISS) {
            hitEffects = hitEffects + RhythmHitEffect(feedbackId, event.lane, event.judgement, nowNanos)
        } else {
            missEffects = missEffects + RhythmHitEffect(feedbackId, event.lane, event.judgement, nowNanos)
        }
    }

    /**
     * Offset tweak from the pause screen: applied live and persisted as this chart's override
     * (a chart override beats the route calibration; mid-run tweaks are chart-scoped).
     */
    fun adjustDelay(deltaMs: Int) {
        val currentSession = session ?: return
        val next = delayAfterTap(currentSession.clock.offsetMs.roundToInt(), deltaMs)
        currentSession.clock.offsetMs = next.toDouble()
        val updated = chartSettings.copy(
            delayOverrideMs = next,
            updatedAtMs = System.currentTimeMillis(),
        )
        chartSettings = updated
        scope.launch { repository.saveSettings(chartId, updated) }
        // The paused game loop does not sample the clock; refresh the frame-stable render time
        // explicitly so the playfield reflects the new offset before playback resumes.
        songMs = currentSession.clock.nowMs()
        frameTick += 1
    }

    // Pause normal playback for the whole gameplay screen, resume it on leave.
    LaunchedEffect(Unit) {
        val wasPlaying = playerViewModel.stablePlayerState.value.isPlaying
        shouldResumePlayer = wasPlaying
        if (wasPlaying) {
            playerViewModel.playPause()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (shouldResumePlayer) {
                playerViewModel.playPause()
            }
        }
    }

    // Load chart, decode audio, and build the injected-clock session. Charts always play as
    // stored: the play-time A/B re-bake was retired after the timing-estimator experiments
    // concluded (see RhythmChartLab docs/design/rhythm-play-logic-retirement.md).
    //
    // decodeStreaming is what keeps the entry fast for MIDI: the synthesis runs on a
    // background thread and this waits only for the play runway (seconds of PCM), while the
    // clock keeps draining the buffer as the render fills it. Without it the screen blocked
    // on a full-song software render before the first note could even fall.
    LaunchedEffect(songId, chartId) {
        withContext(Dispatchers.IO) {
            try {
                val chart = repository.loadChart(chartId)
                    ?: error(chartMissingMessage)
                val song = playerViewModel.observeSong(songId).first()
                    ?: error(songMissingMessage)
                if (CloudOfflineRepository.isCloudSong(song)) {
                    error(cloudUnavailableMessage)
                }
                shareSong = ShareSong(song.title, song.artist)
                val playbackUri = song.contentUriString.takeIf { it.isNotBlank() }?.let(Uri::parse)
                    ?: Uri.fromFile(File(song.path))
                val pcm = RhythmPcmDecoder.decodeStreaming(context, playbackUri, song.mimeType)
                pcmStream = pcm
                // Per-chart playback tweaks: fall time and lead-in on the session; the latency
                // offset is this chart's override when set, otherwise the current route's
                // calibrated value (both must be read before the clock starts so the first
                // note is right).
                val settings = repository.loadSettings(chartId)
                chartSettings = settings
                val routeOffsetMs = RhythmLatencyStore.resolve(context).offsetMs
                val effectiveOffset = settings.delayOverrideMs ?: routeOffsetMs
                val clock = RhythmAudioClock(pcm, offsetMs = effectiveOffset.toDouble())
                audioClock = clock
                session = RhythmPlaySession(
                    chart = chart,
                    clock = clock,
                    approachMs = settings.approachMs.toDouble(),
                    leadInMs = settings.leadInMs.toDouble(),
                    endTiming = endTiming,
                )
            } catch (e: Exception) {
                errorMessage = e.message ?: e.javaClass.simpleName
            }
        }
    }

    // Portrait-only, keep the screen awake, release audio on any dispose path.
    val activity = context as? Activity
    val view = LocalView.current
    DisposableEffect(Unit) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        view.keepScreenOn = true
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            view.keepScreenOn = false
            pcmStream?.fill?.cancel()
            audioClock?.stop()
            audioClock?.release()
        }
    }

    fun setRunPaused(next: Boolean) {
        if (next) session?.pause() else if (countdown == 0) session?.resume()
        paused = next
        inputReady = false
        seekTargetMs = null
        inputTimeline.clear()
        touchTracker.clear()
    }

    fun retryRun() {
        playbackIssue = null
        showResultShare = false
        result = null
        paused = false
        inputReady = false
        outroPlaying = false
        countdown = 3
        runId += 1
    }

    fun finishRun(currentSession: RhythmPlaySession, completed: Boolean) {
        if (result != null) return
        inputReady = false
        outroPlaying = false
        currentSession.clock.stop()
        val sessionResult = currentSession.settle()
        driftReport = driftRecorder.analyze(currentSession.activeNotes)
        completedRun = completed
        personalBest = if (currentSession.isPractice) false else null
        result = sessionResult
        if (currentSession.isPractice) return
        scope.launch {
            val newRecord = try {
                repository.recordScore(chartId, sessionResult.score)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.e(error, "Unable to save rhythm score")
                false
            }
            if (result === sessionResult) personalBest = newRecord
        }
    }

    // Background pause, including system back during gameplay.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, inputTimeline) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                setRunPaused(true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = result == null && playbackIssue == null && session != null) {
        setRunPaused(true)
    }

    // Game loop: countdown, then frame-driven advance. runId restarts the loop.
    LaunchedEffect(session, runId) {
        val currentSession = session ?: return@LaunchedEffect
        val runningAudio = audioClock ?: return@LaunchedEffect
        val activeRunId = runId
        judgementFeedback = null
        hitEffects = emptyList()
        missEffects = emptyList()
        touchTracker.clear()
        driftReport = null
        currentSession.clock.stop()
        // Baseline the render time at the stopped clock (including the calibrated offset) so
        // the countdown freeze and the first post-restart frame agree; otherwise notes jump by
        // offsetMs when the loop starts sampling after the countdown.
        songMs = currentSession.clock.nowMs()
        var countdownRemainingMs = 3_000L
        var countdownSampleMs = SystemClock.uptimeMillis()
        while (countdownRemainingMs > 0) {
            if (paused) {
                snapshotFlow { paused }.first { !it }
                countdownSampleMs = SystemClock.uptimeMillis()
            }
            withFrameNanos { }
            val uptimeMs = SystemClock.uptimeMillis()
            if (!paused) countdownRemainingMs -= uptimeMs - countdownSampleMs
            countdownSampleMs = uptimeMs
            countdown = ((countdownRemainingMs.coerceAtLeast(0) + 999) / 1000).toInt()
        }
        currentSession.restart()
        driftRecorder.start(System.nanoTime())
        var outputPortId: Int? = null
        var pendingRouteSinceMs: Long? = null
        var lastProgressMs = SystemClock.uptimeMillis()
        var audioEndMs: Long? = null

        fun abortPlayback(message: Int) {
            if (outroPlaying) {
                finishRun(currentSession, completed = true)
                return
            }
            inputReady = false
            runningAudio.stop()
            playbackIssue = message
        }

        while (isActive) {
            withFrameNanos { }
            if (result != null || runId != activeRunId) break
            val animationNow = System.nanoTime()
            effectNowNanos = animationNow
            judgementFeedback?.let {
                if (animationNow - it.startedAtNanos > RHYTHM_JUDGEMENT_FEEDBACK_MS * 1_000_000L) {
                    judgementFeedback = null
                }
            }
            if (hitEffects.isNotEmpty()) {
                hitEffects = hitEffects.filter {
                    animationNow - it.startedAtNanos <= RHYTHM_HIT_EFFECT_MS * 1_000_000L
                }
            }
            if (missEffects.isNotEmpty()) {
                missEffects = missEffects.filter {
                    animationNow - it.startedAtNanos <= RHYTHM_MISS_EFFECT_MS * 1_000_000L
                }
            }
            if (!paused) {
                seekTargetMs?.let { positionMs ->
                    seekTargetMs = null
                    currentSession.seekTo(positionMs)
                    inputReady = false
                    outroPlaying = false
                    inputTimeline.clear()
                    touchTracker.clear()
                    judgementFeedback = null
                    hitEffects = emptyList()
                    missEffects = emptyList()
                    songMs = runningAudio.nowMs()
                    frameTick += 1
                    audioEndMs = null
                    pendingRouteSinceMs = null
                    driftRecorder = RhythmDriftRecorder().apply { start(animationNow) }
                    driftReport = null
                }
                if (runningAudio.playbackFailed || pcmStream?.fill?.failure != null) {
                    abortPlayback(R.string.rhythm_playback_interrupted)
                    break
                }

                val uptimeMs = SystemClock.uptimeMillis()
                val route = runningAudio.routedDevice
                if (route == null) {
                    inputReady = false
                    inputTimeline.clear()
                    val sinceMs = pendingRouteSinceMs ?: uptimeMs.also { pendingRouteSinceMs = it }
                    if (uptimeMs - sinceMs >= PLAYBACK_TIMEOUT_MS) {
                        abortPlayback(R.string.rhythm_output_changed)
                        break
                    }
                    continue
                }
                pendingRouteSinceMs = null
                if (outputPortId == null) {
                    outputPortId = route.id
                    val device = RhythmLatencyStore.deviceOf(context, route)
                    runningAudio.offsetMs = (chartSettings.delayOverrideMs
                        ?: RhythmLatencyStore.resolve(context, device).offsetMs).toDouble()
                } else if (outputPortId != route.id) {
                    abortPlayback(R.string.rhythm_output_changed)
                    break
                }

                val now = runningAudio.nowMs()
                val audioFinished = runningAudio.finished
                if (now > songMs || (!inputReady && !outroPlaying)) lastProgressMs = uptimeMs
                if (!audioFinished && uptimeMs - lastProgressMs >= PLAYBACK_TIMEOUT_MS) {
                    abortPlayback(R.string.rhythm_playback_interrupted)
                    break
                }
                songMs = now
                inputTimeline.record(uptimeMs, now)
                inputReady = !outroPlaying
                driftRecorder.recordFrame(runningAudio.diagnosticsSample(), animationNow)
                frameTick += 1
                if (audioFinished && audioEndMs == null) audioEndMs = uptimeMs
                val expiryTime = inputTimeline.songTimeAt(uptimeMs - RhythmInputTimeline.INPUT_GRACE_MS)
                    ?: continue
                if (!outroPlaying) currentSession.tick(expiryTime).forEach(::presentJudgement)
                val allowAudioEnd = audioEndMs?.let {
                    uptimeMs - it >= RhythmInputTimeline.INPUT_GRACE_MS
                } ?: false
                if (currentSession.isFinished(expiryTime, allowAudioEnd)) {
                    finishRun(currentSession, completed = true)
                    break
                }
                if (!outroPlaying && !audioFinished && currentSession.lastNoteFinished(expiryTime)) {
                    outroPlaying = true
                    inputReady = false
                    touchTracker.clear()
                }
            } else {
                pendingRouteSinceMs = null
                lastProgressMs = SystemClock.uptimeMillis()
            }
        }
    }

    /**
     * Exiting during play settles the run and counts unplayed notes as misses. Exiting during
     * the outro settles an already completed run. The countdown and result screen exit directly.
     */
    fun exitGame() {
        val currentSession = session
        if (currentSession != null && result == null && playbackIssue == null && countdown == 0) {
            finishRun(currentSession, completed = outroPlaying)
            return
        }
        session?.clock?.stop()
        audioClock?.release()
        onExit()
    }

    /**
     * This run's full diagnostics text (startup trace + classification + trace + crossings +
     * taps). Shared by the export (writes the same text to a file) and the in-app log viewer.
     */
    fun buildDiagnosticsText(): String {
        val currentSession = session ?: return ""
        val recorder = driftRecorder
        val notes = currentSession.activeNotes
        val meta = buildString {
            appendLine("capturedAt=" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("songId=$songId")
            appendLine("chartId=$chartId")
            appendLine("difficulty=${currentSession.chart.difficultyName}")
            appendLine("practice=${currentSession.isPractice}")
            appendLine("durationMs=${currentSession.clock.durationMs}")
            appendLine("offsetMs=${currentSession.clock.offsetMs}")
            appendLine("approachMs=${currentSession.approachMs}")
            // What really happened at the start: park release, anchor sources, grace expiry,
            // per-frame clock reads. Lets a real-device run be checked against the intended
            // startup contract (see RhythmStartupTrace).
            append(audioClock?.startupTraceText().orEmpty())
        }
        return recorder.exportText(meta, notes)
    }

    /** Write this run's clock trace + classification to cache and open the share sheet. */
    fun exportDiagnostics() {
        val text = buildDiagnosticsText()
        if (text.isEmpty()) return
        val notes = session?.activeNotes ?: return
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "rhythm_diagnostics").apply { mkdirs() }
                    File(dir, "rhythm-drift-${System.currentTimeMillis()}.txt")
                        .apply { writeText(text) }
                }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(context, R.string.rhythm_diagnostics_export_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Rhythm clock diagnostics")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(send, null)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }

    val currentSession = session
    val canSeek = countdown == 0 && !paused && result == null &&
        playbackIssue == null && pcmStream?.fill?.done != false
    val onSeek: ((Double) -> Unit)? = if (canSeek) {
        { positionMs -> seekTargetMs = positionMs }
    } else {
        null
    }
    // One judgement path shared by both surfaces: style only changes how the run is drawn.
    val handleLaneDown: (Int, Long) -> Unit = tap@{ lane, eventUptimeMs ->
        if (inputReady && !paused && seekTargetMs == null && result == null && currentSession != null) {
            val uptimeMs = SystemClock.uptimeMillis()
            if (eventUptimeMs < uptimeMs - RhythmInputTimeline.INPUT_GRACE_MS) return@tap
            inputTimeline.record(uptimeMs, currentSession.clock.nowMs())
            val tapTimeMs = inputTimeline.songTimeAt(eventUptimeMs) ?: return@tap
            currentSession.tick(tapTimeMs).forEach(::presentJudgement)
            val event = currentSession.keyDown(lane, tapTimeMs)
            presentJudgement(event)
            // Same wall base as the trace, so a tap row lines up with the
            // 50ms samples; one list append per tap, no per-frame cost.
            driftRecorder.recordTap(lane, tapTimeMs, event.noteId, event.errorMs, System.nanoTime())
            frameTick += 1
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GAME_BACKGROUND)
            .safeDrawingPadding(),
    ) {
        when {
            errorMessage != null -> RhythmMessageScreen(
                message = stringResource(R.string.rhythm_load_failed, errorMessage ?: ""),
                onExit = ::exitGame,
            )

            playbackIssue != null -> RhythmMessageScreen(
                message = stringResource(checkNotNull(playbackIssue)),
                onExit = ::exitGame,
                onRetry = if (playbackIssue == R.string.rhythm_output_changed) ::retryRun else null,
            )

            currentSession == null -> RhythmMessageScreen(
                message = stringResource(R.string.rhythm_loading),
                onExit = ::exitGame,
            )

            else -> Column(modifier = Modifier.fillMaxSize()) {
                if (neonStyle) {
                    RhythmNeonHud(
                        session = currentSession,
                        songMs = songMs,
                        leadInMs = chartSettings.leadInMs,
                        paused = paused,
                        frameTick = frameTick,
                        onTogglePause = { setRunPaused(!paused) },
                        onSeek = onSeek,
                    )
                } else {
                    RhythmHud(
                        session = currentSession,
                        songMs = songMs,
                        leadInMs = chartSettings.leadInMs,
                        paused = paused,
                        frameTick = frameTick,
                        onTogglePause = { setRunPaused(!paused) },
                        onSeek = onSeek,
                    )
                }
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    if (neonStyle) {
                        RhythmPlayfieldNeon(
                            session = currentSession,
                            songMs = songMs,
                            frameTick = frameTick,
                            touchTracker = touchTracker,
                            hitEffects = hitEffects,
                            missEffects = missEffects,
                            effectNowNanos = effectNowNanos,
                            inputEnabled = inputReady,
                            lowMotion = lowMotion,
                            onLaneDown = handleLaneDown,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        RhythmPlayfield(
                            session = currentSession,
                            songMs = songMs,
                            frameTick = frameTick,
                            touchTracker = touchTracker,
                            hitEffects = hitEffects,
                            effectNowNanos = effectNowNanos,
                            inputEnabled = inputReady,
                            onLaneDown = handleLaneDown,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (neonStyle) {
                        RhythmNeonFeedbackOverlay(
                            combo = currentSession.engine.combo,
                            feedback = judgementFeedback,
                            nowNanos = effectNowNanos,
                            lowMotion = lowMotion,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        RhythmFeedbackOverlay(
                            combo = currentSession.engine.combo,
                            feedback = judgementFeedback,
                            nowNanos = effectNowNanos,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (outroPlaying && !paused) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = CARD_BACKGROUND,
                            contentColor = HUD_TEXT,
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(text = stringResource(R.string.rhythm_outro_playing))
                                TextButton(onClick = { finishRun(currentSession, completed = true) }) {
                                    Text(
                                        text = stringResource(R.string.rhythm_end_now),
                                        color = HUD_ACCENT,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (currentSession != null && countdown > 0 && result == null && playbackIssue == null && !paused) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = countdown.toString(),
                    color = HUD_TEXT,
                    fontSize = 64.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        if (currentSession != null && paused && result == null && playbackIssue == null) {
            val resumeRun = { setRunPaused(false) }
            val restartRun = ::retryRun
            val viewDiagnostics: () -> Unit = {
                scope.launch {
                    val text = withContext(Dispatchers.Default) { buildDiagnosticsText() }
                    if (text.isNotEmpty()) diagnosticsLogText = text
                }
            }
            if (neonStyle) {
                RhythmNeonPauseOverlay(
                    offsetMs = currentSession.clock.offsetMs,
                    onResume = resumeRun,
                    onOffset = ::adjustDelay,
                    onRestart = restartRun,
                    onExit = ::exitGame,
                    onExportDiagnostics = ::exportDiagnostics,
                    onViewDiagnostics = viewDiagnostics,
                )
            } else {
                RhythmPauseOverlay(
                    offsetMs = currentSession.clock.offsetMs,
                    onResume = resumeRun,
                    onOffset = ::adjustDelay,
                    onRestart = restartRun,
                    onExit = ::exitGame,
                    onExportDiagnostics = ::exportDiagnostics,
                    onViewDiagnostics = viewDiagnostics,
                )
            }
        }

        diagnosticsLogText?.let { logText ->
            RhythmDiagnosticsLogDialog(
                text = logText,
                onDismiss = { diagnosticsLogText = null },
            )
        }

        result?.let { sessionResult ->
            val isPractice = currentSession?.isPractice == true
            if (neonStyle) {
                RhythmNeonResultOverlay(
                    result = sessionResult,
                    isPractice = isPractice,
                    driftReport = driftReport,
                    onRetry = ::retryRun,
                    onExit = ::exitGame,
                    onShare = { showResultShare = true },
                    onExportDiagnostics = ::exportDiagnostics,
                )
            } else {
                RhythmResultOverlay(
                    result = sessionResult,
                    isPractice = isPractice,
                    driftReport = driftReport,
                    onRetry = ::retryRun,
                    onExit = ::exitGame,
                    onShare = { showResultShare = true },
                    onExportDiagnostics = ::exportDiagnostics,
                )
            }
            if (showResultShare) {
                GameResultShareSheet(
                    result = sessionResult.toShareResult(
                        shareSong,
                        completed = completedRun,
                        newRecord = personalBest == true,
                        locale = LocalLocale.current.platformLocale,
                        isPractice = isPractice,
                    ),
                    recordPending = completedRun && personalBest == null,
                    onDismiss = { showResultShare = false },
                )
            }
        }
    }
}

/**
 * Score, difficulty, accuracy and song position.
 * Below the score row the HUD always shows the two play-time settings that decide whether the
 * notes meet the music: the effective latency offset (chart override or route calibration,
 * live-tweakable on the pause screen) and the lead-in mask.
 */
@Composable
private fun RhythmHud(
    session: RhythmPlaySession,
    songMs: Double,
    leadInMs: Int,
    paused: Boolean,
    frameTick: Long,
    onTogglePause: () -> Unit,
    onSeek: ((Double) -> Unit)?,
) {
    @Suppress("UNUSED_EXPRESSION") frameTick
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = String.format(Locale.US, "%,d", session.score),
                    color = HUD_TEXT,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (session.isPractice) {
                        stringResource(R.string.rhythm_practice_difficulty, session.chart.difficultyName.uppercase())
                    } else {
                        session.chart.difficultyName.uppercase()
                    },
                    color = HUD_SECONDARY,
                    fontSize = 11.sp,
                    letterSpacing = 1.2.sp,
                )
            }
            Text(
                text = stringResource(
                    R.string.rhythm_accuracy,
                    String.format(Locale.US, "%.2f", session.accuracy * 100),
                ),
                color = HUD_TEXT,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onTogglePause) {
                Text(
                    text = stringResource(
                        if (paused) R.string.rhythm_resume else R.string.rhythm_pause,
                    ),
                    color = HUD_ACCENT,
                )
            }
        }
        RhythmHudProgress(session, songMs, leadInMs, onSeek, HUD_ACCENT, HUD_TEXT, HUD_SECONDARY)
    }
}

@Composable
internal fun RhythmHudProgress(
    session: RhythmPlaySession,
    songMs: Double,
    leadInMs: Int,
    onSeek: ((Double) -> Unit)?,
    accent: Color,
    textColor: Color,
    secondary: Color,
) {
    val durationMs = session.clock.durationMs
    val enabled = onSeek != null && durationMs > 0.0
    var previewMs by remember(enabled) { mutableStateOf<Float?>(null) }
    val positionMs = (songMs - session.clock.offsetMs).coerceIn(0.0, durationMs)
    val displayedMs = previewMs?.toDouble() ?: positionMs
    val seekLabel = stringResource(R.string.rhythm_seek)
    val track = Color(0xFF303748)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.rhythm_hud_status, session.clock.offsetMs.roundToInt(), leadInMs),
            color = secondary,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatHudClock(displayedMs) + " / " + formatHudClock(durationMs),
            color = textColor,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
    Slider(
        value = displayedMs.toFloat(),
        onValueChange = { previewMs = it },
        onValueChangeFinished = {
            previewMs?.let { onSeek?.invoke(it.toDouble()) }
            previewMs = null
        },
        enabled = enabled,
        valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
        colors = SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = track,
            disabledThumbColor = secondary,
            disabledActiveTrackColor = secondary,
            disabledInactiveTrackColor = track,
        ),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
    )
}

/**
 * Pause screen. The device offset is adjustable here on purpose: it is the one setting a player
 * notices mid-song, and stopping to open the chart settings sheet would lose the run.
 */
@Composable
private fun RhythmPauseOverlay(
    offsetMs: Double,
    onResume: () -> Unit,
    onOffset: (Int) -> Unit,
    onRestart: () -> Unit,
    onExit: () -> Unit,
    onExportDiagnostics: () -> Unit,
    onViewDiagnostics: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE60D0F17)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            shape = RoundedCornerShape(20.dp),
            color = CARD_BACKGROUND,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.rhythm_paused_title),
                    color = HUD_TEXT,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.rhythm_pause_hint),
                    color = HUD_SECONDARY,
                    fontSize = 13.sp,
                )
                Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rhythm_resume))
                }
                Text(
                    text = stringResource(R.string.rhythm_offset_label, offsetMs.roundToInt()),
                    color = HUD_TEXT,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { onOffset(-10) }) { Text("-10 ms") }
                    OutlinedButton(onClick = { onOffset(10) }) { Text("+10 ms") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onViewDiagnostics) {
                        Text(stringResource(R.string.rhythm_view_diagnostics), color = HUD_SECONDARY)
                    }
                    TextButton(onClick = onExportDiagnostics) {
                        Text(stringResource(R.string.rhythm_export_diagnostics), color = HUD_SECONDARY)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onRestart) {
                        Text(stringResource(R.string.rhythm_restart), color = HUD_TEXT)
                    }
                    TextButton(onClick = onExit) {
                        Text(stringResource(R.string.rhythm_exit), color = DANGER_TEXT)
                    }
                }
            }
        }
    }
}

/**
 * In-app diagnostics viewer: the same text the export writes, scrollable and selectable.
 * Long-press selects a passage (with copy in the selection toolbar); "Copy all" puts the
 * whole log on the clipboard. LazyColumn keeps multi-thousand-line logs from laying out
 * in one frame; selection works within the composed (visible) region.
 */
@Composable
private fun RhythmDiagnosticsLogDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.rhythm_copied)
    val dialogScope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f),
            shape = RoundedCornerShape(20.dp),
            color = CARD_BACKGROUND,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.rhythm_diagnostics_log_title),
                        color = HUD_TEXT,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        dialogScope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("rhythm diagnostics", text)))
                            Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(stringResource(R.string.rhythm_copy_all), color = HUD_ACCENT)
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.rhythm_close), color = HUD_SECONDARY)
                    }
                }
                SelectionContainer {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(text.lines()) { line ->
                            Text(
                                text = line,
                                color = HUD_TEXT,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun driftSummary(report: RhythmDriftReport): String = when (report.kind) {
    RhythmDriftKind.STABLE -> stringResource(R.string.rhythm_drift_stable)
    RhythmDriftKind.PROGRESSIVE_OVER_RUN ->
        stringResource(R.string.rhythm_drift_over, abs(report.endResidualMs), abs(report.driftPpm))
    RhythmDriftKind.PROGRESSIVE_UNDER_RUN ->
        stringResource(R.string.rhythm_drift_under, abs(report.endResidualMs), abs(report.driftPpm))
    RhythmDriftKind.STEP -> stringResource(R.string.rhythm_drift_step, report.largestStepMs)
    RhythmDriftKind.SAWTOOTH -> stringResource(R.string.rhythm_drift_sawtooth, report.maxAbsResidualMs)
    RhythmDriftKind.INSUFFICIENT_DATA -> stringResource(R.string.rhythm_drift_insufficient)
}

@Composable
private fun RhythmResultOverlay(
    result: RhythmSessionResult,
    isPractice: Boolean,
    driftReport: RhythmDriftReport?,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    onShare: () -> Unit,
    onExportDiagnostics: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF20D0F17)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            shape = RoundedCornerShape(20.dp),
            color = CARD_BACKGROUND,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(
                    text = stringResource(
                        if (isPractice) R.string.rhythm_practice_difficulty else R.string.rhythm_result_title,
                        result.difficultyName,
                    ),
                    color = HUD_ACCENT,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = String.format(Locale.US, "%,d", result.score),
                    color = HUD_TEXT,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = stringResource(
                        R.string.rhythm_accuracy,
                        String.format(Locale.US, "%.2f", result.accuracy * 100),
                    ),
                    color = HUD_TEXT,
                    fontSize = 20.sp,
                )
                Text(
                    text = rhythmResultComboText(result),
                    color = HUD_SECONDARY,
                )
                Text(
                    text = stringResource(
                        R.string.rhythm_result_judgements,
                        result.counts[RhythmJudgement.PERFECT] ?: 0,
                        result.counts[RhythmJudgement.GREAT] ?: 0,
                        result.counts[RhythmJudgement.GOOD] ?: 0,
                        result.counts[RhythmJudgement.MISS] ?: 0,
                    ),
                    color = HUD_TEXT,
                    fontSize = 13.sp,
                )
                Text(
                    text = stringResource(
                        R.string.rhythm_result_timing,
                        String.format(Locale.US, "%.1f", result.meanErrorMs),
                        result.earlyCount,
                        result.lateCount,
                    ),
                    color = HUD_SECONDARY,
                    fontSize = 13.sp,
                )
                driftReport?.let { report ->
                    Text(
                        text = driftSummary(report),
                        color = if (report.kind == RhythmDriftKind.STABLE) HUD_SECONDARY else DANGER_TEXT,
                        fontSize = 13.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onRetry) {
                        Text(stringResource(R.string.rhythm_retry))
                    }
                    OutlinedButton(onClick = onExit) {
                        Text(stringResource(R.string.rhythm_exit))
                    }
                }
                OutlinedButton(onClick = onShare, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.game_share_title), color = HUD_ACCENT)
                }
                TextButton(onClick = onExportDiagnostics) {
                    Text(stringResource(R.string.rhythm_export_diagnostics), color = HUD_SECONDARY)
                }
            }
        }
    }
}

@Composable
internal fun rhythmResultComboText(result: RhythmSessionResult): String {
    val skipped = result.skippedNoteCount
    return if (skipped > 0) {
        stringResource(R.string.rhythm_result_practice_combo, result.maxCombo, result.noteCount, skipped)
    } else {
        stringResource(R.string.rhythm_result_combo, result.maxCombo, result.noteCount)
    }
}

@Composable
private fun RhythmMessageScreen(message: String, onExit: () -> Unit, onRetry: (() -> Unit)? = null) {
    Box(
        modifier = Modifier.fillMaxSize().background(GAME_BACKGROUND),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(message, color = HUD_TEXT, style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) {
                Button(onClick = onRetry) { Text(stringResource(R.string.rhythm_restart)) }
            }
            Button(onClick = onExit) {
                Text(stringResource(R.string.rhythm_exit))
            }
        }
    }
}
