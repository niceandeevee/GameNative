package app.gamenative.ui.screen.xserver

import android.content.Context
import app.gamenative.PluviaApp
import app.gamenative.R
import app.gamenative.events.AndroidEvent
import app.gamenative.utils.WineProcessSnapshotHelper
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Mirrors steamhost's one-word stage file onto the boot splash while it says "Starting Steam…".
 * steamhost writes starting / logon / connecting / retry / waiting / launching / launched, or
 * "failed <reason>" (setup / logon / sync / launch status=<n> / start; older builds: logon / launch).
 * steamhost cannot report its own crash, so until the game is launched the watch also looks at the
 * container's processes and reports "failed crashed <how>" when Steam dies (see [SteamCrashDetector]).
 */
object SteamHostStatusWatch {
    enum class FailureReason { CONNECTION, REFUSED, CRASHED, OTHER }

    fun failureReason(status: String): FailureReason {
        val words = status.trim().split(' ')
        return when (words.getOrNull(1)) {
            "logon", "sync" -> FailureReason.CONNECTION
            "crashed" -> FailureReason.CRASHED
            "launch" -> if (launchStatusCode(status) != null) FailureReason.REFUSED else FailureReason.OTHER
            else -> FailureReason.OTHER
        }
    }

    fun launchStatusCode(status: String): Int? =
        status.trim().split(' ').firstOrNull { it.startsWith("status=") }?.substringAfter('=')?.toIntOrNull()

    private fun failureMessage(context: Context, status: String): String {
        val offlineMode = context.getString(R.string.steam_offline_mode)
        return when (failureReason(status)) {
            FailureReason.CONNECTION -> context.getString(R.string.steam_launch_failed_connection, offlineMode)
            FailureReason.REFUSED -> context.getString(R.string.steam_launch_failed_refused, launchStatusCode(status) ?: 0)
            FailureReason.CRASHED -> context.getString(R.string.steam_launch_failed_crashed, offlineMode)
            FailureReason.OTHER -> context.getString(R.string.steam_launch_failed, offlineMode)
        }
    }

    private val active = AtomicBoolean(false)

    @Volatile
    private var failure: String? = null

    /** The player-facing message of the last launch steamhost gave up on, once. */
    fun takeFailure(): String? = failure.also { failure = null }

    private fun statusFile(imageFs: ImageFs) =
        File(imageFs.wineprefix, "drive_c/Program Files (x86)/Steam/steamhost_status")

    fun start(context: Context, imageFs: ImageFs, onFailed: ((String) -> Unit)? = null) {
        val file = statusFile(imageFs)
        file.delete()
        failure = null
        if (!active.compareAndSet(false, true)) return
        thread(name = "steamhost-status") {
            val startedAt = System.currentTimeMillis()
            var last = ""
            val crashDetector = SteamCrashDetector()
            var polls = 0
            try {
                while (active.get() && System.currentTimeMillis() - startedAt < 10 * 60_000L) {
                    var status = runCatching { file.readText().trim() }.getOrDefault("")
                    // every 2 s, while steamhost has neither failed nor launched the game
                    if (polls++ % 4 == 0 && !status.startsWith("failed") && !status.startsWith("launched")) {
                        val names = runCatching { WineProcessSnapshotHelper.readFromProc().map { it.name } }.getOrNull()
                        val crash = names?.let { crashDetector.update(it) }
                        if (crash != null) status = "failed crashed $crash"
                    }
                    if (status != last) {
                        last = status
                        val text = when (status.substringBefore(' ')) {
                            "logon" -> context.getString(R.string.steam_logging_in)
                            "connecting" -> context.getString(R.string.steam_connecting)
                            "retry" -> context.getString(R.string.steam_retrying_login)
                            "waiting" -> context.getString(R.string.steam_waiting)
                            "launching" -> "Launching game..."
                            else -> null
                        }
                        if (text != null) PluviaApp.events.emit(AndroidEvent.SetBootingSplashText(text))
                        if (status.startsWith("failed")) {
                            val message = failureMessage(context, status)
                            failure = message
                            onFailed?.invoke("$message (steamhost: $status)")
                            PluviaApp.events.emit(AndroidEvent.SteamHostFailed(message))
                            break
                        }
                        if (status.startsWith("launched")) break
                    }
                    Thread.sleep(500)
                }
            } finally {
                active.set(false)
            }
        }
    }

    fun stop() {
        active.set(false)
    }
}

/**
 * Tells from successive snapshots of the container's process names whether headless Steam
 * (steam.exe) died before the game was launched: Steam's crash reporter started, or steam.exe was
 * seen and then stayed gone for [missingScansAllowed] snapshots in a row (one missing snapshot can
 * be a process list read mid-exit or a restart).
 */
class SteamCrashDetector(private val missingScansAllowed: Int = 3) {
    private var seen = false
    private var missing = 0

    /** @return "reporter" or "exited" once Steam has died, null while it runs or has not started yet */
    fun update(processNames: Collection<String>): String? {
        val names = processNames.map { it.lowercase(Locale.ROOT) }
        if (names.any { it.startsWith(ERROR_REPORTER_PREFIX) }) return "reporter"
        if (STEAM_EXE in names) {
            seen = true
            missing = 0
            return null
        }
        if (!seen) return null
        missing++
        return if (missing >= missingScansAllowed) "exited" else null
    }

    private companion object {
        const val STEAM_EXE = "steam.exe"
        const val ERROR_REPORTER_PREFIX = "steamerrorreporter"
    }
}
