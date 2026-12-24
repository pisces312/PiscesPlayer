package com.pisces312.piscesplayer.data.chords

import android.content.Context
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.observer.MediaStoreObserver
import com.pisces312.piscesplayer.data.repository.MusicRepository
import com.pisces312.piscesplayer.di.AppScope
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class ChordLibraryPhase { IDLE, CHECKING, DOWNLOADING, ANALYZING, PAUSED, COMPLETE, FAILED, MODEL_FAILED }

internal data class ChordLibraryProgress(
    val total: Int,
    val ready: Int = 0,
    val failed: Int = 0,
    val removed: Int = 0,
) {
    val checked get() = ready + failed + removed
}

internal data class ChordLibraryState(
    val phase: ChordLibraryPhase,
    val progress: ChordLibraryProgress? = null,
    val currentTitle: String? = null,
    val method: ChordAnalysisMethod = ChordAnalysisMethod.STANDARD,
    val modelDownload: Float? = null,
)

@Singleton
@OptIn(FlowPreview::class)
internal class ChordLibraryAnalysis @Inject constructor(
    @ApplicationContext context: Context,
    private val music: Lazy<MusicRepository>,
    private val chords: Lazy<ChordRepository>,
    private val mediaStore: MediaStoreObserver,
    @AppScope scope: CoroutineScope,
) {
    private enum class Mode { IDLE, ACTIVE, PAUSED }
    private data class Request(val mode: Mode, val method: ChordAnalysisMethod, val revision: Long = 0L)

    private val preferences = context.getSharedPreferences("chord-library-analysis", Context.MODE_PRIVATE)
    private val initialMode = when (preferences.getString("mode", null)) {
        Mode.ACTIVE.name -> Mode.ACTIVE
        Mode.PAUSED.name -> Mode.PAUSED
        else -> Mode.IDLE
    }
    private val initialMethod = preferences.getString("method", null).let { name ->
        ChordAnalysisMethod.entries.firstOrNull { it.name == name } ?: ChordAnalysisMethod.STANDARD
    }
    private val requests = MutableStateFlow(Request(initialMode, initialMethod))
    private val foreground = MutableStateFlow(false)
    private val mutableState = MutableStateFlow(ChordLibraryState(initialMode.phase(), method = initialMethod))
    private var lastStartedRevision = 0L
    val state = mutableState.asStateFlow()

    init {
        scope.launch {
            combine(foreground, requests) { visible, request -> visible to request }
                .collectLatest { (visible, request) ->
                    if (mutableState.value.method != request.method) {
                        mutableState.value = ChordLibraryState(request.mode.phase(), method = request.method)
                    }
                    if (request.mode != Mode.ACTIVE) {
                        mutableState.update { it.copy(phase = request.mode.phase(), currentTitle = null, modelDownload = null) }
                    } else if (visible) {
                        observeLibrary(request)
                    }
                }
        }
    }

    fun setForeground(visible: Boolean) {
        foreground.value = visible
    }

    fun needsModelDownload(method: ChordAnalysisMethod) =
        method == ChordAnalysisMethod.CHORD_MINI && !chords.get().hasChordMiniModel()

    fun startOrRefresh(method: ChordAnalysisMethod = requests.value.method) = request(Mode.ACTIVE, method)

    fun pause() = request(Mode.PAUSED, requests.value.method)

    private fun request(mode: Mode, method: ChordAnalysisMethod) {
        val current = requests.value
        preferences.edit().putString("mode", mode.name).putString("method", method.name).apply()
        requests.value = Request(mode, method, current.revision + 1)
    }

    private suspend fun observeLibrary(request: Request) {
        try {
            val repository = chords.get()
            val songs = music.get().getAudioFiles().map { it.chordLibrarySongs(repository::supports) }
                .distinctUntilChangedBy { tracks -> tracks.map { it.contentUriString to it.dateModified }.toSet() }
            val changes = mediaStore.mediaStoreChanges.debounce(600L).onStart { emit(Unit) }
            mutableState.update { it.copy(phase = ChordLibraryPhase.CHECKING, currentTitle = null) }
            combine(songs, changes) { tracks, _ -> tracks }
                .conflate()
                .collect {
                    val retryFailures = request.revision != lastStartedRevision
                    lastStartedRevision = request.revision
                    analyze(it, repository, request.method, retryFailures)
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not check the library for chord analysis")
            mutableState.update { it.copy(phase = ChordLibraryPhase.FAILED, currentTitle = null) }
        }
    }

    private suspend fun analyze(
        songs: List<Song>,
        repository: ChordRepository,
        method: ChordAnalysisMethod,
        retryFailures: Boolean,
    ) {
        mutableState.update { it.copy(phase = ChordLibraryPhase.CHECKING, currentTitle = null) }
        var progress = ChordLibraryProgress(songs.size)
        val pending = mutableListOf<Pair<Song, ChordSource>>()
        for (song in songs) {
            currentCoroutineContext().ensureActive()
            val entry = try {
                repository.inspectCache(song, method)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not read a cached chord analysis")
                progress = progress.copy(failed = progress.failed + 1)
                continue
            }
            when (entry.status) {
                ChordCacheStatus.AVAILABLE -> progress = progress.copy(ready = progress.ready + 1)
                ChordCacheStatus.REMOVED -> progress = progress.copy(removed = progress.removed + 1)
                ChordCacheStatus.MISSING -> if (
                    !retryFailures && preferences.getString(failureKey(method, entry.source), null) == entry.source.stamp()
                ) {
                    progress = progress.copy(failed = progress.failed + 1)
                } else {
                    pending += song to entry.source
                }
            }
        }
        val model = if (method == ChordAnalysisMethod.CHORD_MINI && pending.isNotEmpty()) {
            try {
                repository.prepareChordMini { fraction ->
                    if (fraction != null) {
                        mutableState.value = ChordLibraryState(ChordLibraryPhase.DOWNLOADING, progress,
                            method = method, modelDownload = fraction)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not prepare ChordMini for the library")
                mutableState.value = ChordLibraryState(ChordLibraryPhase.MODEL_FAILED, progress, method = method)
                return
            }
        } else null
        for ((song, source) in pending) {
            currentCoroutineContext().ensureActive()
            mutableState.value = ChordLibraryState(ChordLibraryPhase.ANALYZING, progress, song.title, method)
            val key = failureKey(method, source)
            try {
                val result = repository.generateForLibrary(song, source, method, model)
                progress = if (result == ChordCacheStatus.AVAILABLE) progress.copy(ready = progress.ready + 1)
                    else progress.copy(removed = progress.removed + 1)
                if (preferences.contains(key)) preferences.edit().remove(key).apply()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Timber.w(error, "Could not analyze a song for the chord library")
                preferences.edit().putString(key, source.stamp()).apply()
                progress = progress.copy(failed = progress.failed + 1)
            }
            mutableState.update { it.copy(progress = progress) }
        }
        mutableState.value = ChordLibraryState(ChordLibraryPhase.COMPLETE, progress, method = method)
    }

    // Keep the original Standard DSP failure keys for existing installations.
    private fun failureKey(method: ChordAnalysisMethod, source: ChordSource) =
        if (method == ChordAnalysisMethod.STANDARD) source.fileName else "${method.name}/${source.fileName}"

    private fun Mode.phase(): ChordLibraryPhase = when (this) {
        Mode.IDLE -> ChordLibraryPhase.IDLE
        Mode.ACTIVE -> ChordLibraryPhase.CHECKING
        Mode.PAUSED -> ChordLibraryPhase.PAUSED
    }
}
