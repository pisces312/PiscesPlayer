/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.6).
 */
package com.pisces312.piscesplayer.data.noise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundscapeSoundCatalogTest {

    private val validJson = """
        {
          "packVersion": 1,
          "sounds": [
            {
              "id": "river",
              "kind": "loop",
              "nameEn": "Stream",
              "nameZh": "溪流",
              "files": ["loops/river.ogg"]
            },
            {
              "id": "thunder_close",
              "kind": "event",
              "nameEn": "Thunderstorm",
              "nameZh": "近雷",
              "files": ["events/thunder_close/01.ogg", "events/thunder_close/02.ogg"],
              "event": { "intervalSec": 22, "jitter": 0.3, "gainJitterDb": 3.0 }
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesLoopsAndEventsWithPackShippedParameters() {
        val index = parseSoundscapePackIndex(validJson)
        assertEquals(1, index.packVersion)
        assertEquals(2, index.sounds.size)

        val river = index.sounds[0]
        assertEquals(SoundscapeSoundDef.Kind.LOOP, river.kind)
        assertEquals(listOf("loops/river.ogg"), river.files)
        assertNull(river.event)
        assertEquals("溪流", river.localizedName(isZh = true))
        assertEquals("Stream", river.localizedName(isZh = false))

        val thunder = index.sounds[1]
        assertEquals(SoundscapeSoundDef.Kind.EVENT, thunder.kind)
        assertEquals(22.0, thunder.event!!.intervalSec, 1e-6)
        assertEquals(0.3f, thunder.event.jitter, 1e-6f)
        assertEquals(3.0f, thunder.event.gainJitterDb, 1e-6f)
    }

    @Test
    fun eventDefaultsApplyWhenEventObjectIsOmitted() {
        val json = """
            {"sounds":[{"id":"birds","kind":"event","nameEn":"Birds","files":["events/birds/01.ogg"]}]}
        """.trimIndent()
        val def = parseSoundscapePackIndex(json).sounds.single()
        assertEquals(15.0, def.event!!.intervalSec, 1e-6)
        assertEquals(0.3f, def.event.jitter, 1e-6f)
        assertEquals("Birds", def.localizedName(isZh = true))
    }

    @Test
    fun catalogMergesPackSoundsWithoutTouchingBuiltIns() {
        val catalog = SoundscapeSoundCatalog()
        assertTrue(catalog.packSounds.value.isEmpty())
        val defs = parseSoundscapePackIndex(validJson).sounds
        catalog.load(defs)
        assertEquals(defs, catalog.packSounds.value)
        assertEquals("river", catalog.packSound("river")?.id)
        assertNull(catalog.packSound("rain"))
        catalog.clear()
        assertNull(catalog.packSound("river"))
    }

    @Test
    fun rejectsUnknownKindDuplicateIdsBuiltInCollisionsAndUnsafePaths() {
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex("""{"sounds":[{"id":"x","kind":"noise","files":["loops/x.ogg"]}]}""")
        }
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex(
                """{"sounds":[
                    {"id":"x","kind":"loop","files":["loops/x.ogg"]},
                    {"id":"x","kind":"loop","files":["loops/y.ogg"]}
                ]}""",
            )
        }
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex("""{"sounds":[{"id":"rain","kind":"loop","files":["loops/rain.ogg"]}]}""")
        }
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex("""{"sounds":[{"id":"x","kind":"loop","files":["../x.ogg"]}]}""")
        }
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex("""{"sounds":[{"id":"x","kind":"loop","files":["loops/a.ogg","loops/b.ogg"]}]}""")
        }
        assertThrows(Exception::class.java) {
            parseSoundscapePackIndex(
                """{"sounds":[{"id":"x","kind":"event","files":["events/x/01.ogg"],"event":{"intervalSec":0}}]}""",
            )
        }
    }
}
