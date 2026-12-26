package app.gamenative.utils

import android.content.Context
import app.gamenative.NetworkMonitor
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.utils.downloader.DXWrapperDownloader
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.DefaultVersion
import com.winlator.core.KeyValueSet
import com.winlator.core.ProcessHelper
import com.winlator.fexcore.FEXCorePreset
import com.winlator.xenvironment.ImageFSLegacyMigrator
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import timber.log.Timber

/**
 * Moves the saved defaults and every container to the fastest components and settings, once each: whatever is
 * chosen afterwards stays.
 *
 * - Proton: the current tuned build. A later tuned build that only adds fixes replaces the previous one, also once.
 * - DXVK 2.6/2.7: the native ARM64EC build with the tuned 32-bit DLLs. DXVK and FEX get later tuned builds as Proton does.
 * - FEX: the Performance preset (x86 memory ordering not emulated). Game fixes that need the ordering set it
 *   in the environment, which wins over the preset. Custom presets stay.
 * - CPU list: "every core", the default of older builds, becomes the cores outside the slowest cluster.
 */
object SpeedDefaultsUpdate {
    private const val APPLIED_EXTRA = "speedDefaultsUpdate"
    private const val KEPT_EXTRA = "speedDefaultsKept"
    private const val PROTON_EXTRA = "tunedProtonUpdate"
    private const val DXVK_EXTRA = "tunedDxvkUpdate"
    private const val FEX_EXTRA = "tunedFexUpdate"
    private const val VIDEO_MEMORY_EXTRA = "videoMemoryUpdate"
    private const val VIDEO_MEMORY = "videoMemory"
    private const val WINE = "wine"
    private const val MAX_DEVICE_MEMORY = "maxDeviceMemory"
    private const val DXVK = "dxvk"
    private const val FEX = "fex"
    private const val PRESET = "preset"
    private const val CORES = "cores"
    internal const val CURRENT = 1

    private val movedDxvk = setOf("2.6.1-gplasync", "2.7.1", "2.7.1-gplasync", "2.7.1-gplasync-arm64ec")
    private val slowerPresets = setOf(FEXCorePreset.STABILITY, FEXCorePreset.COMPATIBILITY, FEXCorePreset.INTERMEDIATE)

    /** The defaults new games start from. Call after [ContainerUtils.setContainerDefaults]. */
    fun applyToDefaults() {
        if (PrefManager.tunedProtonUpdate != ContainerUtils.PROTON_TUNED) {
            PrefManager.wineVersion = newerTunedWine(PrefManager.wineVersion)
            PrefManager.tunedProtonUpdate = ContainerUtils.PROTON_TUNED
        }
        if (PrefManager.tunedDxvkUpdate != ContainerUtils.DXVK_TUNED) {
            PrefManager.dxWrapperConfig = newerTunedDxvk(PrefManager.dxWrapperConfig)
            PrefManager.tunedDxvkUpdate = ContainerUtils.DXVK_TUNED
        }
        if (PrefManager.tunedFexUpdate != ContainerUtils.FEXCORE_TUNED) {
            PrefManager.fexcoreVersion = newerTunedFex(PrefManager.fexcoreVersion)
            PrefManager.tunedFexUpdate = ContainerUtils.FEXCORE_TUNED
        }
        if (PrefManager.videoMemoryUpdate != Container.DEFAULT_VIDEO_MEMORY) {
            PrefManager.dxWrapperConfig = limitedVideoMemory(PrefManager.dxWrapperConfig)
            PrefManager.videoMemoryUpdate = Container.DEFAULT_VIDEO_MEMORY
        }
        if (PrefManager.speedDefaultsUpdate >= CURRENT) return
        PrefManager.wineVersion = updatedWine(PrefManager.wineVersion)
        PrefManager.dxWrapperConfig = updatedDxConfig(PrefManager.dxWrapperConfig, PrefManager.graphicsDriverConfig)
        PrefManager.fexcorePreset = updatedPreset(PrefManager.fexcorePreset)
        PrefManager.cpuList = updatedCpuList(PrefManager.cpuList) ?: Container.getFallbackCPUList()
        PrefManager.speedDefaultsUpdate = CURRENT
    }

    /**
     * Before a launch reads the container: updates the stored one, but only once the components it would name are
     * on the phone. Without a network, or when a download fails, it keeps what it has and the next launch tries again.
     */
    suspend fun applyBeforeLaunch(
        context: Context,
        appId: String,
        setLoadingMessage: (String) -> Unit,
        setLoadingProgress: (Float) -> Unit,
    ) {
        try {
            val manager = ContainerManager(context)
            if (!manager.hasContainer(appId)) return
            val container = manager.getContainerById(appId) ?: return
            if (isUpToDate(container) && GraphicsDefaultsUpdate.isApplied(container)) return
            if (!installComponents(context, container, setLoadingMessage, setLoadingProgress)) {
                Timber.i("$appId keeps its Proton, DXVK and FEX settings for this launch")
                return
            }
            GraphicsDefaultsUpdate.apply(container)
            apply(container)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Speed defaults update failed for $appId")
        }
    }

    /** Fetches the Proton, FEX and DXVK that [container] is about to be moved to. False when one is still missing. */
    private suspend fun installComponents(
        context: Context,
        container: Container,
        setLoadingMessage: (String) -> Unit,
        setLoadingProgress: (Float) -> Unit,
    ): Boolean {
        val kept = keptFields(container)
        val wine = targetWine(container)
        if (wine != container.wineVersion && !isInstalled(context, wine)) {
            if (!NetworkMonitor.hasInternet.value) return false
            if (!ImageFSLegacyMigrator.migrateLegacyDirsIfNeeded(context, File(context.filesDir, "imagefs"), container.wineVersion)) return false
            val entry = ManifestComponentHelper.findManifestEntryForVersion(
                wine,
                ManifestRepository.loadManifest(context).items[ManifestContentTypes.PROTON].orEmpty(),
            ) ?: return false
            setLoadingMessage(context.getString(R.string.main_downloading_entry, entry.name))
            val result = ManifestInstaller.installManifestEntry(
                context, entry, isDriver = false, ContentProfile.ContentType.CONTENT_TYPE_PROTON,
            ) { setLoadingProgress(it.coerceIn(0f, 1f)) }
            if (!isInstalled(context, wine)) {
                Timber.w("Could not install $wine: ${result.message}")
                return false
            }
        }

        val fex = targetFex(container)
        if (fex != container.fexCoreVersion && !isInstalled(context, "fexcore-$fex")) {
            if (!NetworkMonitor.hasInternet.value) return false
            val entry = ManifestComponentHelper.findManifestEntryForVersion(
                fex,
                ManifestRepository.loadManifest(context).items[ManifestContentTypes.FEXCORE].orEmpty(),
            ) ?: return false
            setLoadingMessage(context.getString(R.string.main_downloading_entry, entry.name))
            val result = ManifestInstaller.installManifestEntry(
                context, entry, isDriver = false, ContentProfile.ContentType.CONTENT_TYPE_FEXCORE,
            ) { setLoadingProgress(it.coerceIn(0f, 1f)) }
            if (!isInstalled(context, "fexcore-$fex")) {
                Timber.w("Could not install FEX $fex: ${result.message}")
                return false
            }
        }

        val oldDxvk = dxvkVersion(container.dxWrapperConfig.orEmpty())
        var dxConfig = container.dxWrapperConfig.orEmpty()
        val driverConfig = container.graphicsDriverConfig.orEmpty()
        if (!GraphicsDefaultsUpdate.isApplied(container)) dxConfig = GraphicsDefaultsUpdate.updatedDxConfig(dxConfig, driverConfig)
        if (!isApplied(container) && DXVK !in kept) dxConfig = updatedDxConfig(dxConfig, driverConfig)
        if (!isDxvkApplied(container)) dxConfig = newerTunedDxvk(dxConfig)
        val dxvk = dxvkVersion(dxConfig)
        if (dxvk != oldDxvk) {
            // Returns the file it already has without going online; throws when the download fails.
            setLoadingMessage(context.getString(R.string.main_downloading_entry, "DXVK $dxvk"))
            DXWrapperDownloader.ensureDXWrapperAvailable(context, "dxvk-$dxvk") { setLoadingProgress(it.coerceIn(0f, 1f)) }
        }
        return true
    }

    private fun isInstalled(context: Context, entryName: String): Boolean {
        val profile = ContentsManager(context).getProfileByEntryName(entryName) ?: return false
        return profile.remoteUrl == null && ContentsManager.getInstallDir(context, profile).isDirectory
    }

    private fun isApplied(container: Container) = container.getExtra(APPLIED_EXTRA) == CURRENT.toString()

    private fun isProtonApplied(container: Container) = container.getExtra(PROTON_EXTRA) == ContainerUtils.PROTON_TUNED

    private fun isDxvkApplied(container: Container) = container.getExtra(DXVK_EXTRA) == ContainerUtils.DXVK_TUNED

    private fun isFexApplied(container: Container) = container.getExtra(FEX_EXTRA) == ContainerUtils.FEXCORE_TUNED

    private fun isVideoMemoryApplied(container: Container) =
        container.getExtra(VIDEO_MEMORY_EXTRA) == Container.DEFAULT_VIDEO_MEMORY

    private fun isUpToDate(container: Container) =
        isApplied(container) && isProtonApplied(container) && isDxvkApplied(container) &&
            isFexApplied(container) && isVideoMemoryApplied(container)

    /** The Proton [container] is on once both updates have run. */
    private fun targetWine(container: Container): String {
        val current = container.wineVersion.orEmpty()
        // A tuned build picked by hand moves on to the next one too; anything else picked stays.
        val wine = if (isApplied(container) || WINE in keptFields(container)) current else updatedWine(current)
        return if (isProtonApplied(container)) wine else newerTunedWine(wine)
    }

    /** The Proton the next launch of [container] uses, this update included. */
    fun plannedWine(container: Container): String = targetWine(container)

    /** Only the Proton part of the update, for a container whose old Proton is about to be removed. */
    fun moveToPlannedWine(container: Container) {
        val wine = targetWine(container)
        if (container.wineVersion != wine) {
            Timber.i("Proton for ${container.id}: ${container.wineVersion} -> $wine")
            container.wineVersion = wine
        }
        container.putExtra(PROTON_EXTRA, ContainerUtils.PROTON_TUNED)
        container.saveData()
    }

    private fun targetFex(container: Container): String {
        val current = container.fexCoreVersion.orEmpty()
        return if (isFexApplied(container)) current else newerTunedFex(current)
    }

    fun apply(container: Container) {
        if (isUpToDate(container)) return
        val wine = targetWine(container)
        val fex = targetFex(container)
        applySettings(container)
        if (container.wineVersion != wine) {
            Timber.i("Proton for ${container.id}: ${container.wineVersion} -> $wine")
            container.wineVersion = wine
        }
        container.putExtra(PROTON_EXTRA, ContainerUtils.PROTON_TUNED)
        if (container.fexCoreVersion != fex) {
            Timber.i("FEX for ${container.id}: ${container.fexCoreVersion} -> $fex")
            container.fexCoreVersion = fex
        }
        container.putExtra(FEX_EXTRA, ContainerUtils.FEXCORE_TUNED)
        if (!isDxvkApplied(container)) {
            container.dxWrapperConfig = newerTunedDxvk(container.dxWrapperConfig.orEmpty())
            container.putExtra(DXVK_EXTRA, ContainerUtils.DXVK_TUNED)
        }
        if (!isVideoMemoryApplied(container)) {
            container.dxWrapperConfig = limitedVideoMemory(container.dxWrapperConfig.orEmpty())
            container.putExtra(VIDEO_MEMORY_EXTRA, Container.DEFAULT_VIDEO_MEMORY)
        }
        container.saveData()
    }

    private fun applySettings(container: Container) {
        if (isApplied(container)) return
        try {
            val before = describe(container)
            val kept = keptFields(container)
            if (WINE !in kept) container.wineVersion = updatedWine(container.wineVersion.orEmpty())
            if (DXVK !in kept) {
                container.dxWrapperConfig =
                    updatedDxConfig(container.dxWrapperConfig.orEmpty(), container.graphicsDriverConfig.orEmpty())
            }
            if (PRESET !in kept) container.fexCorePreset = updatedPreset(container.fexCorePreset.orEmpty())
            if (CORES !in kept) container.cpuList = updatedCpuList(container.getCPUList(false))
            container.putExtra(APPLIED_EXTRA, CURRENT.toString())
            container.saveData()
            Timber.i("Speed defaults for ${container.id}: $before -> ${describe(container)}")
        } catch (e: Exception) {
            Timber.w(e, "Speed defaults update failed for container ${container.id}")
        }
    }

    /** The settings this update may change, by the name they are remembered under in [KEPT_EXTRA]. */
    internal fun settings(container: Container): Map<String, String> = mapOf(
        WINE to container.wineVersion.orEmpty(),
        DXVK to dxvkVersion(container.dxWrapperConfig.orEmpty()),
        FEX to container.fexCoreVersion.orEmpty(),
        PRESET to container.fexCorePreset.orEmpty(),
        CORES to container.getCPUList(false).orEmpty(),
        VIDEO_MEMORY to KeyValueSet(container.dxWrapperConfig.orEmpty()).get(MAX_DEVICE_MEMORY),
    )

    /** Settings chosen while the update is still waiting are the user's: the update leaves those alone. */
    internal fun keepChanges(container: Container, before: Map<String, String>) {
        // A version picked before the newer build arrived is a choice too.
        if (before[WINE] != container.wineVersion.orEmpty()) container.putExtra(PROTON_EXTRA, ContainerUtils.PROTON_TUNED)
        if (before[DXVK] != settings(container)[DXVK]) container.putExtra(DXVK_EXTRA, ContainerUtils.DXVK_TUNED)
        if (before[FEX] != container.fexCoreVersion.orEmpty()) container.putExtra(FEX_EXTRA, ContainerUtils.FEXCORE_TUNED)
        if (before[VIDEO_MEMORY] != settings(container)[VIDEO_MEMORY]) {
            container.putExtra(VIDEO_MEMORY_EXTRA, Container.DEFAULT_VIDEO_MEMORY)
        }
        if (isApplied(container)) return
        val changed = settings(container).filter { (name, value) -> before[name] != value }.keys
        if (changed.isNotEmpty()) container.putExtra(KEPT_EXTRA, (keptFields(container) + changed).joinToString(","))
    }

    private fun keptFields(container: Container): Set<String> =
        container.getExtra(KEPT_EXTRA).orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    private fun dxvkVersion(dxConfig: String): String = KeyValueSet(dxConfig).get("version")

    private fun describe(container: Container) =
        "[${container.wineVersion}, dxvk ${dxvkVersion(container.dxWrapperConfig.orEmpty())}, " +
            "FEX ${container.fexCorePreset}, cores ${container.getCPUList(false)}]"

    internal fun updatedWine(wineVersion: String, default: String = DefaultVersion.WINE_VERSION): String =
        // A CPU without the tuned build's instructions keeps what it has.
        if (default == ContainerUtils.PROTON_TUNED) default else wineVersion

    /** The tuned builds just before the current one become it; any other Proton stays. */
    internal fun newerTunedWine(wineVersion: String, default: String = DefaultVersion.WINE_VERSION): String =
        if (wineVersion in ContainerUtils.PROTON_TUNED_FORMER) updatedWine(wineVersion, default) else wineVersion

    internal fun newerTunedFex(version: String, default: String = DefaultVersion.FEXCORE): String =
        if (version == ContainerUtils.FEXCORE_TUNED_PREVIOUS && default == ContainerUtils.FEXCORE_TUNED) default else version

    internal fun newerTunedDxvk(dxConfig: String, default: String = DefaultVersion.DXVK): String {
        if (dxvkVersion(dxConfig) != ContainerUtils.DXVK_TUNED_PREVIOUS || default != ContainerUtils.DXVK_TUNED) return dxConfig
        return KeyValueSet(dxConfig).apply { put("version", default) }.toString()
    }

    internal fun updatedDxConfig(dxConfig: String, driverConfig: String, default: String = DefaultVersion.DXVK): String {
        val config = KeyValueSet(dxConfig)
        // DXVK 2.x needs Vulkan 1.3; a container held below that is left as it is.
        val vulkan = KeyValueSet(driverConfig).get("vulkanVersion")
        if (config.get("version") !in movedDxvk || vulkan == "1.0" || vulkan == "1.1" || vulkan == "1.2") return dxConfig
        config.put("version", default)
        return config.toString()
    }

    /** A limit already set, by a game fix or the user, stays. */
    internal fun limitedVideoMemory(dxConfig: String): String {
        val config = KeyValueSet(dxConfig)
        if (config.get(MAX_DEVICE_MEMORY, "0") != "0") return dxConfig
        config.put(MAX_DEVICE_MEMORY, Container.DEFAULT_VIDEO_MEMORY)
        return config.toString()
    }

    internal fun updatedPreset(preset: String): String =
        if (preset in slowerPresets || preset.isEmpty()) FEXCorePreset.PERFORMANCE else preset

    internal fun updatedCpuList(cpuList: String?, allCores: String = Container.getAllCPUList()): String? =
        if (cpuList.isNullOrEmpty() || ProcessHelper.getAffinityMask(cpuList) == ProcessHelper.getAffinityMask(allCores)) null else cpuList
}
