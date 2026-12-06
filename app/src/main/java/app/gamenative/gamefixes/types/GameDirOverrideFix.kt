package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import java.io.File
import timber.log.Timber

/**
 * Keeps the player's modified game files in place across Verify Files and Steam updates.
 *
 * Every file under `<install>/[OVERRIDE_DIR]/` is copied over the file at the same relative path in the install
 * folder on each launch, when the two differ in size or modification time. Validation restores the game's own
 * files but leaves this folder alone (Steam doesn't touch files it didn't ship), so a mod that has to replace a
 * stock file (for example Black Ops' `zone/Common/common_zombie_patch.ff`) comes back on the next launch.
 *
 * The game's own copy is kept once as `<name>.orig`. Deleting the override folder stops the fix; Verify Files
 * then restores the stock files.
 *
 * Each launch logs every override and whether it was already in place, so a log shows which version the game ran.
 */
class GameDirOverrideFix : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        val root = File(installPath, OVERRIDE_DIR)
        if (!root.isDirectory) return false
        var changed = false
        root.walkTopDown().filter { it.isFile }.forEach { source ->
            val relative = source.relativeTo(root).path
            runCatching {
                val target = File(installPath, relative)
                if (target.isFile && target.length() == source.length() && target.lastModified() == source.lastModified()) {
                    Timber.tag(TAG).i("Override %s in place (%d bytes) for game %s", relative, source.length(), gameId)
                    return@runCatching
                }
                val previous = if (target.isFile) target.length() else -1L
                target.parentFile?.mkdirs()
                val backup = File(target.parentFile, target.name + ".orig")
                if (target.isFile && !backup.exists()) target.copyTo(backup)
                val temp = File(target.parentFile, target.name + ".gntmp")
                source.copyTo(temp, overwrite = true)
                temp.setLastModified(source.lastModified())
                if (!temp.renameTo(target)) {
                    target.delete()
                    check(temp.renameTo(target)) { "could not move ${temp.name} to ${target.name}" }
                }
                changed = true
                Timber.tag(TAG).i(
                    "Override %s restored for game %s: %d bytes (game had %s)",
                    relative, gameId, source.length(), if (previous < 0) "no file" else "$previous bytes",
                )
            }.onFailure { Timber.tag(TAG).w(it, "Failed to apply override %s for game %s", relative, gameId) }
        }
        return changed
    }

    companion object {
        private const val TAG = "GameFixes"
        const val OVERRIDE_DIR = "gamenative_overrides"
    }
}
