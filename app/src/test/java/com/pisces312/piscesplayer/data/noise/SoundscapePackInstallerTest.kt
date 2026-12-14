/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.6).
 */
package com.pisces312.piscesplayer.data.noise

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SoundscapePackInstallerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val indexJson = """
        {
          "packVersion": 1,
          "sounds": [
            {"id":"river","kind":"loop","nameEn":"Stream","nameZh":"溪流","files":["loops/river.ogg"]},
            {"id":"birds","kind":"event","nameEn":"Birds","nameZh":"鸟鸣",
             "files":["events/birds/01.ogg","events/birds/02.ogg"],
             "event":{"intervalSec":12,"jitter":0.3,"gainJitterDb":3.0}}
          ]
        }
    """.trimIndent()

    private fun writeZip(vararg entries: Pair<String, String>): File {
        val zipFile = temp.newFile("pack-${System.nanoTime()}.zip")
        ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return zipFile
    }

    private fun validEntries(license: String = "# CC BY 4.0") = arrayOf(
        "soundscape_index.json" to indexJson,
        "SOUNDSCAPE_LICENSES.md" to license,
        "loops/river.ogg" to "ogg-loop",
        "events/birds/01.ogg" to "ogg-1",
        "events/birds/02.ogg" to "ogg-2",
    )

    @Test
    fun installsValidPackAndReadsItBack() {
        val filesDir = temp.newFolder("files")
        val zip = writeZip(*validEntries())

        val installed = SoundscapePackInstaller.install(zip, filesDir)

        assertEquals(2, installed.size)
        val root = File(filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)
        assertTrue(File(root, "loops/river.ogg").isFile)
        assertEquals(installed, SoundscapePackInstaller.readPack(root))
        assertTrue(temp.root.listFiles()!!.none { it.name.startsWith("soundscape-staging-") })
    }

    @Test
    fun replacesExistingInstallAtomically() {
        val filesDir = temp.newFolder("files")
        SoundscapePackInstaller.install(writeZip(*validEntries()), filesDir)

        val updated = SoundscapePackInstaller.install(
            writeZip(*validEntries(license = "v2")),
            filesDir,
        )
        assertEquals(2, updated.size)
        val root = File(filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)
        assertEquals("v2", File(root, "SOUNDSCAPE_LICENSES.md").readText())
        assertTrue(filesDir.listFiles()!!.none { it.name.endsWith(".previous") })
    }

    @Test
    fun rejectsZipSlipAbsolutePathsAndUnknownSuffixesWithoutTouchingExistingPack() {
        val filesDir = temp.newFolder("files")
        SoundscapePackInstaller.install(writeZip(*validEntries()), filesDir)
        val root = File(filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)

        for (badName in listOf("../evil.ogg", "loops/../../evil.ogg", "..\\evil.ogg", "/abs.ogg", "loops/evil.exe", "C:/evil.ogg")) {
            val badZip = writeZip(*validEntries(), badName to "bad")
            assertThrows(Exception::class.java) {
                SoundscapePackInstaller.install(badZip, filesDir)
            }
            assertEquals(2, SoundscapePackInstaller.readPack(root)!!.size)
        }
        assertTrue(!File(temp.root, "evil.ogg").exists())
    }

    @Test
    fun normalizesWindowsBackslashSeparatorsFromDotNetAndExplorerZips() {
        val filesDir = temp.newFolder("files")
        val backslashEntries = arrayOf(
            "soundscape_index.json" to indexJson,
            "SOUNDSCAPE_LICENSES.md" to "licenses",
            "loops\\river.ogg" to "ogg-loop",
            "events\\birds\\01.ogg" to "ogg-1",
            "events\\birds\\02.ogg" to "ogg-2",
        )
        val installed = SoundscapePackInstaller.install(writeZip(*backslashEntries), filesDir)
        assertEquals(2, installed.size)
        val root = File(filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)
        assertTrue(File(root, "events/birds/01.ogg").isFile)
        assertEquals(installed, SoundscapePackInstaller.readPack(root))
    }

    @Test
    fun rejectsMissingClipOrMissingLicenses() {
        val filesDir = temp.newFolder("files")
        val missingClip = writeZip(
            "soundscape_index.json" to indexJson,
            "SOUNDSCAPE_LICENSES.md" to "licenses",
            "loops/river.ogg" to "ogg",
            "events/birds/01.ogg" to "ogg",
        )
        assertThrows(Exception::class.java) {
            SoundscapePackInstaller.install(missingClip, filesDir)
        }

        val missingLicense = writeZip(
            "soundscape_index.json" to indexJson,
            "loops/river.ogg" to "ogg",
            "events/birds/01.ogg" to "ogg",
            "events/birds/02.ogg" to "ogg",
        )
        assertThrows(Exception::class.java) {
            SoundscapePackInstaller.install(missingLicense, filesDir)
        }
        assertNull(SoundscapePackInstaller.readPack(File(filesDir, SoundscapePackInstaller.EXTRACT_DIR_NAME)))
    }
}
