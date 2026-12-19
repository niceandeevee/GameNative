package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.R
import app.gamenative.ui.util.SnackbarManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Files whose write failure was already shown this session, so a failing fix doesn't repeat the message every launch. */
private val reportedWriteFailures: MutableSet<String> = ConcurrentHashMap.newKeySet()

/**
 * Tells the user a game fix couldn't save [file], once per file per app session. The usual cause is that
 * All files access is off (an OS update can reset it), so Download/GameNative can't be written.
 */
internal fun reportWriteFailure(context: Context, file: File) {
    if (!reportedWriteFailures.add(file.path)) return
    SnackbarManager.show(context.getString(R.string.game_fix_write_failed, file.name))
}
