package app.gamenative.utils

import com.winlator.container.Container
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FexCodeCachesBuiltinTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun pe(stub: String): File = tmp.newFile().apply {
        val bytes = ByteArray(256)
        bytes[0] = 'M'.code.toByte(); bytes[1] = 'Z'.code.toByte()
        stub.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, 64)
        writeBytes(bytes)
    }

    @Test
    fun wine_builtin_and_placeholder_files_count_as_builtins() {
        assertTrue(FexCodeCaches.isWineBuiltinFile(pe("Wine builtin DLL\u0000\u0000\u0000\u0000")))
        assertTrue(FexCodeCaches.isWineBuiltinFile(pe("Wine placeholder DLL")))
    }

    @Test
    fun a_native_dll_in_system32_does_not() {
        // DXVK's d3d11.dll: the usual MSVC/mingw DOS stub at offset 64.
        assertFalse(FexCodeCaches.isWineBuiltinFile(pe("\u000e\u001fº\u000e\u0000´\tÍ!¸\u0001LÍ!This")))
    }

    @Test
    fun a_missing_or_short_file_counts_as_a_builtin() {
        assertTrue(FexCodeCaches.isWineBuiltinFile(null))
        assertTrue(FexCodeCaches.isWineBuiltinFile(File(tmp.root, "nope.dll")))
        assertTrue(FexCodeCaches.isWineBuiltinFile(tmp.newFile().apply { writeBytes(ByteArray(10)) }))
    }

    private val path = "\\??\\C:\\windows\\syswow64\\user32.dll"

    private fun image(file: File, stamp: Int, machine: Int = 0x14c, marker: String = "Wine builtin DLL") {
        val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'M'.code.toByte()).put(1, 'Z'.code.toByte()).putInt(0x3C, 0x80)
        marker.toByteArray().forEachIndexed { i, c -> b.put(64 + i, c) }
        b.putInt(0x80, 0x4550).putShort(0x84, machine.toShort()).putInt(0x88, stamp).putInt(0x80 + 24 + 56, 0x1000)
        file.parentFile!!.mkdirs()
        file.writeBytes(b.array())
        file.setLastModified(1_700_000_000_000)
    }

    private inner class Prefix {
        val root: File = tmp.newFolder()
        val proton: File = tmp.newFolder()
        val container = Container("TEST_1").apply { setRootDir(root); wineVersion = "proton-a" }
        val own = File(proton, "user32.dll")
        val copy = File(root, ".wine/drive_c/windows/syswow64/user32.dll")
        val id = FexImageId.of("user32.dll", 0x1000, 7)

        init {
            image(own, 7)
            image(copy, 7)
        }

        fun stamp(bits: Int = 32) = FexCodeCaches.wineBuiltinStamp(container, proton, id, path, bits)
    }

    @Test
    fun wine_s_own_i386_dll_is_cached_for_32_bit_games_only() {
        val p = Prefix()
        assertNotNull(p.stamp())
        assertNull(p.stamp(bits = 64))
        for (machine in listOf(0x8664, 0xAA64)) {
            image(p.own, 7, machine)
            assertNull(p.stamp())
        }
    }

    @Test
    fun a_placeholder_or_a_native_dll_is_not_taken_for_wine_s_own() {
        val p = Prefix()
        image(p.copy, 7, marker = "Wine placeholder DLL")
        assertNull(p.stamp())
        image(p.copy, 7, marker = "This program cannot")
        assertNull(p.stamp())
    }

    @Test
    fun the_prefix_s_copy_from_an_earlier_proton_does_not_count() {
        val p = Prefix()
        image(p.own, 8)
        assertNull(p.stamp())
        // The prefix is behind, but Proton's file is the one that ran.
        image(p.own, 7)
        image(p.copy, 6)
        assertNotNull(p.stamp())
    }

    @Test
    fun a_cache_of_another_proton_build_is_deleted() {
        val changes = listOf<(Prefix) -> Unit>(
            { },
            { it.container.wineVersion = "proton-b" },
            { it.own.appendBytes(ByteArray(8)); it.own.setLastModified(1_700_000_000_000) },
            { it.own.setLastModified(1_700_000_100_000) },
            { image(it.own, 8) },
            { it.own.delete() },
        )
        for ((i, change) in changes.withIndex()) {
            val p = Prefix()
            val key = "%016x".format(p.id)
            val cache = File(p.root, ".wine/drive_c/users/xuser/AppData/Local/fex-emu/cache/user32.dll-$key-0000000000000000")
            cache.parentFile!!.mkdirs()
            cache.writeText("x")
            val entry = JSONObject().put("path", path).put("name", "user32.dll").put("bits", 32).put("cacheName", cache.name)
                .put("proton", p.stamp())
            val state = JSONObject().put("images", JSONObject().put(key, entry))
            change(p)
            val dropped = FexCodeCaches.dropMismatchedImages(p.container, state, p.proton)
            assertEquals("change $i", i != 0, dropped)
            assertEquals("change $i", i == 0, cache.exists())
            assertEquals("change $i", i == 0, state.getJSONObject("images").has(key))
        }
    }

    @Test
    fun helper_dlls_are_left_out_by_name_wherever_they_are() {
        assertTrue(FexCodeCaches.isUncachedImage("\\??\\C:\\windows\\syswow64\\xinput1_3.dll"))
        assertTrue(FexCodeCaches.isUncachedImage("A:\\Game\\POWRPROF.dll"))
        assertFalse(FexCodeCaches.isUncachedImage(path))
    }

    private fun pending(vararg blocks: Int) = blocks.map { it.toString() to JSONObject().put("blocks", it) }

    private fun preLaunch(vararg blocks: Int, cached: Set<Int> = emptySet()) =
        FexCodeCaches.preLaunchImages(pending(*blocks)) { it.getInt("blocks") in cached }.map { it.first.toInt() }

    @Test
    fun a_launch_waits_only_for_large_images_without_a_cache() {
        assertEquals(listOf(11_069, 7_271), preLaunch(1_996, 7_271, 11_069, 400))
        assertEquals(listOf(7_271), preLaunch(7_271, 11_069, cached = setOf(11_069)))
        assertEquals(emptyList<Int>(), preLaunch(1_996, 4_999))
    }

    @Test
    fun a_launch_waits_for_a_limited_number_of_blocks() {
        assertEquals(listOf(12_000, 11_000), preLaunch(11_000, 12_000, 10_000, 327_000))
        assertEquals(emptyList<Int>(), preLaunch(327_000))
    }
}
