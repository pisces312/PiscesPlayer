package com.pisces312.piscesplayer.data.chords

import android.content.Context
import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.observer.MediaStoreObserver
import com.pisces312.piscesplayer.data.repository.MusicRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChordLibraryAnalysisTest {
    @Test
    fun `pause persists and resume starts with the unfinished song`() = runTest {
        val fixture = Fixture(backgroundScope)
        val first = song(1)
        val second = song(2)
        fixture.library.value = listOf(first, second)
        fixture.blocked += second.id
        val analysis = fixture.analysis()
        analysis.setForeground(true)
        runCurrent()
        assertThat(fixture.attempted).isEmpty()

        analysis.startOrRefresh()
        runCurrent()
        assertThat(analysis.state.value.phase).isEqualTo(ChordLibraryPhase.ANALYZING)
        assertThat(analysis.state.value.progress?.ready).isEqualTo(1)

        analysis.pause()
        runCurrent()
        assertThat(analysis.state.value.phase).isEqualTo(ChordLibraryPhase.PAUSED)
        assertThat(analysis.state.value.progress?.checked).isEqualTo(1)

        val restarted = fixture.analysis()
        restarted.setForeground(true)
        runCurrent()
        assertThat(restarted.state.value.phase).isEqualTo(ChordLibraryPhase.PAUSED)
        assertThat(fixture.attempted).containsExactly(first.id, second.id).inOrder()

        fixture.blocked.clear()
        restarted.startOrRefresh()
        runCurrent()
        assertThat(restarted.state.value.phase).isEqualTo(ChordLibraryPhase.COMPLETE)
        assertThat(restarted.state.value.progress).isEqualTo(ChordLibraryProgress(total = 2, ready = 2))
        assertThat(fixture.attempted).containsExactly(first.id, second.id, second.id).inOrder()
    }

    @Test
    fun `each method resumes its own results and failures and prepares Mini once per pass`() = runTest {
        val fixture = Fixture(backgroundScope)
        val first = song(1)
        val second = song(2)
        fixture.library.value = listOf(first, second)
        fixture.failures += second.id
        val analysis = fixture.analysis()
        analysis.setForeground(true)
        analysis.startOrRefresh(ChordAnalysisMethod.STANDARD)
        runCurrent()
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(2, ready = 1, failed = 1))

        fixture.failures.clear()
        analysis.startOrRefresh(ChordAnalysisMethod.CHORD_MINI)
        runCurrent()
        assertThat(analysis.state.value.method).isEqualTo(ChordAnalysisMethod.CHORD_MINI)
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(2, ready = 2))
        assertThat(fixture.modelPreparations).isEqualTo(1)

        val restarted = fixture.analysis()
        restarted.setForeground(true)
        runCurrent()
        assertThat(restarted.state.value.method).isEqualTo(ChordAnalysisMethod.CHORD_MINI)
        assertThat(fixture.modelPreparations).isEqualTo(1)
        assertThat(fixture.attempted).containsExactly(first.id, second.id, first.id, second.id).inOrder()

        restarted.startOrRefresh(ChordAnalysisMethod.STANDARD)
        runCurrent()
        assertThat(restarted.state.value.progress).isEqualTo(ChordLibraryProgress(2, ready = 2))
        assertThat(fixture.attempted).containsExactly(first.id, second.id, first.id, second.id, second.id).inOrder()
    }

    @Test
    fun `a model download failure leaves the whole batch pending for retry`() = runTest {
        val fixture = Fixture(backgroundScope)
        val first = song(1)
        fixture.library.value = listOf(first)
        fixture.modelFailure = true
        val analysis = fixture.analysis()
        analysis.setForeground(true)
        analysis.startOrRefresh(ChordAnalysisMethod.CHORD_MINI)
        runCurrent()
        assertThat(analysis.state.value.phase).isEqualTo(ChordLibraryPhase.MODEL_FAILED)
        assertThat(fixture.attempted).isEmpty()

        fixture.modelFailure = false
        analysis.startOrRefresh()
        runCurrent()
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(1, ready = 1))
        assertThat(fixture.attempted).containsExactly(first.id)
    }

    @Test
    fun `library events analyze new and changed sources while leaving old results and failures alone`() = runTest {
        val fixture = Fixture(backgroundScope)
        val first = song(1)
        val bad = song(2)
        val removed = song(3)
        val added = song(4)
        fixture.library.value = listOf(first, bad, removed)
        fixture.failures += bad.id
        fixture.removed += removed.id
        val analysis = fixture.analysis()
        analysis.setForeground(true)
        analysis.startOrRefresh()
        runCurrent()
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(3, ready = 1, failed = 1, removed = 1))

        fixture.library.value += added
        runCurrent()
        assertThat(fixture.attempted).containsExactly(first.id, bad.id, added.id).inOrder()

        fixture.modified[first.id] = 20L
        fixture.changes.tryEmit(Unit)
        runCurrent()
        advanceTimeBy(601L)
        runCurrent()
        assertThat(fixture.attempted).containsExactly(first.id, bad.id, added.id, first.id).inOrder()
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(4, ready = 2, failed = 1, removed = 1))

        analysis.setForeground(false)
        runCurrent()
        fixture.modified[bad.id] = 20L
        fixture.failures.clear()
        analysis.setForeground(true)
        runCurrent()
        assertThat(fixture.attempted).containsExactly(first.id, bad.id, added.id, first.id, bad.id).inOrder()
        assertThat(analysis.state.value.progress).isEqualTo(ChordLibraryProgress(4, ready = 3, removed = 1))
    }

    private class Fixture(private val scope: CoroutineScope) {
        val library = MutableStateFlow<List<Song>>(emptyList())
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val attempted = mutableListOf<String>()
        val blocked = mutableSetOf<String>()
        val failures = mutableSetOf<String>()
        val removed = mutableSetOf<String>()
        val modified = mutableMapOf<String, Long>()
        var modelPreparations = 0
        var modelFailure = false
        private val analyzed = mutableSetOf<Pair<ChordSource, ChordAnalysisMethod>>()
        private val values = mutableMapOf<String, String>()
        private val context = mockk<Context>()
        private val chords = mockk<ChordRepository>()
        private val music = mockk<MusicRepository>()
        private val mediaStore = mockk<MediaStoreObserver>()

        init {
            val preferences = mockk<SharedPreferences>()
            val editor = mockk<SharedPreferences.Editor>(relaxUnitFun = true)
            every { context.getSharedPreferences(any(), any()) } returns preferences
            every { preferences.getString(any(), any()) } answers { values[firstArg()] ?: secondArg() }
            every { preferences.contains(any()) } answers { values.containsKey(firstArg()) }
            every { preferences.edit() } returns editor
            every { editor.putString(any(), any()) } answers { editor.also { values[firstArg()] = secondArg() } }
            every { editor.remove(any()) } answers { editor.also { values.remove(firstArg()) } }
            every { music.getAudioFiles() } returns library
            every { mediaStore.mediaStoreChanges } returns changes
            every { chords.supports(any()) } returns true
            coEvery { chords.inspectCache(any(), any()) } coAnswers {
                val song = firstArg<Song>()
                val source = source(song)
                val status = when {
                    (source to secondArg<ChordAnalysisMethod>()) in analyzed -> ChordCacheStatus.AVAILABLE
                    song.id in removed -> ChordCacheStatus.REMOVED
                    else -> ChordCacheStatus.MISSING
                }
                ChordCacheEntry(source, status)
            }
            coEvery { chords.prepareChordMini(any()) } coAnswers {
                modelPreparations++
                if (modelFailure) throw IOException("Model unavailable")
                File("chordnet.onnx")
            }
            coEvery { chords.generateForLibrary(any(), any(), any(), any()) } coAnswers {
                val song = firstArg<Song>()
                attempted += song.id
                if (song.id in blocked) awaitCancellation()
                if (song.id in failures) throw IOException("Unreadable audio")
                analyzed += secondArg<ChordSource>() to thirdArg<ChordAnalysisMethod>()
                ChordCacheStatus.AVAILABLE
            }
        }

        fun analysis() = ChordLibraryAnalysis(context, { music }, { chords }, mediaStore, scope)

        private fun source(song: Song) = ChordSource(song.contentUriString, 1_000L, modified[song.id] ?: 10L)
    }

    private fun song(id: Int): Song = Song.emptySong().copy(
        id = id.toString(),
        title = "Track $id",
        contentUriString = "content://media/audio/$id",
    )
}
