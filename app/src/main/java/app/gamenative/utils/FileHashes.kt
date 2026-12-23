package app.gamenative.utils

import java.io.File
import java.security.MessageDigest

object FileHashes {
    /** Lower-case hex SHA-256 of [file], read in 64 KiB chunks. */
    fun sha256(file: File): String = hash(file, "SHA-256")

    /** Lower-case hex SHA-1 of [file], the hash Steam's manifests carry. */
    fun sha1(file: File): String = hash(file, "SHA-1")

    private fun hash(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
