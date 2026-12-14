package app.gamenative.display

import android.os.Process
import android.os.SystemClock
import com.winlator.core.ProcessHelper
import java.io.File
import timber.log.Timber

/**
 * Gamescope logs "No CAP_SYS_NICE ... Performance will be affected" because an app can't hold that capability,
 * so its compositor/input threads run at normal priority next to the game's busy threads. Android lets an app
 * raise its own threads' priority (RLIMIT_NICE), so the app raises gamescope's threads itself, the way Android
 * runs its own compositor. It waits for wineserver so the game (gamescope's child, forked by then) keeps the
 * normal priority; threads gamescope makes later start from a raised thread and keep its priority.
 */
object GamescopePriority {
    const val PRIORITY = Process.THREAD_PRIORITY_URGENT_DISPLAY

    /** Raise every thread under [taskDir] (/proc/<pid>/task); returns how many were raised. */
    internal fun raiseThreads(taskDir: File, setPriority: (tid: Int) -> Unit): Int {
        var raised = 0
        for (name in taskDir.list().orEmpty()) {
            val tid = name.toIntOrNull() ?: continue
            if (runCatching { setPriority(tid) }.isSuccess) raised++
        }
        return raised
    }

    @JvmStatic
    @JvmOverloads
    fun raiseWhenGuestUp(pid: Int, timeoutMs: Long = 120_000L, recheckMs: Long = 10_000L) {
        if (pid <= 0) return
        Thread {
            val taskDir = File("/proc/$pid/task")
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!ProcessHelper.isWineServerRunning()) {
                if (!taskDir.isDirectory || SystemClock.elapsedRealtime() > deadline) return@Thread
                Thread.sleep(250)
            }
            val set: (Int) -> Unit = { Process.setThreadPriority(it, PRIORITY) }
            Timber.i("gamescope priority: raised %d threads to %d", raiseThreads(taskDir, set), PRIORITY)
            Thread.sleep(recheckMs)
            if (taskDir.isDirectory) raiseThreads(taskDir, set)
        }.apply {
            name = "gamescope-priority"
            isDaemon = true
        }.start()
    }
}
