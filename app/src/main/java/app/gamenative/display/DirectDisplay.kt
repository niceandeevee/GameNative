package app.gamenative.display

import android.os.Build
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import timber.log.Timber
import java.io.File

/**
 * Direct display for X11 sessions: a full-screen DirectX game's image goes to the screen without the app drawing it
 * again. The renderer decides per frame (`VulkanRendererScanout.cpp`); this installs the layer that makes such games
 * produce images the display can take (`gn_present.c`). gamescope has its own direct mode.
 * `GN_DIRECT_DISPLAY=0` in a container's environment variables turns all of it off.
 */
object DirectDisplay {
    const val ENV_SWITCH = "GN_DIRECT_DISPLAY"
    private const val LAYER_NAME = "VK_LAYER_GN_present"
    private const val LAYER_LIB = "libgn_present.so"

    @JvmStatic
    fun isSwitchedOff(envVars: EnvVars): Boolean = envVars.get(ENV_SWITCH) == "0"

    /** Android 16 is the first version that reports when the display is finished with a buffer. */
    @JvmStatic
    fun isAllowed(envVars: EnvVars): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && !isSwitchedOff(envVars)

    /** Only for the Vulkan display renderer: the other two draw every image and expect the driver's own layout. */
    @JvmStatic
    fun applyLaunchEnv(container: Container?, filesDir: File, nativeLibDir: String?, envVars: EnvVars) {
        if (container == null || !container.displayRenderer.equals("vulkan", true) || !isAllowed(envVars)) return
        val lib = File(nativeLibDir ?: return, LAYER_LIB)
        if (!lib.isFile) return
        val manifest = File(File(filesDir, "present-layer"), "gn_present.json")
        try {
            manifest.parentFile?.mkdirs()
            manifest.writeText(layerManifest(lib.path))
        } catch (e: Exception) {
            Timber.w(e, "Present layer manifest not written; the app draws every frame")
            return
        }
        envVars.put("VK_LAYER_PATH", append(envVars.get("VK_LAYER_PATH"), manifest.parentFile!!.path))
        // Last, so it sits right above the driver: effects and frame generation work on the images it asked for.
        envVars.put("VK_INSTANCE_LAYERS", append(envVars.get("VK_INSTANCE_LAYERS"), LAYER_NAME))
        envVars.put("LD_PRELOAD", append(envVars.get("LD_PRELOAD"), lib.path))
    }

    private fun append(list: String, entry: String) = if (list.isEmpty()) entry else "$list:$entry"

    internal fun layerManifest(library: String): String = """
        {
          "file_format_version": "1.0.0",
          "layer": {
            "name": "$LAYER_NAME",
            "type": "GLOBAL",
            "library_path": "$library",
            "api_version": "1.3.275",
            "implementation_version": "1",
            "description": "GameNative direct display",
            "functions": {
              "vkGetInstanceProcAddr": "gnPresent_GetInstanceProcAddr",
              "vkGetDeviceProcAddr": "gnPresent_GetDeviceProcAddr"
            }
          }
        }
    """.trimIndent() + "\n"
}
