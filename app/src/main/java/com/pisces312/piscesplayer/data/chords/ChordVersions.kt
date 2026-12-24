package com.pisces312.piscesplayer.data.chords

import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import org.json.JSONObject

internal enum class ChordAnalysisMethod { CHORD_MINI, STANDARD, HPCP }
internal enum class ChordAnalysisSource { AUTO, MIX }
internal enum class ChordChangeRate(val cost: Float) { STABLE(0.64f), STANDARD(0.32f), SENSITIVE(0.16f) }
internal enum class ChordMiniSmoothing(val frames: Int) {
    RAW(1), LIGHT(5), STANDARD(9);

    companion object {
        fun fromFrames(frames: Int) = entries.firstOrNull { it.frames == frames } ?: STANDARD
    }
}

internal data class ChordAnalysisSettings(
    val source: ChordAnalysisSource = ChordAnalysisSource.AUTO,
    val changeRate: ChordChangeRate = ChordChangeRate.STANDARD,
    val method: ChordAnalysisMethod = ChordAnalysisMethod.STANDARD,
    val miniSmoothing: ChordMiniSmoothing = ChordMiniSmoothing.STANDARD,
)

internal data class ChordVersionData(
    val timeline: ChordTimeline,
    val settings: ChordAnalysisSettings = ChordAnalysisSettings(),
    val stemGeneration: String? = null,
) {
    fun encode(): JSONObject = encodeChordTimeline(timeline)
        .put("sourceOption", settings.source.name)
        .put("changeRate", settings.changeRate.name)
        .put("method", settings.method.name)
        .apply {
            if (settings.method == ChordAnalysisMethod.CHORD_MINI) put("miniSmoothingFrames", settings.miniSmoothing.frames)
        }
        .put("stemGeneration", stemGeneration.orEmpty())

    companion object {
        fun decode(data: JSONObject) = ChordVersionData(
            decodeChordTimeline(data),
            ChordAnalysisSettings(
                ChordAnalysisSource.valueOf(data.getString("sourceOption")),
                ChordChangeRate.valueOf(data.getString("changeRate")),
                ChordAnalysisMethod.entries.firstOrNull { it.name == data.optString("method") }
                    ?: ChordAnalysisMethod.STANDARD,
                ChordMiniSmoothing.fromFrames(data.optInt("miniSmoothingFrames")),
            ),
            data.getString("stemGeneration").ifEmpty { null },
        )
    }
}

internal data class SongChords(val source: ChordSource, val versions: AnalysisVersions<ChordVersionData>)

internal fun AnalysisVersions<ChordVersionData>.timelineFor(preferred: ChordAnalysisMethod?): ChordTimeline? {
    val selected = active
    val matching = if (preferred != null && selected?.result?.settings?.method != preferred) {
        entries.firstOrNull { it.result.settings.method == preferred }
    } else null
    return (matching ?: selected)?.result?.timeline
}
