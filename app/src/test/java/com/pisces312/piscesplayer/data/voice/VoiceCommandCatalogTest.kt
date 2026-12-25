package com.pisces312.piscesplayer.data.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandCatalogTest {
    private val assetsDir = sequenceOf("src/main/assets", "app/src/main/assets")
        .map(::File)
        .first { File(it, "voice/commands.txt").isFile }
    private val vocabulary = File(assetsDir, "voice/tokens.txt").useLines { VoiceWakePhrase.vocabulary(it) }
    private val rawLines: List<String> = File(assetsDir, "voice/commands.txt")
        .useLines { lines -> lines.map(String::trim).filter(String::isNotEmpty).toList() }
    private val entries: List<Pair<String, String>> = rawLines.map { raw ->
        val atIndex = raw.lastIndexOf('@')
        require(atIndex > 0) { "Missing keyword tag: $raw" }
        val keyword = raw.substring(atIndex + 1).trim()
        val tokens = raw.substring(0, atIndex).trim()
            .split(Regex("\\s+"))
            .filterNot { it.startsWith("#") || it.startsWith(":") }
            .joinToString(" ")
        tokens to keyword
    }

    @Test fun everyCommandTokenBelongsToModelVocabularyAndMapsToAction() {
        assertTrue(entries.isNotEmpty())
        for ((tokens, keyword) in entries) {
            assertTrue("Unknown model token in: $tokens", vocabulary.containsAll(tokens.split(" ")))
            if (keyword == "REJECT") {
                assertEquals(null, VoiceCommand.fromKeyword(keyword))
            } else {
                assertNotNull("Unmapped command keyword: $keyword", VoiceCommand.fromKeyword(keyword))
            }
        }
    }

    @Test fun requestedTenSpokenPhrasesAreAllPresent() {
        val expected = listOf(
            "x ià y ī sh ǒu" to VoiceCommand.NEXT,           // 下一首
            "z àn t íng" to VoiceCommand.PAUSE,                // 暂停
            "t íng zh ǐ b ō f àng" to VoiceCommand.STOP,       // 停止播放
            "t íng zh ǐ" to VoiceCommand.STOP,                 // 停止
            "sh àng y ī sh ǒu" to VoiceCommand.PREVIOUS,       // 上一首
            "ch óng f àng" to VoiceCommand.RESTART,            // 重放
            "c óng t óu k āi sh ǐ" to VoiceCommand.RESTART,    // 从头开始
            "s uí j ī b ō f àng" to VoiceCommand.SHUFFLE,      // 随机播放
            "k āi sh ǐ b ō f àng" to VoiceCommand.PLAY,        // 开始播放
            "b ō f àng" to VoiceCommand.PLAY,                  // 播放
        )
        for ((tokens, command) in expected) {
            assertTrue("Missing spoken phrase token sequence: $tokens", tokens in entries.map { it.first })
            assertEquals(command, VoiceCommand.fromKeyword(keywordFor(tokens)))
        }
    }

    @Test fun negationPhrasesNeverExecuteCommands() {
        val rejects = entries.filter { it.second == "REJECT" }.map { it.first }
        assertEquals(5, rejects.size)
        assertTrue("b ú y ào z àn t íng" in rejects)
        assertTrue("b ú y ào b ō f àng" in rejects)
        assertTrue("b ié b ō f àng" in rejects)
        assertTrue("b ō f àng q ì" in rejects)
        assertTrue("b ú y ào t íng zh ǐ" in rejects)
        assertEquals(null, VoiceCommand.fromKeyword("REJECT"))
    }

    @Test fun positiveLinesDoNotCarryHardcodedHashThresholdsButRejectsDo() {
        for (raw in rawLines) {
            val isReject = raw.endsWith("@REJECT")
            if (isReject) {
                assertTrue("REJECT must pin its own threshold and boost: $raw", " :2.0 #0.22 @REJECT" in raw)
            } else {
                assertFalse("Positive line must not override threshold in asset: $raw", raw.substringBefore('@').contains('#'))
            }
        }
    }

    @Test fun commandGraphAppliesSensitivityThresholdOnlyToPositiveCommands() {
        val graph = buildVoiceCommandGraph(rawLines, VOICE_COMMAND_THRESHOLD_PRESETS[0])
        val entriesInGraph = graph.split('/')
        assertEquals(rawLines.size, entriesInGraph.size)
        for (line in entriesInGraph) {
            if (line.endsWith("@REJECT")) {
                assertTrue("REJECT guard must stay fixed: $line", line.endsWith(" :2.0 #0.22 @REJECT"))
            } else {
                assertTrue("Positive line must carry preset threshold: $line", " #0.24 @" in line)
            }
        }
        // 播放 and 继续播放 both map to PLAY and use the preset threshold rather than 0.55
        assertTrue("b ō f àng #0.24 @PLAY" in entriesInGraph)
        assertFalse(graph.contains("#0.55"))
        assertFalse(graph.contains("#0.48"))
    }

    private fun keywordFor(tokens: String): String =
        entries.first { it.first == tokens }.second
}
