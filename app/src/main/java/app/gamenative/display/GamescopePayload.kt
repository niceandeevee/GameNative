package app.gamenative.display

import android.content.Context
import app.gamenative.service.SteamService
import app.gamenative.utils.AssetUtils
import com.winlator.core.TarCompressorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Versioned gamescope payload (gamescope, XWayland, scaling clients), fetched on the first gamescope launch. */
object GamescopePayload {
    const val VERSION = "20261223.1"
    const val ARCHIVE = "gamescope-gamenative-$VERSION.tzst"
    private const val STAMP = ".payload.version"

    /** The Xwayland of payload 20261223.1, where `xwl_seat_set_cursor` is in the file, and ARM64's `ret`. */
    private const val XWAYLAND_SHA256 = "0012210106f10fdc1b36a00b5afce63d06baa44decffcfed77342544775c0c16"
    private const val SET_CURSOR_OFFSET = 0x90fdc
    private val RETURN = byteArrayOf(0xc0.toByte(), 0x03, 0x5f, 0xd6.toByte())

    fun directory(filesDir: File): File = GamescopeSettings.gamescopeDir(filesDir)

    /**
     * The program that gives game windows the foreground. Ours is an ARM64 one, which runs without the x86 emulator;
     * an x86-64 Wine needs the payload's.
     */
    fun windowHelper(context: Context, native: Boolean): File {
        val bin = File(directory(context.filesDir), "bin")
        val payload = File(bin, "gn-activate.exe")
        if (!native) return payload
        val helper = File(bin, "gn-activate-arm64.exe")
        return try {
            context.assets.open("gamescope/${helper.name}").use { input -> helper.outputStream().use { input.copyTo(it) } }
            helper
        } catch (e: IOException) {
            Timber.w(e, "Could not unpack ${helper.name}")
            payload
        }
    }

    fun isReady(filesDir: File): Boolean {
        val dir = directory(filesDir)
        return File(dir, "bin").isDirectory &&
            runCatching { File(dir, STAMP).readText().trim() }.getOrNull() == VERSION
    }

    suspend fun ensure(context: Context, onProgress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val filesDir = context.filesDir
        if (isReady(filesDir)) return@withContext directory(filesDir).also(::stopCursorPictures)
        val archive = File(filesDir, ARCHIVE)
        if (!archive.isFile || archive.length() == 0L) {
            archive.delete()
            // A payload shipped inside the APK wins over the download: it is the
            // build that was exercised with this app, and it needs no network.
            // Only when the asset is absent does the published archive get
            // fetched.
            if (copyFromAssets(context, archive)) {
                onProgress(1.0f)
            } else {
                try {
                    SteamService.fetchFileWithFallback(ARCHIVE, archive, context, onProgress)
                } catch (e: Exception) {
                    archive.delete()
                    throw e
                }
            }
        }
        install(archive, filesDir).also(::stopCursorPictures)
    }

    /**
     * Xwayland sends a new picture to gamescope each time the cursor shows again. gamescope reads the cursor from X11
     * instead and never gives these back: after 65,000 of them (39 minutes of Axis & Allies) Xwayland can map no more
     * memory and ends, and the game with it. This makes `xwl_seat_set_cursor` return at once. Any other Xwayland than the
     * one this was tested with stays as it is.
     */
    internal fun stopCursorPictures(payload: File) {
        val server = File(payload, "bin/Xwayland")
        val patched = File(payload, "bin/Xwayland.new")
        try {
            val program = server.readBytes()
            if (program.size < SET_CURSOR_OFFSET + RETURN.size) return
            if (program.copyOfRange(SET_CURSOR_OFFSET, SET_CURSOR_OFFSET + RETURN.size).contentEquals(RETURN)) return
            val hash = MessageDigest.getInstance("SHA-256").digest(program).joinToString("") { "%02x".format(it) }
            if (hash != XWAYLAND_SHA256) {
                Timber.w("Unknown Xwayland $hash: cursor pictures stay on")
                return
            }
            RETURN.copyInto(program, SET_CURSOR_OFFSET)
            patched.writeBytes(program)
            if (!patched.setExecutable(true) || !patched.renameTo(server)) throw IOException("Could not replace $server")
            Timber.i("Xwayland no longer sends cursor pictures")
        } catch (e: IOException) {
            Timber.w(e, "Could not change Xwayland")
            patched.delete()
        }
    }

    /** Whether this APK carries the payload, and if so, copy it out to [dest]. */
    private fun copyFromAssets(context: Context, dest: File): Boolean {
        val assets = context.assets
        val present = runCatching { assets.open(ARCHIVE).close() }.isSuccess
        if (!present) return false
        return runCatching {
            assets.open(ARCHIVE).use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
        }
            .onFailure {
                Timber.w(it, "Failed to copy $ARCHIVE from assets")
                dest.delete()
            }
            .isSuccess
    }

    @Synchronized
    internal fun install(archive: File, filesDir: File): File {
        val target = directory(filesDir)
        if (isReady(filesDir)) return target
        val tempDir = File(target.parentFile, "${target.name}.tmp")
        AssetUtils.deleteTree(tempDir)
        tempDir.mkdirs()
        if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, archive, tempDir)) {
            AssetUtils.deleteTree(tempDir)
            archive.delete()
            error("Failed to extract $ARCHIVE")
        }
        File(tempDir, STAMP).writeText(VERSION)
        AssetUtils.deleteTree(target)
        if (!tempDir.renameTo(target)) {
            AssetUtils.deleteTree(tempDir)
            error("Failed to promote $ARCHIVE")
        }
        archive.delete()
        Timber.i("Gamescope payload $VERSION ready at ${target.absolutePath}")
        return target
    }
}
