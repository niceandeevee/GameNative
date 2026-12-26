package app.gamenative.utils

import android.content.Context
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import timber.log.Timber

/**
 * Everything the app keeps in its own storage (what Android shows as "Data"), measured the way
 * Android measures it: allocated disk blocks, each hard-linked file counted once, symlinks never
 * followed. The container/game list in the storage manager only counts game folders (from Steam's
 * manifest sizes) and container folders, so this accounts for the rest: the system image, Proton
 * builds, shared components, downloaded archives and caches, mods, logs and leftovers.
 */
object AppFilesInventory {

    enum class Kind {
        GAMES, CONTAINERS, CONTAINER_FEX_CACHE, CONTAINER_SHADER_CACHE, SYSTEM_IMAGE, PROTON, COMPONENTS, CONTENTS, ARCHIVES, DOWNLOAD_CACHE,
        ANTICHEAT, MODS, STEAM_STAGING, REMOVED_FEATURES, APP_CACHE, LOGS, OTHER,
    }

    data class Item(val kind: Kind, val bytes: Long, val cleanableBytes: Long)

    /**
     * [totalBytes] is the app's own storage (what Android counts as Data). [leftoverBytes] is everything
     * left by removed features, including their game folders on external storage (not part of the total).
     */
    data class Report(
        val items: List<Item>,
        val totalBytes: Long,
        val cleanableBytes: Long,
        val leftoverBytes: Long = 0L,
        /** Size of each folder directly in [FOLDER_PARENTS], keyed by its path relative to the data dir. */
        val folderBytes: Map<String, Long> = emptyMap(),
        val protonBuilds: List<Folder> = emptyList(),
        val gameFolders: List<Folder> = emptyList(),
    )

    /**
     * A Proton build or a game folder. [usedBy] names the containers using the build, or the installed game
     * owning the folder; empty means nothing uses it. [isDefault] marks the build new containers get. [movesOff]
     * names the containers set to another build that still share this one's files; removing it moves them first.
     */
    data class Folder(
        val name: String,
        val path: String,
        val bytes: Long,
        val usedBy: List<String>,
        val isDefault: Boolean = false,
        val movesOff: List<String> = emptyList(),
    ) {
        val removable: Boolean get() = usedBy.isEmpty() && !isDefault
    }

    /** Folders whose children get their own size in [Report.folderBytes]. */
    internal val FOLDER_PARENTS = listOf("files/imagefs_shared/proton", "Steam/steamapps/common")

    private const val CONTAINER_FEX_DIR = ".wine/drive_c/users/xuser/AppData/Local/fex-emu"

    /** One file's identity and allocated size. */
    internal data class Stat(val dev: Long, val ino: Long, val allocated: Long, val isDir: Boolean, val isLink: Boolean, val nlink: Long)

    internal fun interface Statter {
        fun stat(path: String): Stat?
    }

    /** android.system.Os on a device; java.nio's unix view on a desktop JVM (unit tests). */
    internal val defaultStatter: Statter by lazy {
        try {
            android.system.Os.lstat("/")
            Statter { path ->
                try {
                    val s = android.system.Os.lstat(path)
                    Stat(
                        s.st_dev, s.st_ino, s.st_blocks * 512L,
                        android.system.OsConstants.S_ISDIR(s.st_mode),
                        android.system.OsConstants.S_ISLNK(s.st_mode),
                        s.st_nlink,
                    )
                } catch (e: Exception) {
                    null
                }
            }
        } catch (e: Throwable) {
            Statter { path ->
                try {
                    val p = File(path).toPath()
                    val a = Files.readAttributes(p, "unix:dev,ino,nlink,size,mode", LinkOption.NOFOLLOW_LINKS)
                    val mode = (a["mode"] as Number).toInt()
                    val type = mode and 0xF000
                    // the unix view has no block count; round up to 4 KiB like ext4/f2fs
                    val size = (a["size"] as Number).toLong()
                    Stat(
                        (a["dev"] as Number).toLong(), (a["ino"] as Number).toLong(),
                        (size + 4095) / 4096 * 4096, type == 0x4000, type == 0xA000, (a["nlink"] as Number).toLong(),
                    )
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    /** Which bucket a path under the app's data dir belongs to ([rel] uses '/' separators). */
    internal fun classify(rel: String): Kind {
        val top = rel.substringBefore('/')
        if (isRemovedFeature(rel)) return Kind.REMOVED_FEATURES
        return when {
            rel.startsWith("Steam/steamapps/common/") || rel == "Steam/steamapps/common" -> Kind.GAMES
            rel.startsWith("Steam/steamapps/staging") -> Kind.STEAM_STAGING
            rel.startsWith("files/imagefs_shared/home/") -> containerKind(rel)
            rel == "files/imagefs_shared/home" -> Kind.CONTAINERS
            rel.startsWith("files/imagefs_shared/proton") -> Kind.PROTON
            rel.startsWith("files/imagefs_shared/components") -> Kind.COMPONENTS
            rel.startsWith("files/imagefs/") || rel == "files/imagefs" -> Kind.SYSTEM_IMAGE
            rel.startsWith("files/contents/") -> Kind.CONTENTS
            rel.startsWith("files/assets/") -> Kind.DOWNLOAD_CACHE
            rel.startsWith("files/linuxfex-hybrid/") -> Kind.ANTICHEAT
            rel.startsWith("files/mods/") -> Kind.MODS
            rel.startsWith("files/") && rel.indexOf('/', 6) < 0 && isArchiveName(rel.substring(6)) -> Kind.ARCHIVES
            top == "cache" || top == "code_cache" -> Kind.APP_CACHE
            else -> Kind.OTHER
        }
    }

    /** Splits a container's FEX code cache and shader caches (DXVK state, pipeline caches) from the rest. */
    private fun containerKind(rel: String): Kind {
        val parts = rel.split('/', limit = 5)
        if (parts.size < 5) return Kind.CONTAINERS
        val inner = parts[4]
        return when {
            under(inner, CONTAINER_FEX_DIR) -> Kind.CONTAINER_FEX_CACHE
            under(inner, ".cache") -> Kind.CONTAINER_SHADER_CACHE
            else -> Kind.CONTAINERS
        }
    }

    /** Folders with nothing but logs, under the app's external files folder. */
    private val LOG_DIRS = setOf("wine_logs", "crash_logs")

    /** Deletes the logs; returns the bytes freed. The Wine log of a game that is running stays. */
    fun deleteLogs(context: Context): Long {
        val root = context.getExternalFilesDir(null) ?: return 0L
        val inUse = if (app.gamenative.PluviaApp.xEnvironment != null) WineLog.file(context) else null
        if (inUse == null) WineLog.closeCurrent()
        var freed = 0L
        LOG_DIRS.flatMap { File(root, it).listFiles().orEmpty().toList() }.forEach { f ->
            if (f == inUse) return@forEach
            val size = if (f.isDirectory) dirSize(f) else (defaultStatter.stat(f.path)?.allocated ?: f.length())
            if (com.winlator.core.FileUtils.delete(f)) freed += size
        }
        Timber.i("Deleted %d bytes of logs", freed)
        return freed
    }

    /** Bucket for a path under the app's external folder (Android/data/<package>, [rel] uses '/'). */
    internal fun classifyExternal(rel: String): Kind {
        val parts = rel.split('/')
        if (parts.size >= 2 && parts[0] == "files") {
            if (parts[1] == "GOG" || parts[1] == "Epic" || parts[1] == "Amazon" || parts[1] == "debug_reports") return Kind.REMOVED_FEATURES
            if (parts.size >= 3 && parts[1] == "wine_logs" && parts[2].startsWith("debug_run_")) return Kind.REMOVED_FEATURES
        }
        return if (parts.size >= 2 && parts[0] == "files" && parts[1] in LOG_DIRS) Kind.LOGS else Kind.OTHER
    }

    /** Store ids whose containers belong to the removed GOG / Epic / Amazon support. */
    private val removedStoreContainer = Regex("^xuser-(GOG|EPIC|AMAZON)_.*", RegexOption.IGNORE_CASE)

    /** Files and folders (relative to the data dir) that only removed features wrote. */
    internal val removedFeaturePaths = listOf(
        // GOG / Epic / Amazon
        "files/amazon", "files/epic", "files/manifests", "files/comet", "files/gog_sync_timestamps.json",
        "files/gog_auth.json", "files/gog-map.json", "files/amazon_sdk", "files/GOG", "files/Amazon",
        "cache/epic_tokens", "cache/comet-tmp", "cache/comet.log", "cache/epic_chunks", "cache/gog_chunks",
        "shared_prefs/epic_cloud_saves.xml",
        // EA and Rockstar launchers
        "files/ea_credentials.enc", "files/ea", "files/ea_cloud",
        "files/rockstar_credentials.enc", "files/rockstar", "files/rockstar_cloud",
        // Box64 / Box86 / WoWBox64 and the glibc containers
        "files/contents/Box64", "files/contents/WOWBox64", "files/contents/box64", "files/contents/wowbox64",
        "files/imagefs/usr/bin/box64", "files/imagefs/usr/local/bin/box64", "files/imagefs/usr/local/bin/box86",
        "files/imagefs/etc/config.box64rc", "files/rcfiles",
        "files/imagefs_gamenative.txz", "files/imagefs_patches_gamenative.tzst",
        // removed Steam client modes
        "files/imagefs/opt/apps/steam-token.exe", "cache/sb_host_ready", "cache/sb_host.log",
        "files/assets/container_files/proton-9.0-x86_64_container_pattern.tzst",
        // Bluetooth Steam Controller
        "files/sc_configs", "shared_prefs/sc_overlay.xml", "shared_prefs/sc_tuning.xml",
        // boot ads, AI support / debug reports
        "cache/boot_ads", "cache/support-components", "cache/support-patches", "cache/support_attachments",
        "files/exit_info/pending_offer",
    )

    /** Names directly in files/, cache/ or shared_prefs/ that only removed features wrote. */
    private val removedFeatureNames = mapOf(
        "files" to listOf(
            Regex("^eossdk-win64-shipping.*\\.dll$"), // Epic Online Services SDK
            Regex("^eahost-.*\\.tzst$"), Regex("^rgschost-.*\\.tzst$"), // EA / Rockstar helpers
        ),
        "cache" to listOf(
            Regex("^gog-upload.*\\.gz$"),
            Regex("^gamenative-v.*\\.apk$"), // the removed in-app updater's downloads
            Regex("^posthog.*"), // the removed analytics SDK's queues
        ),
        "shared_prefs" to listOf(Regex("^posthog.*")),
    )

    /** Paths inside every container (relative to its root) that only removed features wrote. */
    internal val removedContainerPaths = listOf(
        ".ea_cloud", ".rockstar_cloud", // EA / Rockstar cloud-save staging and backups
        ".gamenative/applied_component.json", ".gamenative/components", ".gamenative/applied_patch.json",
        ".gamenative/suggestions", ".gamenative/applied_suggestion.json", ".gamenative/runs", "applied_config.json",
        ".wine/drive_c/windows/system32/wowbox64.dll",
        // the removed Rockstar launcher's Social Club runtime
        ".wine/drive_c/Program Files/Rockstar Games/Social Club",
        ".wine/drive_c/Program Files (x86)/Rockstar Games/Social Club",
    )

    /** Paths inside a Steam game's folder that only the removed Rockstar launcher wrote. */
    internal val removedGamePaths = listOf(".gamenative-rockstar", "socialclub_scauth.txt", "socialclub_scauth.txt.previous")

    /** File names the bundled graphics-driver manifest still lists; anything else in its cache is dead. */
    @Volatile
    internal var currentDriverNames: Set<String>? = null

    private fun loadDriverNames(context: Context) {
        currentDriverNames = runCatching {
            val text = context.assets.open(app.gamenative.utils.downloader.GraphicsDriverDownloader.GRAPHICS_DRIVER_MANIFEST_FILE)
                .bufferedReader().use { it.readText() }
            val arr = org.json.JSONObject(text).getJSONArray("components")
            (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }.toSet()
        }.getOrNull()
    }

    private fun under(rel: String, base: String) = rel == base || rel.startsWith("$base/")

    /**
     * True for what only removed features left behind: GOG / Epic / Amazon, EA and Rockstar data and
     * containers; Box64 / Box86 / WoWBox64, glibc and x86_64 Wine/Proton; the removed Steam client modes,
     * Steam Controller, boot ads, analytics, in-app updater and AI-support files; dead driver downloads.
     */
    internal fun isRemovedFeature(rel: String): Boolean {
        val top = rel.substringBefore('/')
        if (top == "GOG" || top == "Epic" || top == "Amazon") return true
        if (removedFeaturePaths.any { under(rel, it) }) return true
        val parts = rel.split('/')
        if (parts.size >= 2) {
            removedFeatureNames[parts[0]]?.let { res -> if (res.any { it.matches(parts[1]) }) return true }
        }
        if (parts.size == 2 && parts[0] == "files" && ObsoleteFilesCleanup.isObsoleteFile(parts[1])) return true
        if (parts.size >= 4 && parts[0] == "files" && parts[1] == "imagefs_shared") {
            if (parts[2] == "proton" && ObsoleteFilesCleanup.isObsoleteWineDir(parts[3])) return true
            if (parts[2] == "components" && parts[3].startsWith("wowbox64")) return true
            if (parts[2] == "home" && parts[3].startsWith("xuser-")) {
                if (removedStoreContainer.matches(parts[3])) return true
                val inner = parts.drop(4).joinToString("/")
                if (inner.isNotEmpty() && removedContainerPaths.any { under(inner, it) }) return true
            }
        }
        if (parts.size >= 4 && parts[0] == "files" && parts[1] == "imagefs" && parts[2] == "opt" &&
            ObsoleteFilesCleanup.isObsoleteWineDir(parts[3])
        ) return true
        if (parts.size >= 4 && parts[0] == "files" && parts[1] == "assets" && parts[2] == "graphics_driver") {
            val names = currentDriverNames
            if (names != null && parts[3] !in names) return true
        }
        if (parts.size >= 5 && parts[0] == "Steam" && parts[1] == "steamapps" && parts[2] == "common") {
            val inner = parts.drop(4).joinToString("/")
            if (removedGamePaths.any { under(inner, it) }) return true
        }
        return false
    }

    /**
     * The removed stores' folders on external storage: under the chosen install path and under every
     * volume's possible install roots (the app folder and the public one), so copies left on a volume
     * the user switched away from are found too. Also the removed debug reports in the app's external files.
     */
    private fun externalLeftovers(context: Context): List<File> {
        val roots = linkedSetOf<File>()
        runCatching { app.gamenative.PrefManager.externalStoragePath }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.let { roots.add(File(it)) }
        runCatching { context.getExternalFilesDirs(null).toList() }.getOrDefault(emptyList()).filterNotNull().forEach { d ->
            roots.add(d)
            StorageUtils.publicInstallRoot(d)?.let { roots.add(it) }
        }
        val out = linkedSetOf<File>()
        roots.forEach { r -> listOf("GOG", "Epic", "Amazon").map { File(r, it) }.filterTo(out) { it.exists() } }
        context.getExternalFilesDir(null)?.let { ext ->
            File(ext, "debug_reports").takeIf { it.exists() }?.let { out.add(it) }
            File(ext, "wine_logs").listFiles()?.filterTo(out) { it.name.startsWith("debug_run_") }
        }
        return out.map { it.canonicalFile }.distinct()
    }

    /** Folders whose direct children are checked with [isRemovedFeature]. */
    private val scanDirs = listOf(
        "", "files", "cache", "shared_prefs", "files/imagefs_shared/proton", "files/imagefs/opt",
        "files/imagefs_shared/components", "files/imagefs_shared/home", "files/assets/graphics_driver",
    )

    /** Everything [isRemovedFeature] covers that exists now, as top-most paths to delete. */
    fun leftoverFiles(context: Context): List<File> {
        loadDriverNames(context)
        val data = context.dataDir
        val out = linkedSetOf<File>()
        removedFeaturePaths.map { File(data, it) }.filterTo(out) { it.exists() || isLink(it) }
        for (dir in scanDirs) {
            File(data, dir).listFiles()?.forEach { f ->
                val rel = if (dir.isEmpty()) f.name else "$dir/${f.name}"
                if (isRemovedFeature(rel)) out.add(f)
            }
        }
        File(data, "files/imagefs_shared/home").listFiles()?.forEach { c ->
            if (c.name.startsWith("xuser-") && !removedStoreContainer.matches(c.name) && c.isDirectory && !isLink(c)) {
                removedContainerPaths.map { File(c, it) }.filterTo(out) { it.exists() || isLink(it) }
            }
        }
        File(data, "Steam/steamapps/common").listFiles()?.forEach { g ->
            if (g.isDirectory && !isLink(g)) removedGamePaths.map { File(g, it) }.filterTo(out) { it.exists() || isLink(it) }
        }
        // drop anything already inside another entry
        val list = out.toList()
        val inside = list.filter { f -> list.any { o -> o !== f && f.path.startsWith(o.path + "/") } }.toSet()
        val result = list.filterNot { it in inside }.toMutableList()
        externalLeftovers(context).filterTo(result) { e -> result.none { e.path.startsWith(it.path + "/") || e.path == it.path } }
        return result
    }

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())

    /**
     * Deletes [leftoverFiles]. Store containers go through [ContainerStorageManager.removeContainer]
     * (which also fixes the active-container link and its control profiles). Returns bytes freed.
     */
    suspend fun removeLeftovers(context: Context): Long {
        var freed = 0L
        val homeDir = File(context.dataDir, "files/imagefs_shared/home")
        for (f in leftoverFiles(context)) {
            val size = when {
                isLink(f) -> 0L
                f.isDirectory -> dirSize(f)
                else -> defaultStatter.stat(f.path)?.allocated ?: f.length()
            }
            val ok = if (f.parentFile == homeDir && removedStoreContainer.matches(f.name)) {
                ContainerStorageManager.removeContainer(context, f.name.removePrefix("xuser-"))
            } else {
                com.winlator.core.FileUtils.delete(f) // never follows a symlink out of the tree
            }
            if (ok) {
                freed += size
                Timber.i("Removed leftover %s", f.path)
            } else {
                Timber.w("Could not remove leftover %s", f.path)
            }
        }
        return freed
    }

    private fun isArchiveName(name: String) =
        name.endsWith(".txz") || name.endsWith(".tzst") || name.endsWith(".zip") || name.endsWith(".wcp")

    /**
     * Files and folders that are safe to delete and stay deleted: install archives that are already
     * extracted (the app downloads them again only for a system-image update or a Proton reinstall)
     * and the Steam staging folder, which the current download engine no longer uses. The download
     * caches under files/assets are left alone: the app fetches those again at the next launch or
     * startup, so deleting them would free nothing for long.
     */
    fun cleanableFiles(context: Context): List<File> {
        val filesDir = context.filesDir
        val out = mutableListOf<File>()
        val imageFs = runCatching { ImageFs.find(context) }.getOrNull()
        val imageInstalled = imageFs != null && imageFs.rootDir.isDirectory && imageFs.isValid &&
            runCatching { imageFs.version >= com.winlator.xenvironment.ImageFsInstaller.LATEST_VERSION }.getOrDefault(false)
        val sharedProton = File(filesDir, "imagefs_shared/proton")
        filesDir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (cleanableArchive(f.name, imageInstalled, sharedProton) != null) out.add(f)
        }
        val staging = File(context.dataDir, "Steam/steamapps/staging")
        if (staging.exists()) out.add(staging)
        return out
    }

    /** Why [name] in the files dir can go, or null to keep it. */
    internal fun cleanableArchive(name: String, imageInstalled: Boolean, sharedProtonDir: File): String? = when {
        name == "imagefs_bionic.txz" && imageInstalled -> "system image already installed"
        name.startsWith("proton-") && name.endsWith(".txz") &&
            File(File(sharedProtonDir, name.removeSuffix(".txz")), "bin").isDirectory -> "Proton already extracted"
        else -> null
    }

    private fun canonical(path: String): String = runCatching { File(path).canonicalPath }.getOrDefault(path)

    /**
     * Which containers need each Proton build (canonical path -> containers).
     *
     * @param used containers set to the build
     * @param moving containers set to another installed build whose prefix still shares this one's files: the move
     *   to the new build's files otherwise happens at their next launch
     * @param defaults the builds new containers get (the default and the one picked in settings)
     */
    private class ProtonUsage(
        val used: Map<String, List<com.winlator.container.Container>>,
        val moving: Map<String, List<com.winlator.container.Container>>,
        val defaults: Set<String>,
        /** Containers set to another build that isn't on the phone: they still need this one's files. */
        val stuck: Map<String, List<com.winlator.container.Container>>,
    )

    private fun protonUsage(context: Context): ProtonUsage {
        val cm = com.winlator.contents.ContentsManager(context)
        cm.syncContents()
        fun pathOf(version: String?): String? = version?.takeIf { it.isNotBlank() }?.let { v ->
            runCatching { com.winlator.core.WineInfo.fromIdentifier(context, cm, v).path }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let(::canonical)
        }
        val used = HashMap<String, MutableList<com.winlator.container.Container>>()
        val moving = HashMap<String, MutableList<com.winlator.container.Container>>()
        val stuck = HashMap<String, MutableList<com.winlator.container.Container>>()
        val builds = File(context.filesDir, "imagefs_shared/proton").listFiles().orEmpty().map { canonical(it.path) }
        com.winlator.container.ContainerManager(context).containers.forEach { c ->
            val base = c.basePrefix.takeIf { it.isNotBlank() }?.let(::canonical)
                ?.let { base -> builds.firstOrNull { base == it || base.startsWith("$it/") } }
            val set = pathOf(c.wineVersion)
            val (needed, left) = protonRoles(
                set = set,
                planned = pathOf(SpeedDefaultsUpdate.plannedWine(c)),
                base = base,
                isInstalled = { File(it, "bin").isDirectory },
            )
            needed.forEach { used.getOrPut(it) { mutableListOf() }.add(c) }
            if (base != null && base != set && base in needed) stuck.getOrPut(base) { mutableListOf() }.add(c)
            left.forEach { moving.getOrPut(it) { mutableListOf() }.add(c) }
        }
        val defaults = listOfNotNull(
            pathOf(com.winlator.core.DefaultVersion.WINE_VERSION),
            pathOf(runCatching { app.gamenative.PrefManager.wineVersion }.getOrNull()),
        ).toSet()
        return ProtonUsage(used, moving, defaults, stuck)
    }

    /**
     * The builds a container needs, and those it only has to be moved off. [set] is the build in its settings,
     * [planned] the one its next launch moves it to by itself, [base] the one its prefix shares files with. A build
     * is only left for one that is on the phone.
     */
    internal fun protonRoles(
        set: String?,
        planned: String?,
        base: String?,
        isInstalled: (String) -> Boolean,
    ): Pair<Set<String>, Set<String>> {
        val all = setOfNotNull(set, base)
        val target = listOfNotNull(planned, set).firstOrNull(isInstalled) ?: return all to emptySet()
        return setOf(target) to all - target
    }

    private fun label(container: com.winlator.container.Container): String =
        runCatching { ContainerUtils.resolveGameName(container.id) }.getOrNull()?.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: container.name.ifBlank { container.id }

    /** Proton builds in the shared folder, with their size and the containers that use them. */
    private fun protonBuilds(context: Context, folderBytes: Map<String, Long>): List<Folder> {
        val dir = File(context.filesDir, "imagefs_shared/proton")
        val usage = runCatching { protonUsage(context) }.getOrElse {
            Timber.w(it, "Could not work out which containers use which Proton build")
            return emptyList() // without usage data nothing may be offered for removal
        }
        return dir.listFiles().orEmpty().filter { it.isDirectory && !isLink(it) }.map { f ->
            val c = canonical(f.path)
            Folder(
                f.name,
                f.path,
                folderBytes["files/imagefs_shared/proton/${f.name}"] ?: 0L,
                usage.used[c].orEmpty().map(::label),
                c in usage.defaults,
                usage.moving[c].orEmpty().map(::label),
            )
        }.sortedByDescending { it.bytes }
    }

    /**
     * Moves the containers that are set to another Proton but still share the files of the build at [dir] to their
     * own build's files, which their next launch would otherwise do. Without this, removing the build costs them the
     * registry entries of what is installed in them. False when one could not be moved.
     */
    fun moveContainersOff(context: Context, dir: File): Boolean {
        val build = canonical(dir.path)
        val usage = protonUsage(context)
        if (usage.stuck[build].orEmpty().isNotEmpty()) return false
        val containers = usage.moving[build].orEmpty()
        if (containers.isEmpty()) return true
        if (app.gamenative.PluviaApp.xEnvironment != null) return false // a running game has these files open
        val cm = com.winlator.contents.ContentsManager(context)
        cm.syncContents()
        return containers.all { c ->
            val planned = com.winlator.core.WineInfo.fromIdentifier(context, cm, SpeedDefaultsUpdate.plannedWine(c)).path
            if (!planned.isNullOrEmpty() && File(planned, "bin").isDirectory) SpeedDefaultsUpdate.moveToPlannedWine(c)
            // A container with a full prefix of its own has none of this build's files. Its next launch puts the new
            // build's files into it first; sharing before that would leave the old ones on top.
            if (c.basePrefix.isBlank()) return@all true
            com.winlator.container.ContainerOverlayMigrator.migrateIfNeeded(context, cm, c)
            val base = c.basePrefix.takeIf { it.isNotBlank() }?.let(::canonical)
            val moved = base == null || !(base == build || base.startsWith("$build/"))
            Timber.i("Container %s moved from %s to %s: %s", c.id, dir.name, c.wineVersion, moved)
            moved
        }
    }

    /** Folders in the internal Steam games folder, with the installed game that owns each (by install path). */
    private fun gameFolders(context: Context, installed: Map<String, String>, folderBytes: Map<String, Long>): List<Folder> {
        if (installed.isEmpty()) return emptyList() // game list not loaded: never call a folder unowned
        val owners = installed.mapKeys { canonical(it.key) }
        return File(context.dataDir, "Steam/steamapps/common").listFiles().orEmpty().filter { it.isDirectory && !isLink(it) }.map { f ->
            Folder(f.name, f.path, folderBytes["Steam/steamapps/common/${f.name}"] ?: 0L, listOfNotNull(owners[canonical(f.path)]))
        }.sortedByDescending { it.bytes }
    }

    /**
     * Removes a Proton build no container uses (checked again here) and isn't the default for new containers.
     * A container that later asks for it gets it downloaded again at launch.
     */
    fun removeProtonBuild(context: Context, name: String): Boolean {
        val dir = File(context.filesDir, "imagefs_shared/proton/$name")
        if (name.contains('/') || !dir.isDirectory || isLink(dir)) return false
        val usage = protonUsage(context)
        val c = canonical(dir.path)
        if (usage.used.containsKey(c) || c in usage.defaults) return false
        if (!moveContainersOff(context, dir)) return false
        val cm = com.winlator.contents.ContentsManager(context)
        cm.syncContents()
        val profile = listOf(com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_PROTON, com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_WINE)
            .flatMap { cm.getProfiles(it).orEmpty() }
            .firstOrNull { canonical(com.winlator.contents.ContentsManager.getInstallDir(context, it).path) == c }
        if (profile != null) cm.removeContent(profile) else com.winlator.core.FileUtils.delete(dir)
        // links to it in the system image's opt folder would now point nowhere
        File(context.filesDir, "imagefs/opt").listFiles()?.forEach { l ->
            if (isLink(l) && !l.exists()) { val _ = runCatching { Files.delete(l.toPath()) } }
        }
        val ok = !dir.exists()
        Timber.i("Removed unused Proton build %s: %s", name, ok)
        return ok
    }

    /** Removes a game folder no installed game owns, given by name inside the internal Steam games folder. */
    fun removeGameFolder(context: Context, name: String, installed: Map<String, String>): Boolean {
        if (installed.isEmpty() || name.contains('/') || name == "." || name == "..") return false
        val dir = File(context.dataDir, "Steam/steamapps/common/$name")
        if (!dir.isDirectory || isLink(dir)) return false
        if (installed.keys.any { canonical(it) == canonical(dir.path) }) return false
        val ok = com.winlator.core.FileUtils.delete(dir)
        Timber.i("Removed game folder with no installed game %s: %s", name, ok)
        return ok
    }

    /** [installedGames] maps each installed game's install path to its name. */
    fun measure(context: Context, installedGames: Map<String, String> = emptyMap()): Report {
        val roots = buildList {
            add("" to context.dataDir)
            context.getExternalFilesDir(null)?.parentFile?.let { add("external/" to it) }
        }
        loadDriverNames(context)
        val report = measure(roots, cleanableFiles(context).map { it.absolutePath }.toSet(), defaultStatter)
        // removed stores' folders outside the measured roots: shown and removable, but not app Data
        val measured = roots.map { it.second.canonicalPath + "/" }
        val external = externalLeftovers(context).filter { dir -> measured.none { (dir.path + "/").startsWith(it) } }
            .sumOf { dirSize(it) + (defaultStatter.stat(it.path)?.allocated ?: 0L) }
        val withFolders = report.copy(
            protonBuilds = protonBuilds(context, report.folderBytes),
            gameFolders = gameFolders(context, installedGames, report.folderBytes),
        )
        if (external == 0L) return withFolders
        val items = report.items.filter { it.kind != Kind.REMOVED_FEATURES } +
            Item(Kind.REMOVED_FEATURES, (report.items.find { it.kind == Kind.REMOVED_FEATURES }?.bytes ?: 0L) + external, 0L)
        return withFolders.copy(items = items.sortedByDescending { it.bytes }, leftoverBytes = report.leftoverBytes + external)
    }

    /**
     * Walks [roots] (prefix, dir) once. A hard-linked inode is counted once, in the first bucket that
     * reaches it. Paths in [cleanable] (files or folders) are also added to that bucket's cleanable size.
     */
    internal fun measure(roots: List<Pair<String, File>>, cleanable: Set<String>, statter: Statter): Report {
        val bytes = LongArray(Kind.values().size)
        val clean = LongArray(Kind.values().size)
        val seenDev = HashMap<Long, HashSet<Long>>()
        val folderBytes = HashMap<String, Long>()

        fun firstTime(st: Stat): Boolean {
            if (st.nlink <= 1 && !st.isDir) return true
            return seenDev.getOrPut(st.dev) { HashSet() }.add(st.ino)
        }

        for ((prefix, root) in roots) {
            val rootStat = statter.stat(root.path) ?: continue
            if (!rootStat.isDir) continue
            // (file, path relative to root, inside a cleanable folder)
            val stack = ArrayDeque<Triple<File, String, Boolean>>()
            root.list()?.forEach { stack.addLast(Triple(File(root, it), it, false)) }
            while (stack.isNotEmpty()) {
                val (file, rel, underCleanable) = stack.removeLast()
                val st = statter.stat(file.path) ?: continue
                val kind = if (prefix.isEmpty()) classify(rel) else classifyExternal(rel)
                val isClean = underCleanable || file.path in cleanable
                if (firstTime(st)) {
                    bytes[kind.ordinal] += st.allocated
                    if (isClean) clean[kind.ordinal] += st.allocated
                    if (prefix.isEmpty()) folderKey(rel)?.let { folderBytes[it] = (folderBytes[it] ?: 0L) + st.allocated }
                }
                if (st.isDir && !st.isLink) {
                    file.list()?.forEach { stack.addLast(Triple(File(file, it), "$rel/$it", isClean)) }
                }
            }
        }
        val items = Kind.values().map { Item(it, bytes[it.ordinal], clean[it.ordinal]) }.filter { it.bytes > 0 }
        return Report(items.sortedByDescending { it.bytes }, bytes.sum(), clean.sum(), bytes[Kind.REMOVED_FEATURES.ordinal], folderBytes)
    }

    /** "files/imagefs_shared/proton/<name>" for anything at or under that folder, likewise for game folders. */
    internal fun folderKey(rel: String): String? {
        for (parent in FOLDER_PARENTS) {
            if (!rel.startsWith("$parent/")) continue
            val name = rel.substring(parent.length + 1).substringBefore('/')
            return if (name.isEmpty()) null else "$parent/$name"
        }
        return null
    }

    /** Deletes [cleanableFiles]; returns the bytes freed (allocated, measured before deleting). */
    fun cleanUp(context: Context): Long {
        var freed = 0L
        for (f in cleanableFiles(context)) {
            val size = if (f.isDirectory) dirSize(f) else (defaultStatter.stat(f.path)?.allocated ?: f.length())
            if (com.winlator.core.FileUtils.delete(f)) {
                freed += size
                Timber.i("Storage cleanup removed %s", f.path)
            } else {
                Timber.w("Storage cleanup could not remove %s", f.path)
            }
        }
        return freed
    }

    private fun dirSize(dir: File): Long =
        measure(listOf("x/" to dir), emptySet(), defaultStatter).totalBytes
}
