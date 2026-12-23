package app.gamenative.utils

import com.winlator.container.Container
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The bookkeeping around Steam's Custom Executable Generation: Steam rewrites the executables of these games
 * for the signed-in account, and the shipped file does not run.
 *
 * A rewritten executable can stop working after the Proton or FEX it was made under is replaced (Black Ops
 * then dies while loading its menu until Verify Files), and Steam only rewrites a shipped file. So the record
 * kept here names the Proton and FEX of the last rewrite and the files it produced; when either differs, the
 * shipped files are put back first. It is kept per game: Black Ops and its Multiplayer share one folder.
 */
object SteamCeg {
    private const val DIR = ".steam_ceg"
    private const val PREVIOUS_SUFFIX = ".previous"
    private const val ORIGINAL_SUFFIX = ".original"

    /** An executable Steam rewrites, as shipped: [path] is relative to the game folder with forward slashes. */
    data class Executable(val depotId: Int, val path: String, val size: Long, val sha1: String)

    fun environment(container: Container): String = "${container.wineVersion}|${container.fexCoreVersion}"

    /** The executables of [depotIds] that Steam rewrites, from the installed manifests. */
    fun executables(appDirPath: String, depotIds: Set<Int>): List<Executable> =
        DepotManifestFiles.installedManifests(appDirPath)
            .filterKeys { it in depotIds }
            .flatMap { (depotId, gid) ->
                val manifest = runCatching {
                    DepotManifest.loadFromFile(DepotManifestFiles.manifestFile(appDirPath, depotId, gid.toLong()).absolutePath)
                }.getOrNull()
                manifest?.files.orEmpty()
                    .filter { it.flags.contains(EDepotFileFlag.CustomExecutable) }
                    .map { Executable(depotId, it.fileName.replace('\\', '/'), it.totalSize, it.fileHash.toHex()) }
            }

    /** Whether Steam already rewrote this game's executables under [environment] and nothing replaced them since. */
    fun isCurrent(appDir: File, appId: Int, environment: String): Boolean {
        val file = recordFile(appDir, appId)
        if (!file.isFile) return false
        return try {
            val record = JSONObject(file.readText())
            val files = record.getJSONArray("files")
            record.getString("environment") == environment && files.length() > 0 &&
                (0 until files.length()).all { index ->
                    val entry = files.getJSONObject(index)
                    val exe = File(appDir, entry.getString("path"))
                    exe.isFile && exe.length() == entry.getLong("size") && exe.lastModified() == entry.getLong("modified")
                }
        } catch (e: JSONException) {
            Timber.w(e, "Unreadable executable record for $appId")
            false
        } catch (e: IOException) {
            Timber.w(e, "Unreadable executable record for $appId")
            false
        }
    }

    fun saveRecord(appDir: File, appId: Int, environment: String, executables: List<Executable>) {
        val files = JSONArray()
        for (exe in executables) {
            val file = locate(appDir, exe.path)
            files.put(
                JSONObject()
                    .put("path", file.relativeTo(appDir).path)
                    .put("size", file.length())
                    .put("modified", file.lastModified()),
            )
        }
        val target = recordFile(appDir, appId)
        try {
            target.parentFile?.mkdirs()
            target.writeText(JSONObject().put("environment", environment).put("files", files).toString())
        } catch (e: IOException) {
            Timber.w(e, "Could not save the executable record for $appId")
        }
    }

    /** A download run for [appId] may have put shipped files back. */
    fun forget(appDirPath: String, appId: Int) {
        val file = recordFile(File(appDirPath), appId)
        if (file.exists() && !file.delete()) Timber.w("Could not delete ${file.path}")
    }

    /**
     * Puts the shipped version of each executable in place: from the copy kept here, else through [download],
     * which gets the ones that have no copy. The replaced files are kept for [restorePrevious]. Returns false,
     * with the files as they were, when a shipped file can't be had (offline).
     */
    fun restoreShipped(appDir: File, executables: List<Executable>, download: (List<Executable>) -> Boolean): Boolean {
        val replaced = mutableListOf<Executable>()
        try {
            val missing = mutableListOf<Executable>()
            for (exe in executables) {
                val file = locate(appDir, exe.path)
                val original = keptFile(appDir, exe, ORIGINAL_SUFFIX)
                if (isShipped(file, exe)) {
                    val previous = keptFile(appDir, exe, PREVIOUS_SUFFIX)
                    if (previous.exists() && !previous.delete()) Timber.w("Could not delete ${previous.path}")
                    if (!isShipped(original, exe)) keepOriginal(file, original)
                    continue
                }
                if (file.isFile) {
                    copy(file, keptFile(appDir, exe, PREVIOUS_SUFFIX))
                    replaced += exe
                }
                if (isShipped(original, exe)) copy(original, file) else missing += exe
            }
            if (missing.isEmpty()) return true
            if (download(missing) && missing.all { isShipped(locate(appDir, it.path), it) }) {
                for (exe in missing) keepOriginal(locate(appDir, exe.path), keptFile(appDir, exe, ORIGINAL_SUFFIX))
                return true
            }
        } catch (e: IOException) {
            Timber.w(e, "Could not put the shipped executables back")
        }
        restorePrevious(appDir, replaced)
        return false
    }

    /** Puts back the files [restoreShipped] replaced. Returns whether every one of [executables] had one. */
    fun restorePrevious(appDir: File, executables: List<Executable>): Boolean =
        executables.map { exe ->
            val previous = keptFile(appDir, exe, PREVIOUS_SUFFIX)
            try {
                previous.isFile && copy(previous, locate(appDir, exe.path))
            } catch (e: IOException) {
                Timber.w(e, "Could not put back ${exe.path}")
                false
            }
        }.all { it }

    private fun recordFile(appDir: File, appId: Int) = File(appDir, "$DIR/$appId.json")

    private fun keptFile(appDir: File, exe: Executable, suffix: String) =
        File(appDir, "$DIR/${exe.path.replace('/', '_')}$suffix")

    private fun locate(appDir: File, path: String): File =
        FileUtils.findFileCaseInsensitive(appDir, path) ?: File(appDir, path)

    private fun isShipped(file: File, exe: Executable): Boolean =
        file.isFile && file.length() == exe.size && FileHashes.sha1(file) == exe.sha1

    /** Only saves the next restore a download, so a failure (a full disk) must not stop the launch. */
    private fun keepOriginal(file: File, original: File) {
        try {
            copy(file, original)
        } catch (e: IOException) {
            Timber.w(e, "Could not keep a copy of ${file.name}")
        }
    }

    /** Copies next to [to] and renames, so an interrupted copy never leaves a cut-off file. */
    private fun copy(from: File, to: File): Boolean {
        to.parentFile?.mkdirs()
        val partial = File(to.path + ".gntmp")
        try {
            Files.copy(from.toPath(), partial.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Files.move(partial.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(partial.toPath())
        }
        return true
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
