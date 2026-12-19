package app.gamenative.gamefixes

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameDirAssetFixTest {
    @Test
    fun writesOnceAndReplacesChangedCopies() {
        val dir = Files.createTempDirectory("gamedir").toFile()
        val target = File(dir, "xinput1_3.dll")
        val bytes = byteArrayOf(0x4D, 0x5A, 1, 2, 3)

        assertTrue(GameDirAssetFix.place(target, bytes))
        assertArrayEquals(bytes, target.readBytes())
        assertFalse(GameDirAssetFix.place(target, bytes))

        target.writeBytes(byteArrayOf(9, 9))
        assertTrue(GameDirAssetFix.place(target, bytes))
        assertArrayEquals(bytes, target.readBytes())
        assertArrayEquals(byteArrayOf(9, 9), File(dir, "xinput1_3.dll.orig").readBytes())
        assertFalse(File(dir, "xinput1_3.dll.tmp").exists())
        dir.deleteRecursively()
    }

    @Test
    fun removeTakesThePlacedFileOutAndRestoresTheGameCopy() {
        val dir = Files.createTempDirectory("gamedir").toFile()
        val target = File(dir, "xinput1_3.dll")
        val bytes = byteArrayOf(0x4D, 0x5A, 1, 2, 3)

        GameDirAssetFix.place(target, bytes)
        assertTrue(GameDirAssetFix.remove(target))
        assertFalse(target.exists())
        assertFalse(GameDirAssetFix.remove(target))

        target.writeBytes(byteArrayOf(9, 9))
        GameDirAssetFix.place(target, bytes)
        assertTrue(GameDirAssetFix.remove(target))
        assertArrayEquals(byteArrayOf(9, 9), target.readBytes())
        assertFalse(File(dir, "xinput1_3.dll.orig").exists())
        dir.deleteRecursively()
    }

    @Test
    fun anUpdatedHelperDoesNotBackUpTheOldHelper() {
        val dir = Files.createTempDirectory("gamedir").toFile()
        val target = File(dir, "xinput1_3.dll")
        val oldHelper = byteArrayOf(0x4D, 0x5A, 1)
        val newHelper = byteArrayOf(0x4D, 0x5A, 2, 2)

        assertTrue(GameDirAssetFix.place(target, oldHelper))
        assertTrue(GameDirAssetFix.place(target, newHelper))
        assertArrayEquals(newHelper, target.readBytes())
        assertFalse(File(dir, "xinput1_3.dll.orig").exists())

        // No genuine game copy: removing leaves no file and no marker behind.
        assertTrue(GameDirAssetFix.remove(target))
        assertFalse(target.exists())
        assertFalse(GameDirAssetFix.markerFor(target).exists())
        dir.deleteRecursively()
    }

    @Test
    fun aHelperPlacedWithoutMarkerGetsOneWhenUnchanged() {
        val dir = Files.createTempDirectory("gamedir").toFile()
        val target = File(dir, "xinput1_3.dll")
        val helper = byteArrayOf(0x4D, 0x5A, 1)
        target.writeBytes(helper)

        assertFalse(GameDirAssetFix.place(target, helper))
        assertTrue(GameDirAssetFix.markerFor(target).isFile)
        assertTrue(GameDirAssetFix.place(target, byteArrayOf(0x4D, 0x5A, 3)))
        assertFalse(File(dir, "xinput1_3.dll.orig").exists())
        dir.deleteRecursively()
    }
}
