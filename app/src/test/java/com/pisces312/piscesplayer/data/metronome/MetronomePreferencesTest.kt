package com.pisces312.piscesplayer.data.metronome

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import java.nio.file.Path
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class MetronomePreferencesTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `last speed and saved speeds are stored independently in insertion order`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.resolve("metronome.preferences_pb").toFile()
        }
        val writer = MetronomePreferences(store, Json)

        assertThat(writer.lastBpm.first()).isEqualTo(92)
        writer.setLastBpm(123)
        assertThat(writer.saveBpm(144)).isTrue()
        assertThat(writer.saveBpm(72)).isTrue()
        assertThat(writer.saveBpm(144)).isTrue()

        val reader = MetronomePreferences(store, Json)
        assertThat(reader.lastBpm.first()).isEqualTo(123)
        assertThat(reader.savedBpms.first()).containsExactly(144, 72).inOrder()
    }

    @Test
    fun `save capacity holds across concurrent requests and deletion frees a slot`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.resolve("metronome.preferences_pb").toFile()
        }
        val preferences = MetronomePreferences(store, Json)
        val outcomes = (60..70).map { bpm -> async { preferences.saveBpm(bpm) } }.awaitAll()
        val saved = preferences.savedBpms.first()

        assertThat(outcomes.count { it }).isEqualTo(8)
        assertThat(saved).hasSize(8)
        assertThat(preferences.saveBpm(saved.first())).isTrue()
        assertThat(preferences.saveBpm(90)).isFalse()
        preferences.removeBpm(saved.first())
        assertThat(preferences.saveBpm(90)).isTrue()
        assertThat(preferences.savedBpms.first()).containsExactlyElementsIn(saved.drop(1) + 90).inOrder()
    }

    @Test
    fun `both orders round trip independently and old preset orders recover missing cards`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.resolve("metronome.preferences_pb").toFile()
        }
        store.edit { it[stringPreferencesKey("metronome_preset_order")] = """["PRESTO","OBSOLETE","PRESTO"]""" }
        val writer = MetronomePreferences(store, Json)
        val defaults = TempoPreset.defaultOrder
        assertThat(writer.presetOrder.first()).containsExactlyElementsIn(
            listOf(TempoPreset.PRESTO) + defaults.filterNot { it == TempoPreset.PRESTO },
        ).inOrder()

        writer.setLastBpm(20)
        listOf(20, 112, 70).forEach { writer.saveBpm(it) }
        writer.reorderSaved(listOf(70, 112, 20))
        writer.reorderPresets(defaults.reversed())

        val reader = MetronomePreferences(store, Json)
        assertThat(reader.lastBpm.first()).isEqualTo(20)
        assertThat(reader.savedBpms.first()).containsExactly(70, 112, 20).inOrder()
        assertThat(reader.presetOrder.first()).containsExactlyElementsIn(defaults.reversed()).inOrder()
    }

    @Test
    fun `undo restores the deleted position without duplicating an existing tempo`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.resolve("metronome.preferences_pb").toFile()
        }
        val preferences = MetronomePreferences(store, Json)
        listOf(75, 55, 115, 120).forEach { preferences.saveBpm(it) }
        val deleted = requireNotNull(preferences.removeBpm(55))
        assertThat(preferences.removeBpm(55)).isNull()

        preferences.saveBpm(200)
        preferences.reorderSaved(listOf(75, 55, 115, 120)) // Stale drag snapshot.
        assertThat(preferences.savedBpms.first()).containsExactly(75, 115, 120, 200).inOrder()
        assertThat(preferences.restoreBpm(deleted)).isTrue()
        assertThat(preferences.restoreBpm(deleted)).isTrue()
        assertThat(preferences.savedBpms.first()).containsExactly(75, 55, 115, 120, 200).inOrder()
    }

    @Test
    fun `undo cannot exceed the save limit when its slot has been filled`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.resolve("metronome.preferences_pb").toFile()
        }
        val preferences = MetronomePreferences(store, Json)
        (60..67).forEach { preferences.saveBpm(it) }
        val deleted = requireNotNull(preferences.removeBpm(63))
        assertThat(preferences.saveBpm(95)).isTrue()
        assertThat(preferences.restoreBpm(deleted)).isFalse()
        assertThat(preferences.savedBpms.first()).containsExactly(60, 61, 62, 64, 65, 66, 67, 95).inOrder()
    }
}
