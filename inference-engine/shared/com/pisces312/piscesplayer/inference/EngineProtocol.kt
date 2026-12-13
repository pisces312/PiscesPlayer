package com.pisces312.piscesplayer.inference

import io.github.pisces312.inference.game.GameNote
import io.github.pisces312.inference.score.PianoEvent
import io.github.pisces312.inference.score.PianoInterval
import java.io.DataInputStream
import java.io.DataOutputStream

internal const val ENGINE_PACKAGE = "com.pisces312.piscesplayer.inference"
internal const val ENGINE_PROTOCOL = 1
internal const val ENGINE_PROTOCOL_KEY = "piscesplayer.inference.protocol"
internal const val ENGINE_RELEASE_PREFIX = "engine-ort-"
internal const val ENGINE_LAUNCH_REPLY = "piscesplayer.inference.launch_reply"

internal object EngineTask {
    const val STEMS = 1
    const val BASIC_PITCH = 2
    const val TRANSKUN = 3
    const val GAME_VOCAL = 4
    const val GAME_BENCHMARK = 5
    const val PIANO_SOLO = 6
}

internal val transkunInputs = listOf("encoder.onnx", "projection.onnx", "attributes.onnx", "mel.f32", "windows.f32")

internal fun DataOutputStream.writeNotes(notes: List<GameNote>) {
    writeInt(notes.size)
    for (note in notes) {
        writeDouble(note.start)
        writeDouble(note.end)
        writeInt(note.pitch)
    }
}

internal fun DataInputStream.readNotes(): List<GameNote> =
    List(readInt()) { GameNote(readDouble(), readDouble(), readInt()) }

internal fun DataOutputStream.writePianoEvents(events: List<PianoEvent>) {
    writeInt(events.size)
    for (event in events) {
        writeInt(event.interval.symbol)
        writeInt(event.interval.from)
        writeInt(event.interval.to)
        writeInt(event.velocity)
        writeDouble(event.start)
        writeDouble(event.end)
        writeBoolean(event.onset)
        writeBoolean(event.offset)
    }
}

internal fun DataInputStream.readPianoEvents(): List<PianoEvent> =
    List(readInt()) {
        PianoEvent(PianoInterval(readInt(), readInt(), readInt()), readInt(), readDouble(), readDouble(),
            readBoolean(), readBoolean())
    }

internal fun DataOutputStream.writeSamples(samples: FloatArray) {
    writeInt(samples.size)
    for (sample in samples) writeFloat(sample)
}

internal fun DataInputStream.readSamples(): FloatArray = FloatArray(readInt()) { readFloat() }
