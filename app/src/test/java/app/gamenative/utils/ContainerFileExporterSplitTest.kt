package app.gamenative.utils

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ContainerFileExporterSplitTest {
    @Test
    fun splitIntoParts_numbersPartsAndJoinsBackToTheOriginal() {
        val dir = Files.createTempDirectory("split").toFile()
        val source = File(dir, "common_mp.ff").apply { writeBytes(ByteArray(2500) { (it % 251).toByte() }) }
        val work = File(dir, "work").apply { mkdirs() }

        val joined = java.io.ByteArrayOutputStream()
        val names = mutableListOf<String>()
        for (part in ContainerFileExporter.splitIntoParts(source, work, partBytes = 1000)) {
            names += part.name
            joined.write(part.readBytes())
            part.delete()
        }

        assertEquals(listOf("common_mp.ff.001", "common_mp.ff.002", "common_mp.ff.003"), names)
        assertArrayEquals(source.readBytes(), joined.toByteArray())
        dir.deleteRecursively()
    }
}
