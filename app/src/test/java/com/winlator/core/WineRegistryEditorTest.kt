package com.winlator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class WineRegistryEditorTest {
    private fun hive(text: String): File {
        val dir = Files.createTempDirectory("reg").toFile()
        return File(dir, "system.reg").apply { writeText(text) }
    }

    private val sample = "WINE REGISTRY Version 2\n\n[Software\\\\A] 1\n#time=1\n\"x\"=\"1\"\n\"y\"=dword:00000002\n\n[Software\\\\B] 1\n#time=1\n\"z\"=\"3\"\n"

    @Test
    fun editsStayInMemoryUntilClose() {
        val file = hive(sample)
        WineRegistryEditor(file).use { editor ->
            editor.setStringValue("Software\\A", "x", "changed")
            assertEquals("changed", editor.getStringValue("Software\\A", "x"))
            assertEquals(sample, file.readText())
        }
        WineRegistryEditor(file).use { editor ->
            assertEquals("changed", editor.getStringValue("Software\\A", "x"))
            assertEquals(2, editor.getDwordValue("Software\\A", "y"))
            assertEquals("3", editor.getStringValue("Software\\B", "z"))
        }
        assertEquals(1, file.parentFile!!.listFiles()!!.size)
        file.parentFile!!.deleteRecursively()
    }

    @Test
    fun unchangedValuesDoNotRewriteTheHive() {
        val file = hive(sample)
        val before = file.lastModified()
        file.setLastModified(before - 10_000)
        WineRegistryEditor(file).use { it.setStringValue("Software\\A", "x", "1") }
        assertEquals(before - 10_000, file.lastModified())
        file.parentFile!!.deleteRecursively()
    }

    @Test
    fun addsKeysValuesAndRemovesThem() {
        val file = hive(sample)
        WineRegistryEditor(file).use { editor ->
            editor.setCreateKeyIfNotExist(true)
            editor.setStringValue("Software\\C", "n", "new")
            editor.setStringValues("Software\\A", arrayOf("x", "9"), arrayOf("w", "added"))
            editor.removeValue("Software\\A", "y")
        }
        val text = file.readText()
        assertTrue(text.contains("[Software\\\\C] "))
        WineRegistryEditor(file).use { editor ->
            assertEquals("new", editor.getStringValue("Software\\C", "n"))
            assertEquals("9", editor.getStringValue("Software\\A", "x"))
            assertEquals("added", editor.getStringValue("Software\\A", "w"))
            assertEquals(null, editor.getDwordValue("Software\\A", "y"))
            assertTrue(editor.removeKey("Software\\C"))
        }
        WineRegistryEditor(file).use { editor ->
            assertEquals(null, editor.getStringValue("Software\\C", "n"))
            assertEquals("3", editor.getStringValue("Software\\B", "z"))
        }
        file.parentFile!!.deleteRecursively()
    }

    @Test
    fun newKeyTimeIsAWindowsFileTime() {
        val file = hive(sample)
        val millis = System.currentTimeMillis()
        WineRegistryEditor(file).use { it.setStringValue("Software\\D", "v", "1") }
        val hex = Regex("\\[Software\\\\\\\\D] \\d+\\n#time=([0-9a-f]+)").find(file.readText())!!.groupValues[1]
        val fileTimeMillis = (java.lang.Long.parseUnsignedLong(hex, 16) - 116444736000000000L) / 10_000
        assertTrue(Math.abs(fileTimeMillis - millis) < 60_000)
        file.parentFile!!.deleteRecursively()
    }

    @Test
    fun missingHiveIsCreatedOnlyWhenSomethingIsSet() {
        val dir = Files.createTempDirectory("reg").toFile()
        val file = File(dir, "user.reg")
        WineRegistryEditor(file).use { assertEquals(null, it.getStringValue("Software\\A", "x")) }
        assertFalse(file.exists())
        WineRegistryEditor(file).use { it.setStringValue("Software\\A", "x", "1") }
        WineRegistryEditor(file).use { assertEquals("1", it.getStringValue("Software\\A", "x")) }
        dir.deleteRecursively()
    }
}
