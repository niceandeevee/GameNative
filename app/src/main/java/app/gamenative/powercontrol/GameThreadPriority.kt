package app.gamenative.powercontrol

import android.os.Process
import timber.log.Timber

/**
 * Raises the game's busiest threads above the other normal-priority threads (FEX and driver compilers, Wine
 * services, the app's own background work), so they are not made to wait for a core. They stay below the
 * compositor, X server and audio threads. A thread that is no longer among the busiest gets its own priority back.
 */
internal class GameThreadPriority(
    private val read: (tid: Int) -> Int = Process::getThreadPriority,
    private val write: (tid: Int, priority: Int) -> Unit = Process::setThreadPriority,
) {
    /** Raised thread to the priority it had. */
    private val raised = HashMap<Int, Int>()
    private var seen: Set<Int> = emptySet()
    private var logged = false

    /** [nice] holds the current nice value of every game thread. */
    fun update(busiest: IntArray, nice: Map<Int, Int>) {
        // A thread starts with the nice value of the one that created it. New threads at exactly ours got it
        // from a raised thread: put them at normal unless they are among the busiest themselves.
        if (raised.isNotEmpty()) {
            for ((tid, value) in nice) if (value == PRIORITY && tid !in seen && tid !in raised) raised[tid] = 0
        }
        seen = nice.keys.toHashSet()
        val gone = raised.keys.filter { it !in busiest }
        for (tid in gone) restore(tid)
        for (tid in busiest) {
            val current = attempt { read(tid) } ?: continue
            if (current <= PRIORITY) continue
            if (attempt { write(tid, PRIORITY) } != null) raised[tid] = current
        }
        if (!logged && raised.isNotEmpty()) {
            logged = true
            Timber.tag("GameThreadPriority").i("Raised %d game threads to %d: %s", raised.size, PRIORITY, raised)
        }
    }

    fun clear() {
        for (tid in raised.keys.toList()) restore(tid)
    }

    private fun restore(tid: Int) {
        val own = raised.remove(tid) ?: return
        // Anything else means the game or Wine has set it since: keep that.
        if (attempt { read(tid) } == PRIORITY) attempt { write(tid, own) }
    }

    /** Null when the thread is gone or the system refuses. */
    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SecurityException) {
        null
    }

    companion object {
        const val PRIORITY = Process.THREAD_PRIORITY_DISPLAY
    }
}
