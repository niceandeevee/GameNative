package app.gamenative.display

import android.content.Context
import android.os.Environment
import com.winlator.core.envvars.EnvVars
import com.winlator.xenvironment.components.BionicProgramLauncherComponent
import org.json.JSONArray
import android.os.Build
import app.gamenative.ui.util.SnackbarManager
import timber.log.Timber
import java.io.File

/**
 * Stacked post-processing effects run by vkBasalt inside the game's own Vulkan device, so they work
 * with or without gamescope and chain several effects in one pass.
 *
 * The layer is GameNative's own build (`libvkbasalt_gn.so`, source in `app/src/main/cpp/vkbasalt`):
 * upstream vkBasalt plus depth capture that works with DXVK (it follows render passes and dynamic
 * rendering to find the scene's depth buffer), technique selection and several include paths.
 * Bionic containers load it through [applyLaunchEnv]; elsewhere the vkBasalt shipped in
 * `extra_libs` runs the same config without depth.
 *
 * A container stores its choice as a comma-separated list of effect ids ([Effect.id]):
 *  - a vkBasalt built-in name (`smaa`, `fxaa`, `deband`);
 *  - a bundled ReShade effect as listed in `assets/reshade/all_shaders.json` (`gamenative/Vivid.fx`);
 *  - a user effect from `GameNative/reshade/Shaders` on shared storage: `user/<path>.fx`, or
 *    `user/<path>.fx#<Technique>` for one technique of a file that has several. User effects run in
 *    path order, so folders such as `1_qUINT/` and `2_prod80/` set the order.
 */
object VkBasaltEffects {
    const val EXTRA = "vkbasaltEffects"

    const val LAYER_NAME = "VK_LAYER_GAMENATIVE_vkbasalt"
    private const val LAYER_LIB = "libvkbasalt_gn.so"

    /** Set at launch when a vkBasalt config was written; the bionic launcher swaps in our layer. */
    const val ENV_MARKER = "GN_VKBASALT"

    private const val USER_PREFIX = "user/"

    data class Effect(val id: String, val label: String, val reshade: Boolean) {
        val user: Boolean get() = id.startsWith(USER_PREFIX)
    }

    /** vkBasalt's own effects, in the order they run (anti-aliasing before colour work). */
    private val BUILT_IN = listOf(
        Effect("smaa", "SMAA (anti-aliasing)", false),
        Effect("fxaa", "FXAA (anti-aliasing)", false),
        Effect("deband", "Deband", false),
    )

    /** Bundled ReShade effects that duplicate a vkBasalt built-in or the Sharpness setting. */
    private val SKIP_RESHADE = setOf("gamenative/CAS.fx", "gamenative/FXAA.fx")

    /**
     * DXVK's D3D9 (and most D3D9-era games) write standard depth, near 0 and far 1; ReShade.fxh
     * assumes reversed depth unless told otherwise. `settings.conf` can override this line.
     */
    private const val DEFAULT_DEFINITIONS = "RESHADE_DEPTH_INPUT_IS_REVERSED=0"

    /**
     * `GameNative/reshade` on shared storage: `Shaders/`, `Textures/` and an optional `settings.conf`.
     * Download/GameNative (where the app keeps logs and exports) is checked first, then the
     * storage root; with neither present the Download location is reported.
     */
    fun userDir(): File = userDir(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        Environment.getExternalStorageDirectory(),
    )

    internal fun userDir(downloads: File, storageRoot: File): File {
        val candidates = listOf(File(downloads, "GameNative/reshade"), File(storageRoot, "GameNative/reshade"))
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }

    /** Every effect a container can pick: built-ins, bundled ReShade effects, then the user's own. */
    fun available(context: Context): List<Effect> {
        val bundled = try {
            val json = context.assets.open("reshade/all_shaders.json").bufferedReader().use { it.readText() }
            val entries = JSONArray(json)
            (0 until entries.length()).mapNotNull { i ->
                val entry = entries.optJSONObject(i) ?: return@mapNotNull null
                val path = entry.optString("path")
                if (path.isEmpty() || path in SKIP_RESHADE) null
                else Effect(path, entry.optString("name", path), true)
            }
        } catch (e: Exception) {
            Timber.w(e, "ReShade manifest unreadable; no bundled ReShade effects offered")
            emptyList()
        }
        return BUILT_IN + bundled + userEffects(File(userDir(), "Shaders"))
    }

    private val TECHNIQUE = Regex("""^\s*technique\s+([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.MULTILINE)
    private val BLOCK_COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
    private val LINE_COMMENT = Regex("""//[^\n]*""")

    /** Technique names declared in ReShade FX [source], in file order (comments ignored). */
    fun techniques(source: String): List<String> {
        val code = LINE_COMMENT.replace(BLOCK_COMMENT.replace(source, " "), "")
        return TECHNIQUE.findAll(code).map { it.groupValues[1] }.distinct().toList()
    }

    /** The `.fx` files under [shadersDir] (two folders deep), one entry per technique. */
    fun userEffects(shadersDir: File): List<Effect> {
        if (!shadersDir.isDirectory) return emptyList()
        val files = try {
            shadersDir.walkTopDown().maxDepth(3)
                .filter { it.isFile && it.name.endsWith(".fx", ignoreCase = true) }
                .sortedBy { it.relativeTo(shadersDir).invariantSeparatorsPath.lowercase() }
                .toList()
        } catch (e: Exception) {
            Timber.w(e, "User shader folder unreadable")
            return emptyList()
        }
        val out = mutableListOf<Effect>()
        for (file in files) {
            val rel = file.relativeTo(shadersDir).invariantSeparatorsPath
            val names = try { techniques(file.readText()) } catch (e: Exception) { emptyList() }
            when {
                names.isEmpty() -> continue // nothing to run (or unreadable)
                names.size == 1 -> out += Effect(USER_PREFIX + rel, rel, true)
                else -> names.forEach { out += Effect("$USER_PREFIX$rel#$it", "$rel: $it", true) }
            }
        }
        return out
    }

    fun parse(csv: String?): List<String> =
        csv.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun toCsv(ids: Collection<String>): String = ids.joinToString(",")

    /** Where the staged copies live: bundled shaders in [bundledShaders], the user's under [userStage]. */
    data class Dirs(val bundledShaders: File, val userStage: File)

    /**
     * The vkBasalt config text for [selected] effect ids plus the container's Sharpness setting
     * ([sharpnessEffect] `cas`/`dls`, run last), or null when no stacked effect is selected (the
     * Sharpness setting alone keeps its existing inline `VKBASALT_CONFIG`).
     *
     * Effects run in [available] order whatever order they were picked in; ids no longer offered
     * are dropped. Depth capture is turned on when a user effect is picked (the bundled ones never
     * read depth). [extraSettings] (from [extraSettings]: `settings.conf` and the game's own file) is
     * appended last so it wins.
     */
    fun buildConfig(
        available: List<Effect>,
        selected: Collection<String>,
        dirs: Dirs,
        sharpnessEffect: String,
        sharpnessLevel: Int,
        sharpnessDenoise: Int,
        extraSettings: String? = null,
    ): String? {
        val chosen = available.filter { it.id in selected }
        if (chosen.isEmpty()) return null
        val names = mutableListOf<String>()
        val lines = mutableListOf<String>()
        val includeDirs = linkedSetOf<String>()
        val textureDirs = linkedSetOf<String>()
        var anyUser = false
        for (effect in chosen) {
            if (!effect.reshade) {
                names += effect.id
                continue
            }
            val technique = effect.id.substringAfter('#', "")
            val path = effect.id.substringBefore('#')
            val fx = if (effect.user) {
                anyUser = true
                File(File(dirs.userStage, "Shaders"), path.removePrefix(USER_PREFIX))
            } else {
                File(dirs.bundledShaders, path)
            }
            // A unique key that cannot collide with a built-in effect name, an option or a shader setting.
            val base = "rs_" + path.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9]"), "_").lowercase() +
                (if (technique.isNotEmpty()) "_" + technique.lowercase() else "")
            var key = base
            var n = 2
            while (key in names) key = base + "_" + n++
            names += key
            lines += "$key = ${quote(fx.absolutePath)}"
            if (technique.isNotEmpty()) lines += "${key}Technique = $technique"
            fx.parentFile?.let { includeDirs += it.absolutePath }
        }
        if (anyUser) {
            includeDirs += File(dirs.userStage, "Shaders").absolutePath
            textureDirs += File(dirs.userStage, "Textures").absolutePath
        }
        textureDirs += File(dirs.bundledShaders.parentFile, "Textures").absolutePath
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
            // Several folders, ':'-separated (GameNative's vkBasalt; the shipped one reads only one).
            out.append("reshadeIncludePath = ").append(quote(includeDirs.joinToString(":"))).append('\n')
            out.append("reshadeTexturePath = ").append(quote(textureDirs.joinToString(":"))).append('\n')
            out.append("reshadePreprocessorDefinitions = ").append(quote(DEFAULT_DEFINITIONS)).append('\n')
        }
        if (anyUser) out.append("depthCapture = on\n")
        out.append("enableOnLaunch = True\n")
        val extra = extraSettings?.trim().orEmpty()
        if (extra.isNotEmpty()) {
            out.append("# GameNative/reshade/settings.conf and settings/<container>.conf\n").append(extra).append('\n')
        }
        return out.toString()
    }

    /**
     * Shader packs written for ReShade's standard library (DH_UBER_RT: `#include "Reshade.fxh"`)
     * expect that header next to them. Packs downloaded alone don't carry it, and the path is
     * case-sensitive here, so the bundled header is put in the staged Shaders root under both
     * spellings unless the user's own copy is there already.
     */
    private fun addStandardHeader(context: Context, shaders: File, report: StringBuilder) {
        if (!shaders.isDirectory) return
        val names = listOf("ReShade.fxh", "Reshade.fxh")
        val own = names.map { File(shaders, it) }.firstOrNull { it.isFile && it.length() > 0 }
        try {
            val bytes = own?.readBytes() ?: context.assets.open("reshade/gamenative/ReShade.fxh").use { it.readBytes() }
            for (name in names) {
                val f = File(shaders, name)
                if (!f.isFile || f.length() != bytes.size.toLong()) f.writeBytes(bytes)
            }
        } catch (e: Exception) {
            report.append("ReShade.fxh not staged: ").append(e.toString()).append('\n')
        }
    }

    /**
     * vkBasalt's config reader drops spaces and tabs and ends the line at `#` outside double
     * quotes, so paths are quoted (a path cannot itself contain a quote here).
     */
    private fun quote(path: String) = "\"" + path + "\""

    /**
     * Copy [src] into [dst], skipping files whose size and time already match (re-read every launch).
     * Each file is copied on its own; failures are noted in [report] and don't stop the rest.
     */
    private fun mirror(src: File, dst: File, report: StringBuilder) {
        if (!src.isDirectory) {
            report.append("missing: ").append(src.path).append('\n')
            return
        }
        var copied = 0
        var kept = 0
        src.walkTopDown().maxDepth(4).forEach { file ->
            val target = File(dst, file.relativeTo(src).path)
            try {
                if (file.isDirectory) {
                    if (target.isFile) target.delete()
                    target.mkdirs()
                } else if (!target.isFile || target.length() != file.length() || target.lastModified() != file.lastModified()) {
                    if (target.isDirectory) target.deleteRecursively()
                    target.parentFile?.mkdirs()
                    file.copyTo(target, overwrite = true)
                    target.setLastModified(file.lastModified())
                    copied++
                } else {
                    kept++
                }
            } catch (e: Exception) {
                report.append("copy failed: ").append(file.path).append(": ").append(e.toString()).append('\n')
            }
        }
        report.append(src.name).append(": ").append(copied).append(" copied, ").append(kept).append(" unchanged\n")
    }

    /**
     * Stage the shaders and write the container's vkBasalt config file, returning it, or null when
     * the container has no stacked effect selected.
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
        // Outside reshadeRoot: the launcher's gamescope staging deletes and rebuilds that whole folder
        // after this runs, which wiped a copy kept at reshade/user before the game could open it.
        val userStage = File(File(context.filesDir, "vkbasalt"), "user")
        File(reshadeRoot, "user").takeIf { it.isDirectory }?.deleteRecursively()
        val effects = available(context)
        if (effects.any { it.reshade && !it.user && it.id in selected }) {
            BionicProgramLauncherComponent.stageReshadeShaders(context, reshadeRoot)
        }
        val user = userDir()
        reportMissing(selected, effects, user)
        var userShaders = userStage
        if (effects.any { it.user && it.id in selected }) {
            // A private copy, so the layer doesn't depend on shared-storage access from the game process.
            // Copied file by file (one bad file can't stop the rest); if a picked shader still isn't in
            // the copy, the layer reads the user's folder directly (All files access lets it).
            val report = StringBuilder()
            mirror(File(user, "Shaders"), File(userStage, "Shaders"), report)
            mirror(File(user, "Textures"), File(userStage, "Textures"), report)
            addStandardHeader(context, File(userStage, "Shaders"), report)
            val notStaged = effects.filter { it.user && it.id in selected }
                .map { it.id.removePrefix(USER_PREFIX).substringBefore('#') }
                .filter { rel ->
                    val staged = File(File(userStage, "Shaders"), rel)
                    !staged.isFile || staged.length() != File(File(user, "Shaders"), rel).length()
                }
            if (notStaged.isNotEmpty()) {
                userShaders = user
                report.append("not in the private copy, read from ").append(user.path).append(": ")
                    .append(notStaged.joinToString()).append('\n')
            }
            report.append("shaders read from ").append(File(userShaders, "Shaders").path).append('\n')
            Timber.i("vkBasalt staging: %s", report)
            try {
                if (user.isDirectory) File(user, "stage.log").writeText(report.toString())
            } catch (e: Exception) {
                Timber.w(e, "stage.log not written")
            }
        }
        val extra = extraSettings(user, containerId)
        val text = buildConfig(
            effects, selected, Dirs(File(reshadeRoot, "Shaders"), userShaders),
            sharpnessEffect, sharpnessLevel, sharpnessDenoise, extra,
        ) ?: return null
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

    /**
     * Says on screen when picked user shaders can't be found at launch, which otherwise only shows
     * as the effects silently not running: usually missing All files access (Android hides files a
     * file manager copied into Download from other apps), else a file in the wrong folder.
     */
    private fun reportMissing(selected: List<String>, effects: List<Effect>, user: File) {
        val offered = effects.mapTo(HashSet()) { it.id }
        val missing = selected.filter { it.startsWith(USER_PREFIX) && it !in offered }
        if (missing.isEmpty()) return
        val noAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()
        val message = if (noAccess) {
            "ReShade shaders hidden: turn on All files access for GameNative (Settings > Apps > GameNative > Files)"
        } else {
            "ReShade shader not found: ${File(user, "Shaders").path}/${missing.first().removePrefix(USER_PREFIX).substringBefore('#')}"
        }
        Timber.w("vkBasalt: %s (missing %s)", message, missing)
        SnackbarManager.show(message)
    }

    /**
     * The user's `settings.conf` followed by the game's own `settings/<containerId>.conf` (e.g.
     * `settings/STEAM_24240.conf`), so per-game values win; null when neither exists.
     */
    fun extraSettings(userDir: File, containerId: String): String? {
        val files = listOf(File(userDir, "settings.conf"), File(File(userDir, "settings"), "$containerId.conf"))
        val texts = files.mapNotNull { file ->
            try {
                file.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            } catch (e: Exception) {
                null
            }
        }
        return if (texts.isEmpty()) null else texts.joinToString("\n")
    }

    /** The explicit layer manifest for [library], as the Vulkan loader reads it. */
    fun layerManifest(library: String): String = """
        {
          "file_format_version": "1.0.0",
          "layer": {
            "name": "$LAYER_NAME",
            "type": "GLOBAL",
            "library_path": "$library",
            "api_version": "1.3.275",
            "implementation_version": "1",
            "description": "GameNative vkBasalt post-processing with depth capture",
            "functions": {
              "vkGetInstanceProcAddr": "vkBasalt_GetInstanceProcAddr",
              "vkGetDeviceProcAddr": "vkBasalt_GetDeviceProcAddr"
            },
            "disable_environment": {
              "DISABLE_GN_VKBASALT": "1"
            }
          }
        }
    """.trimIndent() + "\n"

    // The layer's log: next to the user's shaders when that folder is writable, so a failed shader can be looked up.
    fun logFile(filesDir: File): File {
        val user = runCatching { userDir() }.getOrNull()
        return if (user != null && user.isDirectory && user.canWrite()) File(user, "vkBasalt.log")
        else File(filesDir, "vkbasalt/vkBasalt.log")
    }

    /**
     * Swap the shipped vkBasalt for GameNative's in a bionic launch that asked for effects
     * ([ENV_MARKER]): write the layer manifest, add it to `VK_LAYER_PATH` and `VK_INSTANCE_LAYERS`,
     * and drop `ENABLE_VKBASALT` so the effects don't run twice. Without the library the shipped
     * layer stays on, so the effects still run (without depth).
     */
    @JvmStatic
    fun applyLaunchEnv(filesDir: File, nativeLibDir: String?, envVars: EnvVars) {
        if (envVars.get(ENV_MARKER) != "1") return
        envVars.remove(ENV_MARKER)
        val lib = nativeLibDir?.let { File(it, LAYER_LIB) }
        if (lib == null || !lib.isFile) {
            Timber.w("%s missing; using the shipped vkBasalt (no depth)", LAYER_LIB)
            return
        }
        val manifest = File(File(filesDir, "vkbasalt/layer"), "vkbasalt_gn.json")
        try {
            manifest.parentFile?.mkdirs()
            manifest.writeText(layerManifest(lib.absolutePath))
        } catch (e: Exception) {
            Timber.w(e, "vkBasalt layer manifest not written; using the shipped vkBasalt (no depth)")
            return
        }
        val layerDir = manifest.parentFile!!.path
        val layerPath = envVars.get("VK_LAYER_PATH")
        envVars.put("VK_LAYER_PATH", if (layerPath.isEmpty()) layerDir else "$layerPath:$layerDir")
        val layers = envVars.get("VK_INSTANCE_LAYERS").split(':').filter { it.isNotEmpty() && it != LAYER_NAME }
        envVars.put("VK_INSTANCE_LAYERS", (layers + LAYER_NAME).joinToString(":"))
        envVars.remove("ENABLE_VKBASALT")
        envVars.put("VKBASALT_LOG_FILE", logFile(filesDir).path)
        Timber.i("vkBasalt: GameNative layer %s", lib.absolutePath)
    }
}
