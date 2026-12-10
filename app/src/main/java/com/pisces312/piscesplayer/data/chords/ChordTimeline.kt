package com.pisces312.piscesplayer.data.chords

private val pitchNames = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
private val naturalPitch = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
private val pitchPattern = Regex("[A-Ga-g][#b♯♭]?")

internal enum class ChordQuality(val suffix: String, val intervals: List<Int>) {
    MAJOR("", listOf(0, 4, 7)),
    MINOR("m", listOf(0, 3, 7)),
    DOMINANT_SEVENTH("7", listOf(0, 4, 7, 10)),
    MAJOR_SEVENTH("maj7", listOf(0, 4, 7, 11)),
    MINOR_SEVENTH("m7", listOf(0, 3, 7, 10)),
    DIMINISHED("dim", listOf(0, 3, 6)),
    AUGMENTED("aug", listOf(0, 4, 8)),
    SUSPENDED_SECOND("sus2", listOf(0, 2, 7)),
    SUSPENDED_FOURTH("sus4", listOf(0, 5, 7)),
    HALF_DIMINISHED("m7♭5", listOf(0, 3, 6, 10)),
    DIMINISHED_SEVENTH("dim7", listOf(0, 3, 6, 9)),
    SIXTH("6", listOf(0, 4, 7, 9)),
    MINOR_SIXTH("m6", listOf(0, 3, 7, 9)),
    ADD_NINTH("add9", listOf(0, 4, 7, 2)),
}

internal data class ChordSymbol(
    val root: Int,
    val quality: ChordQuality = ChordQuality.MAJOR,
    val bass: Int? = null,
) {
    init {
        require(root in 0..11 || (root == -1 && quality == ChordQuality.MAJOR && bass == null))
        require(bass == null || (bass in 0..11 && bass != root))
    }

    val displayName: String
        get() = if (root == -1) "N.C." else buildString {
            append(pitchNames[root])
            append(quality.suffix)
            bass?.let { append('/').append(pitchNames[it]) }
        }

    fun transposed(semitones: Int): ChordSymbol {
        if (root == -1 || semitones % 12 == 0) return this
        val shift = semitones.mod(12)
        return ChordSymbol((root + shift) % 12, quality, bass?.let { (it + shift) % 12 })
    }

    companion object {
        val NoChord = ChordSymbol(-1)
        private val aliases = mapOf(
            "maj" to ChordQuality.MAJOR, "min" to ChordQuality.MINOR,
            "min7" to ChordQuality.MINOR_SEVENTH, "M7" to ChordQuality.MAJOR_SEVENTH,
            "m7b5" to ChordQuality.HALF_DIMINISHED, "sus" to ChordQuality.SUSPENDED_FOURTH,
        )

        fun parse(text: String): ChordSymbol? {
            val value = text.trim()
            if (value.equals("N", ignoreCase = true) || value.equals("N.C.", ignoreCase = true)) return NoChord
            val rootMatch = pitchPattern.find(value)?.takeIf { it.range.first == 0 } ?: return null
            val root = parsePitch(rootMatch.value)
            val parts = value.substring(rootMatch.value.length).split('/', limit = 2)
            val quality = aliases[parts[0]] ?: ChordQuality.entries.find { it.suffix == parts[0] } ?: return null
            val bass = parts.getOrNull(1)?.let { if (pitchPattern.matches(it)) parsePitch(it) else return null }
            return ChordSymbol(root, quality, bass?.takeIf { it != root })
        }

        private fun parsePitch(value: String): Int {
            val accidental = when (value.getOrNull(1)) {
                '#', '♯' -> 1
                'b', '♭' -> -1
                else -> 0
            }
            return (naturalPitch.getValue(value[0].uppercaseChar()) + accidental).mod(12)
        }
    }
}

internal data class ChordKey(val tonic: Int, val minor: Boolean) {
    init {
        require(tonic in 0..11)
    }

    fun displayName(semitones: Int): String = pitchNames[(tonic + semitones.mod(12)) % 12]

    fun degree(chord: ChordSymbol): String? {
        if (chord == ChordSymbol.NoChord) return null
        val offset = (chord.root - tonic).mod(12)
        val degree = if (minor) {
            listOf("I", "♭II", "II", "III", "♯III", "IV", "♭V", "V", "VI", "♯VI", "VII", "♯VII")[offset]
        } else {
            listOf("I", "♭II", "II", "♭III", "III", "IV", "♭V", "V", "♭VI", "VI", "♭VII", "VII")[offset]
        }
        return when (chord.quality) {
            ChordQuality.MINOR -> degree.lowercase()
            ChordQuality.MINOR_SEVENTH -> "${degree.lowercase()}7"
            ChordQuality.MINOR_SIXTH -> "${degree.lowercase()}6"
            ChordQuality.DIMINISHED -> "${degree.lowercase()}°"
            ChordQuality.DIMINISHED_SEVENTH -> "${degree.lowercase()}°7"
            ChordQuality.HALF_DIMINISHED -> "${degree.lowercase()}ø7"
            else -> degree + chord.quality.suffix
        }
    }
}

internal data class ChordSegment(
    val startMs: Long,
    val symbol: ChordSymbol,
    val uncertain: Boolean = false,
    val edited: Boolean = false,
)

internal data class ChordTimeline(
    val durationMs: Long,
    val segments: List<ChordSegment>,
    val key: ChordKey? = null,
    val fromAccompaniment: Boolean = false,
) {
    init {
        require(durationMs > 0 && segments.firstOrNull()?.startMs == 0L && segments.last().startMs < durationMs)
        require(segments.zipWithNext().all { (left, right) -> left.startMs < right.startMs })
    }

    fun indexAt(positionMs: Long): Int {
        if (positionMs !in 0 until durationMs) return -1
        val result = segments.binarySearchBy(positionMs, selector = ChordSegment::startMs)
        return if (result >= 0) result else -result - 2
    }

    fun startRange(index: Int): LongRange {
        val next = segments.getOrNull(index + 1)?.startMs ?: durationMs
        return if (index == 0) 0L..0L else (segments[index - 1].startMs + 1) until next
    }

    fun correct(index: Int, startMs: Long, symbol: ChordSymbol): ChordTimeline {
        require(startMs in startRange(index))
        val newSegment = ChordSegment(startMs, symbol, edited = true)
        return copy(segments = segments.toMutableList().apply { this[index] = newSegment })
    }
}
