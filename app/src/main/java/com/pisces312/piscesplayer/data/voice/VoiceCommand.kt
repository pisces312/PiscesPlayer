package com.pisces312.piscesplayer.data.voice

internal enum class VoiceCommand {
    NEXT, PREVIOUS, PAUSE, STOP, RESTART, SHUFFLE, PLAY;

    companion object {
        fun fromKeyword(keyword: String): VoiceCommand? = entries.firstOrNull { it.name == keyword }
    }
}

internal fun VoiceCommand?.returnsToPriorPlayback(): Boolean = when (this) {
    null, VoiceCommand.PREVIOUS, VoiceCommand.NEXT -> true
    else -> false
}
