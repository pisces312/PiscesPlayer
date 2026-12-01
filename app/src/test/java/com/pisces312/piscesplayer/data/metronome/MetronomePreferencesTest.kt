package com.pisces312.piscesplayer.data.metronome

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
}
