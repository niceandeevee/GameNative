package app.gamenative.utils

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamContainerLogsTest {
    private fun logsDir(home: File, container: String): File =
        File(home, "xuser-$container/.wine/drive_c/Program Files (x86)/Steam/logs").apply { mkdirs() }

    private fun log(dir: File, name: String, text: String, mtime: Long): File =
        File(dir, name).apply { writeText(text); setLastModified(mtime) }

    @Test
    fun picksTheContainerWhoseSteamWroteLast() {
        val home = Files.createTempDirectory("home").toFile()
        val now = 1_800_000_000_000L
        log(logsDir(home, "STEAM_1"), "connection_log.txt", "old", now - 60_000)
        val newer = logsDir(home, "STEAM_212910")
        log(newer, "connection_log.txt", "new", now)
        assertEquals(newer, SteamContainerLogs.newestLogsDir(home))
    }

    @Test
    fun noLogsAnywhereIsNull() {
        val home = Files.createTempDirectory("home").toFile()
        File(home, "xuser-STEAM_1").mkdirs()
        assertNull(SteamContainerLogs.newestLogsDir(home))
    }

    @Test
    fun sessionFilesPutConnectionLogFirstAndDropOldSessions() {
        val dir = logsDir(Files.createTempDirectory("home").toFile(), "STEAM_212910")
        val now = 1_800_000_000_000L
        log(dir, "bootstrap_log.txt", "b", now)
        log(dir, "connection_log.txt", "c", now - 1000)
        log(dir, "content_log.txt", "stale", now - SteamContainerLogs.SESSION_WINDOW_MS - 1)
        log(dir, "empty.txt", "", now)
        log(dir, "steam.dmp", "x", now)
        assertEquals(listOf("connection_log.txt", "bootstrap_log.txt"), SteamContainerLogs.sessionFiles(dir).map { it.name })
    }

    @Test
    fun writeToKeepsTheTailOfALongLog() {
        val home = Files.createTempDirectory("home").toFile()
        val dir = logsDir(home, "STEAM_212910")
        val big = "a".repeat(SteamContainerLogs.TAIL_BYTES.toInt()) + "THE END"
        log(dir, "connection_log.txt", big, System.currentTimeMillis())
        val out = ByteArrayOutputStream().also { SteamContainerLogs.writeTo(it, home) }.toString()
        assertTrue(out.contains("===== Steam log xuser-STEAM_212910/connection_log.txt"))
        assertTrue(out.endsWith("THE END"))
        assertEquals(SteamContainerLogs.TAIL_BYTES, out.substringAfter("bytes) =====\n").length.toLong())
    }
}
