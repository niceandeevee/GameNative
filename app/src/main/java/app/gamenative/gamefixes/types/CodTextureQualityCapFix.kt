package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import java.io.File
import java.nio.charset.StandardCharsets
import timber.log.Timber

/**
 * Keeps a Call of Duty game (Black Ops' engine) off full-resolution textures when they are set by hand.
 *
 * The game's texture quality menu writes `r_picmip_manual "1"` plus `r_picmip`, `r_picmip_bump` and
 * `r_picmip_spec` into its config: 0 is "Extra" (full resolution), 1 "High", and so on. A 32-bit game under
 * WoW64 can't fit full-resolution textures for the menus and the intro movie into its 4 GB: Black Ops froze in the
 * intro movie as soon as it started loading the frontend ("Picmip is set manually", "Using picmip 0 on most
 * textures"). Any of the three still at 0 goes up to 1, before the game reads the file; lower choices and the
 * automatic setting are left alone.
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
                    Timber.tag("GameFixes").i("Lowered full-resolution texture quality in $path for game $gameId")
                }
            }.onFailure { Timber.tag("GameFixes").w(it, "Failed to check texture quality in $path for game $gameId") }
        }
        return true
    }

    companion object {
        private val MANUAL = Regex("""(?im)^\s*seta\s+r_picmip_manual\s+"1"""")
        private val FULL_RES = Regex("""(?im)^(\s*seta\s+r_picmip(?:_bump|_spec)?\s+)"0"""")

        internal fun capTextureQuality(config: String): String =
            if (MANUAL.containsMatchIn(config)) config.replace(FULL_RES, "$1\"1\"") else config
    }
}
