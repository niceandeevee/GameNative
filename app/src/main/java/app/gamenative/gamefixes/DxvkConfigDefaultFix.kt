package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import com.winlator.core.KeyValueSet
import timber.log.Timber

/** Adds one value to the DXVK settings of a game that has none for it. */
class DxvkConfigDefaultFix(
    private val key: String,
    private val value: String,
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        val config = KeyValueSet(container.dxWrapperConfig)
        if (config.get(key).isNotEmpty()) return true
        config.put(key, value)
        container.dxWrapperConfig = config.toString()
        container.saveData()
        Timber.tag("GameFixes").i("Set DXVK $key=$value for game $gameId")
        return true
    }
}
