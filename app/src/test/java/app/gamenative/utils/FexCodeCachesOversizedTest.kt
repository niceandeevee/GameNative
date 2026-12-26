package app.gamenative.utils

import com.winlator.container.Container
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FexCodeCachesOversizedTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val mib = 1024L * 1024

    private fun file(root: File, path: String, size: Long) = File(root, path).apply {
        parentFile!!.mkdirs()
        RandomAccessFile(this, "rw").use { it.setLength(size) }
    }

    private fun setUp(cacheBytes: Long): Triple<Container, JSONObject, File> {
        val root = tmp.newFolder()
        val container = Container("TEST_1").apply { setRootDir(root) }
        file(root, ".wine/drive_c/app/lib.dll", 10 * mib)
        file(root, ".wine/drive_c/users/xuser/AppData/Local/fex-emu/gamenative/maps/aa.bin", 100)
        file(root, ".wine/drive_c/users/xuser/AppData/Local/fex-emu/cache/lib.dll-aa", cacheBytes)
        val entry = JSONObject().put("path", "C:\\app\\lib.dll").put("name", "lib.dll").put("blocks", 9)
            .put("builtBlocks", 9).put("cacheName", "lib.dll-aa")
        return Triple(container, JSONObject().put("images", JSONObject().put("aa", entry)), File(root, ".wine/drive_c/users/xuser/AppData/Local/fex-emu"))
    }

    private fun entry(state: JSONObject) = state.getJSONObject("images").getJSONObject("aa")

    @Test
    fun aCacheFarTooLargeForItsImageIsRecordedAgainOnce() {
        val (container, state, fex) = setUp(40 * mib)
        assertTrue(FexCodeCaches.dropOversizedMaps(container, state))
        assertFalse(File(fex, "cache/lib.dll-aa").exists())
        assertFalse(File(fex, "gamenative/maps/aa.bin").exists())
        assertEquals(0, entry(state).getInt("blocks"))

        file(fex, "cache/lib.dll-aa", 40 * mib)
        entry(state).put("cacheName", "lib.dll-aa")
        assertFalse(FexCodeCaches.dropOversizedMaps(container, state))
        assertTrue(File(fex, "cache/lib.dll-aa").exists())
    }

    @Test
    fun ordinaryCachesStay() {
        val (container, state, fex) = setUp(29 * mib)
        assertFalse(FexCodeCaches.dropOversizedMaps(container, state))
        assertTrue(File(fex, "cache/lib.dll-aa").exists())
        // Battle.net's libcef.dll from a normal map, and a large game's exe.
        assertFalse(FexCodeCaches.isOversized(49 * mib, 130 * mib))
        assertFalse(FexCodeCaches.isOversized(240 * mib, 90 * mib))
        assertTrue(FexCodeCaches.isOversized(675 * mib, 130 * mib))
    }

    @Test
    fun mapsRecordedWithoutMultiblockGoWhenItIsOnAgain() {
        val (container, state, fex) = setUp(mib)
        val waiting = file(fex, "gamenative/inbox/b.bin", 10)
        assertTrue(FexCodeCaches.dropMapsWithoutMultiblock(container, state, multiblock = false))
        assertTrue(waiting.exists())
        assertFalse(FexCodeCaches.dropMapsWithoutMultiblock(container, state, multiblock = false))
        assertTrue(FexCodeCaches.dropMapsWithoutMultiblock(container, state, multiblock = true))
        assertFalse(waiting.exists())
        assertFalse(File(fex, "gamenative/maps/aa.bin").exists())
        assertEquals(0, entry(state).getInt("blocks"))
    }

    @Test
    fun processMemoryComesFromProcStatus() {
        val status = "Name:\tgame.exe\nVmRSS:\t  300 kB\nRssAnon:\t  200 kB\nRssFile:\t  100 kB\nVmSwap:\t   50 kB\n"
        assertEquals(300L * 1024 to 250L * 1024, GameFileLog.memoryOf(status))
        assertEquals(0L to 0L, GameFileLog.memoryOf(""))
    }

    @Test
    fun onlyFilesOfTheLauncherAreLeftUncached() {
        assertTrue(FexCodeCaches.isUncachedImage("C:\\Program Files (x86)\\Battle.net\\Battle.net.15000\\libcef.dll"))
        assertTrue(FexCodeCaches.isUncachedImage("\\??\\C:\\ProgramData\\Battle.net\\Agent\\Agent.exe"))
        assertFalse(FexCodeCaches.isUncachedImage("C:\\Program Files (x86)\\Hearthstone\\Hearthstone.exe"))
        assertFalse(FexCodeCaches.isUncachedImage("A:\\Games\\libcef.dll"))
    }
}
