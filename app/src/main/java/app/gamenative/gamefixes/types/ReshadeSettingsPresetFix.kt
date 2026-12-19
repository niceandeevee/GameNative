package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.display.VkBasaltEffects
import com.winlator.container.Container
import java.io.File
import timber.log.Timber

/**
 * Writes [values] into the game's GameNative/reshade/settings/STEAM_<id>.conf once: each key's line
 * is replaced, or added when missing, and a marker line records [version]. Later edits by the user
 * are kept; a new [version] applies the values once more.
 */
class ReshadeSettingsPresetFix(
    private val version: String,
    private val values: Map<String, String>,
) : GameFix {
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
            val text = file.takeIf { it.isFile }?.readText().orEmpty()
            val updated = applyPreset(text, version, values) ?: return true
            file.parentFile?.mkdirs()
            file.writeText(updated)
            Timber.i("vkBasalt: preset %s written to %s", version, file.path)
            true
        } catch (e: Exception) {
            Timber.w(e, "vkBasalt: could not update %s", file.path)
            reportWriteFailure(context, file)
            false
        }
    }

    companion object {
        /** [text] with [values] set and the marker for [version] added, or null when already applied. */
        fun applyPreset(text: String, version: String, values: Map<String, String>): String? {
            val marker = "# GameNative preset $version"
            val lines = text.lines().filter { it.isNotEmpty() }.toMutableList()
            if (lines.any { it.trim() == marker }) return null
            for ((key, value) in values) {
                val pattern = Regex("^\\s*" + Regex.escape(key) + "\\s*=")
                val i = lines.indexOfFirst { pattern.containsMatchIn(it) }
                if (i >= 0) lines[i] = "$key = $value" else lines += "$key = $value"
            }
            lines += marker
            return lines.joinToString("\n") + "\n"
        }
    }
}

/**
 * Values for the realistic stack (SMAA, RemoveTint, Glamarye fake GI, DepthHaze, Lightroom, MXAO,
 * DELC sharpen) strong enough to see. Keys are the shaders' own uniform names: RemoveTint's strength
 * is fUIStrength, while EffectStrength is DepthHaze's (v2 raised it to 0.7 believing it RemoveTint's,
 * which blurred menus, where the depth buffer holds no scene and reads as far away).
 */
val REALISTIC_EFFECT_VALUES = mapOf(
    // RemoveTint
    "fUIStrength" to "0.8",
    // Glamarye fake GI / bounce light
    "gi_strength" to "1.0",
    // DepthHaze: distance haze, kept mild and starting further out
    "EffectStrength" to "0.2",
    "FogStart" to "0.6",
    "FogFactor" to "0.15",
    // qUINT Lightroom
    "LIGHTROOM_GLOBAL_CONTRAST" to "0.15",
    "LIGHTROOM_GLOBAL_VIBRANCE" to "0.3",
    // qUINT MXAO
    "MXAO_SSAO_AMOUNT" to "1.2",
    "MXAO_SAMPLE_RADIUS" to "2.5",
    "MXAO_GLOBAL_RENDER_SCALE" to "0.75",
    // qUINT SSR: reflections on floors and wet/shiny surfaces
    "SSR_REFLECTION_INTENSITY" to "0.8",
    "SSR_FRESNEL_EXP" to "4.0",
    // qUINT bloom, without eye adaptation (adaptation darkened whole scenes in earlier tries)
    "BLOOM_INTENSITY" to "0.5",
    "BLOOM_ADAPT_STRENGTH" to "0.0",
    // qUINT deband: smooths gradients (sky, fog) the 8-bit image bands
    // qUINT sharpen: 0.9 turned flat textures (pavement) into grain
    "SHARP_STRENGTH" to "0.45",
    // DH_UBER_RT: screen-space ray-traced light bounce and AO; its own reflections off (qUINT SSR does them)
    "bSSR" to "0",
    "fGIRenderScale" to "0.333",
    // no motion vectors installed, so DH's own advice: 3 frames of temporal accumulation (16/10 smeared on movement)
    "iGIFrameAccu" to "6",
    "iAOFrameAccu" to "6",
    "iSSRFrameAccu" to "3",
    // v8: MXAO and DH both shade corners; together at v7 strength scenes went near black and blotchy, 3-frame accumulation was grainy
    // DH stronger than its defaults (user saw little change): more bounced light and colour, deeper contact shadow
    "fGIFinalMerging" to "1.3",
    "fGIBounce" to "0.6",
    "fGIDarkAmplify" to "0.15",
    "fGILightMerging" to "0.3",
    "fSaturationBoost" to "0.2",
    "fAOMultiplier" to "0.8",
    "fAOPow" to "1.0",
)

/** Black Ops II: the realistic values plus MXAO indirect lighting (colour bleeding; costs frame rate). */
val COD_REALISTIC_EFFECT_VALUES = REALISTIC_EFFECT_VALUES + mapOf(
    "reshadePreprocessorDefinitions" to "\"RESHADE_DEPTH_INPUT_IS_REVERSED=1,MXAO_SMOOTHNORMALS=1,MXAO_ENABLE_IL=1\"",
    "MXAO_SSIL_AMOUNT" to "1.5",
)
