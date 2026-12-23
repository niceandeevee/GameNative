package app.gamenative.powercontrol

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PerformanceHintManager
import android.view.Display
import androidx.annotation.RequiresApi
import app.gamenative.powercontrol.metrics.FrameTimeRing
import java.io.File
import timber.log.Timber

/**
 * Android performance hint session (ADPF, API 31+) for the running game.
 *
 * One worker thread per game session:
 * - every [RESELECT_MS] it picks the threads to hint: this app's frame present/publish thread
 *   ([FrameTimeRing.producerTid]) plus the busiest threads of the game's Wine/FEX processes
 *   (same uid, found under /proc), ranked by CPU time used since the last pass;
 * - every [POLL_MS] it reports each new frame interval from [FrameTimeRing] as the actual work
 *   duration, so nothing is added to the render path;
 * - the target duration follows the FPS cap ([PowerManager.targetFps]) or, with no cap, the
 *   panel refresh rate.
 *
 * If the system refuses the game's threads (they are in another process), only this app's own
 * threads are hinted; if it refuses those too, or ADPF is not supported, the session is dropped
 * with one log line. The same busiest threads get a higher scheduling priority either way
 * ([GameThreadPriority]). Boosts from the performance drivers are left as they are.
 */
object AdpfHintSession {
    private const val TAG = "AdpfHint"
    private const val POLL_MS = 50L
    private const val RESELECT_MS = 5_000L
    private const val MAX_GAME_THREADS = 3
    private const val MAX_FOREIGN_FAILURES = 3

    /** Intervals longer than this are pauses or loading screens, not frames. */
    private const val MAX_REPORT_NS = 500_000_000L
    internal const val DEFAULT_REFRESH_HZ = 60f

    /** Process names that are never the game; same list as the container affinity path. */
    private val skippedProcesses: Set<String> =
        ContainerAffinity.skippedProcesses.map { it.lowercase() }.toSet()

    private var worker: Thread? = null

    /** Starts the hint session for the current game. No-op below Android 12. Any thread. */
    @Synchronized
    fun start(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (worker != null) return
        val appContext = context.applicationContext
        worker = Thread({ Worker(appContext).run() }, "adpf-hint").apply {
            isDaemon = true
            start()
        }
    }

    /** Stops the worker; the hint session is closed on the worker thread. Any thread. */
    @Synchronized
    fun stop() {
        worker?.interrupt()
        worker = null
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Worker(private val context: Context) {
        private var manager: PerformanceHintManager? = null
        private var session: PerformanceHintManager.Session? = null
        private var sessionTids = IntArray(0)
        private var targetNs = 0L
        private var foreignFailures = 0
        private var hintsOn = false
        private val priority = GameThreadPriority()
        private var refreshHz = DEFAULT_REFRESH_HZ

        private val frameScratch = LongArray(256)
        private var lastFrameTs = 0L
        private var anchorTs = 0L
        private var framesSinceAnchor = 0

        private var previousTicks: Map<Int, Long> = emptyMap()
        private val niceValues = HashMap<Int, Int>()

        fun run() {
            try {
                manager = context.getSystemService(PerformanceHintManager::class.java)
                hintsOn = manager != null
                if (!hintsOn) Timber.tag(TAG).i("Performance hints not available, skipping")
                lastFrameTs = System.nanoTime()
                var nextReselect = 0L
                while (!Thread.currentThread().isInterrupted) {
                    val now = System.nanoTime()
                    if (now >= nextReselect) {
                        nextReselect = now + RESELECT_MS * 1_000_000L
                        val game = gameThreads()
                        priority.update(game, niceValues)
                        if (hintsOn) {
                            refreshHz = readRefreshRate()
                            hintsOn = reselect(game)
                        }
                    }
                    if (!hintsOn) {
                        Thread.sleep(RESELECT_MS)
                        continue
                    }
                    val current = session
                    if (current != null) {
                        updateTarget(current)
                        reportFrames(current)
                    }
                    Thread.sleep(POLL_MS)
                }
            } catch (_: InterruptedException) {
            } catch (e: RuntimeException) {
                Timber.tag(TAG).w(e, "Performance hint session stopped")
            } finally {
                priority.clear()
                closeSession()
            }
        }

        /** Picks the threads and applies them. Returns false when hints must be dropped. */
        private fun reselect(busiest: IntArray): Boolean {
            val own = ownThreads()
            val game = if (foreignFailures < MAX_FOREIGN_FAILURES) busiest else IntArray(0)
            val wanted = own + game
            if (wanted.isEmpty() || wanted.sortedArray().contentEquals(sessionTids.sortedArray())) return true

            val current = session
            if (current != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (trySetThreads(current, wanted)) return true
                if (game.isNotEmpty()) foreignFailures++
                if (own.isNotEmpty() && trySetThreads(current, own)) return true
                return true // keep the threads it already has
            }

            closeSession()
            if (tryCreate(wanted)) return true
            if (game.isNotEmpty()) {
                foreignFailures++
                // Nothing of our own to fall back to yet: try again at the next pass.
                if (own.isEmpty()) return true
                if (tryCreate(own)) return true
            }
            Timber.tag(TAG).i("Performance hint session refused for this app's threads, hints off")
            return false
        }

        private fun tryCreate(tids: IntArray): Boolean {
            val target = adpfTargetNs(PowerManager.targetFps, refreshHz)
            val created = try {
                manager?.createHintSession(tids, target)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            } ?: return false
            session = created
            sessionTids = tids
            targetNs = target
            Timber.tag(TAG).i("Performance hint session on %d threads, target %d us", tids.size, target / 1000)
            return true
        }

        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        private fun trySetThreads(current: PerformanceHintManager.Session, tids: IntArray): Boolean = try {
            current.setThreads(tids)
            sessionTids = tids
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: IllegalStateException) {
            false
        }

        private fun updateTarget(current: PerformanceHintManager.Session) {
            val target = adpfTargetNs(PowerManager.targetFps, refreshHz)
            if (target == targetNs) return
            current.updateTargetWorkDuration(target)
            targetNs = target
        }

        /** Reports each base-frame interval recorded since the last poll. Allocation-free. */
        private fun reportFrames(current: PerformanceHintManager.Session) {
            val stride = PowerManager.frameSampleStride.coerceAtLeast(1)
            val count = FrameTimeRing.copySince(lastFrameTs + 1, frameScratch)
            for (i in 0 until count) {
                val ts = frameScratch[i]
                if (ts <= lastFrameTs) continue
                lastFrameTs = ts
                if (anchorTs == 0L) {
                    anchorTs = ts
                    framesSinceAnchor = 0
                    continue
                }
                if (++framesSinceAnchor < stride) continue
                val interval = ts - anchorTs
                anchorTs = ts
                framesSinceAnchor = 0
                if (interval in 1..MAX_REPORT_NS) current.reportActualWorkDuration(interval)
            }
        }

        private fun closeSession() {
            val current = session ?: return
            session = null
            sessionTids = IntArray(0)
            targetNs = 0L
            try {
                current.close()
            } catch (_: RuntimeException) {
            }
        }

        private fun ownThreads(): IntArray {
            val tid = FrameTimeRing.producerTid
            return if (tid > 0 && File("/proc/self/task/$tid").exists()) intArrayOf(tid) else IntArray(0)
        }

        private fun gameThreads(): IntArray {
            val samples = ArrayList<ThreadCpuSample>()
            niceValues.clear()
            val myPid = android.os.Process.myPid()
            val pids = File("/proc").list() ?: return IntArray(0)
            for (name in pids) {
                val pid = name.toIntOrNull() ?: continue
                if (pid == myPid) continue
                val args = readCmdline(pid) ?: continue
                if (!isGameProcess(args, skippedProcesses)) continue
                val tids = File("/proc/$pid/task").list() ?: continue
                for (tidName in tids) {
                    val tid = tidName.toIntOrNull() ?: continue
                    val stat = try {
                        File("/proc/$pid/task/$tid/stat").readText()
                    } catch (_: Exception) {
                        continue
                    }
                    val ticks = parseStatCpuTicks(stat) ?: continue
                    samples.add(ThreadCpuSample(tid, ticks))
                    parseStatNice(stat)?.let { niceValues[tid] = it }
                }
            }
            val chosen = selectBusiestThreads(samples, previousTicks, MAX_GAME_THREADS)
            previousTicks = samples.associate { it.tid to it.cpuTicks }
            return chosen
        }

        private fun readCmdline(pid: Int): List<String>? = try {
            val bytes = File("/proc/$pid/cmdline").readBytes()
            if (bytes.isEmpty()) null else String(bytes).split('\u0000').filter { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }

        private fun readRefreshRate(): Float = try {
            val rate = context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: DEFAULT_REFRESH_HZ
            if (rate.isFinite() && rate > 1f) rate else DEFAULT_REFRESH_HZ
        } catch (_: Exception) {
            DEFAULT_REFRESH_HZ
        }
    }
}

internal data class ThreadCpuSample(val tid: Int, val cpuTicks: Long)

/** Target work duration in ns: one frame at the FPS cap, or at the panel rate with no cap. */
internal fun adpfTargetNs(fpsCap: Int, refreshHz: Float): Long {
    val fps = when {
        fpsCap > 0 -> fpsCap.toDouble()
        refreshHz.isFinite() && refreshHz > 1f -> refreshHz.toDouble()
        else -> AdpfHintSession.DEFAULT_REFRESH_HZ.toDouble()
    }
    return (1_000_000_000.0 / fps.coerceIn(1.0, 1000.0)).toLong()
}

/** utime + stime (fields 14 and 15) from a /proc/<pid>/task/<tid>/stat line, or null. */
internal fun parseStatCpuTicks(stat: String): Long? {
    // The name (field 2) may hold spaces and parentheses; fields after it start at the last ')'.
    val close = stat.lastIndexOf(')')
    if (close < 0) return null
    val fields = stat.substring(close + 1).trim().split(' ')
    // fields[0] is field 3 (state), so utime (14) is fields[11] and stime (15) fields[12].
    val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
    val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
    return utime + stime
}

/** The nice value (field 19) from the same line, or null. */
internal fun parseStatNice(stat: String): Int? {
    val close = stat.lastIndexOf(')')
    if (close < 0) return null
    return stat.substring(close + 1).trim().split(' ').getOrNull(16)?.toIntOrNull()
}

/**
 * The [max] threads that used the most CPU since [previousTicks] was taken (a thread not seen
 * before counts from 0), busiest first. Threads that used no CPU are left out.
 */
internal fun selectBusiestThreads(
    samples: List<ThreadCpuSample>,
    previousTicks: Map<Int, Long>,
    max: Int,
): IntArray = samples
    .map { it.tid to (it.cpuTicks - (previousTicks[it.tid] ?: 0L)) }
    .filter { it.second > 0L }
    .sortedWith(compareByDescending<Pair<Int, Long>> { it.second }.thenBy { it.first })
    .take(max.coerceAtLeast(0))
    .map { it.first }
    .toIntArray()

/**
 * True for a Wine/FEX process running a game executable: some argument is a .exe that is not
 * one of Wine's own service processes, and the process is not gamescope (whose command line
 * carries the game it launches).
 */
internal fun isGameProcess(args: List<String>, skippedProcesses: Set<String>): Boolean {
    val first = args.firstOrNull() ?: return false
    if (first.substringAfterLast('/').contains("gamescope", ignoreCase = true)) return false
    val exe = args.lastOrNull { it.endsWith(".exe", ignoreCase = true) } ?: return false
    val base = exe.substringAfterLast('/').substringAfterLast('\\').lowercase()
    return base !in skippedProcesses
}
