package com.pisces312.piscesplayer.data.game

import java.io.File
import java.nio.channels.FileChannel

internal fun inferVocalGame(
    directory: File,
    wav: FileChannel,
    checkCancellation: () -> Unit = {},
    profile: VocalNoteProfile = VocalNoteProfile.STANDARD,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): GameInference = GameWav.open(wav, checkCancellation).use { audio ->
    inferGame(
        directory = directory,
        frames = audio.frames,
        readWindow = { start, end -> audio.read(start, end, checkCancellation) },
        filterNotes = { window, notes -> filterVocalNotes(window, notes, profile) },
        checkCancellation = checkCancellation,
        onProgress = onProgress,
    )
}
