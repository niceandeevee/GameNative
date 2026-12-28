package app.gamenative.utils

import android.content.Context
import com.winlator.container.Container
import com.winlator.container.ContainerFiles
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.io.RandomAccessFile
import timber.log.Timber

/**
 * The ARM64 build of winhandler.exe (tools/winhandler): it starts sooner than the x64 one, which FEX has to translate.
 * Only for games that are plain x86 or x64 programs. Wine starts its own programs (cmd, msiexec) as ARM64 when an ARM64
 * program starts them, and batch files and x64 installers can fail that way, so those keep the x64 winhandler.
 */
object ArmWinHandler {
    private const val ASSET = "winhandler/winhandler-arm64.exe"
    private const val DIR = "opt/gamenative"
    private const val PLAIN = "winhandler.exe "
    private const val WITH_PATH = "Z:\\opt\\gamenative\\winhandler.exe "

    /** [startCommand] ("winhandler.exe "<program>" ...") with the ARM64 winhandler where that is safe. */
    fun apply(context: Context, container: Container, startCommand: String): String = try {
        val root = ImageFs.find(context).rootDir
        val usable = startCommand.startsWith(PLAIN) && "arm64ec" in container.wineVersion &&
            isPlainX86(target(startCommand)?.let { toFile(container, root, it) }) && install(context, root)
        if (usable) WITH_PATH + startCommand.removePrefix(PLAIN) else startCommand
    } catch (e: Exception) {
        Timber.w(e, "Could not set up the ARM64 winhandler, using the x64 one")
        startCommand
    }

    /** The program winhandler is asked to start, or null when it isn't an .exe with its full path. */
    internal fun target(startCommand: String): String? = Regex("^winhandler\\.exe \"([A-Za-z]:[\\\\/][^\"]*\\.exe)\"", RegexOption.IGNORE_CASE)
        .find(startCommand)?.groupValues?.get(1)

    internal fun toFile(container: Container, imageFsRoot: File, windowsPath: String): File? {
        val path = windowsPath.substring(2).replace('\\', '/').split('/').filter { it.isNotEmpty() }.joinToString("/")
        return when (val drive = windowsPath[0].uppercaseChar()) {
            'C' -> ContainerFiles.resolve(container, "drive_c/$path")
            'Z' -> File(imageFsRoot, path)
            else -> Container.drivesIterator(container.drives).firstOrNull { it[0].equals(drive.toString(), ignoreCase = true) }
                ?.let { File(it[1], path) }
        }
    }

    /** Whether [file] is an x86 or x64 program that isn't one of Wine's own (those also have ARM64 code inside). */
    internal fun isPlainX86(file: File?): Boolean {
        if (file == null || !file.isFile || FexCodeCaches.isWineBuiltinFile(file)) return false
        return RandomAccessFile(file, "r").use { raf ->
            raf.seek(0x3C)
            raf.seek(Integer.reverseBytes(raf.readInt()).toLong())
            raf.readInt() == 0x50450000 && (java.lang.Short.reverseBytes(raf.readShort()).toInt() and 0xFFFF) in setOf(0x14c, 0x8664)
        }
    }

    private fun install(context: Context, root: File): Boolean {
        val bytes = context.assets.open(ASSET).use { it.readBytes() }
        val file = File(root, "$DIR/winhandler.exe")
        if (file.isFile && file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) return true
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeBytes(bytes)
        return temp.renameTo(file).also { if (it) Timber.i("Installed the ARM64 winhandler at $file") else temp.delete() }
    }
}
