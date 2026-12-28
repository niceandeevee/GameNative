package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import java.io.File
import java.nio.charset.StandardCharsets
import timber.log.Timber

/**
 * Puts Black Ops' texture quality back on automatic when it was set by hand to High or Extra.
 *
 * The game picks its texture resolution itself (`r_picmip_manual "0"`) from the texture memory DirectX reports,
 * which the 1 GB cap keeps inside what a 32-bit process can hold. Choosing a quality in the menu writes
 * `r_picmip_manual "1"` with `r_picmip`, `r_picmip_bump` and `r_picmip_spec`: 0 is "Extra" (full resolution), 1
 * "High". After the player chose Extra the game froze in the intro movie as soon as it started loading the
 * frontend, and lowering the three values to High froze it the same way, so a manual 0 or 1 goes back to automatic
 * before the game reads the config. Lower manual choices are left alone, and so is multiplayer's own config: it ran for
 * ten minutes with textures set by hand on 2026-12-27.
 */
class CodTextureQualityCapFix(
    private val configPaths: List<String>,
) : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        for (path in configPaths) {
            val file = File(installPath, path)
            if (!file.isFile) continue
            runCatching {
                val original = file.readText(StandardCharsets.ISO_8859_1)
                val updated = capTextureQuality(original)
                if (updated != original) {
                    file.writeText(updated, StandardCharsets.ISO_8859_1)
                    Timber.tag("GameFixes").i("Set texture quality back to automatic in $path for game $gameId")
                }
            }.onFailure { Timber.tag("GameFixes").w(it, "Failed to check texture quality in $path for game $gameId") }
        }
        return true
    }

    companion object {
        private val MANUAL = Regex("""(?im)^(\s*seta\s+r_picmip_manual\s+)"1"""")
        private val HIGH_OR_EXTRA = Regex("""(?im)^\s*seta\s+r_picmip(?:_bump|_spec)?\s+"[01]"""")

        internal fun capTextureQuality(config: String): String =
            if (MANUAL.containsMatchIn(config) && HIGH_OR_EXTRA.containsMatchIn(config)) {
                config.replace(MANUAL, "$1\"0\"")
            } else {
                config
            }
    }
}
