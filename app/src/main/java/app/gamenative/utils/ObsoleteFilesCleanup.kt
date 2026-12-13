package app.gamenative.utils

import android.content.Context
import app.gamenative.ui.REAL_STEAM_CLIENT_ARCHIVE
import app.gamenative.ui.STEAM_EMULATOR_ARCHIVE
import java.io.File
import timber.log.Timber

/**
 * Deletes downloads and installs that nothing in this build reads any more: the removed Steam
 * client modes (Valve GUI client, bionic Steam, steam-token login), Box64 / WoWBox64, x86_64 Wine
 * builds (they needed Box64) and superseded headless-Steam archives.
 *
 * Runs at most once per app update, on a background thread. Only exact names or name patterns
 * owned by those removed features are touched; anything else is left alone.
 */
object ObsoleteFilesCleanup {
    private const val STAMP = ".obsolete_cleanup.stamp"

    /** Exact file names in the files directory. */
    internal val obsoleteFileNames = setOf(
        "steam.tzst", // Valve GUI client
        "steam-token.tzst", // GUI client login helper
        "steam.exe", // bionic Steam caches
        "steam-proton11.exe",
        "cacert.pem",
        ".bionic_steam_version",
        "proton-9.0-x86_64.txz",
    )

    /** File-name prefixes in the files directory (versioned archives). */
    internal val obsoleteFilePrefixes = listOf(
        "steamclient-dlls-", // bionic Steam
        "steam-androidarm64-", // bionic Steam
        "lsteamclient-", // bionic Steam, per Proton
    )

    /** True when [name] in the files directory belongs to a removed feature. */
    internal fun isObsoleteFile(
        name: String,
        currentSteamhost: String = REAL_STEAM_CLIENT_ARCHIVE,
        currentEmulator: String = STEAM_EMULATOR_ARCHIVE,
    ): Boolean {
        if (name in obsoleteFileNames) return true
        if (obsoleteFilePrefixes.any { name.startsWith(it) && name.endsWith(".tzst") }) return true
        // Superseded Steam emulator archives (the name carries a date); the current one is kept.
        if (name.startsWith("experimental-drm-") && name.endsWith(".tzst") && name != currentEmulator) return true
        // Superseded headless-Steam client archives; the current one is kept.
        return name.startsWith("steamhost-") && name.endsWith(".tzst") && name != currentSteamhost
    }

    /** True for an x86_64 Wine/Proton install directory under the shared Proton dir. */
    internal fun isObsoleteWineDir(name: String): Boolean =
        (name.startsWith("proton-") || name.startsWith("wine-")) &&
            name.contains("x86_64", ignoreCase = true) &&
            !name.contains("arm64ec", ignoreCase = true)

    fun runIfNeeded(context: Context) {
        try {
            val filesDir = context.filesDir
            val stamp = File(filesDir, STAMP)
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
            }.getOrDefault("")
            if (version.isNotEmpty() && stamp.isFile && stamp.readText() == version) return

            var freed = 0L
            fun remove(file: File) {
                val isLink = java.nio.file.Files.isSymbolicLink(file.toPath())
                val size = when {
                    isLink -> 0L
                    file.isDirectory -> StorageUtils.directorySizeOnDisk(file.toPath())
                    else -> file.length()
                }
                // Never follows a symlink out of the tree it deletes.
                if (com.winlator.core.FileUtils.delete(file)) {
                    freed += size
                    Timber.i("Removed obsolete %s", file.path)
                } else {
                    Timber.w("Could not remove obsolete %s", file.path)
                }
            }

            filesDir.listFiles()?.forEach { if (it.isFile && isObsoleteFile(it.name)) remove(it) }

            // Cached x86_64 container pattern (x86_64 Proton needed Box64).
            val x86Pattern = File(filesDir, "assets/container_files/proton-9.0-x86_64_container_pattern.tzst")
            if (x86Pattern.isFile) remove(x86Pattern)

            // Box64 / WoWBox64 content packages (their type no longer exists, so nothing lists them).
            File(filesDir, "contents").listFiles()?.forEach {
                if (it.isDirectory && (it.name.equals("Box64", true) || it.name.equals("WOWBox64", true))) remove(it)
            }

            // x86_64 Wine/Proton installs. Containers still set to one move to arm64ec Proton
            // before their next launch, and opt/ symlinks to them are replaced at that launch.
            File(filesDir, "imagefs_shared/proton").listFiles()?.forEach {
                if (isObsoleteWineDir(it.name)) remove(it)
            }

            // Box64 binary and config in the image, and the GUI-client login helper.
            val imageFs = File(filesDir, "imagefs")
            listOf("usr/bin/box64", "etc/config.box64rc", "opt/apps/steam-token.exe").forEach { path ->
                val f = File(imageFs, path)
                if (f.exists()) remove(f)
            }

            Timber.i("Obsolete-file cleanup freed %d MB", freed / (1024 * 1024))
            if (version.isNotEmpty()) stamp.writeText(version)
        } catch (e: Exception) {
            Timber.w(e, "Obsolete-file cleanup failed")
        }
    }
}
