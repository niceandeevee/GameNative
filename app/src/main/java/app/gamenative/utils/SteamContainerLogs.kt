package app.gamenative.utils

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Steam's own logs (connection_log.txt, bootstrap_log.txt, ...) from inside the container that ran
 * last, for the app log export. When a game sits on "connecting" (Black Ops II), they show what
 * Steam inside Wine was doing: logon, CM connection, app ticket and lobby requests.
 */
object SteamContainerLogs {
    internal const val TAIL_BYTES = 512L * 1024
    /** Logs older than this before the newest one belong to earlier sessions and are left out. */
    internal const val SESSION_WINDOW_MS = 6L * 60 * 60 * 1000
    private const val STEAM_LOGS = ".wine/drive_c/Program Files (x86)/Steam/logs"

    /** The Steam logs folder of the container whose Steam wrote last, or null. */
    internal fun newestLogsDir(homeDir: File): File? =
        homeDir.listFiles { f -> f.isDirectory && f.name.startsWith("xuser-") }
            ?.mapNotNull { File(it, STEAM_LOGS).takeIf(File::isDirectory) }
            ?.map { dir -> dir to (dir.listFiles()?.maxOfOrNull { it.lastModified() } ?: 0L) }
            ?.filter { it.second > 0L }
            ?.maxByOrNull { it.second }
            ?.first

    /** This session's log files, connection_log.txt first. */
    internal fun sessionFiles(logsDir: File): List<File> {
        val files = logsDir.listFiles { f -> f.isFile && f.length() > 0 && f.name.endsWith(".txt", ignoreCase = true) }
            ?.toList().orEmpty()
        val newest = files.maxOfOrNull { it.lastModified() } ?: return emptyList()
        return files.filter { newest - it.lastModified() <= SESSION_WINDOW_MS }
            .sortedWith(compareBy({ !it.name.startsWith("connection_log", ignoreCase = true) }, { it.name }))
    }

    /** Appends each of this session's Steam logs (the last [TAIL_BYTES] of each) to [out]. */
    fun writeTo(out: OutputStream, homeDir: File) {
        val dir = newestLogsDir(homeDir) ?: run {
            out.write("\n\n===== Steam logs: none found in any container =====\n".toByteArray())
            return
        }
        val container = dir.parentFile?.parentFile?.parentFile?.parentFile?.parentFile?.name ?: "?"
        for (file in sessionFiles(dir)) {
            out.write("\n\n===== Steam log $container/${file.name} (${file.length()} bytes) =====\n".toByteArray())
            RandomAccessFile(file, "r").use { raf ->
                raf.seek((raf.length() - TAIL_BYTES).coerceAtLeast(0L))
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
    }
}
