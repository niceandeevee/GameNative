package app.gamenative.gamefixes

import android.content.Context
import android.os.Environment
import com.winlator.container.Container
import java.io.File
import java.io.RandomAccessFile
import timber.log.Timber

/**
 * Marks an AnyCPU .NET exe as 32-bit only (the CLR header's 32BITREQUIRED flag, what Microsoft's
 * `corflags /32BITREQ+` sets) so Wine runs it as a 32-bit process.
 *
 * Wine runs an AnyCPU .NET exe as a 64-bit process, and on this ARM64EC Wine that process is ARM
 * code that can only load an ARM build of Wine Mono's runtime, which Wine Mono doesn't ship:
 * "err:mscoree:load_mono Could not load Mono into this process" and the program exits before
 * showing anything (Plutonium's plutonium.exe, the Black Ops Mod Tools' bin\Launcher.exe). As a 32-bit
 * process it runs under WoW64 with Wine Mono's x86 runtime.
 *
 * [fileNames] are paths relative to the game folder (also looked up in the phone's Download folder,
 * drive D:), checked on every launch, so a copy a launcher re-downloads or Verify Files restores is
 * patched again. Only the CLR header's flags word changes; a native exe is left alone.
 */
class DotNet32BitFix(
    private val fileNames: List<String>,
    /** Folders under the container's Wine prefix whose .exe files are all checked (native ones are left alone). */
    private val prefixDirs: List<String> = emptyList(),
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        val dirs = listOf(
            File(installPath),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        )
        val files = dirs.flatMap { dir -> fileNames.map { File(dir, it) } } +
            prefixDirs.flatMap { rel ->
                File(container.rootDir, ".wine/$rel").listFiles { f -> f.isFile && f.name.endsWith(".exe", ignoreCase = true) }
                    .orEmpty().toList()
            }
        for (file in files) {
            if (!file.isFile) continue
            runCatching { if (force32Bit(file)) Timber.tag("GameFixes").i("Marked ${file.path} 32-bit only (.NET) for game $gameId") }
                .onFailure {
                    Timber.tag("GameFixes").w(it, "Could not mark ${file.path} 32-bit only")
                    reportWriteFailure(context, file)
                }
        }
        return true
    }

    companion object {
        private const val COMIMAGE_FLAGS_ILONLY = 0x1
        private const val COMIMAGE_FLAGS_32BITREQUIRED = 0x2
        private const val CLR_DIRECTORY = 14

        /** Sets 32BITREQUIRED on an IL-only PE32 .NET image. Returns whether the file changed. */
        internal fun force32Bit(file: File): Boolean = RandomAccessFile(file, "rw").use { f ->
            fun u16(at: Long): Int { f.seek(at); return f.read() or (f.read() shl 8) }
            fun u32(at: Long): Long { f.seek(at); val b = ByteArray(4); f.readFully(b); return (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24) }

            if (f.length() < 0x40 || u16(0) != 0x5A4D) return false
            val pe = u32(0x3C)
            if (pe <= 0 || pe + 24 > f.length() || u32(pe) != 0x00004550L) return false
            val sections = u16(pe + 6)
            val optSize = u16(pe + 20)
            val opt = pe + 24
            if (u16(opt) != 0x10B) return false // PE32 only: a PE32+ image is 64-bit by design
            val numDirs = u32(opt + 92)
            if (numDirs <= CLR_DIRECTORY) return false
            val clrRva = u32(opt + 96 + CLR_DIRECTORY * 8L)
            if (clrRva == 0L) return false
            // RVA -> file offset through the section table.
            val secTable = opt + optSize
            var clrOffset = -1L
            for (i in 0 until sections) {
                val s = secTable + i * 40L
                val va = u32(s + 12)
                val rawSize = u32(s + 16)
                val rawPtr = u32(s + 20)
                val vSize = maxOf(u32(s + 8), rawSize)
                if (clrRva >= va && clrRva < va + vSize) { clrOffset = rawPtr + (clrRva - va); break }
            }
            if (clrOffset < 0 || clrOffset + 20 > f.length()) return false
            val flagsAt = clrOffset + 16
            val flags = u32(flagsAt)
            if (flags and COMIMAGE_FLAGS_ILONLY.toLong() == 0L) return false
            if (flags and COMIMAGE_FLAGS_32BITREQUIRED.toLong() != 0L) return false
            val updated = flags or COMIMAGE_FLAGS_32BITREQUIRED.toLong()
            f.seek(flagsAt)
            f.write(byteArrayOf(updated.toByte(), (updated shr 8).toByte(), (updated shr 16).toByte(), (updated shr 24).toByte()))
            true
        }
    }
}
