package com.pisces312.piscesplayer.data.metronome

internal enum class TempoPreset(val bpm: Int, private val markingRange: IntRange) {
    LARGHISSIMO(20, 20..20),
    GRAVE(34, 25..45),
    LARGO(50, 40..60),
    LENTO(55, 45..60),
    LARGHETTO(63, 60..66),
    ADAGIO(72, 66..76),
    ANDANTE(92, 76..108),
    ANDANTINO(84, 80..88),
    MODERATO(112, 108..120),
    ALLEGRETTO(120, 112..120),
    ALLEGRO(144, 120..156),
    VIVACE(162, 156..176),
    PRESTO(184, 168..200),
    PRESTISSIMO(208, 200..300);

    companion object {
        const val MIN_BPM = 20
        const val MAX_BPM = 300
        const val DEFAULT_BPM = 92

        val defaultOrder = listOf(LARGHETTO, ADAGIO, ANDANTINO, ANDANTE, MODERATO, ALLEGRETTO).let { common ->
            common + entries.filterNot { it in common }
        }

        // An exact preset should show its own term even when two traditional ranges overlap.
        fun forBpm(bpm: Int): TempoPreset? =
            entries.firstOrNull { it.bpm == bpm } ?: entries.lastOrNull { bpm in it.markingRange }
    }
}
