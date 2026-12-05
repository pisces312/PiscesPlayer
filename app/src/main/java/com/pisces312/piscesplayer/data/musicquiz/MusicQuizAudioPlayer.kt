package com.pisces312.piscesplayer.data.musicquiz

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import timber.log.Timber
import java.io.File
import java.io.IOException

/** A screen-owned player: no service, MediaSession, notification, queue, or listening statistics. */
@OptIn(UnstableApi::class)
internal class MusicQuizAudioPlayer(
    context: Context,
    private val callbacks: Callbacks,
) {
    internal interface Callbacks {
        fun onPlaybackStarted(token: Long)
        fun onClipEnded(token: Long)
        fun onPlaybackInterrupted(token: Long)
        fun onPlaybackError(token: Long)
    }

    private val appContext = context.applicationContext

    private val midiResolver = object : ResolvingDataSource.Resolver {
        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            val uri = dataSpec.uri
            if (uri.scheme != "piscesmidi") return dataSpec
            val id = uri.authority ?: uri.lastPathSegment
            val file = id?.toLongOrNull()?.let { File(appContext.filesDir, "classical/${it}.mid") }
            if (file == null || !file.isFile) {
                throw IOException("Built-in MIDI not extracted yet: $uri")
            }
            return dataSpec.buildUpon().setUri(Uri.fromFile(file)).build()
        }
    }

    private val renderersFactory = object : DefaultRenderersFactory(appContext) {
        // No video/text/camera renderers needed for a music quiz clip player.
    }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

    private val dataSourceFactory = ResolvingDataSource.Factory(
        DefaultDataSource.Factory(appContext),
        midiResolver
    )

    private var activeToken: Long? = null
    private var hasStarted = false
    private var intentionalPause = false
    private var released = false

    /** True while a clip is loaded and its end/error callback has not yet consumed the token. */
    val hasActiveClip: Boolean get() = activeToken != null

    private val listener: Player.Listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val token = activeToken ?: return
            if (isPlaying) {
                hasStarted = true
                callbacks.onPlaybackStarted(token)
                return
            }
            if (!hasStarted || intentionalPause || player.playbackState == Player.STATE_ENDED) {
                return
            }
            // Buffering, focus loss and becoming-noisy all require an explicit user resume.
            // Do not infer an intentional pause from playWhenReady: the system can clear it too.
            intentionalPause = true
            player.pause()
            callbacks.onPlaybackInterrupted(token)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val token = activeToken ?: return
            if (playbackState == Player.STATE_ENDED && hasStarted) {
                activeToken = null
                callbacks.onClipEnded(token)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val token = activeToken ?: return
            activeToken = null
            Timber.e(error, "Music quiz clip playback failed")
            callbacks.onPlaybackError(token)
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(appContext, renderersFactory)
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .build()
        .apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_GAME)
                .build(),
            true,
        )
        setHandleAudioBecomingNoisy(true)
        addListener(listener)
    }

    fun play(question: MusicQuizQuestion, token: Long, autoplay: Boolean = true) {
        if (released) return
        stop()
        activeToken = token
        hasStarted = false
        intentionalPause = false
        val clipEndMs = question.clipStartMs + question.clipDurationMs
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(question.track.playbackUri))
            .setMediaId("music_quiz_$token")
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(question.clipStartMs)
                    .setEndPositionMs(clipEndMs)
                    .build(),
            )
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        if (autoplay) {
            player.play()
        } else {
            intentionalPause = true
            player.playWhenReady = false
        }
    }

    fun pause() {
        if (released) return
        intentionalPause = true
        player.pause()
    }

    /** Plays a whole track (result-screen preview): no clipping; end/error keep the token flow. */
    fun playFull(track: MusicQuizTrack, token: Long) {
        if (released) return
        stop()
        activeToken = token
        hasStarted = false
        intentionalPause = false
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(track.playbackUri))
            .setMediaId("music_quiz_preview_$token")
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.play()
    }

    fun resume() {
        if (released || activeToken == null) return
        intentionalPause = false
        player.play()
    }

    fun stop() {
        if (released) return
        activeToken = null
        hasStarted = false
        intentionalPause = true
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        if (released) return
        stop()
        released = true
        player.removeListener(listener)
        player.release()
    }
}
