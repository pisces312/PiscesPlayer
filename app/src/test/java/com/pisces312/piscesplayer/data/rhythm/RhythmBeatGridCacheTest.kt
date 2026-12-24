package com.pisces312.piscesplayer.data.rhythm

import com.google.common.truth.Truth.assertThat
import io.github.pisces312.rhythm.RhythmAnalysisParams
import io.github.pisces312.rhythm.RhythmBeatGrid
import io.github.pisces312.rhythm.RhythmTimingPoint
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RhythmBeatGridCacheTest {
    @TempDir
    lateinit var directory: File

    private val key = RhythmBeatGridKey("original", 44_100, 2, 1, RhythmAnalysisParams())
    private val grid = RhythmBeatGrid(
        listOf(RhythmTimingPoint(100, 500.0), RhythmTimingPoint(12_100, 505.0)),
        listOf(RhythmTimingPoint(50, 500.0)),
        120.0, 120.0, 1.0,
    )

    @Test
    fun `a library pass reads a shared grid without adding one per song`() = runTest {
        val cache = RhythmBeatGridCache(directory)
        assertThat(cache.reuse(key, { grid }, { it }, saveOnMiss = false)).isEqualTo(grid)
        assertThat(directory.list().orEmpty().asList()).isEmpty()

        cache.reuse(key, { grid }, { it })
        val reused = cache.reuse(key, { it ?: error("Shared grid not reused") }, { it }, saveOnMiss = false)
        assertThat(reused).isEqualTo(grid)
        assertThat(directory.list().orEmpty().asList()).containsExactly(key.fileName)
    }

    @Test
    fun `either path can publish a grid and the other reads its saved timing`() = runTest {
        val masterCache = RhythmBeatGridCache(directory)
        val chordsCache = RhythmBeatGridCache(directory)
        val otherKey = key.copy(pcmDigest = "another song")
        val fromMaster = masterCache.reuse(key, { MasterResult(grid) }, MasterResult::grid)
        val forChords = chordsCache.reuse(key, { it ?: error("Master grid not reused") }, { it })
        assertThat(forChords).isEqualTo(fromMaster.grid)

        chordsCache.reuse(otherKey, { grid }, { it })
        val forMaster = masterCache.reuse(otherKey, {
            MasterResult(it ?: error("Chord grid not reused"))
        }, MasterResult::grid)
        assertThat(forMaster.grid).isEqualTo(grid)
    }

    @Test
    fun `audio format parameters and a malformed cache all rebuild the grid`() = runTest {
        val cache = RhythmBeatGridCache(directory)
        cache.reuse(key, { grid }, { it })
        val newKeys = listOf(
            key.copy(pcmDigest = "edited"),
            key.copy(sampleRate = 48_000),
            key.copy(channels = 1),
            key.copy(reduction = 2),
            key.copy(params = RhythmAnalysisParams(bpmOverride = 110.0)),
            key.copy(params = RhythmAnalysisParams(extraOffsetMs = 30)),
        )
        for (different in newKeys) {
            cache.reuse(different, { cached ->
                assertThat(cached).isNull()
                grid
            }, { it })
        }
        File(directory, key.fileName).writeText("invalid")
        cache.reuse(key, { cached ->
            assertThat(cached).isNull()
            grid
        }, { it })
        assertThat(cache.reuse(key, { it ?: error("Grid was not replaced") }, { it })).isEqualTo(grid)
    }

    @Test
    fun `concurrent generation for one key computes the grid once`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val first = async {
            RhythmBeatGridCache(directory).reuse(key, { cached ->
                assertThat(cached).isNull()
                entered.complete(Unit)
                finish.await()
                grid
            }, { it })
        }
        entered.await()
        val second = async {
            RhythmBeatGridCache(directory).reuse(key, { it ?: error("Concurrent grid not reused") }, { it })
        }
        finish.complete(Unit)
        assertThat(second.await()).isEqualTo(first.await())
    }

    private data class MasterResult(val grid: RhythmBeatGrid)
}
