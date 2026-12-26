package app.gamenative.utils

import android.content.Context
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The Wine debug log of the last session that had logging on. It keeps the start and the most recent part: what is in
 * between goes once the file gets too long, which a chatty channel manages within a minute.
 */
class WineLog internal constructor(
    file: File,
    private val headBytes: Long = 8 * MB,
    private val tailBytes: Long = 24 * MB,
    private val maxBytes: Long = 64 * MB,
) : Closeable {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var size = 0L
    private var dropped = 0L

    /** Unbuffered, so nothing is lost if the process dies. */
    @Synchronized
    fun write(line: String) {
        if (isNoise(line)) return
        val bytes = (line + "\n").toByteArray()
        try {
            out.write(bytes)
            size += bytes.size
            if (size > maxBytes) dropMiddle()
        } catch (e: IOException) {
            // Disk full, or the session is over: keep the game going.
        }
    }

    private fun dropMiddle() {
        val gone = size - headBytes - tailBytes
        dropped += gone
        val note = "\n\n===== $dropped bytes left out here =====\n\n".toByteArray()
        val buffer = ByteArray(1 shl 20)
        var from = size - tailBytes
        var to = headBytes
        out.seek(to)
        // the note is far shorter than what goes, so writing never catches up with reading
        out.write(note)
        to += note.size
        while (from < size) {
            out.seek(from)
            val count = out.read(buffer, 0, minOf(buffer.size.toLong(), size - from).toInt())
            if (count <= 0) break
            out.seek(to)
            out.write(buffer, 0, count)
            from += count
            to += count
        }
        out.setLength(to)
        out.seek(to)
        size = to
    }

    @Synchronized
    override fun close() = out.close()

    companion object {
        private const val MB = 1024L * 1024

        /** Written on every step of a 32-bit program with the "seh" channel on, and says nothing. */
        private const val NOISE = ":trace:seh:RtlGetExtendedContextLength2 "

        /** Only at the start of a line: another program's unfinished line can have it further on. */
        internal fun isNoise(line: String): Boolean = line.indexOf(NOISE) in 4..20

        fun file(context: Context) = File(context.getExternalFilesDir(null), "wine_logs/wine_debug.log")

        private var current: WineLog? = null

        /** A deleted file takes up space for as long as it is open. */
        @Synchronized
        fun closeCurrent() {
            try {
                current?.close()
            } catch (e: IOException) {
                // Nothing left to write.
            }
            current = null
        }

        /** Starts this session's log, or removes the last one when logging is off. */
        @Synchronized
        fun start(context: Context, enabled: Boolean): WineLog? {
            closeCurrent()
            val file = file(context)
            if (!enabled) {
                file.delete()
                return null
            }
            return try {
                file.parentFile?.mkdirs()
                WineLog(file).also { current = it }
            } catch (e: IOException) {
                null
            }
        }
    }
}
