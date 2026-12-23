package app.gamenative.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameFileLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun snapshot(files: Map<String, GameFileLog.Entry>, vararg versions: Pair<String, String>) =
        GameFileLog.Snapshot(1_000L, "exit", versions.toMap(), files)

    @Test
    fun `names what changed and what was updated in between`() {
        val before = snapshot(
            mapOf(
                "BlackOps.exe" to GameFileLog.Entry(10, 1),
                "zone/a.ff" to GameFileLog.Entry(5, 1),
                "zone/b.ff" to GameFileLog.Entry(5, 1),
                "gone.txt" to GameFileLog.Entry(1, 1),
            ),
            "Proton" to "tuned-6",
            "FEX" to "2612",
        )
        val now = snapshot(
            mapOf(
                "BlackOps.exe" to GameFileLog.Entry(12, 2),
                "zone/a.ff" to GameFileLog.Entry(5, 1),
                "zone/b.ff" to GameFileLog.Entry(5, 2),
                "new.txt" to GameFileLog.Entry(3, 2),
            ),
            "Proton" to "tuned-7",
            "FEX" to "2612",
        )
        val text = GameFileLog.describe(before, now)
        assertTrue(text, text.startsWith("4 of 4 files differ from the exit at"))
        assertTrue(text, "Proton tuned-6 -> tuned-7" in text)
        assertFalse(text, "FEX" in text)
        assertTrue(text, "changed BlackOps.exe (10 -> 12 bytes" in text)
        assertTrue(text, "rewritten zone/b.ff (5 bytes" in text)
        assertTrue(text, "added new.txt" in text)
        assertTrue(text, "removed gone.txt" in text)
        assertFalse(text, "zone/a.ff" in text)
    }

    @Test
    fun `reads back what it wrote`() {
        val file = File(folder.root, "x.snapshot")
        val saved = snapshot(mapOf("a b/c.ff" to GameFileLog.Entry(7, 9)), "Proton" to "a=b", "app" to "1 installed now")
        GameFileLog.write(file, saved)
        assertEquals(saved, GameFileLog.read(file))
        file.writeText("not a list")
        assertNull(GameFileLog.read(file))
        assertNull(GameFileLog.read(File(folder.root, "missing")))
    }

    @Test
    fun `skips the folders the downloader keeps in the game folder`() {
        File(folder.root, ".DepotDownloader/completed").mkdirs()
        File(folder.root, ".DepotDownloader/completed/1.manifest").writeText("x")
        File(folder.root, "zone").mkdirs()
        File(folder.root, "zone/a.ff").writeText("abc")
        val files = GameFileLog.scan(folder.root)
        assertEquals(setOf("zone/a.ff"), files.keys)
        assertEquals(3L, files.getValue("zone/a.ff").size)
    }
}
