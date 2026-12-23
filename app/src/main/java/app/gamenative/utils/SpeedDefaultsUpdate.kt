package app.gamenative.utils

import android.content.Context
import android.net.ConnectivityManager
import app.gamenative.PrefManager
import com.winlator.container.Container
import com.winlator.core.DefaultVersion
import com.winlator.core.KeyValueSet
import com.winlator.core.ProcessHelper
import com.winlator.fexcore.FEXCorePreset
import timber.log.Timber

/**
 * Moves the saved defaults and every container to the fastest components and settings, once each: whatever is
 * chosen afterwards stays.
 *
 * - Proton: the current tuned build.
 * - DXVK 2.6/2.7: the native ARM64EC build with the tuned 32-bit DLLs.
 * - FEX: the Performance preset (x86 memory ordering not emulated). Game fixes that need the ordering set it
 *   in the environment, which wins over the preset. Custom presets stay.
 * - CPU list: "every core", the default of older builds, becomes the cores outside the slowest cluster.
 */
object SpeedDefaultsUpdate {
    private const val APPLIED_EXTRA = "speedDefaultsUpdate"
    internal const val CURRENT = 1

    private val movedDxvk = setOf("2.6.1-gplasync", "2.7.1", "2.7.1-gplasync", "2.7.1-gplasync-arm64ec")
    private val slowerPresets = setOf(FEXCorePreset.STABILITY, FEXCorePreset.COMPATIBILITY, FEXCorePreset.INTERMEDIATE)

    /** The defaults new games start from. Call after [ContainerUtils.setContainerDefaults]. */
    fun applyToDefaults() {
        if (PrefManager.speedDefaultsUpdate >= CURRENT) return
        PrefManager.wineVersion = updatedWine(PrefManager.wineVersion)
        PrefManager.dxWrapperConfig = updatedDxConfig(PrefManager.dxWrapperConfig, PrefManager.graphicsDriverConfig)
        PrefManager.fexcorePreset = updatedPreset(PrefManager.fexcorePreset)
        PrefManager.cpuList = updatedCpuList(PrefManager.cpuList) ?: Container.getFallbackCPUList()
        PrefManager.speedDefaultsUpdate = CURRENT
    }

    /** Before a launch. Waits for a network: the new Proton and DXVK have to be downloaded. */
    fun applyBeforeLaunch(context: Context, container: Container) {
        if (container.getExtra(APPLIED_EXTRA) == CURRENT.toString()) return
        if (context.getSystemService(ConnectivityManager::class.java)?.activeNetwork == null) {
            Timber.i("Offline: ${container.id} keeps its Proton, DXVK and FEX settings for this launch")
            return
        }
        apply(container)
    }

    fun apply(container: Container) {
        if (container.getExtra(APPLIED_EXTRA) == CURRENT.toString()) return
        try {
            val before = describe(container)
            container.wineVersion = updatedWine(container.wineVersion.orEmpty())
            container.dxWrapperConfig =
                updatedDxConfig(container.dxWrapperConfig.orEmpty(), container.graphicsDriverConfig.orEmpty())
            container.fexCorePreset = updatedPreset(container.fexCorePreset.orEmpty())
            container.cpuList = updatedCpuList(container.getCPUList(false))
            container.putExtra(APPLIED_EXTRA, CURRENT.toString())
            container.saveData()
            Timber.i("Speed defaults for ${container.id}: $before -> ${describe(container)}")
        } catch (e: Exception) {
            Timber.w(e, "Speed defaults update failed for container ${container.id}")
        }
    }

    private fun describe(container: Container) =
        "[${container.wineVersion}, dxvk ${KeyValueSet(container.dxWrapperConfig.orEmpty()).get("version")}, " +
            "FEX ${container.fexCorePreset}, cores ${container.getCPUList(false)}]"

    internal fun updatedWine(wineVersion: String, default: String = DefaultVersion.WINE_VERSION): String =
        // A CPU without the tuned build's instructions keeps what it has.
        if (default == ContainerUtils.PROTON_TUNED) default else wineVersion

    internal fun updatedDxConfig(dxConfig: String, driverConfig: String, default: String = DefaultVersion.DXVK): String {
        val config = KeyValueSet(dxConfig)
        // DXVK 2.x needs Vulkan 1.3; a container held below that is left as it is.
        val vulkan = KeyValueSet(driverConfig).get("vulkanVersion")
        if (config.get("version") !in movedDxvk || vulkan == "1.0" || vulkan == "1.1" || vulkan == "1.2") return dxConfig
        config.put("version", default)
        return config.toString()
    }

    internal fun updatedPreset(preset: String): String =
        if (preset in slowerPresets || preset.isEmpty()) FEXCorePreset.PERFORMANCE else preset

    internal fun updatedCpuList(cpuList: String?, allCores: String = Container.getAllCPUList()): String? =
        if (cpuList.isNullOrEmpty() || ProcessHelper.getAffinityMask(cpuList) == ProcessHelper.getAffinityMask(allCores)) null else cpuList
}
