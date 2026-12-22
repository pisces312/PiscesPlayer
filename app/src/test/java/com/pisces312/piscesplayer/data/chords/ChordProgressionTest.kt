package com.pisces312.piscesplayer.data.chords

import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.data.analysis.AnalysisVersionStore
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.inference.chordMiniSymbol
import io.github.pisces312.music.score.ChordSymbol
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ChordProgressionTest {
    @Test
    fun `old catalogs default to standard and different methods survive reopening`(@TempDir directory: Path) {
        val standard = ChordVersionData(timeline())
        val oldRecord = standard.encode().apply { remove("method") }
        assertThat(ChordVersionData.decode(oldRecord)).isEqualTo(standard)

        val mini = standard.copy(settings = ChordAnalysisSettings(
            source = ChordAnalysisSource.MIX, method = ChordAnalysisMethod.CHORD_MINI,
        ))
        val hpcp = standard.copy(settings = ChordAnalysisSettings(method = ChordAnalysisMethod.HPCP))
        val versions = AnalysisVersions<ChordVersionData>().add(standard).add(mini).add(hpcp)
        val fileName = "track.json"
        val source = "test-track"
        val store = AnalysisVersionStore(directory.toFile(), ChordVersionData::encode, ChordVersionData::decode)
        store.save(fileName, source, versions.select(versions.entries[1].id))
        val reopened = requireNotNull(store.load(fileName, source))
        assertThat(reopened.entries.map { it.result }).containsExactly(hpcp, mini, standard).inOrder()
        assertThat(reopened.active?.result).isEqualTo(mini)
    }

    @Test
    fun `model chord spellings map to the supported player vocabulary`() {
        assertThat(chordMiniSymbol("A#:hdim7").displayName).isEqualTo("B♭m7♭5")
        assertThat(chordMiniSymbol("Eb:maj6").displayName).isEqualTo("E♭6")
        assertThat(chordMiniSymbol("C#:minmaj7").displayName).isEqualTo("C♯m")
        assertThat(chordMiniSymbol("X")).isEqualTo(ChordSymbol.NoChord)
    }

    @Test
    fun `playhead switches at the exact start and clears at song end`() {
        val timeline = timeline()
        assertThat(timeline.indexAt(999)).isEqualTo(0)
        assertThat(timeline.indexAt(1_000)).isEqualTo(1)
        assertThat(timeline.indexAt(2_000)).isEqualTo(-1)
        assertThat(timeline.indexAt(-1)).isEqualTo(-1)
    }

    @Test
    fun `transpose moves root and slash bass without changing the original`() {
        val original = requireNotNull(ChordSymbol.parse("Bbmaj7/D"))
        assertThat(original.transposed(2).displayName).isEqualTo("Cmaj7/E")
        assertThat(original.transposed(-2).displayName).isEqualTo("A♭maj7/C")
        assertThat(original.displayName).isEqualTo("B♭maj7/D")
        assertThat(ChordSymbol.parse("C/typo")).isNull()
        assertThat(ChordSymbol.parse("N.C.")).isEqualTo(ChordSymbol.NoChord)
    }

    @Test
    fun `correction updates the preceding end and preserves unrelated segments`() {
        val timeline = timeline()
        val corrected = timeline.correct(1, 1_050, requireNotNull(ChordSymbol.parse("F#m7/A")))
        assertThat(corrected.indexAt(1_049)).isEqualTo(0)
        assertThat(corrected.indexAt(1_050)).isEqualTo(1)
        assertThat(corrected.segments[1].symbol.displayName).isEqualTo("F♯m7/A")
        assertThat(corrected.segments[1].edited).isTrue()
        assertThat(corrected.segments[0]).isEqualTo(timeline.segments[0])
        assertThat(timeline.indexAt(1_000)).isEqualTo(1)
        assertThat(runCatching { timeline.correct(1, 2_000, ChordSymbol.NoChord) }.isFailure).isTrue()
    }

    @Test
    fun `stored correction survives reopening and stale source or broken JSON returns empty`() {
        val root = Files.createTempDirectory("chord-store-test").toFile()
        try {
            val identity = ChordSource("content://song/3", 325L, 20L)
            val chart = timeline().correct(1, 1_050, ChordSymbol.NoChord)
            ChordStore(root).save(identity, chart)
            assertThat(ChordStore(root).load(identity)).isEqualTo(chart)
            assertThat(ChordStore(root).load(identity.copy(modified = 21))).isNull()
            root.listFiles()!!.single().writeText("{")
            assertThat(ChordStore(root).load(identity)).isNull()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `known chords switch on calibrated beats and silence has no chord`() {
        val rate = 22_050
        val melody = synthesize(rate, listOf(
            intArrayOf(48, 60, 64, 67), intArrayOf(45, 57, 60, 64),
            intArrayOf(43, 55, 59, 62), intArrayOf(),
        ))
        val result = ChordAnalyzer.analyze(melody, rate, beatBoundariesMs = (0L..8).map { it * 500 })
        assertThat(result.segments.map { it.startMs }).containsExactly(0L, 1_000L, 2_000L, 3_000L).inOrder()
        assertThat(result.segments.map { it.symbol.displayName }).containsExactly("C", "Am", "G", "N.C.").inOrder()
        assertThat(result.durationMs).isEqualTo(4_000L)
    }

    @Test
    fun `long audio reduces sampling before exceeding its buffer budget`() {
        val rate = 44_100
        val limit = 6_000_000L
        assertThat(chordDownsamplingFactor(rate, rate * 180L, limit)).isEqualTo(2)
        assertThat(chordDownsamplingFactor(rate, rate * 480L, limit)).isEqualTo(4)
        assertThat(runCatching { chordDownsamplingFactor(rate, rate * 1_200L, limit) }.exceptionOrNull())
            .isInstanceOf(ChordAudioTooLong::class.java)
    }

    @Test
    fun `short quiet audio does not invent a key or chord`() {
        val result = ChordAnalyzer.analyze(FloatArray(1_600), 16_000)
        assertThat(result.segments.single().symbol).isEqualTo(ChordSymbol.NoChord)
        assertThat(result.key).isNull()
        assertThat(result.durationMs).isEqualTo(100L)
    }

    private fun timeline() = ChordTimeline(2_000, listOf(
        ChordSegment(0, requireNotNull(ChordSymbol.parse("C"))),
        ChordSegment(1_000, requireNotNull(ChordSymbol.parse("G7/B"))),
    ))

    private fun synthesize(rate: Int, pitchesPerSecond: List<IntArray>): FloatArray =
        FloatArray(pitchesPerSecond.size * rate) { index ->
            val seconds = (index % rate).toDouble() / rate
            val envelope = minOf(1.0, seconds * 80, (1.0 - seconds) * 80)
            (pitchesPerSecond[index / rate].sumOf { pitch ->
                val hz = 440.0 * 2.0.pow((pitch - 69) / 12.0)
                0.10 * sin(2 * PI * hz * seconds)
            } * envelope).toFloat()
        }
}
