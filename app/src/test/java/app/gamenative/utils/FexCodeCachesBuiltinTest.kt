package app.gamenative.utils

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
}
