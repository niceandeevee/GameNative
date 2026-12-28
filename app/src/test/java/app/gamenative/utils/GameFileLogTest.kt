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

    private val mb = 1024L * 1024

    @Test
    fun `reads the sizes in meminfo and names what the GPU holds`() {
        val info = GameFileLog.memInfoOf(
            """
            MemTotal:       11534336 kB
            MemAvailable:    2097152 kB
            Active(anon):       1024 kB
            SwapTotal:       4194304 kB
            SwapFree:        3145728 kB
            KgslShmemUsage:   524288 kB
            HugePages_Total:       7
            broken
            """.trimIndent(),
        )
        assertEquals(setOf("MemTotal", "MemAvailable", "Active(anon)", "SwapTotal", "SwapFree", "KgslShmemUsage"), info.keys)
        assertEquals(2048 * mb, info["MemAvailable"])
        assertEquals(
            "MemAvailable 2048 MB, Shmem 0 MB, used swap 1024 MB, KgslShmemUsage 512 MB",
            GameFileLog.memInfoText(info, "MemAvailable", "Shmem"),
        )
        assertEquals(emptyMap<String, Long>(), GameFileLog.memInfoOf(""))
    }

    @Test
    fun `tells how old a process is, whatever its name`() {
        val stat = "4321 (a) game (x.exe) S 1 4321 4321 0 -1 4194304 100 0 0 0 50 20 0 0 20 0 9 0 360000 1000000 500 18446744073709551615"
        assertEquals(400L, GameFileLog.ageSeconds(stat, 4_000_000L))
        assertEquals(0L, GameFileLog.ageSeconds(stat, 3_599_000L))
        assertNull(GameFileLog.ageSeconds("", 4_000_000L))
        assertNull(GameFileLog.ageSeconds("4321 (x.exe) S 1", 4_000_000L))
    }

    @Test
    fun `estimates what the phone lost beyond what was counted`() {
        assertEquals(1300 * mb, GameFileLog.uncountedMemory(5000 * mb, 1000 * mb, 500 * mb, 3200 * mb))
        // Android closed other apps, so more is free than what was counted would leave
        assertEquals(0L, GameFileLog.uncountedMemory(5000 * mb, 3000 * mb, 500 * mb, 3200 * mb))
    }

    @Test
    fun `adds up private and shared memory in the breakdown`() {
        val status = "Name:\tapp\nVmRSS:\t  921600 kB\nRssAnon:\t  512000 kB\nRssFile:\t  307200 kB\nRssShmem:\t  102400 kB\nVmSwap:\t  102400 kB\n"
        assertEquals(900 * mb to 600 * mb, GameFileLog.memoryOf(status))
        assertEquals(400 * mb, GameFileLog.sharedOf(status))

        fun use(freeMb: Long, gamesMb: Long, filesMb: Long) = GameFileLog.MemoryUse(
            time = 0L, info = mapOf("MemAvailable" to freeMb * mb), app = 600 * mb, appShared = 400 * mb, games = gamesMb * mb,
            helperList = listOf("wineserver" to 20 * mb, "explorer.exe" to 80 * mb), wineFiles = GameFileLog.MemoryFiles(filesMb * mb, 12), otherFiles = GameFileLog.MemoryFiles(0L, 0),
        )
        val text = use(1000, 2000, 700).describe(start = use(5000, 0, 0))
        assertTrue(text, text.startsWith("app 600 MB private and 400 MB shared; games 2000 MB private; 2 helper processes 100 MB private (explorer.exe 80, wineserver 20); "))
        assertTrue(text, "Wine shared memory 700 MB in 12 pieces; whole phone: MemAvailable 1000 MB, " in text)
        assertTrue(text, text.endsWith("GPU and other, estimated: 1300 MB"))
    }

    @Test
    fun `reads how many files the app may have open`() {
        val limits = "Limit                     Soft Limit           Hard Limit           Units     \n" +
            "Max open files            32768                65536                files     \n"
        assertEquals(32768, GameFileLog.maxOpenFiles(limits))
        assertEquals(1024, GameFileLog.maxOpenFiles(limits.replace("32768", "1024 ")))
        assertEquals(32768, GameFileLog.maxOpenFiles(""))
    }

    @Test
    fun `names programs that the linker started`() {
        assertEquals("explorer.exe", GameFileLog.processName("explorer.exe\n", "C:\\windows\\explorer.exe\u0000"))
        assertEquals("wineserver", GameFileLog.processName("linker64\n", "/system/bin/linker64\u0000/data/x/bin/wineserver\u0000"))
        assertEquals("linker64", GameFileLog.processName("linker64\n", ""))
    }

    @Test
    fun `adds up private memory by what it is used for`() {
        val smaps = """
            00010000-00110000 rw-p 00000000 00:00 0
            Rss:                1024 kB
            Anonymous:          1024 kB
            Swap:               1024 kB
            SwapPss:               0 kB
            7f0000000000-7f0000100000 rw-p 00000000 00:00 0                  [anon:FEX code]
            Anonymous:          3072 kB
            7f0000200000-7f0000300000 r--p 00000000 fd:05 11                 /data/x/libc.so
            Anonymous:             0 kB
            7f0000400000-7f0000500000 rw-p 00000000 fd:05 11                 /data/x/libc.so
            Anonymous:             4 kB
            VmFlags: rd wr mr mw me ac
        """.trimIndent().lineSequence()
        assertEquals(
            listOf("[anon:FEX code]" to 3 * mb, "unnamed below 4 GB" to 2 * mb, "libc.so" to 4096L),
            GameFileLog.memoryKindsOf(smaps),
        )
    }

    @Test
    fun `adds up the address space of 32-bit programs only`() {
        val low = """
            00010000-00110000 rw-p 00000000 00:00 0
            00400000-01400000 r-xp 00000000 fd:05 11 /data/x/BlackOps.exe
            01400000-7fff0000 ---p 00000000 00:00 0
            7fff0000-8fff0000 rw-s 00000000 00:10 7 /dev/kgsl-3d0
            90000000-90100000 rw-s 00000000 00:01 3 /memfd:wine section (deleted)
        """.trimIndent().lines()
        val above = listOf("7f0000000000-7f0000100000 rw-p 00000000 00:00 0 [anon:libc_malloc]")
        val wow64 = listOf("6fffff000000-6fffff001000 r-xp 00000000 fd:05 12 /data/x/lib/wine/aarch64-windows/wow64.dll")
        assertNull(GameFileLog.addressSpaceOf((low + above).asSequence()))
        val space = GameFileLog.addressSpaceOf((low + above + wow64).asSequence())!!
        assertEquals(mapOf("program data" to mb, "programs" to 16 * mb, "GPU" to 256 * mb, "shared" to mb), space.used)
        assertEquals(0x7fff0000L - 0x01400000L, space.largestFree)
        assertTrue(space.toString(), space.toString().startsWith("274 of 4096 MB of its address space (GPU 256, programs 16,"))
    }
}
