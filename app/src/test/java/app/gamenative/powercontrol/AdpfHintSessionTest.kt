package app.gamenative.powercontrol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdpfHintSessionTest {
    @Test
    fun target_followsFpsCap() {
        assertEquals(16_666_666L, adpfTargetNs(60, 120f))
        assertEquals(33_333_333L, adpfTargetNs(30, 120f))
    }

    @Test
    fun target_usesPanelRateWithoutCap() {
        assertEquals(8_333_333L, adpfTargetNs(0, 120f))
    }

    @Test
    fun target_defaultsTo60WhenRateUnknown() {
        assertEquals(16_666_666L, adpfTargetNs(0, 0f))
        assertEquals(16_666_666L, adpfTargetNs(0, Float.NaN))
    }

    @Test
    fun statParsing_readsUtimePlusStime() {
        val stat = "1234 (game.exe) R 1 2 3 4 5 6 7 8 9 10 150 25 0 0 20 0 1 0 100 0 0"
        assertEquals(175L, parseStatCpuTicks(stat))
    }

    @Test
    fun statParsing_handlesNamesWithSpacesAndParens() {
        val stat = "77 (wine (main) x) S 1 2 3 4 5 6 7 8 9 10 40 2 0 0 20 0 1 0 100 0 0"
        assertEquals(42L, parseStatCpuTicks(stat))
    }

    @Test
    fun statParsing_readsNice() {
        assertEquals(-4, parseStatNice("77 (wine (main) x) S 1 2 3 4 5 6 7 8 9 10 40 2 0 0 16 -4 1 0 100 0 0"))
        assertNull(parseStatNice("12 (x) R 1 2"))
    }

    @Test
    fun statParsing_rejectsGarbage() {
        assertNull(parseStatCpuTicks(""))
        assertNull(parseStatCpuTicks("12 (x) R 1 2"))
    }

    @Test
    fun selection_ranksByCpuUsedSinceLastPass() {
        val samples = listOf(
            ThreadCpuSample(10, 1000), // long-lived but idle since last pass
            ThreadCpuSample(11, 500),
            ThreadCpuSample(12, 300),
            ThreadCpuSample(13, 50), // new thread
            ThreadCpuSample(14, 200),
        )
        val previous = mapOf(10 to 1000L, 11 to 100L, 12 to 250L, 14 to 190L)
        assertArrayEquals(intArrayOf(11, 12, 13), selectBusiestThreads(samples, previous, 3))
    }

    @Test
    fun selection_skipsIdleThreadsAndBreaksTiesByTid() {
        val samples = listOf(ThreadCpuSample(9, 5), ThreadCpuSample(3, 5), ThreadCpuSample(4, 0))
        assertArrayEquals(intArrayOf(3, 9), selectBusiestThreads(samples, emptyMap(), 4))
        assertArrayEquals(IntArray(0), selectBusiestThreads(emptyList(), emptyMap(), 3))
    }

    @Test
    fun gameProcess_detection() {
        val skipped = setOf("services.exe", "explorer.exe", "winhandler.exe")
        assertTrue(isGameProcess(listOf("/data/fex/FEXInterpreter", "C:\\Games\\Game.EXE"), skipped))
        assertTrue(isGameProcess(listOf("Z:\\games\\foo\\foo.exe", "-dx11"), skipped))
        assertFalse(isGameProcess(listOf("C:\\windows\\system32\\services.exe"), skipped))
        assertFalse(isGameProcess(listOf("/usr/bin/wineserver", "-p"), skipped))
        assertFalse(isGameProcess(listOf("/usr/bin/gamescope", "--", "wine", "game.exe"), skipped))
        assertFalse(isGameProcess(emptyList(), skipped))
    }
}
