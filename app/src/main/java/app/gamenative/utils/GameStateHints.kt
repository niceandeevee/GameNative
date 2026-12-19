package app.gamenative.utils

import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import timber.log.Timber

/**
 * Tells Android what the app is doing (GameManager.setGameState, Android 13+): loading while the booting
 * screen is up (the FEX code cache build before a launch shows there too), gameplay once the game shows,
 * and nothing in particular after it ends. Android and the device's game tools use it as a hint, e.g. for
 * CPU and GPU boosts during loading. Best effort: failures are logged and ignored.
 */
object GameStateHints {
    enum class Phase { LOADING, PLAYING, NONE }

    @Volatile
    private var last: Phase? = null

    @JvmStatic
    fun set(context: Context, phase: Phase) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (last == phase) return
        // Gameplay only follows a launch: hiding the booting screen after the game ended reports nothing.
        if (phase == Phase.PLAYING && last != Phase.LOADING) return
        try {
            val gameManager = context.getSystemService(GameManager::class.java) ?: return
            val state = when (phase) {
                Phase.LOADING -> GameState(true, GameState.MODE_NONE)
                Phase.PLAYING -> GameState(false, GameState.MODE_GAMEPLAY_INTERRUPTIBLE)
                Phase.NONE -> GameState(false, GameState.MODE_NONE)
            }
            gameManager.setGameState(state)
            last = phase
        } catch (e: Exception) {
            Timber.w(e, "Could not report the game state")
        }
    }
}
