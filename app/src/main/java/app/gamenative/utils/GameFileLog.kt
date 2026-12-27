package app.gamenative.utils

import android.content.Context
import android.os.Build
import com.winlator.container.Container
import com.winlator.core.AppUtils
import com.winlator.core.DXVKHelper
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What changed in a game's folder between launches, and how the game's processes ended. Exported with
 * Settings > Debug > Save logcat, which on its own loses both: it only covers the running app process.
 *
 * Every launch, exit and download run compares the folder's file sizes and times with the previous look, and
 * names the app, Proton, FEX and DXVK that changed in between. File contents are never read.
 */
object GameFileLog {
    private const val DIR = "game_files"
    private const val LOG_FILE = "changes.log"
    private const val MAX_LOG_BYTES = 256 * 1024L
    private const val MAX_LISTED = 40
    private const val SAMPLE_INTERVAL_MS = 5_000L

    private const val MB = 1024L * 1024
    private const val SPACE_32BIT = 1L shl 32
    private val MAPS_SEPARATOR = Regex(" +")

    /** The address space is looked at every 20 s, and only for programs large enough to matter. */
    private const val SPACE_ROUNDS = 4
    private const val SPACE_MIN_PRIVATE = 200 * MB
    private const val LOW_SPACE_BYTES = 128 * MB

    /** Android starts ending apps not far below this. */
    private const val LOW_MEMORY_BYTES = 1_200L * 1024 * 1024

    /** Written by the app or the downloader itself, on purpose, all the time. */
    private val IGNORED_DIRS = setOf(".DepotDownloader", ".DownloadInfo", ".steam_ceg")

    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "game-file-log")
    }

    @Volatile
    private var sampler: Thread? = null

    internal data class Entry(val size: Long, val modified: Long)

    internal data class Snapshot(val time: Long, val event: String, val versions: Map<String, String>, val files: Map<String, Entry>)

    fun logFile(context: Context): File = File(context.filesDir, "$DIR/$LOG_FILE")

    /** Compares [gameDir] with the previous look at it, in the background. [container] is null outside a session. */
    fun record(context: Context, appId: String, gameDir: File?, container: Container?, event: String) {
        if (gameDir == null) return
        val appContext = context.applicationContext
        val versions = versions(appContext, container)
        worker.execute {
            try {
                recordNow(appContext, appId, gameDir, versions, event)
            } catch (e: Exception) {
                Timber.w(e, "Could not compare the game files of $appId")
            }
        }
    }

    private fun recordNow(context: Context, appId: String, gameDir: File, versions: Map<String, String>, event: String) {
        if (!gameDir.isDirectory) return
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        // By folder, not by game: two games can share one (Black Ops and its Multiplayer).
        val file = File(dir, "${gameDir.path.hashCode().toUInt().toString(16)}.snapshot")
        val before = read(file)
        val now = Snapshot(System.currentTimeMillis(), event, before?.versions.orEmpty() + versions, scan(gameDir))
        append(context, "$appId $event, ${gameDir.name}: ${describe(before, now)}")
        write(file, now)
    }

    /** Starts watching the memory and the Windows processes of a session, until [stopWatching]. */
    fun startWatching(context: Context, appId: String) {
        stopWatching()
        val appContext = context.applicationContext
        sampler = Thread({ watch(appContext, appId) }, "game-process-log").apply {
            isDaemon = true
            start()
        }
    }

    fun stopWatching() {
        sampler?.interrupt()
        sampler = null
    }

    private class Seen(val name: String, val since: Long) {
        var memory = 0L
        var peak = 0L

        /** Memory only this process uses, swapped out or not: what the phone gets back when it ends. */
        var private = 0L
        var privatePeak = 0L

        /** The latest look at a 32-bit process's 4 GB, and the one with the most in use. */
        var space: AddressSpace? = null
        var spacePeak: AddressSpace? = null
        var spaceLogged = false
    }

    /** What a 32-bit program has in the 4 GB it can address, in bytes by kind, and the largest piece still free. */
    internal class AddressSpace(val used: Map<String, Long>, val largestFree: Long) {
        val total = used.values.sum()

        override fun toString(): String = "${total / MB} of 4096 MB of its address space (" +
            used.entries.sortedByDescending { it.value }.joinToString { (kind, size) -> "$kind ${size / MB}" } +
            "; largest free piece ${largestFree / MB})"
    }

    /**
     * From the lines of /proc/pid/maps; null for a 64-bit process. Space a program only reserved looks like Wine's own
     * reservation there and counts as free.
     */
    internal fun addressSpaceOf(maps: Sequence<String>): AddressSpace? {
        val used = HashMap<String, Long>()
        var is32Bit = false
        var end = 0L
        var largestFree = 0L
        for (line in maps) {
            val fields = line.trim().split(MAPS_SEPARATOR, limit = 6)
            if (fields.size < 5) continue
            val path = fields.getOrElse(5) { "" }
            // Wine's side of 32-bit programs, mapped above the 4 GB
            if (path.endsWith("/wow64.dll") || path.endsWith("/libwow64fex.dll") || "/i386-windows/" in path) is32Bit = true
            val from = fields[0].substringBefore('-').toLongOrNull(16) ?: continue
            val to = fields[0].substringAfter('-').toLongOrNull(16) ?: continue
            if (from !in 0 until SPACE_32BIT || to > SPACE_32BIT || fields[1].startsWith("---")) continue
            val kind = when {
                "kgsl" in path || "dmabuf" in path || "/dev/dma_heap" in path -> "GPU"
                path.endsWith(".dll", ignoreCase = true) || path.endsWith(".exe", ignoreCase = true) -> "programs"
                path.startsWith("/memfd:") || "wineserver" in path || path.startsWith("/dev/ashmem") -> "shared"
                path.startsWith("/") -> "files"
                else -> "program data"
            }
            used[kind] = (used[kind] ?: 0L) + to - from
            largestFree = maxOf(largestFree, from - end)
            end = to
        }
        largestFree = maxOf(largestFree, SPACE_32BIT - end)
        return if (is32Bit) AddressSpace(used, largestFree) else null
    }

    private fun lookAtAddressSpace(context: Context, appId: String, pid: Int, seen: Seen) {
        val space = try {
            File("/proc/$pid/maps").useLines(block = ::addressSpaceOf)
        } catch (_: IOException) {
            null
        } ?: return
        seen.space = space
        if (space.total > (seen.spacePeak?.total ?: 0L)) seen.spacePeak = space
        // Written now: an allocation that fails soon after ends the game.
        if (space.largestFree < LOW_SPACE_BYTES && !seen.spaceLogged) {
            seen.spaceLogged = true
            append(context, "$appId ${seen.name} is running out: it uses $space")
        }
    }

    private fun spaceText(seen: Seen): String = seen.spacePeak?.let { "; used at most $it, last ${seen.space}" }.orEmpty()

    /** Resident, and private with swap, from the text of /proc/pid/status. */
    internal fun memoryOf(status: String): Pair<Long, Long> {
        fun field(name: String) = status.lineSequence().firstOrNull { it.startsWith("$name:") }
            ?.filter { it.isDigit() }?.toLongOrNull()?.times(1024) ?: 0L
        return field("VmRSS") to field("RssAnon") + field("VmSwap")
    }

    private fun watch(context: Context, appId: String) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        val myPid = android.os.Process.myPid()
        val running = HashMap<Int, Seen>()
        val helpers = HashSet<Int>()
        var lowestFree = Long.MAX_VALUE
        var lowLogged = false
        var round = 0
        try {
            while (true) {
                val free = freeMemory()
                lowestFree = minOf(lowestFree, free)
                val pids = File("/proc").list().orEmpty().mapNotNullTo(HashSet()) { it.toIntOrNull() }
                val now = System.currentTimeMillis()
                running.entries.removeAll { (pid, seen) ->
                    (pid !in pids).also { ended ->
                        if (!ended) return@also
                        append(
                            context,
                            "$appId ${seen.name} ended after ${(now - seen.since) / 1000} s; its memory was " +
                                "${megabytes(seen.memory)} (highest ${megabytes(seen.peak)}, private ${megabytes(seen.privatePeak)}); phone memory free " +
                                "${megabytes(free)} (lowest ${megabytes(lowestFree)})${spaceText(seen)}",
                        )
                    }
                }
                helpers.retainAll(pids)
                for (pid in pids) {
                    if (pid == myPid || pid in helpers) continue
                    val seen = running[pid] ?: run {
                        val name = readProc(pid, "comm").trim()
                        // A process has its Windows name only once Wine has loaded it, so others are looked at again.
                        if (!name.contains(".exe", ignoreCase = true)) return@run null
                        if (WineProcessSnapshotHelper.isSystemProcessName(name)) {
                            helpers += pid
                            return@run null
                        }
                        Seen(name, now).also { running[pid] = it }
                    } ?: continue
                    val (memory, private) = memoryOf(readProc(pid, "status"))
                    seen.memory = memory
                    seen.peak = maxOf(seen.peak, memory)
                    seen.private = private
                    seen.privatePeak = maxOf(seen.privatePeak, private)
                    if (round % SPACE_ROUNDS == 0 && private >= SPACE_MIN_PRIVATE) lookAtAddressSpace(context, appId, pid, seen)
                }
                round++
                // Written now: when Android ends the app, nothing below runs.
                if (free in 1 until LOW_MEMORY_BYTES && !lowLogged) {
                    lowLogged = true
                    append(
                        context,
                        "$appId phone memory is down to ${megabytes(free)}; app ${megabytes(memoryOf(readProc(myPid, "status")).second)} private; " +
                            running.values.sortedByDescending { it.private }.joinToString { "${it.name} ${megabytes(it.private)} private" },
                    )
                }
                Thread.sleep(SAMPLE_INTERVAL_MS)
            }
        } catch (_: InterruptedException) {
            for (seen in running.values) {
                append(context, "$appId ${seen.name} was running at exit; highest memory ${megabytes(seen.peak)}, private ${megabytes(seen.privatePeak)}, lowest phone memory free ${megabytes(lowestFree)}${spaceText(seen)}")
            }
        }
    }

    private fun readProc(pid: Int, name: String): String = try {
        File("/proc/$pid/$name").readText()
    } catch (_: IOException) {
        ""
    }

    private fun freeMemory(): Long = try {
        File("/proc/meminfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("MemAvailable:") }?.filter { it.isDigit() }?.toLongOrNull()
        }?.times(1024) ?: 0L
    } catch (_: IOException) {
        0L
    }

    private fun megabytes(bytes: Long): String = "${bytes / (1024 * 1024)} MB"

    private fun versions(context: Context, container: Container?): Map<String, String> = buildMap {
        put("app", AppUtils.getVersionCode(context).toString() + " installed " + installTime(context))
        put("Android", Build.VERSION.INCREMENTAL)
        if (container == null) return@buildMap
        put("Proton", container.wineVersion)
        put("FEX", container.fexCoreVersion)
        put("DXVK", DXVKHelper.parseConfig(container.dxWrapperConfig).get("version"))
        put("graphics driver", container.graphicsDriverConfig.split(';', ',').firstOrNull { it.startsWith("version=") }.orEmpty())
    }.filterValues { it.isNotEmpty() }

    private fun installTime(context: Context): String =
        stamp(context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime)

    internal fun scan(gameDir: File): Map<String, Entry> {
        val root = gameDir.toPath()
        val files = HashMap<String, Entry>()
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                    if (dir != root && dir.fileName.toString() in IGNORED_DIRS) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) {
                        files[root.relativize(file).toString()] = Entry(attrs.size(), attrs.lastModifiedTime().toMillis())
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
            },
        )
        return files
    }

    internal fun describe(before: Snapshot?, now: Snapshot): String {
        if (before == null) return "${now.files.size} files, first look"
        val changes = buildList {
            for ((path, entry) in now.files) {
                val old = before.files[path]
                when {
                    old == null -> add("added $path (${entry.size} bytes)")
                    old.size != entry.size -> add("changed $path (${old.size} -> ${entry.size} bytes, written ${stamp(entry.modified)})")
                    old.modified != entry.modified -> add("rewritten $path (${entry.size} bytes, written ${stamp(entry.modified)})")
                }
            }
            for ((path, entry) in before.files) {
                if (path !in now.files) add("removed $path (${entry.size} bytes)")
            }
        }.sorted()
        val versions = now.versions.filter { (name, version) -> before.versions[name] != version }
            .map { (name, version) -> "$name ${before.versions[name] ?: "unknown"} -> $version" }
        return buildString {
            append("${changes.size} of ${now.files.size} files differ from the ${before.event} at ${stamp(before.time)}")
            if (versions.isNotEmpty()) append("; updated since: ${versions.joinToString(", ")}")
            changes.take(MAX_LISTED).forEach { append("\n    ").append(it) }
            if (changes.size > MAX_LISTED) append("\n    and ${changes.size - MAX_LISTED} more")
        }
    }

    internal fun write(file: File, snapshot: Snapshot) {
        val partial = File(file.path + ".tmp")
        partial.bufferedWriter().use { out ->
            out.append("${snapshot.time}\t${snapshot.event}\n")
            out.append(snapshot.versions.entries.joinToString("\t") { "${it.key}=${it.value}" }).append('\n')
            for ((path, entry) in snapshot.files) {
                // A line break in a name (legal here, unknown in Windows games) would split the entry.
                if ('\n' !in path) out.append("${entry.size}\t${entry.modified}\t$path\n")
            }
        }
        if (!partial.renameTo(file)) throw IOException("rename to ${file.name} failed")
    }

    internal fun read(file: File): Snapshot? {
        if (!file.isFile) return null
        return try {
            file.useLines { lines ->
                val iterator = lines.iterator()
                val (time, event) = iterator.next().split('\t', limit = 2)
                val versions = iterator.next().split('\t').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                val files = HashMap<String, Entry>()
                for (line in iterator) {
                    val (size, modified, path) = line.split('\t', limit = 3)
                    files[path] = Entry(size.toLong(), modified.toLong())
                }
                Snapshot(time.toLong(), event, versions, files)
            }
        } catch (e: Exception) {
            Timber.w(e, "Unreadable game file list ${file.name}")
            null
        }
    }

    @Synchronized
    private fun append(context: Context, text: String) {
        Timber.i("Game files: $text")
        val file = logFile(context)
        try {
            file.parentFile?.mkdirs()
            if (file.length() > MAX_LOG_BYTES) file.writeText(file.readText().takeLast((MAX_LOG_BYTES / 2).toInt()).substringAfter('\n'))
            file.appendText("[${stamp(System.currentTimeMillis())}] $text\n")
        } catch (e: IOException) {
            Timber.w(e, "Could not write the game file log")
        }
    }

    private fun stamp(time: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(time))
}
