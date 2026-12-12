package com.pisces312.piscesplayer.presentation.score

import android.content.Context
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.SOLO_CLIP_MS
import com.pisces312.piscesplayer.data.score.detectPianoSolo
import com.pisces312.piscesplayer.data.score.resampleSoloClip
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

internal data class ScoreRecommendation(val piano: Boolean, val remembered: Boolean = false)

@HiltViewModel
internal class ScoreRecommendationViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val original: OriginalAudioScoreRepository,
) : ViewModel() {
    suspend fun recommend(song: Song): ScoreRecommendation? = try {
        original.pianoMode(song, null)?.let { ScoreRecommendation(it, remembered = true) }
            ?: if (song.duration >= 12_000) classify(song) else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Timber.d(failure, "Score recommendation unavailable")
        null
    }

    private suspend fun classify(song: Song): ScoreRecommendation? = withTimeoutOrNull(3_000) {
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            val check = { job.ensureActive() }
            val uri = song.contentUriString.toUri()
            val clips = (1..5 step 2).map { sixth ->
                val start = song.duration * sixth / 6 - SOLO_CLIP_MS / 2
                val audio = RhythmPcmDecoder.decodeClip(context, uri, song.mimeType, start, SOLO_CLIP_MS, check)
                resampleSoloClip(audio.toMonoFloat(check), audio.sampleRate)
            }
            val model = context.assets.open("models/giantmidi-piano-solo.onnx").use { it.readBytes() }
            detectPianoSolo(model, clips, check)?.let { ScoreRecommendation(it) }
        }
    }
}
