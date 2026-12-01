package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import timber.log.Timber

/**
 * Removes a container environment variable that an earlier version of a game fix set, but only while it still holds
 * one of [staleValues]: a value the user typed in themselves is left alone. [WineEnvVarFix] writes into the
 * container's saved variables, so dropping it from a fix list alone would leave its old value behind.
 */
class WineEnvVarRemoveFix(
    private val name: String,
    private val staleValues: Set<String>,
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        return try {
            val envVars = EnvVars(container.envVars)
            if (!envVars.has(name) || envVars.get(name).trim() !in staleValues) {
                return true
            }
            envVars.remove(name)
            container.envVars = envVars.toString()
            container.saveData()
            Timber.tag("GameFixes").i("Removed stale env var '$name' for game $gameId")
            true
        } catch (e: Exception) {
            Timber.tag("GameFixes").e(e, "Failed to remove env var '$name' for game $gameId")
            false
        }
    }
}
