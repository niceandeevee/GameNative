package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.display.GamescopeSettings
import com.winlator.container.Container
import com.winlator.core.KeyValueSet
import timber.log.Timber

/**
 * Sets one container setting to the value a game is known to need, once per container: a value the
 * user chooses afterwards is kept, while a changed default is applied once more.
 */
class ContainerSettingDefaultFix(
    private val setting: String,
    private val value: String,
    private val read: (Container) -> String?,
    private val write: (Container, String) -> Unit,
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        val appliedExtra = "${setting}DefaultFixApplied"
        return try {
            val current = read(container)
            // Applied before and still present: keep whatever is set now (the user may have
            // changed it). Re-apply only when the setting is gone, e.g. a Windows-components
            // list rebuilt without this entry.
            if (container.getExtra(appliedExtra) == value && current != null) {
                return true
            }
            if (!current.equals(value, ignoreCase = true)) {
                write(container, value)
                Timber.tag("GameFixes").i("Set $setting '$value' for game $gameId")
            }
            container.putExtra(appliedExtra, value)
            container.saveData()
            true
        } catch (e: Exception) {
            Timber.tag("GameFixes").e(e, "Failed to set $setting '$value' for game $gameId")
            false
        }
    }

    companion object {
        fun displayServer(value: String) = ContainerSettingDefaultFix(
            "displayServer", value, { it.displayServer }, { c, v -> c.displayServer = v },
        )

        /** FEX preset for this container (FEXCorePreset.STABILITY ... EXTREME). */
        fun fexCorePreset(value: String) = ContainerSettingDefaultFix(
            "fexcorePreset", value, { it.fexCorePreset }, { c, v -> c.fexCorePreset = v },
        )

        /** FEX x87 precision for this container: "reduced", "full", or the preset's (FEXCorePreset.X87_*). */
        fun x87Precision(value: String) = ContainerSettingDefaultFix(
            "fexcoreX87Precision", value, { it.fexCoreX87Precision }, { c, v -> c.fexCoreX87Precision = v },
        )

        fun audioDriver(value: String) = ContainerSettingDefaultFix(
            "audioDriver", value, { it.audioDriver }, { c, v -> c.audioDriver = v },
        )

        /** "Enable mod loaders": DLL overrides for mod loaders placed next to the game executable (ModDllOverrides). */
        fun loadMods(enabled: Boolean) = ContainerSettingDefaultFix(
            "loadMods", if (enabled) "1" else "0", { if (it.isLoadMods) "1" else "0" }, { c, v -> c.setLoadMods(v == "1") },
        )

        /** Gamescope sessions keep the pointer in relative mode throughout (`--force-grab-cursor`). */
        fun gamescopeForceGrabCursor(enabled: Boolean) = ContainerSettingDefaultFix(
            "gamescopeForceGrabCursor", if (enabled) "1" else "0",
            { it.getExtra(GamescopeSettings.EXTRA_FORCE_GRAB_CURSOR, "0") },
            { c, v -> c.putExtra(GamescopeSettings.EXTRA_FORCE_GRAB_CURSOR, v) },
        )

        /** Gamescope sessions paint the cursor in the composite instead of on the daemon cursor layer. */
        fun gamescopeCompositeCursor(enabled: Boolean) = ContainerSettingDefaultFix(
            "gamescopeCompositeCursor", if (enabled) "1" else "0",
            { it.getExtra(GamescopeSettings.EXTRA_COMPOSITE_CURSOR, "0") },
            { c, v -> c.putExtra(GamescopeSettings.EXTRA_COMPOSITE_CURSOR, v) },
        )

        /**
         * The post-processing effects list (comma-separated [app.gamenative.display.VkBasaltEffects] ids).
         * Ids whose shader files are missing are skipped at launch, so this is safe before they are copied.
         */
        fun vkbasaltEffects(csv: String) = ContainerSettingDefaultFix(
            "vkbasaltEffects", csv,
            { it.getExtra(app.gamenative.display.VkBasaltEffects.EXTRA, "") },
            { c, v -> c.putExtra(app.gamenative.display.VkBasaltEffects.EXTRA, v) },
        )

        /** One entry of the Windows components list ("1" = native DLLs, "0" = Wine's builtin). */
        fun winComponent(name: String, value: String) = ContainerSettingDefaultFix(
            "winComponent_$name", value,
            { KeyValueSet(it.winComponents).get(name, null) },
            { c, v -> c.winComponents = KeyValueSet(c.winComponents).put(name, v).toString() },
        )
    }
}
