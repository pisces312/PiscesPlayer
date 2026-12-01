package com.pisces312.piscesplayer.data.metronome

internal enum class TempoPreset(val startsAt: Int, val bpm: Int?) {
    LARGO(40, 50),
    LARGHETTO(60, null),
    ADAGIO(66, 72),
    ANDANTE(76, 92),
    MODERATO(108, 112),
    ALLEGRO(120, 144),
    PRESTO(168, 184),
    PRESTISSIMO(200, null);

    companion object {
        const val MIN_BPM = 30
        const val MAX_BPM = 300
        const val DEFAULT_BPM = 92

        val common = entries.filter { it.bpm != null }

        fun forBpm(bpm: Int): TempoPreset? =
            if (bpm > 208) null else entries.lastOrNull { bpm >= it.startsAt }
    }
}
