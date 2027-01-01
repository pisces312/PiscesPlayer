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
    private val v3 = stringPreferencesKey("home_cards_v3")
    private val v4 = stringPreferencesKey("home_cards_v4")
    private val v5 = stringPreferencesKey("home_cards_v5")
    private val store = mockk<DataStore<Preferences>>()
    private val repository get() = HomeLayoutRepository(store, Json)

    @Test
    fun `first launch pairs discovery cards above the rhythm and piano cards`() = runTest {
        every { store.data } returns flowOf(preferencesOf())

        val firstTwoRows = repository.cardsFlow.first().take(4)
        assertEquals(
            listOf(
                HomeCardType.AI_PLAYLIST,
                HomeCardType.DAILY_MIX,
                HomeCardType.GAME_RHYTHM,
                HomeCardType.GAME_TALKING_PIANO,
            ),
            firstTwoRows.map { it.type },
        )
        assertEquals(List(4) { HomeCardSize.S_1x1 }, firstTwoRows.map { it.size })
    }

    @Test
    fun `upgrading the saved previous default adds karaoke`() = runTest {
        every { store.data } returns flowOf(preferencesOf(v3 to Json.encodeToString(V3DefaultHomeLayout)))

        assertEquals(DefaultHomeLayout, repository.cardsFlow.first())
    }

    @Test
    fun `upgrading a customized layout preserves its order and sizes`() = runTest {
        val customized = V3DefaultHomeLayout.reversed().map { it.copy(size = HomeCardSize.S_1x1) }
        every { store.data } returns flowOf(preferencesOf(v3 to Json.encodeToString(customized)))

        assertEquals(customized, repository.cardsFlow.first())
    }

    @Test
    fun `upgrading the karaoke preview default moves karaoke next to streaming`() = runTest {
        every { store.data } returns flowOf(preferencesOf(v4 to Json.encodeToString(V4DefaultHomeLayout)))

        assertEquals(DefaultHomeLayout, repository.cardsFlow.first())
    }

    @Test
    fun `upgrading a customized karaoke preview preserves its karaoke size and placement`() = runTest {
        val customized = V4DefaultHomeLayout.reversed()
        every { store.data } returns flowOf(preferencesOf(v4 to Json.encodeToString(customized)))

        assertEquals(customized, repository.cardsFlow.first())
    }

    @Test
    fun `a karaoke card removed after upgrading does not return`() = runTest {
        val withoutKaraoke = Json.encodeToString(V3DefaultHomeLayout)
        every { store.data } returns flowOf(preferencesOf(v3 to withoutKaraoke, v4 to withoutKaraoke))

        assertEquals(V3DefaultHomeLayout, repository.cardsFlow.first())
    }

    @Test
    fun `a current layout that matches the old default respects the user edit`() = runTest {
        every { store.data } returns flowOf(preferencesOf(v5 to Json.encodeToString(V4DefaultHomeLayout)))

        assertEquals(V4DefaultHomeLayout, repository.cardsFlow.first())
    }
}
