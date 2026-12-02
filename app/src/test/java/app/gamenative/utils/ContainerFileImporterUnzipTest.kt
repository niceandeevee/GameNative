package app.gamenative.utils

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerFileImporterUnzipTest {
    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun unzipInto_keepsFoldersAndSkipsExistingUnlessOverwriting(): Unit = runBlocking {
        val dir = Files.createTempDirectory("import").toFile()
        val zip = zipOf("ct_allmodes/mod.csv" to "a", "ct_allmodes/maps/mp/gametypes/_bot.gsc" to "b")

        assertEquals(2 to 0, ContainerFileImporter.unzipInto(ByteArrayInputStream(zip), dir, overwrite = false))
        assertEquals("b", File(dir, "ct_allmodes/maps/mp/gametypes/_bot.gsc").readText())
        assertEquals(0 to 2, ContainerFileImporter.unzipInto(ByteArrayInputStream(zip), dir, overwrite = false))
        assertEquals(2 to 0, ContainerFileImporter.unzipInto(ByteArrayInputStream(zip), dir, overwrite = true))
        dir.deleteRecursively()
    }

    @Test
    fun unzipInto_refusesEntriesOutsideTheFolder(): Unit = runBlocking {
        val parent = Files.createTempDirectory("import").toFile()
        val dir = File(parent, "game").apply { mkdirs() }
        val zip = zipOf("../escaped.txt" to "x")

        var refused = false
        try {
            ContainerFileImporter.unzipInto(ByteArrayInputStream(zip), dir, overwrite = true)
        } catch (e: IOException) {
            refused = true
        }
        assertTrue(refused)
        assertFalse(File(parent, "escaped.txt").exists())
        parent.deleteRecursively()
    }
}
