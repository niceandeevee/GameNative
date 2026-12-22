package app.gamenative.ui.screen.xserver

/**
 * Decides when a game that closed its window has hung on the way out instead of exiting.
 *
 * Call of Duty: Black Ops finished its own shutdown ("quitting...", Server Shutdown), closed its window and
 * then never ended its process, which left a black screen until the player used the quick menu.
 *
 * It only fires while every process left is the one that owned the closed window, was already there at the
 * first check, and shows no window. A launcher that closes before its game shows a window, and a game that
 * restarts itself (Black Ops does to load a mod), leave another process behind, so neither is ended.
 */
internal class HungExitDetector(private val processName: String, private val waitMs: Long = WAIT_MS) {
    private var known: Set<Int>? = null
    private var hungPids: Set<Int> = emptySet()
    private var since = NOT_HUNG

    /**
     * [remaining] maps the pid of each non-essential process to its normalized name. Returns whether the
     * session should end now.
     */
    fun update(nowMs: Long, remaining: Map<Int, String>, gameWindowVisible: Boolean, paused: Boolean): Boolean {
        val baseline = known ?: remaining.keys.toSet().also { known = it }
        val hung = processName.isNotEmpty() && remaining.isNotEmpty() && !gameWindowVisible && !paused &&
            remaining.all { (pid, name) -> name == processName && pid in baseline }
        if (!hung) {
            since = NOT_HUNG
            return false
        }
        if (since == NOT_HUNG || remaining.keys != hungPids) {
            since = nowMs
            hungPids = remaining.keys.toSet()
        }
        return nowMs - since >= waitMs
    }

    companion object {
        const val WAIT_MS = 8_000L
        private const val NOT_HUNG = -1L
    }
}
