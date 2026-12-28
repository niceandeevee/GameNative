package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.utils.CustomGameScanner
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import java.io.File
import java.security.MessageDigest
import timber.log.Timber

/**
 * Places a file bundled in the app's assets into the game's install folder on every launch, writing
 * it only when it is missing or differs. Used for small helper DLLs that sit next to the game exe
 * (the game's own files are never modified; deleting the placed file undoes the fix).
 *
 * Setting [DISABLE_ENV_VAR]=1 in the container's environment variables takes the placed files out
 * again (a game file it replaced comes back from <name>.orig), to tell whether a helper is behind a
 * problem without touching the install by hand.
 */
class GameDirAssetFix(
    private val assetPath: String,
    private val gameRelativePath: String,
    /** The path starts at the folder of the custom game's program, which may be deeper than the game's own. */
    private val besideExecutable: Boolean = false,
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = runCatching {
        val folder = if (besideExecutable) executableDir(installPath, container) ?: return@runCatching false else File(installPath)
        val target = File(folder, gameRelativePath)
        if (EnvVars(container.envVars).get(DISABLE_ENV_VAR).trim() == "1") {
            return@runCatching remove(target).also { removed ->
                if (removed) Timber.tag("GameFixes").i("Removed $gameRelativePath for game $gameId ($DISABLE_ENV_VAR=1)")
            }
        }
        val bytes = context.assets.open(assetPath).use { it.readBytes() }
        place(target, bytes).also { written ->
            if (written) Timber.tag("GameFixes").i("Placed $assetPath as $gameRelativePath for game $gameId")
        }
    }.getOrElse { error ->
        Timber.tag("GameFixes").w(error, "Failed to place $assetPath for game $gameId")
        false
    }

    companion object {
        const val DISABLE_ENV_VAR = "GAMENATIVE_NO_HELPER_DLLS"
        internal const val MARKER_SUFFIX = ".gnhelper"

        private fun executableDir(installPath: String, container: Container): File? {
            val exe = CustomGameScanner.getLaunchExecutable(container).replace('\\', '/').substringAfter(":/")
            return File(installPath, exe).takeIf { it.isFile }?.parentFile
        }

        /** Takes a placed file out, putting back the game's own copy if one was kept. Returns whether it changed anything. */
        internal fun remove(target: File): Boolean {
            val backup = File(target.parentFile, target.name + ".orig")
            val marker = markerFor(target)
            if (backup.isFile) {
                target.delete()
                val restored = backup.renameTo(target)
                if (restored) marker.delete()
                return restored
            }
            marker.delete()
            return target.isFile && target.delete()
        }

        /** Sidecar holding the SHA-256 of the file we last placed at [target], so it is never taken for the game's own. */
        internal fun markerFor(target: File): File = File(target.parentFile, target.name + MARKER_SUFFIX)

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun writeMarker(marker: File, hash: String) {
            runCatching { marker.writeText(hash) }
                .onFailure { Timber.tag("GameFixes").w(it, "Could not write ${marker.name}") }
        }

        /** Writes [bytes] to [target] unless it already holds them. Returns whether it wrote. */
        internal fun place(target: File, bytes: ByteArray): Boolean {
            val marker = markerFor(target)
            val exists = target.isFile
            val current = if (exists && target.length() == bytes.size.toLong()) target.readBytes() else null
            if (current != null && current.contentEquals(bytes)) {
                // Placed by a build from before the marker existed: record it now, so a later asset update
                // doesn't take it for the game's own file.
                if (!marker.isFile) writeMarker(marker, sha256(bytes))
                return false
            }
            target.parentFile?.mkdirs()
            // A file the game shipped under this name is kept once as <name>.orig. The file there now is one we
            // placed (an older helper) when it matches the hash in the marker; a file that doesn't (e.g. the game
            // put its own back) is the game's.
            val backup = File(target.parentFile, target.name + ".orig")
            if (exists && !backup.exists()) {
                val placedHash = if (marker.isFile) runCatching { marker.readText().trim() }.getOrNull() else null
                if (placedHash.isNullOrEmpty() || placedHash != sha256(current ?: target.readBytes())) target.copyTo(backup)
            }
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) {
                    temp.delete()
                    error("could not move ${temp.name} to ${target.name}")
                }
            }
            writeMarker(marker, sha256(bytes))
            return true
        }
    }
}
