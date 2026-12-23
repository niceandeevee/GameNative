package app.gamenative.powercontrol

import android.os.Handler
import android.os.Looper
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import com.winlator.container.Container
import com.winlator.core.ProcessHelper
import com.winlator.winhandler.OnGetProcessInfoListener
import com.winlator.winhandler.ProcessInfo
import com.winlator.winhandler.WinHandler
import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Applies the container's CPU list ("Processor affinity" on the Advanced tab) where the X11
 * window-map path in [com.winlator.core.Win32AppWorkarounds] cannot.
 *
 * - Gamescope sessions: game windows map on Xwayland, which this app never sees, so the list was
 *   never applied. [arm] waits for the session's first frame, then sends the list to every game
 *   process a few times over the first two minutes (a launcher often starts the game later).
 *   Lists the user set are sent as they are. With neither list set, every game process gets the
 *   cores outside the slowest cluster ([gamescopeMainMask], [gamescopeMaskWoW64]): the power
 *   drivers can't pin cores (Samsung's driver doesn't), and nothing else kept games off the
 *   efficiency cores.
 * - X11 with a Wine build that sets no _NET_WM_WOW64 (Proton 10 and later): the window cannot
 *   say whether its process is 32-bit, so [applyToWindowProcess] asks the winhandler.
 *
 * Left out, as on X11: steam.exe and Wine's service processes.
 */
object ContainerAffinity {
    private const val TAG = "ContainerAffinity"
    private const val REPLY_TIMEOUT_MS = 2000L
    private const val REPLY_ATTEMPTS = 3

    /** Seconds after the first frame at which the gamescope path checks for new processes. */
    private val GAMESCOPE_PASSES_SEC = longArrayOf(0, 5, 20, 60, 120)

    internal val skippedProcesses = setOf(
        "steam.exe", "winhandler.exe", "services.exe", "wineserver", "explorer.exe",
        "start.exe", "wineboot.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "rpcss.exe", "conhost.exe",
    )

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "container-affinity").apply { isDaemon = true } }

    // Listener changes happen on the main thread, where the event is emitted; EventDispatcher is not thread-safe.
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var armed: ((AndroidEvent.GamescopeGameContent) -> Unit)? = null
    private val session = AtomicInteger()

    /**
     * Gamescope session: sends the user's CPU lists once the game shows its first frame. [mask] and
     * [maskWoW64] are 0 when that list was not set; with both 0 nothing is armed. Any thread.
     */
    fun arm(winHandler: WinHandler, mask: Int, maskWoW64: Int) {
        val mySession = session.incrementAndGet()
        mainHandler.post {
            removeListener()
            if (mask == 0 && maskWoW64 == 0 || session.get() != mySession) return@post
            val listener: (AndroidEvent.GamescopeGameContent) -> Unit = {
                armed = null
                executor.execute { runPasses(winHandler, mask, maskWoW64, mySession) }
            }
            armed = listener
            PluviaApp.events.once<AndroidEvent.GamescopeGameContent, Unit>(listener)
            Timber.tag(TAG).i("CPU list armed for the first frame (mask 0x%x, wow64 0x%x)", mask, maskWoW64)
        }
    }

    /**
     * The main mask a gamescope session sends: the user's list, or with none set the cores outside the
     * slowest cluster (0 when there is no such split, which sends nothing).
     */
    fun gamescopeMainMask(
        explicitMask: Int,
        fastCores: () -> String? = { Container.getCPUListOutsideSlowestCluster() },
    ): Int {
        if (explicitMask != 0) return explicitMask
        val list = fastCores() ?: return 0
        return ProcessHelper.getAffinityMask(list).toShort().toInt() and 0xFFFF
    }

    /**
     * The 32-bit mask a gamescope session sends: the user's 32-bit list, or with no list set at all,
     * the cores outside the slowest cluster (0 when there is no such split, which sends nothing).
     */
    fun gamescopeMaskWoW64(
        explicitMask: Int,
        explicitMaskWoW64: Int,
        fastCores: () -> String? = { Container.getCPUListOutsideSlowestCluster() },
    ): Int {
        if (explicitMaskWoW64 != 0) return explicitMaskWoW64
        // A main list the user set covers 32-bit processes too, as before.
        if (explicitMask != 0) return 0
        val list = fastCores() ?: return 0
        return ProcessHelper.getAffinityMask(list).toShort().toInt() and 0xFFFF
    }

    /** Ends the session's pending work. Any thread. */
    fun disarm() {
        session.incrementAndGet()
        mainHandler.post { removeListener() }
    }

    private fun removeListener() {
        armed?.let { PluviaApp.events.off<AndroidEvent.GamescopeGameContent, Unit>(it) }
        armed = null
    }

    private fun runPasses(winHandler: WinHandler, mask: Int, maskWoW64: Int, mySession: Int) {
        val handled = HashSet<Int>()
        var elapsed = 0L
        for (at in GAMESCOPE_PASSES_SEC) {
            if (at > elapsed) {
                try {
                    Thread.sleep((at - elapsed) * 1000)
                } catch (_: InterruptedException) {
                    return
                }
                elapsed = at
            }
            if (!stillActive(winHandler, mySession)) return
            val processes = listProcessesWithRetry(winHandler, mySession) ?: continue
            for (info in processes) {
                if (!handled.add(info.pid)) continue
                val target = gamescopeMask(info, mask, maskWoW64) ?: continue
                if (sameMask(info.affinityMask, target)) continue
                if (!stillActive(winHandler, mySession)) return
                winHandler.setProcessAffinity(info.pid, target)
                Timber.tag(TAG).i("Mask 0x%x to %s (PID %d, wow64=%b)", target, info.name, info.pid, info.wow64Process)
            }
        }
    }

    /**
     * X11 path for a window without _NET_WM_WOW64. The 32-bit list is used only when it was set
     * explicitly and the winhandler reports the process as 32-bit; otherwise the main list, as
     * before. [onApplied] gets the mask that was sent.
     */
    fun applyToWindowProcess(
        winHandler: WinHandler,
        pid: Int,
        name: String,
        mask: Int,
        explicitMaskWoW64: Int,
        onApplied: (Int) -> Unit,
    ) {
        if (explicitMaskWoW64 == 0) {
            if (mask != 0) {
                winHandler.setProcessAffinity(pid, mask)
                onApplied(mask)
            }
            return
        }
        val mySession = session.get()
        executor.execute {
            val info = listProcessesWithRetry(winHandler, mySession)?.firstOrNull { it.pid == pid }
            val target = windowProcessMask(info, mask, explicitMaskWoW64) ?: return@execute
            if (!stillActive(winHandler, mySession)) return@execute
            winHandler.setProcessAffinity(pid, target)
            onApplied(target)
            Timber.tag(TAG).i("Mask 0x%x to %s (PID %d, wow64=%s)", target, name, pid, info?.wow64Process ?: "unknown")
        }
    }

    /** The mask for a window's process: the explicit 32-bit list for a 32-bit process, else the main list. */
    internal fun windowProcessMask(info: ProcessInfo?, mask: Int, explicitMaskWoW64: Int): Int? {
        val wow64 = info?.wow64Process == true && explicitMaskWoW64 != 0
        return (if (wow64) explicitMaskWoW64 else mask).takeIf { it != 0 }
    }

    /** The mask a process gets under gamescope, or null when it is left alone. */
    internal fun gamescopeMask(
        info: ProcessInfo,
        mask: Int,
        maskWoW64: Int,
    ): Int? {
        val name = info.name.trim()
        if (name.isEmpty() || skippedProcesses.any { it.equals(name, ignoreCase = true) }) return null
        val target = if (info.wow64Process && maskWoW64 != 0) maskWoW64 else mask
        return target.takeIf { it != 0 }
    }

    /** The winhandler reports a 32-bit mask; the container masks are 16-bit. */
    internal fun sameMask(reported: Int, target: Int): Boolean = (reported and 0xFFFF) == (target and 0xFFFF)

    private fun stillActive(winHandler: WinHandler, mySession: Int): Boolean =
        session.get() == mySession && WinHandler.getActiveInstance() === winHandler

    private fun listProcessesWithRetry(winHandler: WinHandler, mySession: Int): List<ProcessInfo>? {
        repeat(REPLY_ATTEMPTS) {
            if (!stillActive(winHandler, mySession)) return null
            listProcesses(winHandler)?.let { return it }
        }
        Timber.tag(TAG).w("No process list from the winhandler")
        return null
    }

    /** One LIST_PROCESSES round trip, or null when the reply did not arrive in time. */
    private fun listProcesses(winHandler: WinHandler): List<ProcessInfo>? {
        val snapshot = ArrayList<ProcessInfo>()
        val done = CountDownLatch(1)
        val observer = OnGetProcessInfoListener { index, count, info ->
            synchronized(snapshot) {
                if (index == 0) snapshot.clear()
                if (info != null) snapshot.add(info)
                if (count == 0 || snapshot.size >= count) done.countDown()
            }
        }
        winHandler.addProcessInfoObserver(observer)
        try {
            winHandler.listProcesses()
            if (!done.await(REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally {
            winHandler.removeProcessInfoObserver(observer)
        }
        return synchronized(snapshot) { snapshot.toList() }
    }
}
