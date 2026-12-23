package app.gamenative.utils

import com.winlator.container.Container
import com.winlator.core.DefaultVersion
import com.winlator.core.KeyValueSet
import com.winlator.core.envvars.EnvVars
import timber.log.Timber

/**
 * Brings a container's graphics settings up to the current defaults, once: whatever is chosen afterwards stays.
 *
 * - DXVK older than 2.6 has no handling for tile-based GPUs (`dxvk.tilerMode`), which every Adreno is.
 * - Containers from earlier builds carry a 512 MB driver shader cache and "immediate" presentation in their
 *   environment variables, where it silently overrides the present mode chosen in the settings.
 */
object GraphicsDefaultsUpdate {
    private const val APPLIED_EXTRA = "graphicsDefaultsUpdate"
    private const val CURRENT = "1"
    private const val CACHE_SIZE = "MESA_SHADER_CACHE_MAX_SIZE"
    private const val PRESENT_MODE = "MESA_VK_WSI_PRESENT_MODE"

    /** A build a game fix pins for its own patch (CUSTOM_GAME_WowB_ARM64). */
    private const val PINNED_BUILD = "wowfix"
    private val VERSION = Regex("""(\d+)\.(\d+)""")

    internal fun isApplied(container: Container) = container.getExtra(APPLIED_EXTRA) == CURRENT

    fun apply(container: Container) {
        if (isApplied(container)) return
        try {
            val dxConfig = updatedDxConfig(container.dxWrapperConfig.orEmpty(), container.graphicsDriverConfig.orEmpty())
            val env = updatedEnvVars(container.envVars.orEmpty(), container.graphicsDriverConfig.orEmpty())
            Timber.i("Graphics defaults for ${container.id}: dxwrapper '${container.dxWrapperConfig}' -> '$dxConfig'")
            container.dxWrapperConfig = dxConfig
            container.envVars = env
            container.putExtra(APPLIED_EXTRA, CURRENT)
            container.saveData()
        } catch (e: Exception) {
            Timber.w(e, "Graphics defaults update failed for container ${container.id}")
        }
    }

    internal fun updatedDxConfig(dxConfig: String, driverConfig: String): String {
        val config = KeyValueSet(dxConfig)
        val version = config.get("version")
        // DXVK 2.x needs Vulkan 1.3; a container held below that keeps the version that works there.
        val vulkan = KeyValueSet(driverConfig).get("vulkanVersion")
        if (version.contains(PINNED_BUILD) || !isBelow(version, 2, 6) || isBelow(vulkan, 1, 3)) return dxConfig
        config.put("version", DefaultVersion.DXVK)
        return config.toString()
    }

    internal fun updatedEnvVars(envVars: String, driverConfig: String): String {
        val env = EnvVars(envVars)
        val oldCache = env.get(CACHE_SIZE) == "512MB"
        val oldPresent = env.get(PRESENT_MODE) == "immediate" &&
            !KeyValueSet(driverConfig).get("presentMode").contains("immediate")
        if (!oldCache && !oldPresent) return envVars
        if (oldCache) env.put(CACHE_SIZE, "1GB")
        if (oldPresent) env.put(PRESENT_MODE, "mailbox")
        return env.toString()
    }

    /** False for a version that can't be read. */
    private fun isBelow(version: String, major: Int, minor: Int): Boolean {
        val (foundMajor, foundMinor) = VERSION.find(version)?.destructured ?: return false
        return foundMajor.toInt() < major || (foundMajor.toInt() == major && foundMinor.toInt() < minor)
    }
}
