package com.pisces312.piscesplayer.data.home

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeLayoutRepositoryTest {
    private val previous = stringPreferencesKey("home_cards_v3")
    private val current = stringPreferencesKey("home_cards_v4")
    private val store = mockk<DataStore<Preferences>>()
    private val repository get() = HomeLayoutRepository(store, Json)

    @Test
    fun `upgrading the saved previous default adds karaoke`() = runTest {
        every { store.data } returns flowOf(preferencesOf(previous to Json.encodeToString(V3DefaultHomeLayout)))

        assertEquals(DefaultHomeLayout, repository.cardsFlow.first())
    }

    @Test
    fun `upgrading a customized layout preserves its order and sizes`() = runTest {
        val customized = V3DefaultHomeLayout.reversed().map { it.copy(size = HomeCardSize.S_1x1) }
        every { store.data } returns flowOf(preferencesOf(previous to Json.encodeToString(customized)))

        assertEquals(customized, repository.cardsFlow.first())
    }

    @Test
    fun `a karaoke card removed after upgrading does not return`() = runTest {
        val withoutKaraoke = Json.encodeToString(V3DefaultHomeLayout)
        every { store.data } returns flowOf(preferencesOf(previous to withoutKaraoke, current to withoutKaraoke))

        assertEquals(V3DefaultHomeLayout, repository.cardsFlow.first())
    }
}
