package com.pisces312.piscesplayer.data.metronome

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Singleton
internal class MetronomePreferences @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val lastBpm: Flow<Int> = dataStore.data.map { prefs ->
        prefs[LAST_BPM]?.takeIf { it in VALID_BPM } ?: TempoPreset.DEFAULT_BPM
    }.distinctUntilChanged()

    val savedBpms: Flow<List<Int>> = dataStore.data.map(::readSaved).distinctUntilChanged()

    suspend fun setLastBpm(bpm: Int) {
        require(bpm in VALID_BPM)
        dataStore.edit { prefs -> prefs[LAST_BPM] = bpm }
    }

    suspend fun saveBpm(bpm: Int): Boolean {
        require(bpm in VALID_BPM)
        val updated = dataStore.edit { prefs ->
            val saved = readSaved(prefs)
            if (bpm !in saved && saved.size < MAX_SAVED) {
                prefs[SAVED_BPMS] = json.encodeToString(saved + bpm)
            }
        }
        return bpm in readSaved(updated)
    }

    suspend fun removeBpm(bpm: Int) {
        dataStore.edit { prefs ->
            val saved = readSaved(prefs)
            if (bpm in saved) prefs[SAVED_BPMS] = json.encodeToString(saved - bpm)
        }
    }

    private fun readSaved(prefs: Preferences): List<Int> {
        val encoded = prefs[SAVED_BPMS] ?: return emptyList()
        val decoded = try {
            json.decodeFromString<List<Int>>(encoded)
        } catch (_: SerializationException) {
            return emptyList()
        }
        return decoded.filter { it in VALID_BPM }.distinct().take(MAX_SAVED)
    }

    private companion object {
        const val MAX_SAVED = 8
        val VALID_BPM = TempoPreset.MIN_BPM..TempoPreset.MAX_BPM
        val LAST_BPM = intPreferencesKey("metronome_last_bpm")
        val SAVED_BPMS = stringPreferencesKey("metronome_saved_bpms")
    }
}
