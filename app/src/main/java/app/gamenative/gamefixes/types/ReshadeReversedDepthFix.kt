package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.display.VkBasaltEffects
import com.winlator.container.Container
import java.io.File
import timber.log.Timber

/**
 * The game draws with reversed depth (its scene depth clears to 0.0, the far plane), so ReShade's
 * depth effects need RESHADE_DEPTH_INPUT_IS_REVERSED=1. A user settings file that says 0 made
 * DepthHaze fog the nearest ground and MXAO / fake GI read the depth upside down. Rewrites the
 * game's GameNative/reshade/settings/<container>.conf: flips an existing value, or adds the line
 * (keeping the other definitions from settings.conf) when only the shared file sets it to 0.
 */
class ReshadeReversedDepthFix : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean {
        val userDir = runCatching { VkBasaltEffects.userDir() }.getOrNull() ?: return false
        val file = File(File(userDir, "settings"), "STEAM_$gameId.conf")
        return try {
            val shared = File(userDir, "settings.conf").takeIf { it.isFile }?.readText().orEmpty()
            val own = file.takeIf { it.isFile }?.readText().orEmpty()
            val fixed = fixDefinitions(shared, own) ?: return true
            file.parentFile?.mkdirs()
            file.writeText(fixed)
            Timber.i("vkBasalt: set RESHADE_DEPTH_INPUT_IS_REVERSED=1 in %s", file.path)
            true
        } catch (e: Exception) {
            Timber.w(e, "vkBasalt: could not update %s", file.path)
            false
        }
    }

    companion object {
        private const val KEY = "reshadePreprocessorDefinitions"
        private val NOT_REVERSED = Regex("RESHADE_DEPTH_INPUT_IS_REVERSED\\s*=\\s*0\\b")
        private val REVERSED = Regex("RESHADE_DEPTH_INPUT_IS_REVERSED\\s*=")

        private fun definitionsLine(text: String): String? =
            text.lines().lastOrNull { it.trim().startsWith(KEY) }

        /** The game's settings text with reversed depth, or null when nothing needs to change. */
        fun fixDefinitions(shared: String, own: String): String? {
            val ownLine = definitionsLine(own)
            if (ownLine != null) {
                if (!NOT_REVERSED.containsMatchIn(ownLine)) return null
                return own.lines().joinToString("\n") { line ->
                    if (line == ownLine) NOT_REVERSED.replace(line, "RESHADE_DEPTH_INPUT_IS_REVERSED=1") else line
                }
            }
            val sharedLine = definitionsLine(shared)
            val value = sharedLine?.substringAfter('=')?.trim()?.trim('"').orEmpty()
            if (REVERSED.containsMatchIn(value) && !NOT_REVERSED.containsMatchIn(value)) return null
            val defs = value.split(',').map { it.trim() }
                .filter { it.isNotEmpty() && !REVERSED.containsMatchIn(it) }
            val line = "$KEY = \"" + (listOf("RESHADE_DEPTH_INPUT_IS_REVERSED=1") + defs).joinToString(",") + "\""
            return if (own.isBlank()) line + "\n" else own.trimEnd() + "\n" + line + "\n"
        }
    }
}
