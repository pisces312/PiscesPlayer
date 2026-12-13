package com.pisces312.piscesplayer.data.backup.creative

import android.content.Context
import com.pisces312.piscesplayer.data.backup.restore.PendingSongRef
import com.pisces312.piscesplayer.data.backup.restore.PlaylistSongMatcher
import com.pisces312.piscesplayer.data.database.SongSummary
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.rhythm.RhythmChartExport
import com.pisces312.piscesplayer.data.stems.StemSeparation
import com.pisces312.piscesplayer.data.stems.StemSource
import java.io.File

internal class CreativeSongIndex(
    private val context: Context,
    songs: List<Song>,
    private val separation: StemSeparation,
    private val check: () -> Unit,
) {
    val byId = songs.associateBy(Song::id)
    val byKey = songs.associateBy { StemSource(it.contentUriString, "", 0, 0).key }
    private val byPath = songs.filter { it.path.isNotBlank() }.groupBy(Song::path)
    private val byUri = songs.groupBy(Song::contentUriString)
    private val byFileName = songs.filter { it.path.isNotBlank() }.groupBy { File(it.path).name.lowercase() }
    private val byMetadata = songs.groupBy { metadata(it.title, it.artist) }
    private val matcher = PlaylistSongMatcher(songs.mapNotNull { song ->
        song.id.toLongOrNull()?.let { SongSummary(it, song.title, song.artist, song.album, song.duration) }
    })
    private val fingerprints = mutableMapOf<String, String>()
    private val stamps = mutableMapOf<String, StemSource?>()

    fun source(song: Song): StemSource? = stamps.getOrPut(song.id) {
        try {
            separation.source(song)
        } catch (_: Exception) {
            null
        }
    }

    fun identity(song: Song, stamp: StemSource?): CreativeSong = CreativeSong(
        song.id, song.contentUriString, song.path, song.title, song.artist, song.album, song.duration,
        fingerprint(song), stamp?.size, stamp?.modified,
    )

    fun resolve(ref: CreativeSong): Song? {
        if (ref.fingerprint.isBlank()) return null
        val uniquePath = byPath[ref.path]?.filter { fingerprint(it) == ref.fingerprint }?.singleOrNull()
        if (uniquePath != null) return uniquePath
        val uniqueUri = byUri[ref.uri]?.filter { fingerprint(it) == ref.fingerprint }?.singleOrNull()
        if (uniqueUri != null) return uniqueUri

        val candidates = buildSet {
            // Disable the legacy matcher's direct-ID shortcut for backups that predate this scan.
            val id = matcher.resolve("", PendingSongRef(ref.title, ref.artist, ref.album, ref.duration))
            byId[id]?.let(::add)
            addAll(byMetadata[metadata(ref.title, ref.artist)].orEmpty())
            addAll(byFileName[File(ref.path).name.lowercase()].orEmpty())
        }
        return candidates.filter { fingerprint(it) == ref.fingerprint }.singleOrNull()
    }

    private fun fingerprint(song: Song): String = fingerprints.getOrPut(song.id) {
        check()
        RhythmChartExport.audioFingerprint(context, song, check)
    }

    private fun metadata(title: String, artist: String): Pair<String, String> =
        title.trim().lowercase() to artist.trim().lowercase()
}
