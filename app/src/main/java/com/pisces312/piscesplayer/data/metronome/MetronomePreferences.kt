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
    val presetOrder: Flow<List<TempoPreset>> = dataStore.data.map(::readPresetOrder).distinctUntilChanged()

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

    suspend fun removeBpm(bpm: Int): DeletedBpm? {
        var deleted: DeletedBpm? = null
        dataStore.edit { prefs ->
            val saved = readSaved(prefs)
            val index = saved.indexOf(bpm)
            if (index >= 0) {
                deleted = DeletedBpm(bpm, index, saved)
                prefs[SAVED_BPMS] = json.encodeToString(saved - bpm)
            }
        }
        return deleted
    }

    suspend fun restoreBpm(deleted: DeletedBpm): Boolean {
        val updated = dataStore.edit { prefs ->
            val saved = readSaved(prefs)
            if (deleted.bpm !in saved && saved.size < MAX_SAVED) {
                val next = deleted.order.drop(deleted.index + 1).firstOrNull { it in saved }
                val previous = deleted.order.take(deleted.index).lastOrNull { it in saved }
                val index = when {
                    next != null -> saved.indexOf(next)
                    previous != null -> saved.indexOf(previous) + 1
                    else -> deleted.index.coerceAtMost(saved.size)
                }
                prefs[SAVED_BPMS] = json.encodeToString(saved.toMutableList().apply { add(index, deleted.bpm) })
            }
        }
        return deleted.bpm in readSaved(updated)
    }

    suspend fun reorderSaved(order: List<Int>): List<Int> {
        val updated = dataStore.edit { prefs ->
            val saved = readSaved(prefs)
            // The drag's snapshot may predate an add, delete or undo. Never change membership here.
            val reordered = completeOrder(order, saved)
            if (reordered != saved) prefs[SAVED_BPMS] = json.encodeToString(reordered)
        }
        return readSaved(updated)
    }

    suspend fun reorderPresets(order: List<TempoPreset>): List<TempoPreset> {
        val updated = dataStore.edit { prefs ->
            val reordered = completeOrder(order, TempoPreset.defaultOrder)
            if (reordered != readPresetOrder(prefs)) {
                prefs[PRESET_ORDER] = json.encodeToString(reordered.map { it.name })
            }
        }
        return readPresetOrder(updated)
    }

    private fun readSaved(prefs: Preferences): List<Int> {
        val encoded = prefs[SAVED_BPMS] ?: return emptyList()
        val decoded = decodeList<Int>(encoded)
        return decoded.filter { it in VALID_BPM }.distinct().take(MAX_SAVED)
    }

    private fun readPresetOrder(prefs: Preferences): List<TempoPreset> {
        val encoded = prefs[PRESET_ORDER] ?: return TempoPreset.defaultOrder
        val storedNames = decodeList<String>(encoded)
        val order = storedNames.mapNotNull { name -> TempoPreset.entries.firstOrNull { it.name == name } }
        return completeOrder(order, TempoPreset.defaultOrder)
    }

    private inline fun <reified T> decodeList(encoded: String): List<T> = try {
        json.decodeFromString<List<T>>(encoded)
    } catch (_: SerializationException) {
        emptyList()
    }

    private fun <T> completeOrder(requested: List<T>, existing: List<T>): List<T> =
        requested.filter { it in existing }.distinct() + existing.filterNot { it in requested }

    data class DeletedBpm internal constructor(val bpm: Int, internal val index: Int, internal val order: List<Int>)

    private companion object {
        const val MAX_SAVED = 8
        val VALID_BPM = TempoPreset.MIN_BPM..TempoPreset.MAX_BPM
        val LAST_BPM = intPreferencesKey("metronome_last_bpm")
        val SAVED_BPMS = stringPreferencesKey("metronome_saved_bpms")
        val PRESET_ORDER = stringPreferencesKey("metronome_preset_order")
    }
}
