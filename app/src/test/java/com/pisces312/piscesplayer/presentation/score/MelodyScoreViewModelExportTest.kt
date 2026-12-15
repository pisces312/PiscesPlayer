package com.pisces312.piscesplayer.presentation.score

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.pisces312.piscesplayer.data.analysis.AnalysisVersion
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.chords.ChordSegment
import com.pisces312.piscesplayer.data.chords.ChordTimeline
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.score.MelodyInput
import com.pisces312.piscesplayer.data.score.MelodyRepository
import com.pisces312.piscesplayer.data.score.MelodyVersionData
import com.pisces312.piscesplayer.data.score.OriginalAudioScoreRepository
import com.pisces312.piscesplayer.data.score.PianoRepository
import com.pisces312.piscesplayer.data.score.SongMelody
import com.pisces312.piscesplayer.data.stems.StemSource
import io.github.pisces312.inference.game.GameNote
import io.github.pisces312.music.score.AccompanimentPattern
import io.github.pisces312.music.score.ChordKey
import io.github.pisces312.music.score.ChordSymbol
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.sound.midi.MetaMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MelodyScoreViewModelExportTest {
    private val context = mockk<Context>(relaxed = true)
    private val resolver = mockk<ContentResolver>()
    private val repository = mockk<MelodyRepository>()
    private val song = Song.emptySong().copy(id = "42", title = "My Song", contentUriString = "file:///song.mp3")

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        every { context.contentResolver } returns resolver
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `exportMidi writes the written score as SMF`() = runTest {
        val output = ByteArrayOutputStream()
        val uri = mockk<Uri>()
        every { resolver.openOutputStream(uri, "wt") } returns output
        val viewModel = loadedViewModel()
        awaitReady(viewModel)

        assertTrue(exportMidiAndAwait(viewModel, uri, "My Song", includeAccompaniment = false))

        val sequence = MidiSystem.getSequence(ByteArrayInputStream(output.toByteArray()))
        assertEquals(2, sequence.tracks.size)
        val title = (0 until sequence.tracks[0].size()).map { sequence.tracks[0][it] }
            .first { (it.message as? MetaMessage)?.type == 0x03 }
        assertEquals("My Song", String((title.message as MetaMessage).data))
        val melodyNotes = (0 until sequence.tracks[1].size()).map { sequence.tracks[1][it] }.mapNotNull {
            (it.message as? ShortMessage)?.takeIf { msg -> msg.command == ShortMessage.NOTE_ON }?.data1
        }
        assertEquals(listOf(72), melodyNotes)
    }

    @Test
    fun `exportMidi with backing writes transposed accompaniment track`() = runTest {
        val output = ByteArrayOutputStream()
        val uri = mockk<Uri>()
        every { resolver.openOutputStream(uri, "wt") } returns output
        val viewModel = loadedViewModel()
        awaitReady(viewModel)

        assertTrue(exportMidiAndAwait(
            viewModel, uri, "My Song", includeAccompaniment = true,
            pattern = AccompanimentPattern.BASS_CHORD, transpose = 2,
        ))

        val sequence = MidiSystem.getSequence(ByteArrayInputStream(output.toByteArray()))
        assertEquals(3, sequence.tracks.size)
        val backing = (0 until sequence.tracks[2].size()).map { sequence.tracks[2][it] }.mapNotNull {
            (it.message as? ShortMessage)?.takeIf { msg -> msg.command == ShortMessage.NOTE_ON }?.data1
        }
        assertTrue(38 in backing)
    }

    @Test
    fun `exportMidi reports failure when the output stream cannot be opened`() = runTest {
        val uri = mockk<Uri>()
        every { resolver.openOutputStream(uri, "wt") } returns null
        val viewModel = loadedViewModel()
        awaitReady(viewModel)

        assertFalse(exportMidiAndAwait(viewModel, uri, "My Song", includeAccompaniment = false))
    }

    @Test
    fun `exportMidi skips backing export when the score has no chords`() = runTest {
        val uri = mockk<Uri>()
        val viewModel = loadedViewModel(withChords = false)
        awaitReady(viewModel)

        viewModel.exportMidi(uri, "My Song", true, AccompanimentPattern.BLOCK, 0) {}

        verify(exactly = 0) { resolver.openOutputStream(any(), any()) }
        assertFalse(viewModel.exporting.value)
    }

    private fun exportMidiAndAwait(
        viewModel: MelodyScoreViewModel,
        uri: Uri,
        title: String,
        includeAccompaniment: Boolean,
        pattern: AccompanimentPattern = AccompanimentPattern.BLOCK,
        transpose: Int = 0,
    ): Boolean {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Boolean?>(null)
        viewModel.exportMidi(uri, title, includeAccompaniment, pattern, transpose) { saved ->
            result.set(saved)
            latch.countDown()
        }
        assertTrue("Timed out waiting for MIDI export", latch.await(5, TimeUnit.SECONDS))
        return requireNotNull(result.get())
    }

    private suspend fun awaitReady(viewModel: MelodyScoreViewModel) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.state.first { it is MelodyScoreState.Ready } }
        }
    }

    private fun loadedViewModel(withChords: Boolean = true): MelodyScoreViewModel {
        val chords = if (withChords) {
            ChordTimeline(2_000, listOf(ChordSegment(0, ChordSymbol(0, bass = null))), ChordKey(0, false))
        } else null
        val input = MelodyInput(
            2_000, listOf(0, 500, 1_000, 1_500, 2_000), 0, 4,
            listOf(GameNote(0.0, 1.0, 72)), chords,
        )
        val version = MelodyVersionData(input)
        coEvery { repository.open(song) } returns SongMelody(
            StemSource(song.contentUriString, "song.mp3", 10, 1),
            AnalysisVersions(activeId = "v1", entries = listOf(
                AnalysisVersion("v1", "", 1, version),
            )),
        )
        coEvery { repository.loadChords(song, any()) } returns chords
        val viewModel = MelodyScoreViewModel(
            context, repository, mockk(relaxed = true), mockk(relaxed = true), SavedStateHandle(),
        )
        viewModel.load(song)
        return viewModel
    }
}
