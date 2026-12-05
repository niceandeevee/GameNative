package app.gamenative.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FexImageIdTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // Reference values from the xxhash 0.8 Python binding (xxh3_64, seed 0).
    private val reference = listOf(
        "" to 0x2d06800538d394c2UL,
        "a" to 0xe6c632b61e964e1fUL,
        "ab" to 0xa873719c24d5735cUL,
        "abc" to 0x78af5f94892f3950UL,
        "dinput8.dll" to 0xfa68f814fe3407acUL,
        "d3d9.dll" to 0x23c9a01ae42cac6bUL,
        "kernelbase.dll" to 0x1b8a5472e04fa238UL,
        "payday_win32_release.exe" to 0x15188e90bb7ae4b4UL,
        "x".repeat(17) to 0x89975e6b7d2f5a11UL,
        "y".repeat(33) to 0xc2ea333557bf834eUL,
        "z".repeat(65) to 0xc9faadb6c3a64a0dUL,
        "w".repeat(100) to 0x11360e1a25d0caa3UL,
        "q".repeat(128) to 0x8d3ef19b7a0aea21UL,
        "r".repeat(129) to 0xfec4c33b05c9b2aeUL,
        "s".repeat(200) to 0x005bc0e23d11f9e5UL,
        "t".repeat(240) to 0x320d810b337b06b6UL,
        "abcdefghijklmnopqrstuvwxyz0123456789".repeat(6) to 0x3e30b58a4773d485UL,
    )

    @Test
    fun xxh3MatchesReference() {
        for ((input, expected) in reference) {
            assertEquals("xxh3(\"$input\")", expected.toLong(), FexImageId.xxh3(input.toByteArray()))
        }
    }

    // The id of Wine's builtin dinput8.dll (SizeOfImage 0x37000, TimeDateStamp 0x6b007d89) that a cache in the field carried.
    @Test
    fun idOfWineDinput8() {
        assertEquals(0xfa6b881495347a25UL.toLong(), FexImageId.of("DINPUT8.dll", 0x37000, 0x6b007d89))
    }

    @Test
    fun idFromPeHeader() {
        val file = pe(tmp.newFile("dinput8.dll"), sizeOfImage = 0x37000, timeDateStamp = 0x6b007d89)
        assertEquals(0xfa6b881495347a25UL.toLong(), FexImageId.of(file))
    }

    @Test
    fun notPe() {
        val file = tmp.newFile("x.dll").apply { writeBytes(ByteArray(512)) }
        assertNull(FexImageId.of(file))
        assertNull(FexImageId.of(File(tmp.root, "missing.dll")))
    }

    private fun pe(file: File, sizeOfImage: Int, timeDateStamp: Int): File {
        val b = ByteArray(0x200)
        b[0] = 'M'.code.toByte(); b[1] = 'Z'.code.toByte()
        put32(b, 0x3C, 0x80)
        put32(b, 0x80, 0x00004550)
        put32(b, 0x80 + 8, timeDateStamp)
        put32(b, 0x80 + 24 + 56, sizeOfImage)
        file.writeBytes(b)
        return file
    }

    private fun put32(b: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) b[at + i] = (v ushr (8 * i)).toByte()
    }
}
