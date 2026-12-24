package com.pisces312.piscesplayer.data.chords

import com.google.common.truth.Truth.assertThat
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.inference.smoothedChordIndex
import io.github.pisces312.music.score.ChordSymbol
import java.nio.FloatBuffer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class ChordVersionMethodTest {
    @Test
    fun `old versions decode with compatible method and smoothing defaults`() {
        val mini = version(ChordAnalysisMethod.CHORD_MINI, 0, ChordMiniSmoothing.RAW)
        assertThat(ChordVersionData.decode(mini.encode())).isEqualTo(mini)
        val oldMini = mini.encode().apply { remove("miniSmoothingFrames") }
        assertThat(ChordVersionData.decode(oldMini).settings.miniSmoothing).isEqualTo(ChordMiniSmoothing.STANDARD)
        val legacy = oldMini.apply { remove("method") }
        assertThat(ChordVersionData.decode(legacy).settings.method).isEqualTo(ChordAnalysisMethod.STANDARD)
    }

    @Test
    fun `method priority prefers the active matching edit then newest matching and falls back to active`() {
        val editedMini = version(ChordAnalysisMethod.CHORD_MINI, 0)
        val newerMini = version(ChordAnalysisMethod.CHORD_MINI, 2, ChordMiniSmoothing.LIGHT)
        val standard = version(ChordAnalysisMethod.STANDARD, 4)
        val versions = AnalysisVersions<ChordVersionData>().add(editedMini, "Edit")
        val editedId = requireNotNull(versions.activeId)
        val saved = versions.add(newerMini).add(standard)

        assertThat(saved.timelineFor(ChordAnalysisMethod.CHORD_MINI)).isEqualTo(newerMini.timeline)
        assertThat(saved.select(editedId).timelineFor(ChordAnalysisMethod.CHORD_MINI)).isEqualTo(editedMini.timeline)
        assertThat(saved.timelineFor(ChordAnalysisMethod.HPCP)).isEqualTo(standard.timeline)
        assertThat(saved.active?.result).isEqualTo(standard)
        assertThat(cacheStatus(saved, ChordAnalysisMethod.CHORD_MINI)).isEqualTo(ChordCacheStatus.AVAILABLE)
        assertThat(cacheStatus(saved, ChordAnalysisMethod.HPCP)).isEqualTo(ChordCacheStatus.MISSING)
        assertThat(cacheStatus(AnalysisVersions(), ChordAnalysisMethod.HPCP)).isEqualTo(ChordCacheStatus.REMOVED)
    }

    @Test
    fun `smoothed labels use the selected frame radius and stay within the model window`() {
        val logits = FloatBuffer.allocate(216 * 170)
        for (frame in 0 until 216) logits.put(frame * 170 + 1, 2f)
        logits.put(20 * 170 + 2, 7f)
        for (frame in 108..112) logits.put(frame * 170 + 2, 100f)

        assertThat(smoothedChordIndex(logits, 20, ChordMiniSmoothing.RAW)).isEqualTo(2)
        assertThat(smoothedChordIndex(logits, 20, ChordMiniSmoothing.LIGHT)).isEqualTo(1)
        assertThat(smoothedChordIndex(logits, 107, ChordMiniSmoothing.STANDARD)).isEqualTo(1)
    }

    @Test
    fun `old medleys open with active version priority and new medleys retain their preference`() {
        val old = Json.decodeFromString<SavedMedley>("""{"id":"1","name":"Mix","clips":[]}""")
        assertThat(old.preferredMethod).isNull()
        val new = old.copy(preferredMethod = ChordAnalysisMethod.HPCP)
        assertThat(Json.decodeFromString<SavedMedley>(Json.encodeToString(new))).isEqualTo(new)
    }

    private fun version(method: ChordAnalysisMethod, root: Int, smoothing: ChordMiniSmoothing = ChordMiniSmoothing.STANDARD) =
        ChordVersionData(
            ChordTimeline(1_000L, listOf(ChordSegment(0L, ChordSymbol(root)))),
            ChordAnalysisSettings(method = method, miniSmoothing = smoothing),
        )
}
