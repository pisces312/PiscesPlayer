package com.pisces312.piscesplayer.presentation.score

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.pisces312.piscesplayer.data.score.AccompanimentPattern
import com.pisces312.piscesplayer.data.score.MelodyScore
import com.pisces312.piscesplayer.data.score.ScoreAudition
import com.pisces312.piscesplayer.data.score.writeScoreMidi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@OptIn(UnstableApi::class)
internal class ScoreMidiPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val pauseOriginal: () -> Unit,
    private val onError: () -> Unit,
) {
    var mode by mutableStateOf<ScoreAudition?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var measureIndex by mutableIntStateOf(0)
        private set

    private var player: ExoPlayer? = null
    private var file: File? = null
    private var task: Job? = null
    private var measurePositions = emptyList<Long>()
    private var startMeasure = 0
    private var pendingPlay = false
    private var pattern = AccompanimentPattern.BLOCK
    private var transpose = 0

    fun toggle(
        score: MelodyScore,
        next: ScoreAudition,
        index: Int,
        pattern: AccompanimentPattern,
        transpose: Int,
    ) {
        this.pattern = pattern
        this.transpose = transpose
        if (mode == next) {
            val engine = player ?: return
            if (engine.playWhenReady) engine.pause()
            else {
                pauseOriginal()
                if (engine.playbackState == Player.STATE_ENDED) engine.seekTo(0)
                engine.play()
            }
            return
        }
        start(score, next, index, play = true)
    }

    private fun start(score: MelodyScore, next: ScoreAudition, index: Int, play: Boolean) {
        stop()
        if (play) pauseOriginal()
        pendingPlay = play
        startMeasure = index
        mode = next
        loading = true
        measureIndex = index
        val pattern = this.pattern
        val transpose = this.transpose
        task = scope.launch {
            var pendingFile: File? = null
            try {
                val scoreMidi = withContext(Dispatchers.IO) {
                    writeScoreMidi(score, next, index, pattern, transpose).also { midi ->
                        pendingFile = File.createTempFile("score-audition-", ".mid", context.cacheDir)
                        requireNotNull(pendingFile).writeBytes(midi.bytes)
                    }
                }
                file = pendingFile
                pendingFile = null
                measurePositions = scoreMidi.measurePositionsMs
                val renderers = DefaultRenderersFactory(context)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                val engine = ExoPlayer.Builder(context, renderers).build()
                player = engine
                engine.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                    true,
                )
                engine.setHandleAudioBecomingNoisy(true)
                engine.addListener(object : Player.Listener {
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        playing = playWhenReady
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) loading = false
                        if (playbackState == Player.STATE_ENDED) {
                            loading = false
                            engine.pause()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        fail(error)
                    }
                })
                engine.setMediaItem(MediaItem.fromUri(Uri.fromFile(requireNotNull(file))))
                engine.prepare()
                if (play) {
                    pauseOriginal()
                    engine.play()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                fail(error)
            } finally {
                pendingFile?.delete()
            }
        }
    }

    fun updateArrangement(score: MelodyScore, pattern: AccompanimentPattern, transpose: Int) {
        val rebuild = this.transpose != transpose || mode?.usesHarmony == true
        this.pattern = pattern
        this.transpose = transpose
        if (rebuild) seek(score, measureIndex)
    }

    fun seek(score: MelodyScore, index: Int) {
        val audition = mode ?: return
        start(score, audition, index, play = player?.playWhenReady ?: pendingPlay)
    }

    fun refreshPosition() {
        val engine = player ?: return
        if (engine.playbackState != Player.STATE_READY) return
        val index = measurePositions.binarySearch(engine.currentPosition)
        measureIndex = startMeasure + if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun stop() {
        task?.cancel()
        task = null
        player?.release()
        player = null
        file?.delete()
        file = null
        measurePositions = emptyList()
        pendingPlay = false
        mode = null
        loading = false
        playing = false
    }

    private fun fail(error: Exception) {
        Timber.w(error, "Score MIDI audition failed")
        stop()
        onError()
    }
}
