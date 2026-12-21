package app.gamenative.utils

import android.content.Context
import android.os.Build
import app.gamenative.PrefManager
import app.gamenative.data.GameSource
import app.gamenative.gamefixes.GameFixesRegistry
import app.gamenative.display.GamescopeSettings
import app.gamenative.display.VkBasaltEffects
import app.gamenative.neuralscale.NeuralscaleSettings
import app.gamenative.enums.Marker
import app.gamenative.inputcontrols.ControlProfileService
import app.gamenative.service.SteamService
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.container.ContainerManager
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.core.GPUInformation
import com.winlator.core.envvars.EnvVars
import com.winlator.core.WineRegistryEditor
import com.winlator.core.WineThemeManager
import com.winlator.winhandler.WinHandler.PreferredInputApi
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

object ContainerUtils {
    data class GpuInfo(
        val deviceId: Int,
        val vendorId: Int,
        val name: String,
    )

    const val WRAPPER_TURNIP_CAPABLE = "Turnip v26.2.0 R4"
    // Turnip v27.0.0-R4 rebuilt with full LTO and Cortex-X4 tuning (armv8.6-a); Adreno 7xx only.
    const val WRAPPER_TURNIP_A7XX = "Turnip v27.0.0-R4 LTO"
    const val WRAPPER_ADRENO_85X = "Rutabaga-26.10.10"
    const val WRAPPER_ADRENO_8ELITE_GEN5 = "Turnip Adreno Driver T26 (@Mr_Purple_666)"
    const val WRAPPER_ADRENO_8ELITE = "Turnip Gen8 V30"
    const val WRAPPER_ADRENO_A12 = "Turnip v26.1.0 A12 Fix"

    val wrapperDriverDefaults: List<String> =
        listOf(
            WRAPPER_TURNIP_CAPABLE,
            WRAPPER_TURNIP_A7XX,
            WRAPPER_ADRENO_85X,
            WRAPPER_ADRENO_8ELITE_GEN5,
            WRAPPER_ADRENO_8ELITE,
            WRAPPER_ADRENO_A12,
        )

    /** Our tuned FEX and Proton builds use ARMv8.6 instructions; older CPUs keep the upstream builds. */
    internal const val FEXCORE_TUNED = "2612-full-lto-1"
    internal const val FEXCORE_GENERIC = "2611-gn-9"
    internal const val PROTON_TUNED = "proton-11.0-3-arm64ec-tuned-6"
    internal const val PROTON_GENERIC = "proton-11.0-3-arm64ec-2"

    /** True when /proc/cpuinfo's Features list i8mm and bf16, which every ARMv8.6 CPU has. */
    internal fun supportsArmv86(cpuinfo: String? = runCatching { File("/proc/cpuinfo").readText() }.getOrNull()): Boolean {
        val features = cpuinfo?.lineSequence()
            ?.firstOrNull { it.startsWith("Features") }
            ?.substringAfter(':')?.trim()?.split(' ')?.toSet()
            ?: return false
        return "i8mm" in features && "bf16" in features
    }

    fun setContainerDefaults(context: Context) {
        val armv86 = supportsArmv86()
        DefaultVersion.FEXCORE = if (armv86) FEXCORE_TUNED else FEXCORE_GENERIC
        val proton = if (armv86) PROTON_TUNED else PROTON_GENERIC
        // Override default driver and DXVK version based on Turnip capability
        if (GPUInformation.isTurnipCapable(context)) {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER = "Wrapper"
            val adreno6xx = GPUInformation.isAdreno6xx(context)
            DefaultVersion.DXVK = if (adreno6xx) "1.11.1-sarek" else "2.7.1-gplasync"
            DefaultVersion.VKD3D = if (adreno6xx) "2.14.1" else "3.2"
            // The bundled Turnip package has no device-table entries for the
            // Adreno 710/720/732 family, so use the device's system driver.
            // The armv8.6-a build is kept off 6xx and 70x parts, whose CPUs may predate it.
            DefaultVersion.WRAPPER = when {
                GPUInformation.isAdreno710_720_732(context) -> "System"
                adreno6xx || GPUInformation.isAdreno70x(context) -> WRAPPER_TURNIP_CAPABLE
                else -> WRAPPER_TURNIP_A7XX
            }
            DefaultVersion.ASYNC_CACHE = "1"
        } else if (GPUInformation.isAdrenoA12(context)) {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER = "Wrapper"
            DefaultVersion.DXVK = "2.4.1-gplasync"
            DefaultVersion.VKD3D = "2.14.1"
            DefaultVersion.WRAPPER = WRAPPER_ADRENO_A12
            DefaultVersion.ASYNC_CACHE = "1"
        } else if (GPUInformation.isAdreno85x(context)) {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER = "Wrapper"
            DefaultVersion.DXVK = "2.4.1-gplasync"
            DefaultVersion.VKD3D = "2.14.1"
            DefaultVersion.WRAPPER = WRAPPER_ADRENO_85X
            DefaultVersion.ASYNC_CACHE = "1"
        } else if (GPUInformation.isAdreno8EliteGen5(context)) {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER = "Wrapper"
            DefaultVersion.DXVK = "2.4.1-gplasync"
            DefaultVersion.VKD3D = "2.14.1"
            DefaultVersion.WRAPPER = WRAPPER_ADRENO_8ELITE_GEN5
            DefaultVersion.ASYNC_CACHE = "1"
        } else if (GPUInformation.isAdreno8Elite(context)) {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER = "Wrapper"
            DefaultVersion.DXVK = "2.4.1-gplasync"
            DefaultVersion.VKD3D = "2.14.1"
            DefaultVersion.WRAPPER = WRAPPER_ADRENO_8ELITE
            DefaultVersion.ASYNC_CACHE = "1"
        } else {
            DefaultVersion.WINE_VERSION = proton
            DefaultVersion.DEFAULT_GRAPHICS_DRIVER =
                if (GPUInformation.isAdrenoGPU(context)) "Wrapper" else "Wrapper-gamenative"
            DefaultVersion.DXVK = "async-1.10.3"
            DefaultVersion.VKD3D = "2.14.1"
            DefaultVersion.ASYNC_CACHE = "0"
        }
        DefaultVersion.DISPLAY_SERVER = Container.defaultDisplayServer(
            GPUInformation.getRenderer(context).orEmpty().contains("adreno", ignoreCase = true),
        )
    }

    fun getGPUCards(context: Context): Map<Int, GpuInfo> {
        val gpuNames = JSONArray(FileUtils.readString(context, "gpu_cards.json"))
        return List(gpuNames.length()) {
            val deviceId = gpuNames.getJSONObject(it).getInt("deviceID")
            Pair(
                deviceId,
                GpuInfo(
                    deviceId = deviceId,
                    vendorId = gpuNames.getJSONObject(it).getInt("vendorID"),
                    name = gpuNames.getJSONObject(it).getString("name"),
                ),
            )
        }.toMap()
    }

    fun getDefaultContainerData(): ContainerData {
        return ContainerData(
            screenSize = PrefManager.screenSize,
            envVars = PrefManager.envVars,
            graphicsDriver = PrefManager.graphicsDriver,
            graphicsDriverVersion = PrefManager.graphicsDriverVersion,
            graphicsDriverConfig = PrefManager.graphicsDriverConfig,
            rendererPresentMode = PrefManager.rendererPresentMode,
            displayRenderer = PrefManager.displayRendererMode,
            displayServer = PrefManager.displayServer,
            sfCompatMode = PrefManager.sfCompatMode,
            dxwrapper = PrefManager.dxWrapper,
            dxwrapperConfig = PrefManager.dxWrapperConfig,
            audioDriver = PrefManager.audioDriver,
            pulseaudioLowLatency = PrefManager.pulseaudioLowLatency,
            gnaudioLowLatency = PrefManager.gnaudioLowLatency,
            micEnabled = PrefManager.micEnabled,
            wincomponents = PrefManager.winComponents,
            drives = PrefManager.drives,
            execArgs = PrefManager.execArgs,
            showFPS = false,
            launchRealSteam = PrefManager.launchRealSteam,
            cpuList = PrefManager.cpuList,
            cpuListWoW64 = PrefManager.cpuListWoW64,
            wow64Mode = PrefManager.wow64Mode,
            startupSelection = PrefManager.startupSelection.toByte(),
            desktopTheme = WineThemeManager.DEFAULT_DESKTOP_THEME,
            language = PrefManager.containerLanguage,
            containerVariant = PrefManager.containerVariant,
            forceDlc = PrefManager.forceDlc,
            localSavesOnly = PrefManager.localSavesOnly,
            steamOfflineMode = PrefManager.steamOfflineMode,
            loadMods = PrefManager.loadMods,
            useLegacyDRM = PrefManager.useLegacyDRM,
            unpackFiles = PrefManager.unpackFiles,
            suspendPolicy = PrefManager.suspendPolicy,
            fasterExternalLoading = PrefManager.fasterExternalLoading,
            disableLibredirect = PrefManager.disableLibredirect,
            wineVersion = PrefManager.wineVersion,
            fexcoreVersion = PrefManager.fexcoreVersion,
            fexcoreTSOMode = PrefManager.fexcoreTSOMode,
            fexcoreX87Mode = PrefManager.fexcoreX87Mode,
            fexcoreMultiBlock = PrefManager.fexcoreMultiBlock,
            fexcorePreset = PrefManager.fexcorePreset,
            renderer = PrefManager.renderer,
            csmt = PrefManager.csmt,
            videoPciDeviceID = PrefManager.videoPciDeviceID,
            offScreenRenderingMode = PrefManager.offScreenRenderingMode,
            strictShaderMath = PrefManager.strictShaderMath,
            videoMemorySize = PrefManager.videoMemorySize,
            mouseWarpOverride = PrefManager.mouseWarpOverride,
            useDRI3 = PrefManager.useDRI3,
            hdrEnabled = PrefManager.hdrEnabled,
            gamescopeOutputResolution = PrefManager.gamescopeOutputResolution,
            gamescopeGuestGl = PrefManager.gamescopeGuestGl,
            gamescopeForceGrabCursor = PrefManager.gamescopeForceGrabCursor,
            neuralscaleBackend = PrefManager.neuralscaleBackend,
            neuralscaleSharpness = PrefManager.neuralscaleSharpness,
            neuralscaleSpoof = PrefManager.neuralscaleSpoof,
            neuralscalePower = PrefManager.neuralscalePower,
            neuralscaleUltraPerf = PrefManager.neuralscaleUltraPerf,
            useSteamInput = PrefManager.useSteamInput,
            enableXInput = PrefManager.xinputEnabled,
			enableDInput = PrefManager.dinputEnabled,
			dinputMapperType = PrefManager.dinputMapperType.toByte(),
            disableMouseInput = PrefManager.disableMouseInput,
            portraitMode = PrefManager.portraitMode,
            portraitBelowCutout = PrefManager.portraitBelowCutout,
            externalDisplayMode = PrefManager.externalDisplayInputMode,
            externalDisplaySwap = PrefManager.externalDisplaySwap,
            sharpnessEffect = PrefManager.sharpnessEffect,
            sharpnessLevel = PrefManager.sharpnessLevel,
            sharpnessDenoise = PrefManager.sharpnessDenoise,
            vibrationIntensity = PrefManager.vibrationIntensity,
        )
    }

    fun setDefaultContainerData(containerData: ContainerData) {
        PrefManager.screenSize = containerData.screenSize
        PrefManager.envVars = containerData.envVars
        PrefManager.graphicsDriver = containerData.graphicsDriver
        PrefManager.graphicsDriverVersion = containerData.graphicsDriverVersion
        PrefManager.graphicsDriverConfig = containerData.graphicsDriverConfig
        PrefManager.rendererPresentMode = containerData.rendererPresentMode
        PrefManager.displayRendererMode = containerData.displayRenderer
        PrefManager.displayServer = containerData.displayServer
        PrefManager.sfCompatMode = containerData.sfCompatMode
        PrefManager.dxWrapper = containerData.dxwrapper
        PrefManager.dxWrapperConfig = containerData.dxwrapperConfig
        PrefManager.audioDriver = containerData.audioDriver
        PrefManager.pulseaudioLowLatency = containerData.pulseaudioLowLatency
        PrefManager.gnaudioLowLatency = containerData.gnaudioLowLatency
        PrefManager.micEnabled = containerData.micEnabled
        PrefManager.winComponents = containerData.wincomponents
        PrefManager.drives = containerData.drives
        PrefManager.execArgs = containerData.execArgs
        PrefManager.launchRealSteam = containerData.launchRealSteam
        PrefManager.cpuList = containerData.cpuList
        PrefManager.cpuListWoW64 = containerData.cpuListWoW64
        PrefManager.wow64Mode = containerData.wow64Mode
        PrefManager.startupSelection = containerData.startupSelection.toInt()

        PrefManager.csmt = containerData.csmt
        PrefManager.videoPciDeviceID = containerData.videoPciDeviceID
        PrefManager.offScreenRenderingMode = containerData.offScreenRenderingMode
        PrefManager.strictShaderMath = containerData.strictShaderMath
        PrefManager.videoMemorySize = containerData.videoMemorySize
        PrefManager.mouseWarpOverride = containerData.mouseWarpOverride
        PrefManager.useDRI3 = containerData.useDRI3
        PrefManager.hdrEnabled = containerData.hdrEnabled
        PrefManager.gamescopeOutputResolution = containerData.gamescopeOutputResolution
        PrefManager.gamescopeGuestGl = containerData.gamescopeGuestGl
        PrefManager.gamescopeForceGrabCursor = containerData.gamescopeForceGrabCursor
        PrefManager.neuralscaleBackend = containerData.neuralscaleBackend
        PrefManager.neuralscaleSharpness = containerData.neuralscaleSharpness
        PrefManager.neuralscaleSpoof = containerData.neuralscaleSpoof
        PrefManager.neuralscalePower = containerData.neuralscalePower
        PrefManager.neuralscaleUltraPerf = containerData.neuralscaleUltraPerf
        PrefManager.disableMouseInput = containerData.disableMouseInput
        PrefManager.externalDisplayInputMode = containerData.externalDisplayMode
        PrefManager.externalDisplaySwap = containerData.externalDisplaySwap
        PrefManager.containerLanguage = containerData.language
        PrefManager.containerVariant = containerData.containerVariant
        PrefManager.wineVersion = containerData.wineVersion
        // Persist fexcore defaults for future containers
        PrefManager.fexcoreVersion = containerData.fexcoreVersion
        PrefManager.fexcoreTSOMode = containerData.fexcoreTSOMode
        PrefManager.fexcoreX87Mode = containerData.fexcoreX87Mode
        PrefManager.fexcoreMultiBlock = containerData.fexcoreMultiBlock
        PrefManager.fexcorePreset = containerData.fexcorePreset
		// Persist renderer and controller defaults
		PrefManager.renderer = containerData.renderer
        PrefManager.useSteamInput = containerData.useSteamInput
        PrefManager.xinputEnabled = containerData.enableXInput
		PrefManager.dinputEnabled = containerData.enableDInput
		PrefManager.dinputMapperType = containerData.dinputMapperType.toInt()
        PrefManager.forceDlc = containerData.forceDlc
        PrefManager.localSavesOnly = containerData.localSavesOnly
        PrefManager.steamOfflineMode = containerData.steamOfflineMode
        PrefManager.loadMods = containerData.loadMods
        PrefManager.useLegacyDRM = containerData.useLegacyDRM
        PrefManager.unpackFiles = containerData.unpackFiles
        PrefManager.suspendPolicy = containerData.suspendPolicy
        PrefManager.fasterExternalLoading = containerData.fasterExternalLoading
        PrefManager.disableLibredirect = containerData.disableLibredirect
        PrefManager.portraitMode = containerData.portraitMode
        PrefManager.portraitBelowCutout = containerData.portraitBelowCutout
        PrefManager.sharpnessEffect = containerData.sharpnessEffect
        PrefManager.sharpnessLevel = containerData.sharpnessLevel
        PrefManager.sharpnessDenoise = containerData.sharpnessDenoise
        PrefManager.vibrationIntensity = containerData.vibrationIntensity
    }

    fun toContainerData(container: Container): ContainerData {
        val renderer: String
        val csmt: Boolean
        val videoPciDeviceID: Int
        val offScreenRenderingMode: String
        val strictShaderMath: Boolean
        val videoMemorySize: String
        val mouseWarpOverride: String

        val userRegFile = File(container.rootDir, ".wine/user.reg")
        WineRegistryEditor(userRegFile).use { registryEditor ->
            renderer =
                registryEditor.getStringValue("Software\\Wine\\Direct3D", "renderer", PrefManager.renderer)
            csmt =
                registryEditor.getDwordValue("Software\\Wine\\Direct3D", "csmt", if (PrefManager.csmt) 3 else 0) != 0

            videoPciDeviceID =
                registryEditor.getDwordValue("Software\\Wine\\Direct3D", "VideoPciDeviceID", PrefManager.videoPciDeviceID)

            offScreenRenderingMode =
                registryEditor.getStringValue("Software\\Wine\\Direct3D", "OffScreenRenderingMode", PrefManager.offScreenRenderingMode)

            val strictShader = if (PrefManager.strictShaderMath) 1 else 0
            strictShaderMath =
                registryEditor.getDwordValue("Software\\Wine\\Direct3D", "strict_shader_math", strictShader) != 0

            videoMemorySize =
                registryEditor.getStringValue("Software\\Wine\\Direct3D", "VideoMemorySize", PrefManager.videoMemorySize)

            mouseWarpOverride =
                registryEditor.getStringValue("Software\\Wine\\DirectInput", "MouseWarpOverride", PrefManager.mouseWarpOverride)
        }

        // Read controller API settings from container
        val apiOrdinal = container.getInputType()
        val enableX = apiOrdinal == PreferredInputApi.XINPUT.ordinal || apiOrdinal == PreferredInputApi.BOTH.ordinal
        val enableD = apiOrdinal == PreferredInputApi.DINPUT.ordinal || apiOrdinal == PreferredInputApi.BOTH.ordinal
        val mapperType = container.getDinputMapperType()
        val useSteamInput = container.getExtra("useSteamInput", "false").toBoolean()
        // Read disable-mouse flag from container
        val disableMouse = container.isDisableMouseInput()
        // Read touchscreen-mode flag from container
        val touchscreenMode = container.isTouchscreenMode()
        // Read shooter-mode flag from container
        val shooterMode = container.isShooterMode()
        // Read gesture configuration JSON
        val gestureConfig = container.getGestureConfig()
        // Read shooter mode configuration JSON
        val shooterConfig = container.getShooterConfig()
        val externalDisplayMode = container.getExternalDisplayMode()
        val externalDisplaySwap = container.isExternalDisplaySwap()

        return ContainerData(
            name = container.name,
            screenSize = container.screenSize,
            envVars = container.envVars,
            graphicsDriver = container.graphicsDriver,
            graphicsDriverVersion = container.graphicsDriverVersion,
            graphicsDriverConfig = container.graphicsDriverConfig,
            rendererPresentMode = container.rendererPresentMode,
            displayRenderer = container.displayRenderer,
            displayServer = container.displayServer,
            sfCompatMode = container.sfCompatMode,
            dxwrapper = container.dxWrapper,
            dxwrapperConfig = container.dxWrapperConfig,
            audioDriver = container.audioDriver,
            pulseaudioLowLatency = container.getPulseaudioLowLatency(),
            gnaudioLowLatency = container.getGnaudioLowLatency(),
            micEnabled = container.getMicEnabled(),
            wincomponents = container.winComponents,
            drives = container.drives,
            execArgs = container.execArgs,
            executablePath = container.executablePath,
            showFPS = false,
            launchRealSteam = container.isLaunchRealSteamSetting,
            enableAnticheat = container.isEnableAnticheat,
            anticheatUserSet = container.isAnticheatUserSet,
            allowSteamUpdates = container.isAllowSteamUpdates,
            cpuList = container.cpuList,
            cpuListWoW64 = container.cpuListWoW64,
            wow64Mode = container.isWoW64Mode,
            startupSelection = container.startupSelection,
            desktopTheme = container.desktopTheme,
            containerVariant = container.containerVariant,
            wineVersion = container.wineVersion,
            fexcoreVersion = container.fexCoreVersion,
            fexcorePreset = container.getFEXCorePreset(),
            fexcoreX87Precision = container.getFEXCoreX87Precision(),
            language = container.language,
            sdlControllerAPI = container.isSdlControllerAPI,
            fasterExternalLoading = container.isFasterExternalLoading,
            disableLibredirect = container.isDisableLibredirect,
            useSteamInput = useSteamInput,
            forceDlc = container.isForceDlc,
            localSavesOnly = container.isLocalSavesOnly,
            steamOfflineMode = container.isSteamOfflineMode(),
            loadMods = container.isLoadMods(),
            useLegacyDRM = container.isUseLegacyDRM(),
            unpackFiles = container.isUnpackFiles(),
            suspendPolicy = container.suspendPolicy,
            portraitMode = container.isPortraitMode,
            portraitBelowCutout = container.isPortraitBelowCutout,
            enableXInput = enableX,
            enableDInput = enableD,
            dinputMapperType = mapperType,
            disableMouseInput = disableMouse,
            touchscreenMode = touchscreenMode,
            shooterMode = shooterMode,
            gestureConfig = gestureConfig,
            shooterConfig = shooterConfig,
            externalDisplayMode = externalDisplayMode,
            externalDisplaySwap = externalDisplaySwap,
            csmt = csmt,
            videoPciDeviceID = videoPciDeviceID,
            offScreenRenderingMode = offScreenRenderingMode,
            strictShaderMath = strictShaderMath,
            useDRI3 = container.isUseDRI3(),
            hdrEnabled = container.isHdrEnabled(),
            gamescopeOutputResolution = container.getExtra(
                GamescopeSettings.EXTRA_OUTPUT_RESOLUTION,
                GamescopeSettings.OUTPUT_RESOLUTION_DEFAULT,
            ),
            gamescopeGuestGl = container.getExtra(
                GamescopeSettings.EXTRA_GUEST_GL,
                GamescopeSettings.GUEST_GL_DEFAULT,
            ),
            gamescopeForceGrabCursor = container.getExtra(GamescopeSettings.EXTRA_FORCE_GRAB_CURSOR, "0") == "1",
            gamescopeCompositeCursor = container.getExtra(GamescopeSettings.EXTRA_COMPOSITE_CURSOR, "0") == "1",
            neuralscaleBackend = container.getExtra(
                NeuralscaleSettings.EXTRA_BACKEND,
                NeuralscaleSettings.BACKEND_DEFAULT,
            ),
            neuralscaleSharpness = container.getExtra(
                NeuralscaleSettings.EXTRA_SHARPNESS,
                NeuralscaleSettings.SHARPNESS_DEFAULT.toString(),
            ).toIntOrNull() ?: NeuralscaleSettings.SHARPNESS_DEFAULT,
            neuralscaleSpoof = container.getExtra(
                NeuralscaleSettings.EXTRA_SPOOF,
                NeuralscaleSettings.SPOOF_DEFAULT,
            ),
            neuralscalePower = container.getExtra(
                NeuralscaleSettings.EXTRA_POWER,
                NeuralscaleSettings.POWER_DEFAULT,
            ),
            neuralscaleUltraPerf = container.getExtra(
                NeuralscaleSettings.EXTRA_ULTRAPERF,
                "0",
            ) == "1",
            neuralscaleGameApis = NeuralscaleSettings.gameApisCsv(container),
            videoMemorySize = videoMemorySize,
            mouseWarpOverride = mouseWarpOverride,
            sharpnessEffect = container.getExtra("sharpnessEffect", "None"),
            sharpnessLevel = container.getExtra("sharpnessLevel", "100").toIntOrNull() ?: 100,
            sharpnessDenoise = container.getExtra("sharpnessDenoise", "100").toIntOrNull() ?: 100,
            vkbasaltEffects = container.getExtra(VkBasaltEffects.EXTRA, ""),
            vibrationIntensity = (container.getExtra("vibrationIntensity", "100").toIntOrNull() ?: 100).coerceIn(0, 100),
            // LSFG Vulkan frame generation
            lsfgEnabled = container.getExtra(LsfgVkManager.EXTRA_ARMED, "false").toBoolean(),
        )
    }

    fun applyToContainer(context: Context, appId: String, containerData: ContainerData) {
        val container = getContainer(context, appId)
        applyToContainer(context, container, containerData)
    }

    /**
     * Applies best config map to containerData, handling all possible fields.
     * Used when applyKnownConfig=true returns all validated fields.
     */
    fun applyBestConfigMapToContainerData(containerData: ContainerData, bestConfigMap: Map<String, Any?>): ContainerData {
        var updatedData = containerData
        bestConfigMap.forEach { (key, value) ->
            updatedData = when (key) {
                "executablePath" -> value?.let { updatedData.copy(executablePath = it as? String ?: updatedData.executablePath) }
                    ?: updatedData
                "graphicsDriver" -> value?.let { updatedData.copy(graphicsDriver = it as? String ?: updatedData.graphicsDriver) }
                    ?: updatedData
                "graphicsDriverVersion" -> value?.let {
                    updatedData.copy(
                        graphicsDriverVersion =
                            it as? String ?: updatedData.graphicsDriverVersion,
                    )
                }
                    ?: updatedData
                "graphicsDriverConfig" -> value?.let {
                    updatedData.copy(
                        graphicsDriverConfig =
                            it as? String ?: updatedData.graphicsDriverConfig,
                    )
                }
                    ?: updatedData
                "dxwrapper" -> value?.let { updatedData.copy(dxwrapper = it as? String ?: updatedData.dxwrapper) } ?: updatedData
                "dxwrapperConfig" -> value?.let { updatedData.copy(dxwrapperConfig = it as? String ?: updatedData.dxwrapperConfig) }
                    ?: updatedData
                "execArgs" -> value?.let { updatedData.copy(execArgs = it as? String ?: updatedData.execArgs) } ?: updatedData
                "startupSelection" -> value?.let {
                    updatedData.copy(
                        startupSelection =
                            (it as? Int)?.toByte() ?: updatedData.startupSelection,
                    )
                }
                    ?: updatedData
                "containerVariant" -> value?.let { updatedData.copy(containerVariant = it as? String ?: updatedData.containerVariant) }
                    ?: updatedData
                "wineVersion" -> value?.let { updatedData.copy(wineVersion = it as? String ?: updatedData.wineVersion) } ?: updatedData
                "fexcoreVersion" -> value?.let { updatedData.copy(fexcoreVersion = it as? String ?: updatedData.fexcoreVersion) }
                    ?: updatedData
                "fexcoreTSOMode" -> value?.let { updatedData.copy(fexcoreTSOMode = it as? String ?: updatedData.fexcoreTSOMode) }
                    ?: updatedData
                "fexcoreX87Mode" -> value?.let { updatedData.copy(fexcoreX87Mode = it as? String ?: updatedData.fexcoreX87Mode) }
                    ?: updatedData
                "fexcoreMultiBlock" -> value?.let { updatedData.copy(fexcoreMultiBlock = it as? String ?: updatedData.fexcoreMultiBlock) }
                    ?: updatedData
                "fexcorePreset" -> value?.let { updatedData.copy(fexcorePreset = it as? String ?: updatedData.fexcorePreset) }
                    ?: updatedData
                "vkbasaltEffects" -> value?.let { updatedData.copy(vkbasaltEffects = it as? String ?: updatedData.vkbasaltEffects) }
                    ?: updatedData
                "fexcoreX87Precision" -> value?.let { updatedData.copy(fexcoreX87Precision = it as? String ?: updatedData.fexcoreX87Precision) }
                    ?: updatedData
                "useLegacyDRM" -> value?.let { updatedData.copy(useLegacyDRM = it as? Boolean ?: updatedData.useLegacyDRM) } ?: updatedData
                "steamOfflineMode" -> value?.let { updatedData.copy(steamOfflineMode = it as? Boolean ?: updatedData.steamOfflineMode) } ?: updatedData
                "loadMods" -> value?.let { updatedData.copy(loadMods = it as? Boolean ?: updatedData.loadMods) } ?: updatedData
                "unpackFiles" -> value?.let { updatedData.copy(unpackFiles = it as? Boolean ?: updatedData.unpackFiles) } ?: updatedData
                "suspendPolicy" -> value?.let { updatedData.copy(suspendPolicy = it as? String ?: updatedData.suspendPolicy) } ?: updatedData
                "envVars" -> value?.let { updatedData.copy(envVars = it as? String ?: updatedData.envVars) } ?: updatedData
                "cpuList" -> value?.let { updatedData.copy(cpuList = it as? String ?: updatedData.cpuList) } ?: updatedData
                "cpuListWoW64" -> value?.let { updatedData.copy(cpuListWoW64 = it as? String ?: updatedData.cpuListWoW64) } ?: updatedData
                "audioDriver" -> value?.let { updatedData.copy(audioDriver = it as? String ?: updatedData.audioDriver) } ?: updatedData
                "inputType" -> value?.let {
                    val api = (it as? Int)?.let { ordinal -> PreferredInputApi.values().getOrNull(ordinal) }
                    when (api) {
                        PreferredInputApi.AUTO -> updatedData.copy(enableXInput = false, enableDInput = false)
                        PreferredInputApi.DINPUT -> updatedData.copy(enableXInput = false, enableDInput = true)
                        PreferredInputApi.XINPUT -> updatedData.copy(enableXInput = true, enableDInput = false)
                        PreferredInputApi.BOTH -> updatedData.copy(enableXInput = true, enableDInput = true)
                        null -> updatedData
                    }
                } ?: updatedData
                "wincomponents" -> value?.let { updatedData.copy(wincomponents = it as? String ?: updatedData.wincomponents) } ?: updatedData
                "videoMemorySize" -> value?.let { updatedData.copy(videoMemorySize = it as? String ?: updatedData.videoMemorySize) } ?: updatedData
                // a known config only offers the x86-64 switch; the user's own choice stays
                "enableAnticheat" -> (value as? Boolean)
                    ?.takeUnless { updatedData.anticheatUserSet }
                    ?.let { updatedData.copy(enableAnticheat = it) }
                    ?: updatedData
                "launchRealSteam" -> value?.let { updatedData.copy(launchRealSteam = it as? Boolean ?: updatedData.launchRealSteam) } ?: updatedData
                else -> updatedData
            }
        }
        return updatedData
    }

    fun applyToContainer(context: Context, container: Container, containerData: ContainerData) {
        applyToContainer(context, container, containerData, saveToDisk = true)
    }

    fun applyToContainer(context: Context, container: Container, containerData: ContainerData, saveToDisk: Boolean) {
        Timber.d("Applying containerData to container. execArgs: '${containerData.execArgs}', saveToDisk: $saveToDisk")
        // Detect language change before mutating container
        val previousLanguage: String = try {
            container.language
        } catch (e: Exception) {
            container.getExtra("language", "english")
        }
        val previousForceDlc: Boolean = container.isForceDlc
        val previousSteamOfflineMode: Boolean = container.isSteamOfflineMode()

        val previousUnpackFiles: Boolean = container.isUnpackFiles
        val previousLaunchRealSteam: Boolean = container.isLaunchRealSteamSetting
        val previousAnticheat: Boolean = container.isAnticheatEnabled
        val userRegFile = File(container.rootDir, ".wine/user.reg")
        WineRegistryEditor(userRegFile).use { registryEditor ->
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "renderer", containerData.renderer)
            registryEditor.setDwordValue("Software\\Wine\\Direct3D", "csmt", if (containerData.csmt) 3 else 0)
            registryEditor.setDwordValue("Software\\Wine\\Direct3D", "VideoPciDeviceID", containerData.videoPciDeviceID)
            registryEditor.setDwordValue(
                "Software\\Wine\\Direct3D",
                "VideoPciVendorID",
                getGPUCards(context)[containerData.videoPciDeviceID]?.vendorId ?: 0x10de, // NVIDIA, as the default GTX 480
            )
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "OffScreenRenderingMode", containerData.offScreenRenderingMode)
            registryEditor.setDwordValue("Software\\Wine\\Direct3D", "strict_shader_math", if (containerData.strictShaderMath) 1 else 0)
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "VideoMemorySize", containerData.videoMemorySize)
            registryEditor.setStringValue("Software\\Wine\\DirectInput", "MouseWarpOverride", containerData.mouseWarpOverride)
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "shader_backend", "glsl")
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "UseGLSL", "enabled")
        }

        container.name = containerData.name
        container.screenSize = containerData.screenSize
        container.envVars = containerData.envVars
        container.graphicsDriver = containerData.graphicsDriver
        // Save driver config through to container
        container.graphicsDriverConfig = containerData.graphicsDriverConfig
        container.rendererPresentMode = containerData.rendererPresentMode
        container.displayRenderer = containerData.displayRenderer
        container.displayServer = containerData.displayServer
        container.sfCompatMode = containerData.sfCompatMode
        container.dxWrapper = containerData.dxwrapper
        container.dxWrapperConfig = containerData.dxwrapperConfig
        container.audioDriver = containerData.audioDriver
        container.setPulseaudioLowLatency(containerData.pulseaudioLowLatency)
        container.setGnaudioLowLatency(containerData.gnaudioLowLatency)
        container.setMicEnabled(containerData.micEnabled)
        container.winComponents = containerData.wincomponents
        container.drives = containerData.drives
        container.execArgs = containerData.execArgs
        if (container.executablePath != containerData.executablePath && container.executablePath != "") {
            container.setNeedsUnpacking(true)
        }
        container.executablePath = containerData.executablePath
        container.isShowFPS = false
        container.isLaunchRealSteam = containerData.launchRealSteam
        container.isEnableAnticheat = containerData.enableAnticheat
        container.isAnticheatUserSet = containerData.anticheatUserSet
        if (previousLaunchRealSteam != containerData.launchRealSteam ||
            previousAnticheat != container.isAnticheatEnabled) {
            container.setNeedsUnpacking(true)
        }
        container.isAllowSteamUpdates = containerData.allowSteamUpdates
        container.cpuList = containerData.cpuList
        container.cpuListWoW64 = containerData.cpuListWoW64
        container.isWoW64Mode = containerData.wow64Mode
        container.startupSelection = containerData.startupSelection
        container.isSdlControllerAPI = containerData.sdlControllerAPI
        container.isFasterExternalLoading = containerData.fasterExternalLoading
        container.isDisableLibredirect = containerData.disableLibredirect
        container.putExtra("useSteamInput", containerData.useSteamInput)
        container.desktopTheme = containerData.desktopTheme
        container.graphicsDriverVersion = containerData.graphicsDriverVersion
        container.containerVariant = containerData.containerVariant
        container.wineVersion = containerData.wineVersion
        container.fexCoreVersion = containerData.fexcoreVersion
        container.setFEXCorePreset(containerData.fexcorePreset)
        container.setFEXCoreX87Precision(containerData.fexcoreX87Precision)
        container.setDisableMouseInput(containerData.disableMouseInput)
        container.setTouchscreenMode(containerData.touchscreenMode)
        container.setShooterMode(containerData.shooterMode)
        container.setGestureConfig(containerData.gestureConfig)
        container.setShooterConfig(containerData.shooterConfig)
        container.setExternalDisplayMode(containerData.externalDisplayMode)
        container.setExternalDisplaySwap(containerData.externalDisplaySwap)
        container.setForceDlc(containerData.forceDlc)
        container.setLocalSavesOnly(containerData.localSavesOnly)
        container.setSteamOfflineMode(containerData.steamOfflineMode)
        container.setLoadMods(containerData.loadMods)
        container.setUseLegacyDRM(containerData.useLegacyDRM)
        container.setUnpackFiles(containerData.unpackFiles)
        container.setSuspendPolicy(containerData.suspendPolicy)
        container.setPortraitMode(containerData.portraitMode)
        container.setPortraitBelowCutout(containerData.portraitBelowCutout)
        if (previousUnpackFiles != containerData.unpackFiles && containerData.unpackFiles) {
            container.setNeedsUnpacking(true)
        }
        container.putExtra("sharpnessEffect", containerData.sharpnessEffect)
        container.putExtra(GamescopeSettings.EXTRA_OUTPUT_RESOLUTION, containerData.gamescopeOutputResolution)
        container.putExtra(GamescopeSettings.EXTRA_GUEST_GL, containerData.gamescopeGuestGl)
        container.putExtra(GamescopeSettings.EXTRA_FORCE_GRAB_CURSOR, if (containerData.gamescopeForceGrabCursor) "1" else "0")
        container.putExtra(GamescopeSettings.EXTRA_COMPOSITE_CURSOR, if (containerData.gamescopeCompositeCursor) "1" else "0")
        container.putExtra(NeuralscaleSettings.EXTRA_BACKEND, containerData.neuralscaleBackend)
        container.putExtra(NeuralscaleSettings.EXTRA_SHARPNESS, containerData.neuralscaleSharpness.toString())
        container.putExtra(NeuralscaleSettings.EXTRA_SPOOF, containerData.neuralscaleSpoof)
        container.putExtra(NeuralscaleSettings.EXTRA_POWER, containerData.neuralscalePower)
        container.putExtra(NeuralscaleSettings.EXTRA_ULTRAPERF, if (containerData.neuralscaleUltraPerf) "1" else "0")
        container.putExtra("sharpnessLevel", containerData.sharpnessLevel.toString())
        container.putExtra("sharpnessDenoise", containerData.sharpnessDenoise.toString())
        container.putExtra(VkBasaltEffects.EXTRA, containerData.vkbasaltEffects)
        container.putExtra("vibrationIntensity", containerData.vibrationIntensity.coerceIn(0, 100).toString())
        // LSFG Vulkan frame generation
        container.putExtra(LsfgVkManager.EXTRA_ARMED, containerData.lsfgEnabled.toString())
        try {
            container.language = containerData.language
        } catch (e: Exception) {
            container.putExtra("language", containerData.language)
        }
        // Set container LC_ALL according to selected language
        val lcAll = mapLanguageToLocale(containerData.language)
        container.setLC_ALL(lcAll)
        // If language changed, remove the STEAM_DLL_REPLACED marker so settings regenerate
        if (previousLanguage.lowercase() != containerData.language.lowercase()) {
            val steamAppId = extractGameIdFromContainerId(container.id)
            val appDirPath = SteamService.getAppDirPath(steamAppId)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_DLL_REPLACED)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_COLDCLIENT_USED)
            Timber.i("Language changed from '$previousLanguage' to '${containerData.language}'. Cleared STEAM_DLL_REPLACED marker for container ${container.id}.")
        }
        if (previousForceDlc != containerData.forceDlc) {
            val steamAppId = extractGameIdFromContainerId(container.id)
            val appDirPath = SteamService.getAppDirPath(steamAppId)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_DLL_REPLACED)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_COLDCLIENT_USED)
            Timber.i("forceDlc changed from '$previousForceDlc' to '${containerData.forceDlc}'. Cleared STEAM_DLL_REPLACED marker for container ${container.id}.")
        }
        if (previousSteamOfflineMode != containerData.steamOfflineMode) {
            val steamAppId = extractGameIdFromContainerId(container.id)
            val appDirPath = SteamService.getAppDirPath(steamAppId)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_DLL_REPLACED)
            MarkerUtils.removeMarker(appDirPath, Marker.STEAM_COLDCLIENT_USED)
            Timber.i("steamOfflineMode changed from '$previousSteamOfflineMode' to '${containerData.steamOfflineMode}'. Cleared STEAM_DLL_REPLACED marker for container ${container.id}.")
        }

        // Apply controller settings to container
        val api = when {
            containerData.enableXInput && containerData.enableDInput -> PreferredInputApi.BOTH
            containerData.enableXInput -> PreferredInputApi.XINPUT
            containerData.enableDInput -> PreferredInputApi.DINPUT
            else -> PreferredInputApi.AUTO
        }
        container.setInputType(api.ordinal)
        container.setDinputMapperType(containerData.dinputMapperType)
        container.setUseDRI3(containerData.useDRI3)
        container.setHdrEnabled(containerData.hdrEnabled)
        Timber.d("Container set: preferredInputApi=%s, dinputMapperType=0x%02x", api, containerData.dinputMapperType)

        if (saveToDisk) {
            container.saveData()
        }
        Timber.d("Set container.execArgs to '${containerData.execArgs}'")
    }

    private fun mapLanguageToLocale(language: String): String {
        return when (language.lowercase()) {
            "arabic" -> "ar_SA.utf8"
            "bulgarian" -> "bg_BG.utf8"
            "schinese" -> "zh_CN.utf8"
            "tchinese" -> "zh_TW.utf8"
            "czech" -> "cs_CZ.utf8"
            "danish" -> "da_DK.utf8"
            "dutch" -> "nl_NL.utf8"
            "english" -> "en_US.utf8"
            "finnish" -> "fi_FI.utf8"
            "french" -> "fr_FR.utf8"
            "german" -> "de_DE.utf8"
            "greek" -> "el_GR.utf8"
            "hungarian" -> "hu_HU.utf8"
            "italian" -> "it_IT.utf8"
            "japanese" -> "ja_JP.utf8"
            "koreana" -> "ko_KR.utf8"
            "norwegian" -> "nb_NO.utf8"
            "polish" -> "pl_PL.utf8"
            "portuguese" -> "pt_PT.utf8"
            "brazilian" -> "pt_BR.utf8"
            "romanian" -> "ro_RO.utf8"
            "russian" -> "ru_RU.utf8"
            "spanish" -> "es_ES.utf8"
            "latam" -> "es_MX.utf8"
            "swedish" -> "sv_SE.utf8"
            "thai" -> "th_TH.utf8"
            "turkish" -> "tr_TR.utf8"
            "ukrainian" -> "uk_UA.utf8"
            "vietnamese" -> "vi_VN.utf8"
            else -> "en_US.utf8"
        }
    }

    fun getContainerId(appId: String): String {
        return appId
    }

    fun hasContainer(context: Context, appId: String): Boolean {
        val containerManager = ContainerManager(context)
        return containerManager.hasContainer(appId)
    }

    fun getContainer(context: Context, appId: String): Container {
        val containerManager = ContainerManager(context)
        return if (containerManager.hasContainer(appId)) {
            containerManager.getContainerById(appId)
        } else {
            throw Exception("Container does not exist for game $appId")
        }
    }

    /** Thrown when the on-disk container could not be created; the message names the cause. */
    class ContainerCreationException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

    // Serialises container creation: two callers racing for the same id made the loser's
    // mkdirs() fail, after which it deleted the winner's fresh directory or threw.
    private val containerCreateLock = Any()

    private fun createOrReuseContainer(
        context: Context,
        appId: String,
        customConfig: ContainerData? = null,
    ): Container = synchronized(containerCreateLock) {
        // Re-read the home directory under the lock: another caller may have created it meanwhile.
        val containerManager = ContainerManager(context)
        if (containerManager.hasContainer(appId)) {
            containerManager.getContainerById(appId)
        } else {
            createNewContainer(context, appId, appId, containerManager, customConfig)
        }
    }

    /** Compares version names by their numbers ("11.0-3" > "11.0-2" > "9.0"). */
    internal fun compareVersionParts(a: String, b: String): Int {
        val pa = Regex("\\d+").findAll(a.takeWhile { !it.isLetter() }).map { it.value.toLong() }.toList()
        val pb = Regex("\\d+").findAll(b.takeWhile { !it.isLetter() }).map { it.value.toLong() }.toList()
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = (pa.getOrNull(i) ?: -1L).compareTo(pb.getOrNull(i) ?: -1L)
            if (c != 0) return c
        }
        return 0
    }

    /** Whether [version]'s Proton/Wine build is on disk (its bin folder exists). */
    private fun isWineInstalled(context: Context, cm: com.winlator.contents.ContentsManager, version: String): Boolean {
        val path = runCatching { com.winlator.core.WineInfo.fromIdentifier(context, cm, version).path }.getOrNull()
        return !path.isNullOrEmpty() && File(path, "bin").isDirectory
    }

    /**
     * The Proton a new container should get. New containers are built from the default build's files, so
     * creation fails when that build isn't installed (deleted, or never downloaded). Install it from the
     * component list first; if that isn't possible, fall back to the newest installed arm64ec Proton.
     * Null keeps the default (nothing better is available).
     */
    internal fun creatableWineVersion(context: Context): String? {
        val wanted = DefaultVersion.WINE_VERSION
        val cm = com.winlator.contents.ContentsManager(context)
        cm.syncContents()
        if (isWineInstalled(context, cm, wanted)) return wanted
        try {
            val manifest = kotlinx.coroutines.runBlocking { ManifestRepository.loadManifest(context) }
            val entry = (manifest.items[ManifestContentTypes.PROTON].orEmpty() + manifest.items[ManifestContentTypes.WINE].orEmpty())
                .firstOrNull { it.id.equals(wanted, ignoreCase = true) }
            if (entry != null) {
                Timber.i("Default Proton %s is not installed; installing it before creating the container", wanted)
                val type = if (manifest.items[ManifestContentTypes.WINE].orEmpty().contains(entry)) {
                    com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_WINE
                } else {
                    com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_PROTON
                }
                val result = kotlinx.coroutines.runBlocking { ManifestInstaller.installManifestEntry(context, entry, false, type) }
                if (!result.success) Timber.w("Installing %s failed: %s", wanted, result.message)
                cm.syncContents()
                if (isWineInstalled(context, cm, wanted)) return wanted
            }
        } catch (e: Exception) {
            Timber.w(e, "Could not install the default Proton %s", wanted)
        }
        val fallback = listOf(
            com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_PROTON,
            com.winlator.contents.ContentProfile.ContentType.CONTENT_TYPE_WINE,
        ).flatMap { cm.getProfiles(it).orEmpty() }
            .filter { it.verName.contains("arm64ec", ignoreCase = true) }
            .map { com.winlator.contents.ContentsManager.getEntryName(it).lowercase() to it }
            .filter { (id, _) -> isWineInstalled(context, cm, id) }
            .maxWithOrNull { a, b -> compareVersionParts(a.second.verName, b.second.verName).takeIf { it != 0 } ?: a.second.verCode.compareTo(b.second.verCode) }
            ?.first
        if (fallback != null) Timber.w("Default Proton %s unavailable; creating the container with %s", wanted, fallback)
        else Timber.e("Default Proton %s unavailable and no other arm64ec Proton is installed", wanted)
        return fallback
    }

    private fun createNewContainer(
        context: Context,
        appId: String,
        containerId: String,
        containerManager: ContainerManager,
        customConfig: ContainerData? = null,
    ): Container {
         // Determine game source
        val gameSource = extractGameSourceFromContainerId(appId)

        // Set up container drives to include app
        val defaultDrives = PrefManager.drives
        val drives = when (gameSource) {
            GameSource.STEAM -> {
                // For Steam games, set up the app directory path
                val gameId = extractGameIdFromContainerId(appId)
                val appDirPath = SteamService.getAppDirPath(gameId)
                val drive: Char = Container.getNextAvailableDriveLetter(defaultDrives)
                "$defaultDrives$drive:$appDirPath"
            }

            GameSource.CUSTOM_GAME -> {
                // For Custom Games, find the game folder and map it to A: drive
                val gameFolderPath = CustomGameScanner.getFolderPathFromAppId(appId)
                if (gameFolderPath != null) {
                    // Check if A: is already in defaultDrives, if not use it, otherwise use next available
                    val drive: Char = if (defaultDrives.contains("A:")) {
                        Container.getNextAvailableDriveLetter(defaultDrives)
                    } else {
                        'A'
                    }
                    "$defaultDrives$drive:$gameFolderPath"
                } else {
                    Timber.w("Could not find folder path for Custom Game: $appId")
                    defaultDrives
                }
            }



        }
        Timber.d("Prepared container drives: $drives")

        // Prepare container data with default DX wrapper to start
        val initialDxWrapper = if (customConfig?.dxwrapper != null) {
            customConfig.dxwrapper
        } else {
            PrefManager.dxWrapper // Use default until we get the real version
        }

        // Set up data for container creation
        val data = JSONObject()
        data.put("name", "container_$containerId")
        creatableWineVersion(context)?.let { data.put("wineVersion", it) }

        // Create the actual container
        val rootDir = ImageFs.find(context).getRootDir()
        val containerDir = File(File(rootDir, "home"), ImageFs.USER + "-" + containerId)
        val create: () -> Container? = {
            try {
                containerManager.createContainerFuture(containerId, data).get()
            } catch (e: ExecutionException) {
                val cause = e.cause ?: e
                throw ContainerCreationException("Container creation failed for $containerId: $cause", cause)
            }
        }
        var container = create()
        // If container creation failed, it might be because directory already exists but is corrupted
        // Try to clean it up and retry once
        if (container == null) {
            Timber.w("Container creation failed for $containerId, checking for corrupted directory...")
            if (containerDir.exists() && !containerManager.hasContainer(containerId)) {
                Timber.w("Found orphaned/corrupted container directory, deleting and retrying: $containerId")
                try {
                    FileUtils.delete(containerDir)
                    // Retry container creation after cleanup
                    container = create()
                } catch (e: ContainerCreationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to clean up corrupted container directory: $containerId")
                }
            }

            // If still null after retry, throw exception
            if (container == null) {
                val freeMb = rootDir.usableSpace / (1024 * 1024)
                Timber.e("Failed to create container for $containerId after cleanup attempt (free space $freeMb MB)")
                throw ContainerCreationException(
                    "Failed to create container $containerId: directory ${containerDir.absolutePath} " +
                        "exists=${containerDir.exists()}, writable root=${rootDir.canWrite()}, free space $freeMb MB",
                )
            }
        }

        // For Custom Games, pre-populate executablePath if there's exactly one valid .exe
        if (gameSource == GameSource.CUSTOM_GAME) {
            try {
                val gameFolderPath = CustomGameScanner.getFolderPathFromAppId(appId)
                if (!gameFolderPath.isNullOrEmpty() && container.executablePath.isEmpty()) {
                    val auto = CustomGameScanner.findUniqueExeRelativeToFolder(gameFolderPath)
                    if (auto != null) {
                        Timber.i("Auto-selected Custom Game exe during container creation: $auto")
                        container.executablePath = auto
                        container.saveData()
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to auto-select exe during Custom Game creation for $appId")
            }
        }

        // Initialize container with default/custom config or best config
        var containerData = if (customConfig != null) {
            // Use custom config, but ensure drives are set if not specified
            if (customConfig.drives == Container.DEFAULT_DRIVES) {
                customConfig.copy(drives = drives)
            } else {
                customConfig
            }
        } else {
            // Use default config with drives
            ContainerData(
                screenSize = PrefManager.screenSize,
                envVars = PrefManager.envVars,
                cpuList = PrefManager.cpuList,
                cpuListWoW64 = PrefManager.cpuListWoW64,
                graphicsDriver = PrefManager.graphicsDriver,
                graphicsDriverVersion = PrefManager.graphicsDriverVersion,
                graphicsDriverConfig = PrefManager.graphicsDriverConfig,
                rendererPresentMode = PrefManager.rendererPresentMode,
                displayRenderer = PrefManager.displayRendererMode,
                displayServer = PrefManager.displayServer,
                sfCompatMode = PrefManager.sfCompatMode,
                dxwrapper = initialDxWrapper,
                dxwrapperConfig = PrefManager.dxWrapperConfig,
                audioDriver = PrefManager.audioDriver,
                pulseaudioLowLatency = PrefManager.pulseaudioLowLatency,
                gnaudioLowLatency = PrefManager.gnaudioLowLatency,
                micEnabled = PrefManager.micEnabled,
                wincomponents = PrefManager.winComponents,
                drives = drives,
                execArgs = PrefManager.execArgs,
                showFPS = false,
                launchRealSteam = PrefManager.launchRealSteam,
                wow64Mode = PrefManager.wow64Mode,
                startupSelection = PrefManager.startupSelection.toByte(),
                desktopTheme = WineThemeManager.DEFAULT_DESKTOP_THEME,
                language = PrefManager.containerLanguage,
                containerVariant = PrefManager.containerVariant,
                wineVersion = PrefManager.wineVersion,
                fexcoreVersion = PrefManager.fexcoreVersion,
                fexcoreTSOMode = PrefManager.fexcoreTSOMode,
                fexcoreX87Mode = PrefManager.fexcoreX87Mode,
                fexcoreMultiBlock = PrefManager.fexcoreMultiBlock,
                fexcorePreset = PrefManager.fexcorePreset,
                renderer = PrefManager.renderer,
                csmt = PrefManager.csmt,
                videoPciDeviceID = PrefManager.videoPciDeviceID,
                offScreenRenderingMode = PrefManager.offScreenRenderingMode,
                strictShaderMath = PrefManager.strictShaderMath,
                useDRI3 = PrefManager.useDRI3,
                hdrEnabled = PrefManager.hdrEnabled,
                gamescopeOutputResolution = PrefManager.gamescopeOutputResolution,
                gamescopeGuestGl = PrefManager.gamescopeGuestGl,
                gamescopeForceGrabCursor = PrefManager.gamescopeForceGrabCursor,
                neuralscaleBackend = PrefManager.neuralscaleBackend,
                neuralscaleSharpness = PrefManager.neuralscaleSharpness,
                neuralscaleSpoof = PrefManager.neuralscaleSpoof,
                neuralscalePower = PrefManager.neuralscalePower,
                neuralscaleUltraPerf = PrefManager.neuralscaleUltraPerf,
                videoMemorySize = PrefManager.videoMemorySize,
                mouseWarpOverride = PrefManager.mouseWarpOverride,
                enableXInput = PrefManager.xinputEnabled,
                enableDInput = PrefManager.dinputEnabled,
                dinputMapperType = PrefManager.dinputMapperType.toByte(),
                disableMouseInput = PrefManager.disableMouseInput,
                forceDlc = PrefManager.forceDlc,
                steamOfflineMode = PrefManager.steamOfflineMode,
                loadMods = PrefManager.loadMods,
                useLegacyDRM = PrefManager.useLegacyDRM,
                unpackFiles = PrefManager.unpackFiles,
                suspendPolicy = PrefManager.suspendPolicy,
                fasterExternalLoading = PrefManager.fasterExternalLoading,
                disableLibredirect = PrefManager.disableLibredirect,
                portraitMode = PrefManager.portraitMode,
                portraitBelowCutout = PrefManager.portraitBelowCutout,
                externalDisplayMode = PrefManager.externalDisplayInputMode,
                externalDisplaySwap = PrefManager.externalDisplaySwap,
                vibrationIntensity = PrefManager.vibrationIntensity,
            )
        }

        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true) && GPUInformation.isAdreno740(context)) {
            val ev = EnvVars(containerData.envVars)
            if (!ev.has("FD_DEV_FEATURES")) {
                ev.put("FD_DEV_FEATURES", "enable_tp_ubwc_flag_hint=1")
                containerData = containerData.copy(envVars = ev.toString())
            }
        }

        // If custom config is provided, just apply it and return
        if (customConfig?.dxwrapper != null) {
            applyToContainer(context, container, containerData)
            return container
        }

        // No custom config, so determine the DX wrapper synchronously (only for Steam games)
        // For Custom Games, use the default DX wrapper from preferences
        if (gameSource == GameSource.STEAM) {
            runBlocking {
                try {
                    Timber.i("Fetching DirectX version synchronously for app $appId")

                    val gameId = extractGameIdFromContainerId(appId)
                    // Create CompletableDeferred to wait for result
                    val deferred = kotlinx.coroutines.CompletableDeferred<Int>()

                    // Start the async fetch but wait for it to complete
                    SteamUtils.fetchDirect3DMajor(gameId) { dxVersion ->
                        deferred.complete(dxVersion)
                    }

                    // Wait for the result with a timeout
                    val dxVersion = try {
                        withTimeout(10000) { deferred.await() }
                    } catch (e: Exception) {
                        Timber.w(e, "Timeout waiting for DirectX version")
                        -1 // Default on timeout
                    }

                    // Set wrapper based on DirectX version
                    val newDxWrapper = when {
                        dxVersion == 12 -> "vkd3d"
                        dxVersion in 1..8 -> "wined3d"
                        else -> containerData.dxwrapper // Keep existing for DX10/11 or errors
                    }

                    // Update the wrapper if needed
                    if (newDxWrapper != containerData.dxwrapper) {
                        Timber.i("Setting DX wrapper for app $appId to $newDxWrapper (DirectX version: $dxVersion)")
                        containerData.dxwrapper = newDxWrapper
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Error determining DirectX version: ${e.message}")
                    // Continue with default wrapper on error
                }
            }
        }

        // Apply container data with the determined DX wrapper
        applyToContainer(context, container, containerData)
        return container
    }

    fun getOrCreateContainer(context: Context, appId: String): Container {
        val containerManager = ContainerManager(context)

        val container = if (containerManager.hasContainer(appId)) {
            containerManager.getContainerById(appId)
        } else {
            createOrReuseContainer(context, appId).also { created ->
                // Apply game-specific defaults now, not only at the first launch, so a new container's
                // settings screen already shows them. Launches apply them too (each fix is idempotent),
                // which covers a game that isn't installed yet when its container is created.
                try {
                    GameFixesRegistry.applyFor(context, appId, created)
                } catch (e: Exception) {
                    Timber.w(e, "Game fixes failed for new container $appId")
                }
            }
        }

        // Ensure Custom Games have the A: drive mapped to the game folder
        val gameSource = extractGameSourceFromContainerId(appId)
        val gameFolderPath: String? = when (gameSource) {
            GameSource.STEAM -> {
                val gameId = extractGameIdFromContainerId(appId)
                SteamService.getAppDirPath(gameId)
            }
            GameSource.CUSTOM_GAME -> {
                CustomGameScanner.getFolderPathFromAppId(appId)
            }

        }

        val resolvedGameFolderPath = if (gameSource == GameSource.CUSTOM_GAME) {
            CustomGameScanner.migrateToInternalStorage(gameFolderPath)
        } else {
            StorageUtils.resolveLegacyGameDir(gameFolderPath)
        }

        if (resolvedGameFolderPath != null) {
            // Check if A: drive is already mapped to the correct path
            var hasCorrectADrive = false
            for (drive in Container.drivesIterator(container.drives)) {
                if (drive[0] == "A" && drive[1] == resolvedGameFolderPath) {
                    hasCorrectADrive = true
                    break
                }
            }

            // If A: drive is not mapped correctly, update it
            if (!hasCorrectADrive) {
                val currentDrives = container.drives
                // Rebuild drives string, excluding existing A: drive and adding new one
                val drivesBuilder = StringBuilder()
                drivesBuilder.append("A:$resolvedGameFolderPath")

                // Add all other drives (excluding A:)
                for (drive in Container.drivesIterator(currentDrives)) {
                    if (drive[0] != "A") {
                        drivesBuilder.append("${drive[0]}:${drive[1]}")
                    }
                }

                val updatedDrives = drivesBuilder.toString()
                container.drives = updatedDrives
                container.saveData()
                Timber.d("Updated container drives to include A: drive mapping: $updatedDrives")
            }
        } else {
            Timber.w("Could not find gameFolderPath for game $appId, skipping drive mapping update")
        }
        return container
    }

    fun getOrCreateContainerWithOverride(context: Context, appId: String): Container {
        val containerManager = ContainerManager(context)

        return if (containerManager.hasContainer(appId)) {
            val container = containerManager.getContainerById(appId)

            // Apply temporary override if present (without saving to disk)
            if (IntentLaunchManager.hasTemporaryOverride(appId)) {
                val overrideConfig = IntentLaunchManager.getTemporaryOverride(appId)
                if (overrideConfig != null) {
                    // Backup original config before applying override (if not already backed up)
                    if (IntentLaunchManager.getOriginalConfig(appId) == null) {
                        val originalConfig = toContainerData(container)
                        IntentLaunchManager.setOriginalConfig(appId, originalConfig)
                    }

                    // Get the effective config (merge base with override)
                    val effectiveConfig = IntentLaunchManager.getEffectiveContainerConfig(context, appId)
                    if (effectiveConfig != null) {
                        applyToContainer(context, container, effectiveConfig, saveToDisk = false)
                        Timber.i("Applied temporary config override to existing container for app $appId (in-memory only)")
                    }
                }
            }

            container
        } else {
            // Create new container with override config if present
            val overrideConfig = if (IntentLaunchManager.hasTemporaryOverride(appId)) {
                IntentLaunchManager.getEffectiveContainerConfig(context, appId)
            } else {
                null
            }

            createOrReuseContainer(context, appId, overrideConfig)
        }
    }

    /**
     * Deletes the container associated with the given appId, if it exists.
     */
    fun deleteContainer(context: Context, appId: String) {
        Timber.i("[ContainerDeletion] Attempting to delete container for appId=$appId")
        val manager = ContainerManager(context)
        val hasContainer = manager.hasContainer(appId)
        Timber.i("[ContainerDeletion] hasContainer($appId) = $hasContainer")
        if (hasContainer) {
            // Remove the container directory asynchronously
            manager.removeContainerAsync(
                manager.getContainerById(appId),
            ) {
                runCatching { ControlProfileService.deleteWorkingProfilesForContainer(context, appId) }
                    .onFailure { Timber.w(it, "Unable to remove control profiles for container $appId") }
                Timber.i("[ContainerDeletion] Successfully deleted container for appId=$appId")
            }
        } else {
            Timber.w("[ContainerDeletion] No container found for appId=$appId — deletion aborted.")

            // Containers successfully parsed by ContainerManager (config file was readable)
            val loadedIds = manager.containers.map { it.id }
            Timber.w("[ContainerDeletion] Loaded containers (${loadedIds.size}): $loadedIds")

            // Raw filesystem scan — catches directories whose config file was empty/corrupt and
            // were silently skipped by ContainerManager. These are potential orphans.
            // Directory layout: <filesDir>/imagefs/home/xuser-<containerId>
            val homeDir = java.io.File(context.filesDir, "imagefs/home")
            val prefix = "${com.winlator.xenvironment.ImageFs.USER}-"
            val rawIds = homeDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith(prefix) }
                ?.map { it.name.removePrefix(prefix) }
                ?: emptyList()
            val unloadedIds = rawIds - loadedIds.toSet()
            Timber.w("[ContainerDeletion] Raw filesystem dirs (${rawIds.size}): $rawIds")
            if (unloadedIds.isNotEmpty()) {
                Timber.w("[ContainerDeletion] Dirs present on disk but NOT loaded by ContainerManager (corrupt/empty config): $unloadedIds")
            }
        }
    }

    /**
     * Extracts the game ID from a container ID string
     * Handles formats like:
     * - STEAM_123456 -> 123456
     * - CUSTOM_GAME_571969840 -> 571969840
     * - STEAM_123456(1) -> 123456
     */
    fun extractGameIdFromContainerId(containerId: String): Int {
        // Remove duplicate suffix like (1), (2) if present
        val idWithoutSuffix = if (containerId.contains("(")) {
            containerId.substringBefore("(")
        } else {
            containerId
        }

        // Split by underscores and find the last numeric part
        val parts = idWithoutSuffix.split("_")
        // The last part should be the numeric ID
        val lastPart = parts.lastOrNull() ?: throw IllegalArgumentException("Invalid container ID format: $containerId")

        return try {
            lastPart.toInt()
        } catch (e: NumberFormatException) {
            throw IllegalArgumentException("Could not extract game ID from container ID: $containerId", e)
        }
    }

    /**
     * Extracts the game source from a container ID string
     */
    fun extractGameSourceFromContainerId(containerId: String): GameSource {
        return when {
            containerId.startsWith("STEAM_") -> GameSource.STEAM
            containerId.startsWith("CUSTOM_GAME_") -> GameSource.CUSTOM_GAME
            // Add other platforms here..
            else -> GameSource.STEAM // default fallback
        }
    }

    fun isLocalSavesOnly(context: Context, appId: String): Boolean {
        if (!hasContainer(context, appId)) return false
        val container = getContainer(context, appId)
        return container.isLocalSavesOnly
    }

    /**
     * Resolves the display name for a game from its container ID,
     * looking up the appropriate store service.
     */
    fun resolveGameName(containerId: String): String {
        val gameSource = extractGameSourceFromContainerId(containerId)
        val gameId = extractGameIdFromContainerId(containerId)
        return when (gameSource) {
            GameSource.STEAM -> SteamService.getAppInfoOf(gameId)?.name
            GameSource.CUSTOM_GAME -> {
                val customAppId = "${GameSource.CUSTOM_GAME.name}_$gameId"
                CustomGameScanner.getFolderPathFromAppId(customAppId)
                    ?.let { File(it).name }
            }
        } ?: "Unknown"
    }

    /**
     * Gets the file system path for the container's A: drive
     */
    fun getADrivePath(drives: String): String? {
        // Use the existing Container.drivesIterator logic
        for (drive in Container.drivesIterator(drives)) {
            if (drive[0] == "A") {
                return drive[1]
            }
        }
        return null
    }

    fun isAbsoluteWindowsPath(path: String): Boolean =
        Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)

    /**
     * Scans the container's A: drive for all .exe and .bat files
     */
    fun scanExecutablesInADrive(drives: String): List<String> {
        val executables = mutableListOf<String>()

        try {
            // Find the A: drive path from container drives
            val aDrivePath = getADrivePath(drives)
            if (aDrivePath == null) {
                Timber.w("No A: drive found in container drives")
                return emptyList()
            }

            val aDir = File(aDrivePath)
            if (!aDir.exists() || !aDir.isDirectory) {
                Timber.w("A: drive path does not exist or is not a directory: $aDrivePath")
                return emptyList()
            }

            Timber.d("Scanning for executables in A: drive: $aDrivePath")

            // Recursively scan for .exe/.bat files using listFiles with depth limit.
            // Symlinked directories are skipped to avoid cycles (a link back to a parent folder).
            fun scanRecursive(dir: File, baseDir: File, depth: Int = 0, maxDepth: Int = 10) {
                if (depth > maxDepth) return

                dir.listFiles()?.forEach { file ->
                    if (file.isDirectory) {
                        if (FileUtils.isSymlink(file)) return@forEach
                        scanRecursive(file, baseDir, depth + 1, maxDepth)
                    } else if (file.isFile && (file.name.lowercase().endsWith(".exe") || file.name.lowercase().endsWith(".bat"))) {
                        // Convert to relative Windows path format
                        val relativePath = baseDir.toURI().relativize(file.toURI()).path
                        executables.add(relativePath)
                    }
                }
            }

            scanRecursive(aDir, aDir)

            // Sort alphabetically and prioritize common game executables
            executables.sortWith { a, b ->
                val aScore = getExecutablePriority(a)
                val bScore = getExecutablePriority(b)

                if (aScore != bScore) {
                    bScore.compareTo(aScore) // Higher priority first
                } else {
                    a.compareTo(b, ignoreCase = true) // Alphabetical
                }
            }

            Timber.d("Found ${executables.size} executables in A: drive")
        } catch (e: Exception) {
            Timber.e(e, "Error scanning A: drive for executables")
        }

        return executables
    }

    /**
     * Filters a list of exe paths to exclude system/utility executables (e.g. uninstallers, setup, crash handlers).
     * Used when unpackFiles is enabled to determine which exes to run Steamless on.
     */
    fun filterExesForUnpacking(exePaths: List<String>): List<String> = exePaths.filter { path ->
        val fileName = path.substringAfterLast('/').substringAfterLast('\\').lowercase()
        fileName.endsWith(".exe") && !isSystemExecutable(fileName)
    }

    /**
     * Assigns priority scores to executables for better sorting
     */
    private fun getExecutablePriority(exePath: String): Int {
        val fileName = exePath.substringAfterLast('\\').lowercase()
        val baseName = fileName.substringBeforeLast('.')

        return when {
            // Highest priority: common game executable patterns
            fileName.contains("game") -> 100

            fileName.contains("start") -> 85

            fileName.contains("main") -> 80

            fileName.contains("launcher") && !fileName.contains("unins") -> 75

            // High priority: probable main executables
            baseName.length >= 4 && !isSystemExecutable(fileName) -> 70

            // Medium priority: any non-system executable
            !isSystemExecutable(fileName) -> 50

            // Low priority: system/utility executables
            else -> 10
        }
    }

    /**
     * Checks if an executable is likely a system/utility file
     */
    private fun isSystemExecutable(fileName: String): Boolean {
        val baseName = fileName.removeSuffix(".exe")
        val strongPrefixes = listOf(
            "unins",
            "uninstall",
            "setup",
            "install",
            "redist",
            "vcredist",
            "vc_redist",
            "dxsetup",
            "directx",
            "crashhandler",
            "crashreporter",
        )

        if (strongPrefixes.any { baseName.startsWith(it) }) {
            return true
        }

        val denylistTokens = setOf(
            "unins",
            "uninstall",
            "setup",
            "installer",
            "redist",
            "vcredist",
            "directx",
            "dxsetup",
            "crashhandler",
            "crashreporter",
        )
        val tokens = baseName.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        return tokens.any { it in denylistTokens }
    }
}
