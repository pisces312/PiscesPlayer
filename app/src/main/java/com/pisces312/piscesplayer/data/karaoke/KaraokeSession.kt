package com.pisces312.piscesplayer.data.karaoke

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.service.player.DualPlayerEngine
import com.pisces312.piscesplayer.data.stems.StemResult
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

private const val DRAFT_STATE = "karaokeDraft"

internal sealed interface KaraokeTakeState {
    data object Idle : KaraokeTakeState
    data object Starting : KaraokeTakeState
    data object Recording : KaraokeTakeState
    data object Mixing : KaraokeTakeState
    data class Draft(val songTitle: String, val interrupted: Boolean, val saveFailed: Boolean = false) : KaraokeTakeState
    data object Saving : KaraokeTakeState
    data object Saved : KaraokeTakeState
    data object CaptureFailed : KaraokeTakeState
    data object MixFailed : KaraokeTakeState
}

internal enum class KaraokeRecordStart { STARTED, NEEDS_PLAYBACK, NEEDS_NORMAL_SPEED, UNAVAILABLE }

@androidx.annotation.OptIn(UnstableApi::class)
internal class KaraokeSession(
    private val context: Context,
    private val engine: DualPlayerEngine,
    private val scope: CoroutineScope,
    private val savedState: SavedStateHandle,
) {
    private data class Mode(val song: Song, val result: StemResult, val uri: Uri, val previousUri: Uri?)
    private var mode: Mode? = null
    private var player: Player? = null
    private var capture: KaraokeCapture? = null
    private var clockJob: Job? = null
    private val restored = savedState.get<Bundle>(DRAFT_STATE)
    private var draft = restored?.getString("file")
        ?.takeIf { it.matches(Regex("karaoke-[0-9a-f-]+\\.wav")) }
        ?.let { File(context.cacheDir, it).takeIf(File::isFile) }

    private val _isActive = MutableStateFlow(false)
    val isActive = _isActive.asStateFlow()
    private val _takeState = MutableStateFlow<KaraokeTakeState>(
        if (draft != null && restored != null) {
            KaraokeTakeState.Draft(restored.getString("title").orEmpty(), restored.getBoolean("interrupted"))
        } else KaraokeTakeState.Idle,
    )
    val takeState = _takeState.asStateFlow()

    val isCapturing: Boolean get() = capture?.let { it.end.get() == null } == true
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val currentMode = mode ?: return
            if (!matches(player, currentMode)) {
                exit(restoreTrack = false)
            } else if (!player.isPlaying) {
                requestStop(interrupted = true, lastBackingPositionMs = player.currentPosition)
            } else if (!hasNormalSpeed(player)) {
                stopRecording(interrupted = true)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            requestStop(interrupted = true, lastBackingPositionMs = oldPosition.positionMs)
        }
    }
    private val onSwap: (Player) -> Unit = { replacement ->
        stopRecording(interrupted = true)
        val currentMode = mode
        if (currentMode != null && matches(replacement, currentMode)) attach(replacement)
        else closeAfterTransition()
    }
    private val onTransition: (Player) -> Unit = { incoming ->
        stopRecording(interrupted = true)
        val currentMode = mode
        if (currentMode != null && !matches(incoming, currentMode)) closeAfterTransition()
    }

    private fun closeAfterTransition() {
        stopRecording(interrupted = true)
        val departingMode = mode ?: return
        // Engine transition callbacks iterate their listener lists in place.
        scope.launch(Dispatchers.Main) {
            if (mode === departingMode) exit(restoreTrack = false)
        }
    }

    fun enter(song: Song, result: StemResult): Boolean {
        if (mode != null) return mode?.song?.id == song.id
        val currentPlayer = engine.masterPlayer
        if (currentPlayer.currentMediaItem?.mediaId != song.id) return false
        val previousUri = engine.activeStemUri.value.takeIf { engine.isStemActiveFor(song.id) }
        val uri = Uri.fromFile(result.accompaniment)
        if (!engine.selectStem(song.id, uri)) return false

        mode = Mode(song, result, uri, previousUri)
        attach(engine.masterPlayer)
        engine.addPlayerSwapListener(onSwap)
        engine.addTransitionDisplayPlayerListener(onTransition)
        _isActive.value = true
        return true
    }

    fun exit() = exit(restoreTrack = true)

    private fun exit(restoreTrack: Boolean) {
        val previous = mode ?: return
        stopRecording(interrupted = true)
        mode = null
        _isActive.value = false
        attach(null)
        engine.removePlayerSwapListener(onSwap)
        engine.removeTransitionDisplayPlayerListener(onTransition)
        if (restoreTrack && matches(engine.masterPlayer, previous) &&
            !engine.selectStem(previous.song.id, previous.previousUri)
        ) {
            engine.selectStem(previous.song.id, null)
        }
    }

    fun restart() {
        val currentMode = mode ?: return
        val currentPlayer = player ?: return
        if (!isCapturing && matches(currentPlayer, currentMode)) {
            engine.cancelNext()
            engine.notifyExternalSeekInitiated()
            currentPlayer.seekTo(0)
            currentPlayer.play()
        }
    }

    fun startRecording(): KaraokeRecordStart {
        val currentMode = mode ?: return KaraokeRecordStart.UNAVAILABLE
        val currentPlayer = player ?: return KaraokeRecordStart.UNAVAILABLE
        if (capture != null || draft != null ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) return KaraokeRecordStart.UNAVAILABLE
        if (!matches(currentPlayer, currentMode) || !currentPlayer.isPlaying || engine.isPresentingAuxiliary) {
            return KaraokeRecordStart.NEEDS_PLAYBACK
        }
        if (!hasNormalSpeed(currentPlayer)) return KaraokeRecordStart.NEEDS_NORMAL_SPEED

        val take = KaraokeCapture(playbackClock(currentPlayer))
        capture = take
        _takeState.value = KaraokeTakeState.Starting
        clockJob = scope.launch {
            while (take.end.get() == null) {
                delay(if (take.isAligning) 5 else 20)
                if (take.end.get() != null) break
                if (!matches(currentPlayer, currentMode) || !currentPlayer.isPlaying || !hasNormalSpeed(currentPlayer)) {
                    stopRecording(interrupted = true)
                } else if (take.isAligning) {
                    take.clocks = take.clocks.add(playbackClock(currentPlayer))
                }
            }
        }
        scope.launch { recordAndMix(currentMode, take) }
        return KaraokeRecordStart.STARTED
    }

    fun stopRecording(interrupted: Boolean = false) {
        requestStop(interrupted, lastBackingPositionMs = null)
    }

    private fun requestStop(interrupted: Boolean, lastBackingPositionMs: Long?) {
        val take = capture ?: return
        take.stop(interrupted, lastBackingPositionMs = lastBackingPositionMs)
        clockJob?.cancel()
        if (_takeState.value == KaraokeTakeState.Starting || _takeState.value == KaraokeTakeState.Recording) {
            _takeState.value = KaraokeTakeState.Mixing
        }
    }

    private suspend fun recordAndMix(mode: Mode, take: KaraokeCapture) {
        val temporaryName = "karaoke-${UUID.randomUUID()}"
        val voice = File(context.cacheDir, "$temporaryName.pcm")
        val mix = File(context.cacheDir, "$temporaryName.wav")
        var mixing = false
        var keepMix = false
        try {
            val interrupted = withContext(Dispatchers.IO) {
                val jobContext = currentCoroutineContext()
                val checkCancellation = { jobContext.ensureActive() }
                RandomAccessFile(mode.result.accompaniment, "r").use { backing ->
                    val recorded = captureKaraokeVoice(voice, take, checkCancellation) {
                        scope.launch {
                            if (capture === take && isCapturing) _takeState.value = KaraokeTakeState.Recording
                        }
                    }
                    val end = checkNotNull(take.end.get())
                    val window = KaraokePcmWindow.resolve(
                        recorded.playbackClock, recorded.startNanos, end.timeNanos, recorded.frames, mode.result.frames,
                        end.lastBackingPositionMs,
                    ) ?: error("No aligned karaoke audio")
                    withContext(Dispatchers.Main.immediate) {
                        mixing = true
                        _takeState.value = KaraokeTakeState.Mixing
                    }
                    writeKaraokeMix(backing, voice, mix, window, checkCancellation)
                    end.interrupted
                }
            }
            draft = mix
            keepMix = true
            savedState[DRAFT_STATE] = Bundle().apply {
                putString("file", mix.name)
                putString("title", mode.song.title)
                putBoolean("interrupted", interrupted)
            }
            _takeState.value = KaraokeTakeState.Draft(mode.song.title, interrupted)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Karaoke recording could not be prepared")
            _takeState.value = if (mixing) KaraokeTakeState.MixFailed else KaraokeTakeState.CaptureFailed
        } finally {
            stopRecording(interrupted = true)
            capture = null
            clockJob = null
            voice.delete()
            if (!keepMix) mix.delete()
        }
    }

    fun save(folder: Uri) {
        val state = _takeState.value as? KaraokeTakeState.Draft ?: return
        val mix = draft ?: return
        _takeState.value = KaraokeTakeState.Saving
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val jobContext = currentCoroutineContext()
                    val resolver = context.contentResolver
                    val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                    val title = state.songTitle
                        .replace(Regex("""[\p{Cntrl}/\\:*?"<>|]"""), "_")
                        .take(60).trim(' ', '.').ifBlank { "Karaoke" }
                    val name = "$title - Karaoke - ${UUID.randomUUID().toString().take(8)}.wav"
                    val document = checkNotNull(DocumentsContract.createDocument(resolver, parent, "audio/wav", name))
                    try {
                        checkNotNull(resolver.openOutputStream(document, "w")).buffered().use { output ->
                            mix.inputStream().use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    jobContext.ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                    } catch (error: Exception) {
                        runCatching { DocumentsContract.deleteDocument(resolver, document) }
                        throw error
                    }
                }
                clearDraft()
                _takeState.value = KaraokeTakeState.Saved
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Karaoke export failed")
                _takeState.value = state.copy(saveFailed = true)
            }
        }
    }

    fun discard() {
        if (_takeState.value !is KaraokeTakeState.Draft) return
        clearDraft()
        _takeState.value = KaraokeTakeState.Idle
    }

    fun close() {
        exit()
        clearDraft()
    }

    private fun clearDraft() {
        draft?.delete()
        draft = null
        savedState.remove<Bundle>(DRAFT_STATE)
    }

    private fun attach(next: Player?) {
        player?.removeListener(listener)
        player = next
        next?.addListener(listener)
    }

    private fun matches(player: Player, mode: Mode): Boolean {
        val item = player.currentMediaItem ?: return false
        return item.mediaId == mode.song.id && item.localConfiguration?.uri == mode.uri &&
            engine.activeStemUri.value == mode.uri
    }

    private fun hasNormalSpeed(player: Player): Boolean =
        player.playbackParameters.speed == 1f && (player as? ExoPlayer)?.skipSilenceEnabled != true

    private fun playbackClock(player: Player): KaraokePlaybackClock =
        KaraokePlaybackClock(player.currentPosition.coerceAtLeast(0L), System.nanoTime())
}
