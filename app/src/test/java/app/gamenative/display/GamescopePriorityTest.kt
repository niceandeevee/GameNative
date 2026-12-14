package app.gamenative.display

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class GamescopePriorityTest {
    @Test
    fun raisesEveryNumericThreadAndCountsOnlySuccesses() {
        val dir = Files.createTempDirectory("task").toFile()
        listOf("101", "102", "103", "notatid").forEach { File(dir, it).mkdir() }
        val seen = mutableListOf<Int>()
        val raised = GamescopePriority.raiseThreads(dir) { tid ->
            seen += tid
            if (tid == 103) throw SecurityException("gone")
        }
        assertEquals(listOf(101, 102, 103), seen.sorted())
        assertEquals(2, raised)
        dir.deleteRecursively()
    }

    @Test
    fun missingProcessRaisesNothing() {
        assertEquals(0, GamescopePriority.raiseThreads(File("/nonexistent/task")) { error("unused") })
    }
}
