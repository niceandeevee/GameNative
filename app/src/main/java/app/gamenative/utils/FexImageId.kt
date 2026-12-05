package app.gamenative.utils

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * The file id FEX gives a PE image (FEX Source/Windows/Common/ImageTracker.cpp, ComputeCodeMapId):
 * XXH3-64 of the lowercased file name, XORed with (SizeOfImage << 32 | TimeDateStamp) from the PE
 * header. FEX finds a code cache by this id alone, so a cache is only valid for the file whose id it carries.
 */
object FexImageId {

    /** The id of [file] as FEX computes it for an image loaded under [name], or null when it is not a readable PE file. */
    fun of(file: File, name: String = file.name): Long? {
        if (!file.isFile) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 0x40) return null
                raf.seek(0x3C)
                val peOffset = readU32(raf)
                if (peOffset < 0x40 || peOffset + 24 + 60 > raf.length()) return null
                raf.seek(peOffset)
                if (readU32(raf) != 0x00004550L) return null
                raf.seek(peOffset + 8)
                val timeDateStamp = readU32(raf)
                raf.seek(peOffset + 24 + 56)
                val sizeOfImage = readU32(raf)
                of(name, sizeOfImage, timeDateStamp)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun of(name: String, sizeOfImage: Long, timeDateStamp: Long): Long {
        val nameHash = xxh3(name.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        return nameHash xor ((sizeOfImage shl 32) or (timeDateStamp and 0xFFFFFFFFL))
    }

    private fun readU32(raf: RandomAccessFile): Long {
        val b = ByteArray(4)
        raf.readFully(b)
        return r32(b, 0)
    }

    // XXH3-64 with seed 0 (xxHash 0.8), for inputs up to 240 bytes, which covers any file name.

    private const val P64_1 = -0x61c8864e7a143579L // 0x9E3779B185EBCA87
    private const val P64_2 = -0x3d4d51c2d82b14b1L // 0xC2B2AE3D27D4EB4F
    private const val P64_3 = 0x165667B19E3779F9L
    private const val MX1 = 0x165667919E3779F9L
    private const val MX2 = -0x604de39ae16720dbL // 0x9FB21C651E98DF25

    private val SECRET: ByteArray = (
        "b8fe6c3923a44bbe7c01812cf721ad1cded46de9839097db7240a4a4b7b3671f" +
            "cb79e64eccc0e578825ad07dccff7221b8084674f743248ee03590e6813a264c" +
            "3c2852bb91c300cb88d0658b1b532ea371644897a20df94e3819ef46a9deacd8" +
            "a8fa763fe39c343ff9dcbbc7c70b4f1d8a51e04bcdb45931c89f7ec9d9787364" +
            "eac5ac8334d3ebc3c581a0fffa1363eb170ddd51b7f0da49d316552629d4689e" +
            "2b16be587d47a1fc8ff8b8d17ad031ce45cb3a8f95160428afd7fbcabb4b407e"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun xxh3(input: ByteArray): Long {
        val len = input.size
        require(len <= 240) { "only short inputs are supported" }
        return when {
            len == 0 -> xxh64Avalanche(r64(SECRET, 56) xor r64(SECRET, 64))
            len <= 3 -> {
                val c1 = input[0].toLong() and 0xFF
                val c2 = input[len shr 1].toLong() and 0xFF
                val c3 = input[len - 1].toLong() and 0xFF
                val combined = (c1 shl 16) or (c2 shl 24) or c3 or (len.toLong() shl 8)
                val bitflip = r32(SECRET, 0) xor r32(SECRET, 4)
                xxh64Avalanche(combined xor bitflip)
            }
            len <= 8 -> {
                val in1 = r32(input, 0)
                val in2 = r32(input, len - 4)
                val bitflip = r64(SECRET, 8) xor r64(SECRET, 16)
                rrmxmx(((in1 shl 32) + in2) xor bitflip, len)
            }
            len <= 16 -> {
                val lo = r64(input, 0) xor (r64(SECRET, 24) xor r64(SECRET, 32))
                val hi = r64(input, len - 8) xor (r64(SECRET, 40) xor r64(SECRET, 48))
                val acc = len.toLong() + java.lang.Long.reverseBytes(lo) + hi + mul128Fold64(lo, hi)
                avalanche(acc)
            }
            len <= 128 -> {
                var acc = len.toLong() * P64_1
                if (len > 32) {
                    if (len > 64) {
                        if (len > 96) {
                            acc += mix16(input, 48, 96)
                            acc += mix16(input, len - 64, 112)
                        }
                        acc += mix16(input, 32, 64)
                        acc += mix16(input, len - 48, 80)
                    }
                    acc += mix16(input, 16, 32)
                    acc += mix16(input, len - 32, 48)
                }
                acc += mix16(input, 0, 0)
                acc += mix16(input, len - 16, 16)
                avalanche(acc)
            }
            else -> {
                var acc = len.toLong() * P64_1
                for (i in 0 until 8) acc += mix16(input, 16 * i, 16 * i)
                acc = avalanche(acc)
                for (i in 8 until len / 16) acc += mix16(input, 16 * i, 16 * (i - 8) + 3)
                acc += mix16(input, len - 16, 136 - 17)
                avalanche(acc)
            }
        }
    }

    private fun mix16(input: ByteArray, at: Int, secretAt: Int): Long =
        mul128Fold64(r64(input, at) xor r64(SECRET, secretAt), r64(input, at + 8) xor r64(SECRET, secretAt + 8))

    /** Low 64 bits XOR high 64 bits of the unsigned 128-bit product. */
    private fun mul128Fold64(a: Long, b: Long): Long {
        val lo = a * b
        return lo xor unsignedMultiplyHigh(a, b)
    }

    private fun unsignedMultiplyHigh(a: Long, b: Long): Long {
        val aLo = a and 0xFFFFFFFFL
        val aHi = a ushr 32
        val bLo = b and 0xFFFFFFFFL
        val bHi = b ushr 32
        val ll = aLo * bLo
        val hl = aHi * bLo
        val lh = aLo * bHi
        val hh = aHi * bHi
        val cross = (ll ushr 32) + (hl and 0xFFFFFFFFL) + lh
        return hh + (hl ushr 32) + (cross ushr 32)
    }

    private fun xxh64Avalanche(hash: Long): Long {
        var h = hash
        h = h xor (h ushr 33)
        h *= P64_2
        h = h xor (h ushr 29)
        h *= P64_3
        return h xor (h ushr 32)
    }

    private fun avalanche(hash: Long): Long {
        var h = hash
        h = h xor (h ushr 37)
        h *= MX1
        return h xor (h ushr 32)
    }

    private fun rrmxmx(hash: Long, len: Int): Long {
        var h = hash
        h = h xor (java.lang.Long.rotateLeft(h, 49) xor java.lang.Long.rotateLeft(h, 24))
        h *= MX2
        h = h xor ((h ushr 35) + len)
        h *= MX2
        return h xor (h ushr 28)
    }

    private fun r32(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)

    private fun r64(b: ByteArray, at: Int): Long = r32(b, at) or (r32(b, at + 4) shl 32)
}
