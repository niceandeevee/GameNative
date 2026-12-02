package app.gamenative.utils

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ContainerFileExporterZipTest {
    @Test
    fun zipFolder_keepsTheFolderNameAndSkipsSymlinks(): Unit = runBlocking {
        val dir = Files.createTempDirectory("export").toFile()
        val mp = File(dir, "raw/maps/mp").apply { mkdirs() }
        File(mp, "_bot.gsc").writeText("bot")
        File(mp, "gametypes").mkdirs()
        File(mp, "gametypes/sd.gsc").writeText("sd")
        Files.createSymbolicLink(File(mp, "link").toPath(), dir.toPath())
        val work = File(dir, "work").apply { mkdirs() }

        val zip = ContainerFileExporter.zipFolder(mp, work)

        val names = ZipFile(zip).use { z -> z.entries().toList().map { it.name }.sorted() }
        assertEquals(listOf("mp/_bot.gsc", "mp/gametypes/sd.gsc"), names)
        assertEquals("mp.zip", zip.name)
        dir.deleteRecursively()
    }
}
