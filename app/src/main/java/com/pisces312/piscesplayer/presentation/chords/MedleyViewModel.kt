package com.pisces312.piscesplayer.presentation.chords

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.chords.ChordAnalysisMethod
import com.pisces312.piscesplayer.data.chords.ChordLibraryAnalysis
import com.pisces312.piscesplayer.data.chords.MedleyClip
import com.pisces312.piscesplayer.data.chords.MedleyLoop
import com.pisces312.piscesplayer.data.chords.MedleyRange
import com.pisces312.piscesplayer.data.chords.MedleyRepository
import com.pisces312.piscesplayer.data.chords.MedleySuggestions
import com.pisces312.piscesplayer.data.chords.SavedMedley
import com.pisces312.piscesplayer.data.chords.medleyLoops
import com.pisces312.piscesplayer.data.model.Song
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal data class MedleyEditor(
    val song: Song,
    val durationMs: Long,
    val loops: List<MedleyLoop>,
    val selection: MedleyRange,
)

internal data class MedleyUiState(
    val clips: List<MedleyClip> = emptyList(),
    val reference: MedleyClip? = null,
    val mainLoop: MedleyLoop? = null,
    val hasManualOpening: Boolean = false,
    val loading: Boolean = true,
    val openingError: Boolean = false,
    val editorLoading: Boolean = false,
    val editor: MedleyEditor? = null,
    val searching: Boolean = false,
    val suggestions: MedleySuggestions? = null,
    val searchFailed: Boolean = false,
    val saved: List<SavedMedley> = emptyList(),
    val project: SavedMedley? = null,
    val unavailableCount: Int = 0,
    val saving: Boolean = false,
    val message: Int? = null,
    val preferredMethod: ChordAnalysisMethod? = null,
)

@HiltViewModel
internal class MedleyViewModel @Inject constructor(
    private val repository: MedleyRepository,
    val libraryAnalysis: ChordLibraryAnalysis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(MedleyUiState())
    val state = mutableState.asStateFlow()
    private var boundSong: Song? = null
    private var openingJob: Job? = null
    private var editorJob: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = repository.saved()
            mutableState.update { it.copy(saved = saved) }
        }
    }

    fun bind(song: Song) {
        val previous = boundSong
        if (previous?.contentUriString == song.contentUriString && previous.dateModified == song.dateModified) return
        boundSong = song
        openSeed()
    }

    fun openSeed() {
        val song = boundSong ?: return
        startOpening(mutableState.value.preferredMethod) {
            val editor = prepareEditor(song, null)
            if (editor == null) {
                mutableState.update { it.copy(loading = false, openingError = true) }
                return@startOpening
            }
            val clip = MedleyClip(song, editor.selection)
            mutableState.update {
                it.copy(
                    clips = listOf(clip), reference = clip, mainLoop = editor.loops.firstOrNull(),
                    hasManualOpening = editor.loops.isEmpty(), loading = false,
                )
            }
            if (editor.loops.isNotEmpty()) refreshSuggestions()
        }
    }

    fun openSaved(project: SavedMedley) {
        startOpening(project.preferredMethod) {
            val songs = repository.songs().associateBy(Song::contentUriString)
            val clips = project.clips.mapNotNull { clip ->
                val song = songs[clip.uri] ?: return@mapNotNull null
                if (clip.startMs < 0 || clip.endMs <= clip.startMs ||
                    (song.duration > 0 && clip.endMs - song.duration > 200)
                ) return@mapNotNull null
                MedleyClip(song, MedleyRange(clip.startMs, clip.endMs))
            }
            mutableState.update {
                it.copy(
                    clips = clips, reference = clips.firstOrNull(), loading = false, project = project,
                    unavailableCount = project.clips.size - clips.size,
                )
            }
            refreshSuggestions()
        }
    }

    private fun startOpening(preferred: ChordAnalysisMethod?, load: suspend () -> Unit) {
        if (mutableState.value.saving) return
        openingJob?.cancel()
        searchJob?.cancel()
        closeEditor()
        mutableState.update { MedleyUiState(saved = it.saved, preferredMethod = preferred) }
        openingJob = viewModelScope.launch {
            try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not open medley")
                mutableState.update { it.copy(loading = false, openingError = true) }
            }
        }
    }

    suspend fun availableSongs(): List<Song> = repository.songs()
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    fun edit(song: Song, range: MedleyRange? = null) {
        editorJob?.cancel()
        mutableState.update { it.copy(editorLoading = true, editor = null, message = null) }
        editorJob = viewModelScope.launch {
            val editor = prepareEditor(song, range)
            mutableState.update {
                it.copy(
                    editorLoading = false, editor = editor,
                    message = if (editor == null) R.string.medley_song_unavailable else null,
                )
            }
        }
    }

    private suspend fun prepareEditor(song: Song, range: MedleyRange?): MedleyEditor? {
        val timeline = try {
            repository.timeline(song, mutableState.value.preferredMethod)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not analyze chords for medley")
            null
        }
        val duration = timeline?.durationMs ?: song.duration
        if (duration <= 0) return null
        val loops = withContext(Dispatchers.Default) { timeline?.medleyLoops().orEmpty() }
        val selection = range?.takeIf { it.endMs <= duration } ?: loops.firstOrNull()?.range
            ?: MedleyRange(0, minOf(duration, 12_000))
        return MedleyEditor(song, duration, loops, selection)
    }

    fun applyEdit(range: MedleyRange) {
        val editor = mutableState.value.editor ?: return
        val clip = MedleyClip(editor.song, range)
        val loop = editor.loops.firstOrNull { it.range == range }
        val current = mutableState.value
        val wasReference = current.reference?.key == clip.key || current.reference == null
        addClip(clip)
        closeEditor()
        if (wasReference) {
            mutableState.update { it.copy(reference = clip, mainLoop = loop, hasManualOpening = false) }
            refreshSuggestions()
        }
    }

    fun closeEditor() {
        editorJob?.cancel()
        mutableState.update { it.copy(editorLoading = false, editor = null) }
    }

    fun addClip(clip: MedleyClip) {
        mutableState.update { state ->
            val index = state.clips.indexOfFirst { it.key == clip.key }
            val clips = state.clips.toMutableList().apply {
                if (index < 0) add(clip) else this[index] = clip
            }
            state.copy(clips = clips, message = null)
        }
    }

    fun moveClip(from: String, to: String) {
        mutableState.update { state ->
            val source = state.clips.indexOfFirst { it.key == from }
            val target = state.clips.indexOfFirst { it.key == to }
            if (source < 0 || target < 0 || source == target) return@update state
            state.copy(clips = state.clips.toMutableList().apply { add(target, removeAt(source)) })
        }
    }

    fun removeClip(clip: MedleyClip) {
        val wasReference = mutableState.value.reference?.key == clip.key
        mutableState.update { state ->
            val clips = state.clips.filter { it.key != clip.key }
            if (wasReference) {
                state.copy(clips = clips, reference = clips.firstOrNull(), mainLoop = null, hasManualOpening = false)
            } else state.copy(clips = clips)
        }
        if (!wasReference) return
        if (mutableState.value.reference != null) {
            refreshSuggestions()
        } else {
            searchJob?.cancel()
            mutableState.update { it.copy(suggestions = null, searching = false, searchFailed = false) }
        }
    }

    fun refreshSuggestions() {
        val current = mutableState.value
        val reference = current.reference ?: return
        searchJob?.cancel()
        mutableState.update { it.copy(searching = true, suggestions = null, searchFailed = false) }
        searchJob = viewModelScope.launch {
            try {
                val timeline = repository.savedTimeline(reference.song, current.preferredMethod)
                val result = timeline?.let {
                    repository.suggestions(reference.song, it, reference.range, current.preferredMethod)
                }
                mutableState.update { it.copy(searching = false, suggestions = result) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not find medley suggestions")
                mutableState.update { it.copy(searching = false, searchFailed = true) }
            }
        }
    }

    fun setPreferredMethod(method: ChordAnalysisMethod?) {
        val current = mutableState.value
        if (current.loading || current.saving || current.preferredMethod == method) return
        closeEditor()
        mutableState.update { it.copy(preferredMethod = method, mainLoop = null, hasManualOpening = false) }
        refreshSuggestions()
    }

    fun save(name: String) {
        val current = mutableState.value
        val title = name.trim()
        if (current.saving || current.clips.isEmpty() || title.isBlank()) return
        mutableState.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            try {
                val project = repository.save(current.project?.id, title, current.clips, current.preferredMethod)
                mutableState.update {
                    it.copy(
                        saving = false, project = project, unavailableCount = 0, message = R.string.medley_saved,
                        saved = listOf(project) + it.saved.filter { item -> item.id != project.id },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not save medley")
                mutableState.update { it.copy(saving = false, message = R.string.medley_save_failed) }
            }
        }
    }

    fun clearMessage() = mutableState.update { it.copy(message = null) }
}
