package app.gamenative.utils

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import app.gamenative.display.GamescopeSettings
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

    /** All memory is added up every 20 s: that lists the open files of the Wine server. */
    private const val MEMORY_ROUNDS = 4

    /** What each game's memory is used for is written every 5 minutes. Reading that briefly holds up the game. */
    private const val DETAIL_ROUNDS = 60
    private const val DETAIL_KINDS = 10

    /**
     * How many more files the app may have open than at the start before the cursor is switched. An image on gamescope's
     * cursor layer costs 4 or 5, and about 250 KB of GPU memory that is not given back during the session.
     */
    private const val CURSOR_FILES = 1_500

    /** Unit of the start times in /proc/pid/stat, the same on every Android phone. */
    private const val CLOCK_TICKS_PER_SECOND = 100L

    /** What Android's kernel itself holds, and the file memory it can't or won't soon give back. */
    private val KERNEL_MEMORY = arrayOf(
        "Mapped", "Active(file)", "Inactive(file)", "Unevictable", "SReclaimable", "SUnreclaim", "KernelStack", "PageTables", "VmallocUsed",
    )

    /** Lines some phones add to /proc/meminfo for what the GPU holds; any of these in the name. */
    private val GPU_MEMORY_NAMES = listOf("kgsl", "gpu", "systemheap", "ion", "dmabuf")

    private val DISPLAY_PROGRAMS = listOf("Xwayland", "gamescope", "wineserver")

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

    /** Private memory by what it is used for, largest first, from the lines of /proc/pid/smaps; in bytes. */
    internal fun memoryKindsOf(smaps: Sequence<String>): List<Pair<String, Long>> {
        val kinds = HashMap<String, Long>()
        var kind = ""
        for (line in smaps) {
            if (line.startsWith("Anonymous:") || line.startsWith("Swap:")) {
                val size = line.split(MAPS_SEPARATOR).getOrNull(1)?.toLongOrNull() ?: continue
                if (size > 0) kinds[kind] = (kinds[kind] ?: 0L) + size * 1024
                continue
            }
            val fields = line.trim().split(MAPS_SEPARATOR, limit = 6)
            if (fields.size < 5 || '-' !in fields[0]) continue
            val name = fields.getOrElse(5) { "" }.removeSuffix(" (deleted)")
            val from = fields[0].substringBefore('-').toLongOrNull(16) ?: continue
            kind = when {
                name.startsWith("/") -> name.substringAfterLast('/')
                name.isNotEmpty() -> name
                else -> "unnamed"
            } + if (from < SPACE_32BIT) " below 4 GB" else ""
        }
        return kinds.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    private fun detailText(pid: Int, seen: Seen): String {
        val kinds = try {
            File("/proc/$pid/smaps").useLines(block = ::memoryKindsOf)
        } catch (_: IOException) {
            emptyList()
        }
        return "${seen.name} ${megabytes(seen.private)} private (" +
            kinds.take(DETAIL_KINDS).joinToString { (kind, size) -> "$kind ${size / MB}" } + "), ${countsText(pid)}"
    }

    private fun openFiles(pid: Int): Int = File("/proc/$pid/fd").list()?.size ?: 0

    /** Whatever else can pile up in a process until the kernel refuses more. */
    private fun countsText(pid: Int): String {
        val mappings = try {
            File("/proc/$pid/maps").useLines { it.count() }
        } catch (_: IOException) {
            0
        }
        val files = openFiles(pid)
        val threads = File("/proc/$pid/task").list()?.size ?: 0
        return "$files files, $mappings mappings, $threads threads"
    }

    private fun spaceText(seen: Seen): String = seen.spacePeak?.let { "; used at most $it, last ${seen.space}" }.orEmpty()

    /** Resident, and private with swap, from the text of /proc/pid/status. */
    internal fun memoryOf(status: String): Pair<Long, Long> =
        statusField(status, "VmRSS") to statusField(status, "RssAnon") + statusField(status, "VmSwap")

    /** Resident memory that is not private: mapped files, libraries and shared memory. */
    internal fun sharedOf(status: String): Long = statusField(status, "RssFile") + statusField(status, "RssShmem")

    private fun statusField(status: String, name: String): Long = status.lineSequence().firstOrNull { it.startsWith("$name:") }
        ?.filter { it.isDigit() }?.toLongOrNull()?.times(1024) ?: 0L

    /** The lines of /proc/meminfo that are sizes, in bytes. */
    internal fun memInfoOf(text: String): Map<String, Long> = buildMap {
        for (line in text.lineSequence()) {
            val value = line.substringAfter(':', "").trim()
            if (!value.endsWith(" kB")) continue
            put(line.substringBefore(':').trim(), (value.removeSuffix(" kB").trim().toLongOrNull() ?: continue) * 1024)
        }
    }

    /** How long a process has been running, from its /proc/pid/stat and the time since the phone started; null if unreadable. */
    internal fun ageSeconds(stat: String, sinceBootMs: Long): Long? {
        // The name comes second, in brackets, and can hold spaces and brackets itself. The start time is field 22.
        val ticks = stat.substringAfterLast(')', "").trim().split(' ').getOrNull(19)?.toLongOrNull() ?: return null
        return (sinceBootMs / 1000 - ticks / CLOCK_TICKS_PER_SECOND).coerceAtLeast(0)
    }

    /**
     * What the phone lost since the start beyond the growth of what can be counted, which leaves mostly the GPU's memory.
     * Too low if Android closed other apps meanwhile, so never below 0.
     */
    internal fun uncountedMemory(freeAtStart: Long, freeNow: Long, countedAtStart: Long, countedNow: Long): Long =
        ((freeAtStart - freeNow) - (countedNow - countedAtStart)).coerceAtLeast(0)

    /** The named lines of /proc/meminfo, the swap in use, and whatever the phone says about the GPU. */
    internal fun memInfoText(info: Map<String, Long>, vararg names: String): String {
        val swap = (info["SwapTotal"] ?: 0L) - (info["SwapFree"] ?: 0L)
        val gpu = info.filterKeys { name -> GPU_MEMORY_NAMES.any { name.contains(it, ignoreCase = true) } }
        return (names.map { "$it ${megabytes(info[it] ?: 0L)}" } + "used swap ${megabytes(swap)}" + gpu.map { (name, size) -> "$name ${megabytes(size)}" })
            .joinToString()
    }

    /** Files that exist only in memory. */
    internal class MemoryFiles(val size: Long, val count: Int)

    /** All memory that can be counted at one moment, in bytes. */
    internal class MemoryUse(
        val time: Long,
        val info: Map<String, Long>,
        val app: Long,
        val appShared: Long,
        val games: Long,
        /** Every other process of ours, by name and private memory: Wine's services, its server, the sound server... */
        val helperList: List<Pair<String, Long>>,
        val wineFiles: MemoryFiles,
        val otherFiles: MemoryFiles,
    ) {
        val free = info["MemAvailable"] ?: 0L
        val helpers = helperList.sumOf { it.second }
        val counted = app + games + helpers + wineFiles.size + otherFiles.size

        fun describe(start: MemoryUse): String = buildString {
            append("app ${megabytes(app)} private and ${megabytes(appShared)} shared; games ${megabytes(games)} private; ")
            append("${helperList.size} helper processes ${megabytes(helpers)} private")
            append(helperList.sortedByDescending { it.second }.joinToString(prefix = " (", postfix = "); ") { "${it.first} ${it.second / MB}" })
            append("Wine shared memory ${megabytes(wineFiles.size)} in ${wineFiles.count} pieces; ")
            if (otherFiles.count > 0) append("other shared memory ${megabytes(otherFiles.size)} in ${otherFiles.count} pieces; ")
            append("whole phone: ${memInfoText(info, "MemAvailable", "MemFree", "Shmem", "AnonPages", "Cached", *KERNEL_MEMORY)}; ")
            append("GPU and other, estimated: ${megabytes(uncountedMemory(start.free, free, start.counted, counted))}")
        }
    }

    /**
     * The name of a process, from its /proc/pid/comm and cmdline. Linux programs are started through Android's linker, whose
     * name they then have: theirs is the first argument.
     */
    internal fun processName(comm: String, cmdline: String): String {
        val name = comm.trim()
        if (!name.startsWith("linker")) return name
        val program = cmdline.split('\u0000').drop(1).firstOrNull { it.isNotBlank() && !it.startsWith("-") } ?: return name
        return program.substringAfterLast('/')
    }

    private fun isGame(name: String) = name.contains(".exe", ignoreCase = true) && !WineProcessSnapshotHelper.isSystemProcessName(name)

    private fun lookAtMemory(myPid: Int, pids: Set<Int>): MemoryUse {
        val info = memInfoOf(readProc("meminfo"))
        val appStatus = readProc(myPid, "status")
        var games = 0L
        val helpers = ArrayList<Pair<String, Long>>()
        val servers = ArrayList<Int>()
        for (pid in pids) {
            if (pid == myPid) continue
            val name = processName(readProc(pid, "comm"), readProc(pid, "cmdline"))
            val private = memoryOf(readProc(pid, "status")).second
            if (isGame(name)) {
                games += private
            } else {
                helpers += name to private
                if (name.startsWith("wineserver")) servers += pid
            }
        }
        val (wineFiles, otherFiles) = memoryFiles(servers)
        return MemoryUse(
            System.currentTimeMillis(), info, memoryOf(appStatus).second, sharedOf(appStatus),
            games, helpers, wineFiles, otherFiles,
        )
    }

    /**
     * Wine's shared memory, then any other the Wine server has open. DXVK's copies of textures are in the first: they belong
     * to no process, so no process's memory shows them unless it has them mapped.
     */
    private fun memoryFiles(servers: List<Int>): Pair<MemoryFiles, MemoryFiles> {
        val seen = HashSet<Long>()
        var wineSize = 0L
        var wineCount = 0
        var otherSize = 0L
        var otherCount = 0
        for (pid in servers) {
            val dir = "/proc/$pid/fd"
            val fds = try {
                File(dir).list()
            } catch (_: SecurityException) {
                null
            }
            for (fd in fds.orEmpty()) {
                try {
                    val target = Os.readlink("$dir/$fd")
                    if (!target.startsWith("/memfd:")) continue
                    val stat = Os.stat("$dir/$fd")
                    if (!seen.add(stat.st_ino)) continue
                    // Only what was really written to takes memory, not the size it was made with. Always in units of 512 bytes.
                    val size = stat.st_blocks * 512
                    if (target.startsWith("/memfd:wine-mapping")) {
                        wineSize += size
                        wineCount++
                    } else {
                        otherSize += size
                        otherCount++
                    }
                } catch (_: ErrnoException) {
                    // closed meanwhile
                } catch (_: SecurityException) {
                    // not ours to look at
                }
            }
        }
        return MemoryFiles(wineSize, wineCount) to MemoryFiles(otherSize, otherCount)
    }

    /** The phone before the game, and our processes that are there already: old ones are left over from an earlier session. */
    private fun startText(start: MemoryUse, myPid: Int, pids: Set<Int>): String {
        val sinceBoot = SystemClock.elapsedRealtime()
        val processes = pids.filter { it != myPid }.sorted().mapNotNull { pid ->
            val name = processName(readProc(pid, "comm"), readProc(pid, "cmdline")).ifEmpty { return@mapNotNull null }
            val age = ageSeconds(readProc(pid, "stat"), sinceBoot)?.let { "$it s old" } ?: "age unknown"
            "$name (pid $pid, $age, ${megabytes(memoryOf(readProc(pid, "status")).second)} private)"
        }
        return "phone memory before the game: ${memInfoText(start.info, "MemTotal", "MemFree", "MemAvailable", "Cached", "Shmem", "AnonPages", *KERNEL_MEMORY)}" +
            "; already running: ${processes.joinToString().ifEmpty { "nothing" }}"
    }

    /** The soft limit in /proc/pid/limits; Android's usual one when it can't be read. */
    internal fun maxOpenFiles(limits: String): Int =
        limits.lineSequence().firstOrNull { it.startsWith("Max open files") }
            ?.split(MAPS_SEPARATOR)?.getOrNull(3)?.toIntOrNull() ?: 32768

    private fun watch(context: Context, appId: String) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        val myPid = android.os.Process.myPid()
        val running = HashMap<Int, Seen>()
        val helpers = HashSet<Int>()
        var lowestFree = Long.MAX_VALUE
        var lowLogged = false
        var round = 0
        val home = File(context.filesDir, "imagefs/home/xuser")
        val openFilesLimit = maxOpenFiles(readProc(myPid, "limits"))
        val openFilesAtStart = openFiles(myPid)
        val firstPids = runningPids()
        val start = lookAtMemory(myPid, firstPids)
        append(context, "$appId ${startText(start, myPid, firstPids)}")
        // The look with the least phone memory free
        var worst = start
        var last = start
        fun lookAgain(pids: Set<Int>) {
            val use = lookAtMemory(myPid, pids)
            last = use
            if (use.free in 1 until worst.free || worst.free == 0L) worst = use
        }
        fun worstText() = "memory in use when the phone had the least free (${stamp(worst.time)}): ${worst.describe(start)}"
        try {
            while (true) {
                val free = freeMemory()
                lowestFree = minOf(lowestFree, free)
                val pids = runningPids()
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
                if (round > 0 && round % MEMORY_ROUNDS == 0) lookAgain(pids)
                if (round > 0 && round % DETAIL_ROUNDS == 0) {
                    val games = running.map { (pid, seen) -> detailText(pid, seen) }
                    val display = pids.mapNotNull { pid ->
                        val name = processName(readProc(pid, "comm"), readProc(pid, "cmdline"))
                        if (DISPLAY_PROGRAMS.any { name.startsWith(it) }) "$name ${countsText(pid)}" else null
                    }
                    append(context, "$appId after ${round * SAMPLE_INTERVAL_MS / 60_000} min: ${(games + display + "app ${countsText(myPid)}").joinToString("; ")}")
                }
                val openFiles = openFiles(myPid)
                if (openFiles > minOf(openFilesAtStart + CURSOR_FILES, openFilesLimit / 2) && GamescopeSettings.switchToCompositeCursor(home)) {
                    append(context, "$appId the app has $openFiles of $openFilesLimit files open, $openFilesAtStart at the start: switched to the software cursor")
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
                    lookAgain(pids)
                    append(context, "$appId ${worstText()}")
                }
                Thread.sleep(SAMPLE_INTERVAL_MS)
            }
        } catch (_: InterruptedException) {
            for (seen in running.values) {
                append(context, "$appId ${seen.name} was running at exit; highest memory ${megabytes(seen.peak)}, private ${megabytes(seen.privatePeak)}, lowest phone memory free ${megabytes(lowestFree)}${spaceText(seen)}")
            }
            append(context, "$appId ${worstText()}")
            if (last !== worst) append(context, "$appId memory in use at the end (${stamp(last.time)}): ${last.describe(start)}")
        }
    }

    /** Android shows an app only its own processes here, the Windows ones among them. */
    private fun runningPids(): Set<Int> = File("/proc").list().orEmpty().mapNotNullTo(HashSet()) { it.toIntOrNull() }

    private fun readProc(pid: Int, name: String): String = readProc("$pid/$name")

    private fun readProc(path: String): String = try {
        File("/proc/$path").readText()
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
