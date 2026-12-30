package com.pisces312.piscesplayer.data.talkingpiano

@JvmInline
internal value class TalkingPianoTimbre private constructor(private val index: Int) {
    val program: Int? get() = index.takeIf { it >= 0 }
    val id: String get() = program?.let { "gm1:$it" } ?: "sine"

    companion object {
        private val pianoPrograms = listOf(0, 1, 4, 5)
        val instruments = (0..127)
            .filterNot { it == 47 || it in 96..103 || it in 116..127 }
            .map(::TalkingPianoTimbre)
        val GRAND_PIANO = TalkingPianoTimbre(0)
        val SINE = TalkingPianoTimbre(-1)
        val common = pianoPrograms.map(::TalkingPianoTimbre) + SINE

        fun fromId(id: String?): TalkingPianoTimbre = when (id) {
            SINE.id -> SINE
            else -> instruments.firstOrNull { it.id == id } ?: GRAND_PIANO
        }
    }
}
