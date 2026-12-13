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
        GAMES, CONTAINERS, SYSTEM_IMAGE, PROTON, COMPONENTS, CONTENTS, ARCHIVES, DOWNLOAD_CACHE,
        ANTICHEAT, MODS, STEAM_STAGING, OLD_STORES, APP_CACHE, LOGS, OTHER,
    }

    data class Item(val kind: Kind, val bytes: Long, val cleanableBytes: Long)

    data class Report(val items: List<Item>, val totalBytes: Long, val cleanableBytes: Long)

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
        return when {
            rel.startsWith("Steam/steamapps/common/") || rel == "Steam/steamapps/common" -> Kind.GAMES
            rel.startsWith("Steam/steamapps/staging") -> Kind.STEAM_STAGING
            rel.startsWith("files/imagefs_shared/home") -> Kind.CONTAINERS
            rel.startsWith("files/imagefs_shared/proton") -> Kind.PROTON
            rel.startsWith("files/imagefs_shared/components") -> Kind.COMPONENTS
            rel.startsWith("files/imagefs/") || rel == "files/imagefs" -> Kind.SYSTEM_IMAGE
            rel.startsWith("files/contents/") -> Kind.CONTENTS
            rel.startsWith("files/assets/") -> Kind.DOWNLOAD_CACHE
            rel.startsWith("files/linuxfex-hybrid/") -> Kind.ANTICHEAT
            rel.startsWith("files/mods/") -> Kind.MODS
            rel.startsWith("files/") && rel.indexOf('/', 6) < 0 && isArchiveName(rel.substring(6)) -> Kind.ARCHIVES
            top == "GOG" || top == "Epic" || top == "Amazon" -> Kind.OLD_STORES
            top == "cache" || top == "code_cache" -> Kind.APP_CACHE
            else -> Kind.OTHER
        }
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

    fun measure(context: Context): Report {
        val roots = buildList {
            add("" to context.dataDir)
            context.getExternalFilesDir(null)?.parentFile?.let { add("external/" to it) }
        }
        return measure(roots, cleanableFiles(context).map { it.absolutePath }.toSet(), defaultStatter)
    }

    /**
     * Walks [roots] (prefix, dir) once. A hard-linked inode is counted once, in the first bucket that
     * reaches it. Paths in [cleanable] (files or folders) are also added to that bucket's cleanable size.
     */
    internal fun measure(roots: List<Pair<String, File>>, cleanable: Set<String>, statter: Statter): Report {
        val bytes = LongArray(Kind.values().size)
        val clean = LongArray(Kind.values().size)
        val seenDev = HashMap<Long, HashSet<Long>>()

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
                val kind = if (prefix.isEmpty()) classify(rel) else if (rel.contains("log")) Kind.LOGS else Kind.OTHER
                val isClean = underCleanable || file.path in cleanable
                if (firstTime(st)) {
                    bytes[kind.ordinal] += st.allocated
                    if (isClean) clean[kind.ordinal] += st.allocated
                }
                if (st.isDir && !st.isLink) {
                    file.list()?.forEach { stack.addLast(Triple(File(file, it), "$rel/$it", isClean)) }
                }
            }
        }
        val items = Kind.values().map { Item(it, bytes[it.ordinal], clean[it.ordinal]) }.filter { it.bytes > 0 }
        return Report(items.sortedByDescending { it.bytes }, bytes.sum(), clean.sum())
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
