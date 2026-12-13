package com.pisces312.piscesplayer.data.score

import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import com.pisces312.piscesplayer.data.game.VocalNoteProfile
import com.pisces312.piscesplayer.data.stems.StemSource
import io.github.pisces312.music.score.MelodyClef
import org.json.JSONObject

internal enum class MelodyQuantization(val ticks: Int) { SIXTEENTH(6), EIGHTH(12) }

internal data class MelodyNotation(
    val meter: Int,
    val downbeat: Int,
    val offsetMs: Int = 0,
    val quantization: MelodyQuantization = MelodyQuantization.SIXTEENTH,
    val detectTriplets: Boolean = true,
    val bpm: Int? = null,
    val pedal: Boolean = true,
    val compound: Boolean = false,
    val upper: MelodyClef? = null,
    val lower: MelodyClef? = null,
    val sightReading: Boolean = false,
) {
    init {
        require(bpm == null || bpm in 30..300)
        require(!compound || meter == 3)
        require(meter in 2..4 && downbeat in 0 until meter && offsetMs in -500..500)
    }

    companion object {
        fun estimated(input: MelodyInput) = MelodyNotation(input.beatsPerBar, input.downbeatIndex)
    }
}

internal data class MelodyVersionData(
    val input: MelodyInput,
    val notation: MelodyNotation = MelodyNotation.estimated(input),
    val profile: VocalNoteProfile = VocalNoteProfile.STANDARD,
    val stemGeneration: String? = null,
) {
    fun encode(): JSONObject = encodeMelodyInput(input)
        .put("notation", JSONObject()
            .put("meter", notation.meter)
            .put("downbeat", notation.downbeat)
            .put("offsetMs", notation.offsetMs)
            .put("quantization", notation.quantization.name)
            .put("detectTriplets", notation.detectTriplets))
        .put("profile", profile.name)
        .put("stemGeneration", stemGeneration.orEmpty())

    companion object {
        fun decode(data: JSONObject): MelodyVersionData {
            val notation = data.getJSONObject("notation")
            return MelodyVersionData(
                decodeMelodyInput(data),
                MelodyNotation(
                    notation.getInt("meter"), notation.getInt("downbeat"), notation.getInt("offsetMs"),
                    MelodyQuantization.valueOf(notation.getString("quantization")), notation.getBoolean("detectTriplets"),
                ),
                VocalNoteProfile.valueOf(data.getString("profile")),
                data.getString("stemGeneration").ifEmpty { null },
            )
        }
    }
}

internal data class SongMelody(val source: StemSource, val versions: AnalysisVersions<MelodyVersionData>)

internal fun MelodyNotation.encodePiano(): JSONObject = JSONObject()
    .put("meter", meter).put("downbeat", downbeat).put("offsetMs", offsetMs)
    .put("quantization", quantization.name).put("triplets", detectTriplets)
    .put("bpm", bpm ?: 0).put("pedal", pedal).put("compound", compound)
    .put("upper", upper?.name.orEmpty()).put("lower", lower?.name.orEmpty())
    .put("sightReading", sightReading)

internal fun decodePianoNotation(data: JSONObject) = MelodyNotation(
    data.getInt("meter"), data.getInt("downbeat"), data.getInt("offsetMs"),
    MelodyQuantization.valueOf(data.getString("quantization")), data.getBoolean("triplets"),
    data.getInt("bpm").takeIf { it > 0 }, data.getBoolean("pedal"), data.getBoolean("compound"),
    data.getString("upper").takeIf { it.isNotEmpty() }?.let(MelodyClef::valueOf),
    data.getString("lower").takeIf { it.isNotEmpty() }?.let(MelodyClef::valueOf),
    data.optBoolean("sightReading"),
)
