package com.pisces312.piscesplayer.presentation.score

import com.pisces312.piscesplayer.inference.InferenceClient
import android.content.Context
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmPcmDecoder
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.SOLO_CLIP_MS
import com.pisces312.piscesplayer.data.score.resampleSoloClip
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

internal const val MIN_SCORE_DETECTION_MS = 12_000L

internal sealed interface ScoreRecommendation {
    data class LastUsed(val piano: Boolean) : ScoreRecommendation
    data object Checking : ScoreRecommendation
    data class Detected(val outcome: ScoreDetection, val elapsedMs: Long) : ScoreRecommendation
}

internal enum class ScoreDetection(val piano: Boolean? = null) {
    PIANO(true), FULL_RECORDING(false), INCONCLUSIVE, TIMED_OUT, UNAVAILABLE,
}

@HiltViewModel
internal class ScoreRecommendationViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val original: OriginalAudioScoreRepository,
    private val inference: InferenceClient,
) : ViewModel() {
    val engineVersion = inference.installer.installedVersion

    suspend fun requestEngine(): Boolean = inference.installer.awaitEngine()

    suspend fun lastUsed(song: Song): ScoreRecommendation.LastUsed? = try {
        original.pianoMode(song, null)?.let { ScoreRecommendation.LastUsed(it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Timber.d(failure, "Last used score mode unavailable")
        null
    }

    suspend fun detect(song: Song): ScoreRecommendation.Detected {
        val started = TimeSource.Monotonic.markNow()
        val outcome = try {
            withTimeoutOrNull(3_000) { classify(song) } ?: ScoreDetection.TIMED_OUT
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Timber.d(failure, "Score recommendation unavailable")
            ScoreDetection.UNAVAILABLE
        }
        return ScoreRecommendation.Detected(outcome, started.elapsedNow().inWholeMilliseconds)
    }

    private suspend fun classify(song: Song): ScoreDetection =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            val check = { job.ensureActive() }
            val uri = song.contentUriString.toUri()
            val clips = (1..5 step 2).map { sixth ->
                val start = song.duration * sixth / 6 - SOLO_CLIP_MS / 2
                val audio = RhythmPcmDecoder.decodeClip(context, uri, song.mimeType, start, SOLO_CLIP_MS, check)
                resampleSoloClip(audio.toMonoFloat(check), audio.sampleRate)
            }
            when (inference.pianoSolo(clips)) {
                true -> ScoreDetection.PIANO
                false -> ScoreDetection.FULL_RECORDING
                null -> ScoreDetection.INCONCLUSIVE
            }
        }
}
