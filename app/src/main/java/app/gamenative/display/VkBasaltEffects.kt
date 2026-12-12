package app.gamenative.display

import android.content.Context
import com.winlator.xenvironment.components.BionicProgramLauncherComponent
import org.json.JSONArray
import timber.log.Timber
import java.io.File

/**
 * Stacked post-processing effects run by vkBasalt, the Vulkan layer shipped in `extra_libs`
 * (`libvkbasalt.so`, built with its ReShade FX compiler).
 *
 * vkBasalt runs inside the game's own Vulkan device, so it works with or without gamescope and can
 * chain several effects in one pass, where gamescope's ReShade runs one effect at a time.
 *
 * A container stores its choice as a comma-separated list of effect ids ([Effect.id]): a vkBasalt
 * built-in name (`smaa`, `fxaa`, `deband`) or the path of a bundled ReShade effect as listed in
 * `assets/reshade/all_shaders.json` (e.g. `gamenative/Vivid.fx`).
 *
 * Limit: this vkBasalt build captures depth only from render passes (it has no
 * `vkCmdBeginRendering` hook), and DXVK 2.x draws with dynamic rendering, so effects that sample
 * depth (SSAO, depth of field) get no depth buffer.
 */
object VkBasaltEffects {
    const val EXTRA = "vkbasaltEffects"

    data class Effect(val id: String, val label: String, val reshade: Boolean)

    /** vkBasalt's own effects, in the order they run (anti-aliasing before colour work). */
    private val BUILT_IN = listOf(
        Effect("smaa", "SMAA (anti-aliasing)", false),
        Effect("fxaa", "FXAA (anti-aliasing)", false),
        Effect("deband", "Deband", false),
    )

    /** Bundled ReShade effects that duplicate a vkBasalt built-in or the Sharpness setting. */
    private val SKIP_RESHADE = setOf("gamenative/CAS.fx", "gamenative/FXAA.fx")

    /** Every effect a container can pick: the built-ins, then the bundled ReShade effects by name. */
    fun available(context: Context): List<Effect> {
        val reshade = try {
            val json = context.assets.open("reshade/all_shaders.json").bufferedReader().use { it.readText() }
            val entries = JSONArray(json)
            (0 until entries.length()).mapNotNull { i ->
                val entry = entries.optJSONObject(i) ?: return@mapNotNull null
                val path = entry.optString("path")
                if (path.isEmpty() || path in SKIP_RESHADE) null
                else Effect(path, entry.optString("name", path), true)
            }
        } catch (e: Exception) {
            Timber.w(e, "ReShade manifest unreadable; only vkBasalt built-ins offered")
            emptyList()
        }
        return BUILT_IN + reshade
    }

    fun parse(csv: String?): List<String> =
        csv.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun toCsv(ids: Collection<String>): String = ids.joinToString(",")

    /**
     * The vkBasalt config text for [selected] effect ids plus the container's Sharpness setting
     * ([sharpnessEffect] `cas`/`dls`, run last), or null when no stacked effect is selected (the
     * Sharpness setting alone keeps its existing inline `VKBASALT_CONFIG`).
     *
     * Effects run in [available] order whatever order they were picked in. Ids no longer offered
     * (an effect removed from the APK) are dropped. [shadersDir] is the staged `reshade/Shaders`.
     */
    fun buildConfig(
        available: List<Effect>,
        selected: Collection<String>,
        shadersDir: File,
        sharpnessEffect: String,
        sharpnessLevel: Int,
        sharpnessDenoise: Int,
    ): String? {
        val chosen = available.filter { it.id in selected }
        if (chosen.isEmpty()) return null
        val names = mutableListOf<String>()
        val lines = mutableListOf<String>()
        val includeDirs = linkedSetOf<String>()
        for (effect in chosen) {
            if (!effect.reshade) {
                names += effect.id
                continue
            }
            val fx = File(shadersDir, effect.id)
            // A unique key that cannot collide with a built-in effect name or another option.
            val key = "rs_" + effect.id.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9]"), "_").lowercase()
            names += key
            lines += "$key = ${quote(fx.absolutePath)}"
            fx.parentFile?.let { includeDirs += it.absolutePath }
        }
        val sharpness = sharpnessEffect.trim().lowercase()
        val level = sharpnessLevel.coerceIn(0, 100) / 100.0
        val denoise = sharpnessDenoise.coerceIn(0, 100) / 100.0
        when (sharpness) {
            "cas" -> { names += "cas"; lines += "casSharpness = $level" }
            "dls" -> { names += "dls"; lines += "dlsSharpness = $level"; lines += "dlsDenoise = $denoise" }
        }
        val out = StringBuilder()
        out.append("# Written by GameNative at launch from the container's post-processing effects.\n")
        out.append("effects = ").append(names.joinToString(":")).append('\n')
        for (line in lines) out.append(line).append('\n')
        if (includeDirs.isNotEmpty()) {
            // vkBasalt takes one include directory; the bundled pack keeps its ReShade.fxh beside its effects.
            out.append("reshadeIncludePath = ").append(quote(includeDirs.first())).append('\n')
            out.append("reshadeTexturePath = ").append(quote(File(shadersDir.parentFile, "Textures").absolutePath)).append('\n')
        }
        out.append("enableOnLaunch = True\n")
        return out.toString()
    }

    /**
     * vkBasalt's config reader drops spaces and tabs and ends the line at `#` outside double
     * quotes, so paths are quoted (a path cannot itself contain a quote here).
     */
    private fun quote(path: String) = "\"" + path + "\""

    /**
     * Stage the bundled shaders and write the container's vkBasalt config file, returning it, or
     * null when the container has no stacked effect selected.
     */
    fun writeConfigFile(
        context: Context,
        containerId: String,
        selectedCsv: String?,
        sharpnessEffect: String,
        sharpnessLevel: Int,
        sharpnessDenoise: Int,
    ): File? {
        val selected = parse(selectedCsv)
        if (selected.isEmpty()) return null
        val reshadeRoot = File(context.filesDir, "reshade")
        val effects = available(context)
        if (effects.any { it.reshade && it.id in selected }) {
            BionicProgramLauncherComponent.stageReshadeShaders(context, reshadeRoot)
        }
        val text = buildConfig(effects, selected, File(reshadeRoot, "Shaders"), sharpnessEffect, sharpnessLevel, sharpnessDenoise)
            ?: return null
        return try {
            val safeId = containerId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(File(context.filesDir, "vkbasalt"), "vkBasalt-$safeId.conf")
            file.parentFile?.mkdirs()
            file.writeText(text)
            Timber.i("vkBasalt effects for container %s: %s", containerId, text.lineSequence().first { it.startsWith("effects") })
            file
        } catch (e: Exception) {
            Timber.w(e, "vkBasalt config not written; post-processing effects off this launch")
            null
        }
    }
}
