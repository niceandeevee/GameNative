package app.gamenative.ui.screen.xserver

import android.app.Activity
import android.content.Context
import android.database.ContentObserver
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.View.OnLayoutChangeListener
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import app.gamenative.audio.GameNativeAudio
import app.gamenative.BuildConfig
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import app.gamenative.MainActivity
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.gamenative.R
import app.gamenative.ui.util.applyScreenEffectsConfig
import app.gamenative.ui.util.loadScreenEffectsConfig
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.display.SessionWindowHints
import app.gamenative.display.physicalRefreshRate
import app.gamenative.display.GamescopeInputSink
import app.gamenative.display.GamescopePayload
import app.gamenative.neuralscale.NeuralScaleNpu
import app.gamenative.neuralscale.NeuralScalePayload
import app.gamenative.neuralscale.NeuralscaleSettings
import app.gamenative.data.GameSource
import app.gamenative.data.GyroSettings
import app.gamenative.gamefixes.GameFixesRegistry
import app.gamenative.gamefixes.GameInputCompatibility
import app.gamenative.inputcontrols.ControlProfileService
import app.gamenative.data.LaunchInfo
import app.gamenative.filedetect.GameFileDetection
import app.gamenative.data.ShooterModeConfig
import app.gamenative.data.SteamApp
import app.gamenative.display.GameNativeDrm
import app.gamenative.display.GamescopePanelMode
import app.gamenative.display.GamescopeCommandQueue
import app.gamenative.display.GamescopeServerComponent
import app.gamenative.display.GamescopeSettings
import app.gamenative.display.VkBasaltEffects
import app.gamenative.events.AndroidEvent
import app.gamenative.events.SteamEvent
import app.gamenative.ui.enums.Orientation
import java.util.EnumSet
import app.gamenative.powercontrol.ContainerAffinity
import app.gamenative.powercontrol.PowerManager
import app.gamenative.service.AchievementWatcher
import app.gamenative.service.SteamService
import app.gamenative.workshop.WorkshopManager
import app.gamenative.ui.component.LsfgQuickMenuState
import app.gamenative.ui.component.PerformanceQuickMenuState
import app.gamenative.ui.component.QuickMenu
import app.gamenative.ui.component.QuickMenuAction
import app.gamenative.ui.component.dialog.MessageDialog
import app.gamenative.ui.component.parseBooleanExtra
import app.gamenative.ui.component.parsePositiveFpsLimit
import app.gamenative.ui.data.PerformanceHudConfig
import app.gamenative.ui.data.XServerState
import app.gamenative.ui.widget.PerformanceHudView
import app.gamenative.utils.AssetUtils
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.ExtractionFingerprint
import app.gamenative.utils.FexCodeCaches
import app.gamenative.utils.downloader.CoreDriverDownloader
import app.gamenative.utils.protonFixes.CommonControlsV6
import app.gamenative.utils.CustomGameScanner
import app.gamenative.utils.DotNetCoreDetector
import app.gamenative.utils.LsfgQuickMenuHelper
import app.gamenative.utils.LsfgVkManager
import app.gamenative.utils.ManifestComponentHelper
import app.gamenative.utils.ModDllOverrides
import app.gamenative.utils.downloader.DXWrapperDownloader
import app.gamenative.utils.downloader.GraphicsDriverDownloader
import app.gamenative.utils.NativeXAudioRepair
import app.gamenative.utils.PreInstallSteps
import app.gamenative.utils.DotNetBitness
import app.gamenative.utils.UnrealCrashLog
import app.gamenative.utils.SteamHostAuth
import app.gamenative.utils.SteamInstallScriptRegistry
import app.gamenative.utils.RedistComponents
import app.gamenative.utils.RedistInstallerExtractor
import app.gamenative.utils.WinComponentInstall
import app.gamenative.utils.BrightnessManager
import app.gamenative.enums.Marker
import app.gamenative.utils.MarkerUtils
import app.gamenative.utils.OpenALRedist
import app.gamenative.utils.PhysXLayout
import app.gamenative.utils.SteamUtils
import app.gamenative.utils.VcSideBySide
import app.gamenative.utils.WineMono
import app.gamenative.utils.WineMsiCache
import app.gamenative.utils.downloader.WinComponentDownloader
import app.gamenative.utils.WineProcessSnapshotHelper
import app.gamenative.vpn.WarpVpn
import com.winlator.alsaserver.ALSAClient
import com.winlator.container.Container
import com.winlator.container.ContainerFiles
import com.winlator.container.ContainerManager
import com.winlator.container.ContainerOverlayMigrator
import com.winlator.contents.AdrenotoolsManager
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.AppUtils
import com.winlator.core.Callback
import com.winlator.core.DXVKHelper
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.core.GPUHelper
import com.winlator.core.GPUInformation
import com.winlator.core.KeyValueSet
import com.winlator.core.OnExtractFileListener
import com.winlator.core.ProcessHelper
import com.winlator.core.SharedComponents
import com.winlator.core.TarCompressorUtils
import com.winlator.core.Win32AppWorkarounds
import com.winlator.core.WineInfo
import com.winlator.core.WineRegistryEditor
import com.winlator.core.WineStartMenuCreator
import com.winlator.core.WineThemeManager
import com.winlator.core.WineUtils
import com.winlator.core.envvars.EnvVarRedaction
import com.winlator.core.envvars.EnvVars
import com.winlator.fexcore.FEXCoreManager
import com.winlator.inputcontrols.ControllerManager
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.ExternalController
import com.winlator.inputcontrols.InputControlsManager
import com.winlator.inputcontrols.TouchMouse
import com.winlator.widget.FrameRating
import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.renderer.ASurfaceRenderer
import com.winlator.renderer.AHBImage
import com.winlator.renderer.GLRenderer
import com.winlator.renderer.VulkanRenderer
import com.winlator.widget.XServerRendererView
import com.winlator.widget.XServerView
import com.winlator.widget.XServerViewGL
import com.winlator.winhandler.WinHandler
import com.winlator.winhandler.WinHandler.PreferredInputApi
import com.winlator.winhandler.OnGetProcessInfoListener
import com.winlator.winhandler.ProcessInfo
import com.winlator.xconnector.UnixSocketConfig
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.XEnvironment
import com.winlator.xenvironment.components.ALSAServerComponent
import com.winlator.xenvironment.components.BionicProgramLauncherComponent
import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import com.winlator.xenvironment.components.LinuxFexHybrid
import com.winlator.xenvironment.components.NetworkInfoUpdateComponent
import com.winlator.xenvironment.components.MicrophoneComponent
import com.winlator.xenvironment.components.PulseAudioComponent
import com.winlator.xenvironment.components.SteamClientComponent
import com.winlator.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.xenvironment.components.VirGLRendererComponent
import com.winlator.xenvironment.components.VortekRendererComponent
import com.winlator.xenvironment.components.WineRequestComponent
import com.winlator.xenvironment.components.XServerComponent
import com.winlator.xserver.Keyboard
import com.winlator.xserver.Property
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.ShmFramePacer
import com.winlator.xserver.Window
import com.winlator.xserver.WindowManager
import com.winlator.xserver.XServer
import com.winlator.xserver.extensions.PresentExtension
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import android.system.Os
import android.system.ErrnoException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Arrays
import java.util.Locale
import kotlin.math.ceil
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.name
import kotlin.math.roundToInt
import kotlin.text.lowercase
import com.winlator.PrefManager as WinlatorPrefManager

// Always re-extract drivers and DXVK on every launch to handle cases of container corruption
// where games randomly stop working. Set to false once corruption issues are resolved.
private const val ALWAYS_REEXTRACT = true

private val DXWRAPPER_DLLS = arrayOf(
    "d3d10.dll",
    "d3d10_1.dll",
    "d3d10core.dll",
    "d3d11.dll",
    "d3d12.dll",
    "d3d12core.dll",
    "d3d8.dll",
    "d3d9.dll",
    "dxgi.dll",
    "ddraw.dll",
)

// Guard to prevent duplicate game_exited events when multiple exit triggers fire simultaneously
private val isExiting = AtomicBoolean(false)

// Bumped per launch so a previous session's leftover processes can't end the current one.
private val guestSession = AtomicInteger(0)

/** Thrown when a setup thread finds its launch was exited or replaced before Wine started. */
private class StaleLaunchException(message: String) : Exception(message)

private const val EXIT_PROCESS_TIMEOUT_MS = 30_000L
private const val EXIT_PROCESS_POLL_INTERVAL_MS = 1_000L
private const val EXIT_PROCESS_RESPONSE_TIMEOUT_MS = 2_000L
private const val QUICK_MENU_PROCESS_POLL_INTERVAL_MS = 2_000L
private const val DEFAULT_FPS_LIMITER_MAX_HZ = 60
private const val DEFAULT_FPS_LIMITER_TARGET_HZ = 60
private const val FPS_LIMITER_MAX_MULTIPLIER = 2
private const val FPS_LIMITER_ENABLED_EXTRA = "fpsLimiterEnabled"
private const val FPS_LIMITER_TARGET_EXTRA = "fpsLimiterTarget"
internal const val PHYSICAL_CONTROLLER_DIALOG_NONE = 0
private const val PHYSICAL_CONTROLLER_DIALOG_BINDINGS = 1
private const val PHYSICAL_CONTROLLER_DIALOG_SETTINGS = 2

private fun initialFpsLimiterEnabled(container: Container): Boolean =
    parseBooleanExtra(container.getExtra(FPS_LIMITER_ENABLED_EXTRA)) ?: true

private fun initialFpsLimiterTarget(container: Container): Int =
    parsePositiveFpsLimit(container.getExtra(FPS_LIMITER_TARGET_EXTRA))
        ?: DEFAULT_FPS_LIMITER_TARGET_HZ

/**
 * The panel's refresh rate in Hz: the mode the display is in now, not the fastest it
 * supports. The gndrm daemon measures the panel's latch grid against this period and the
 * FPS limiter's ceiling is derived from it, so a panel a user holds at 60 Hz counts as 60
 * even when it can do 120; a mode change mid-session is reported again by the display
 * listener below.
 */
internal fun detectRefreshRateHz(context: Context, attachedView: View?): Int {
    // Context.getDisplay() throws for contexts not tied to a display, so the DisplayManager fallback needs the catch.
    val display = attachedView?.display
        ?: runCatching { context.display }.getOrNull()
        ?: ContextCompat.getSystemService(context, DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    return display?.physicalRefreshRate()
        ?.roundToInt()
        ?.coerceAtLeast(5)
        ?: DEFAULT_FPS_LIMITER_MAX_HZ
}


/** Re-reports the panel's active refresh rate to the daemon while a session runs. */
private var panelRefreshListener: Pair<DisplayManager, DisplayManager.DisplayListener>? = null

/**
 * How long the panel must stay on a new rate before it is reported. Android moves the panel for a moment on
 * layout changes (navigation bar hidden, Quick Menu opened): 60 -> 120 -> 60 Hz within ~40 ms. Reported at once,
 * each step forced a gamescope modeset (output images reallocated, scan-out channel reconnected, framebuffers
 * re-added), so a flip cost two of them and a run of flips (~85 in one session) cost CPU and GPU time and hitched.
 */
private const val PANEL_REFRESH_SETTLE_MS = 1000L
private val panelRefreshHandler by lazy { Handler(Looper.getMainLooper()) }
private var pendingPanelRefresh: Runnable? = null

/**
 * Drops the panel-refresh listener. Both session-end paths call this — `exit()` for a finished
 * session and the view's `onRelease` for one disposed without it — so it has to tolerate a
 * second call and a listener another path has already dropped.
 */
private fun releasePanelRefreshListener() {
    pendingPanelRefresh?.let { panelRefreshHandler.removeCallbacks(it) }
    pendingPanelRefresh = null
    panelRefreshListener?.let { (displayManager, listener) ->
        displayManager.unregisterDisplayListener(listener)
        panelRefreshListener = null
    }
}

private data class XServerViewReleaseBinding(
    val xServerView: XServerRendererView,
    val windowModificationListener: WindowManager.OnWindowModificationListener,
    var gameHost: FrameLayout? = null,
    var gameHostLayoutListener: OnLayoutChangeListener? = null,
    val screenWidth: Int,
)

private data class ControllerSlotUiState(
    val slotIndex: Int,
    val enabled: Boolean,
    val status: String,
    val controllerName: String,
    val deviceId: String,
    val androidInputSource: String,
    val guestInputMethod: String,
)

private data class ConnectedControllerUiState(
    val name: String,
    val deviceId: String,
    val slotLabel: String,
    val androidInputSource: String,
)

private data class ControllerStatusSnapshot(
    val slots: List<ControllerSlotUiState>,
    val connectedControllers: List<ConnectedControllerUiState>,
    val guestApi: String,
)

private val CORE_WINE_PROCESSES = setOf(
    "wineserver",
    "services",
    "start",
    "winhandler",
    "tabtip",
    "explorer",
    "winedevice",
    "svchost",
)

private fun normalizeProcessName(name: String): String {
    val trimmed = name.trim().trim('"')
    val base = trimmed.substringAfterLast('/').substringAfterLast('\\')
    val lower = base.lowercase(Locale.getDefault())
    return if (lower.endsWith(".exe")) lower.removeSuffix(".exe") else lower
}

internal fun parseScreenSize(screenSize: String): Pair<Int, Int>? {
    val parts = screenSize.lowercase(Locale.getDefault()).split("x")
    if (parts.size != 2) return null
    val width = parts[0].trim().toIntOrNull() ?: return null
    val height = parts[1].trim().toIntOrNull() ?: return null
    if (width <= 0 || height <= 0) return null
    return width to height
}

internal fun portraitGameHostHeight(
    isPortrait: Boolean,
    screenWidth: Int,
    availableHeight: Int,
    screenSize: String,
): Int {
    if (!isPortrait) return ViewGroup.LayoutParams.MATCH_PARENT
    val (renderWidth, renderHeight) = parseScreenSize(screenSize) ?: return ViewGroup.LayoutParams.MATCH_PARENT
    val aspectHeight = ceil(screenWidth * (renderHeight.toFloat() / renderWidth.toFloat())).toInt()
    return if (availableHeight > 0) minOf(aspectHeight, availableHeight) else aspectHeight
}

internal fun portraitCutoutTopInset(belowCutout: Boolean, cutoutTop: Int, hostTopInWindow: Int): Int {
    if (!belowCutout) return 0
    return (cutoutTop - hostTopInWindow).coerceAtLeast(0)
}

private fun portraitCutoutTopInset(host: View, belowCutout: Boolean): Int {
    if (!belowCutout) return 0
    val cutoutTop = ViewCompat.getRootWindowInsets(host)
        ?.getInsets(WindowInsetsCompat.Type.displayCutout())?.top ?: return 0
    val location = IntArray(2)
    host.getLocationInWindow(location)
    return portraitCutoutTopInset(belowCutout, cutoutTop, location[1])
}

private fun updatePortraitGameHostHeight(
    gameHost: View,
    isPortrait: Boolean,
    belowCutout: Boolean,
    screenWidth: Int,
    screenSize: String,
) {
    val params = gameHost.layoutParams ?: return
    val host = gameHost.parent as? View
    val topInset = if (isPortrait && host != null) portraitCutoutTopInset(host, belowCutout) else 0
    if (host != null && host.paddingTop != topInset) {
        host.setPadding(host.paddingLeft, topInset, host.paddingRight, host.paddingBottom)
    }
    val height = portraitGameHostHeight(
        isPortrait,
        screenWidth,
        ((host?.height ?: 0) - topInset).coerceAtLeast(0),
        screenSize,
    )
    if (params.height != height) {
        params.height = height
        gameHost.layoutParams = params
    }
}

private fun extractExecutableBasename(path: String): String {
    if (path.isBlank()) return ""
    return normalizeProcessName(path)
}

private fun windowMatchesExecutable(window: Window, targetExecutable: String, byProcess: Boolean = false): Boolean {
    if (targetExecutable.isBlank()) return false
    val normalizedTarget = normalizeProcessName(targetExecutable)
    val candidates = listOf(window.name, window.className)
    val byName = candidates.any { candidate ->
        candidate.split('\u0000')
            .asSequence()
            .map { normalizeProcessName(it) }
            .any { it == normalizedTarget }
    }
    return byName || (byProcess && processRunsExecutable(window.processId, normalizedTarget))
}

/** Command lines of the processes that mapped windows of the x86-64 Wine, by process id. */
private val x64WindowCommandLines = java.util.concurrent.ConcurrentHashMap<Int, String>()

/**
 * The x86-64 Wine of a hybrid launch names its windows steam_proton or steam_app_<id> instead of the
 * executable, so its windows are matched through the process that owns them. The command line is read
 * when the window is mapped, since the process can be gone by the time the window is unmapped.
 */
private fun rememberX64WindowProcess(window: Window) {
    if (window.processId <= 0 || !window.className.startsWith("steam_")) return
    runCatching { String(File("/proc/${window.processId}/cmdline").readBytes()) }.getOrNull()
        ?.let { x64WindowCommandLines[window.processId] = it }
}

private fun processRunsExecutable(pid: Int, normalizedTarget: String): Boolean {
    if (pid <= 0) return false
    val args = x64WindowCommandLines[pid]
        ?: runCatching { String(File("/proc/$pid/cmdline").readBytes()) }.getOrNull() ?: return false
    return args.split('\u0000').any { normalizeProcessName(it) == normalizedTarget }
}

// Basenames (normalized, no ".exe") of the programs in a game's install folder, by folder.
private val installExecutablesCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
private val installExecutablesLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

/**
 * The .exe names in [installDir] (up to 3 folders deep), or null while they are still being listed.
 * Never lists on the caller's thread: window callbacks run on the X server thread while it holds the
 * server lock, and listing a large game folder there (Viscera Cleanup Detail) took over 10 s, which
 * blocked touch and controller input on the main thread until Android killed the app (ANR). The list
 * is started at launch ([prewarmInstallExecutables]), so it is normally ready before any window closes.
 */
private fun installExecutables(installDir: String): Set<String>? {
    installExecutablesCache[installDir]?.let { return it }
    if (installExecutablesLoading.add(installDir)) {
        Thread({
            val exes = runCatching {
                File(installDir).walkTopDown().maxDepth(4)
                    .filter { it.isFile && it.name.endsWith(".exe", ignoreCase = true) }
                    .map { normalizeProcessName(it.name) }
                    .toSet()
            }.getOrDefault(emptySet())
            installExecutablesCache[installDir] = exes
            installExecutablesLoading.remove(installDir)
        }, "install-exe-scan").apply { isDaemon = true }.start()
    }
    return null
}

private fun prewarmInstallExecutables(installDir: String) {
    if (installDir.isNotBlank()) installExecutables(installDir)
}

/**
 * Whether [window] belongs to a program shipped with the game, found by its window name or class
 * among the .exe files in [installDir] (up to 3 folders deep). Games launched through a launcher
 * (Empire at War: runme2.exe starts corruption\StarWarsG.exe) close a window whose name isn't the
 * launch executable's.
 */
private fun windowIsInstallExecutable(window: Window, installDir: String): Boolean {
    if (installDir.isBlank()) return false
    val exes = installExecutables(installDir) ?: return false
    if (exes.isEmpty()) return false
    return listOf(window.name, window.className).any { candidate ->
        candidate.split('\u0000').any { it.isNotBlank() && normalizeProcessName(it) in exes }
    }
}

private val SETUP_PROGRAM_NAME = Regex("(?i)setup|redist|install|unins|eula")

/**
 * Whether [window] belongs to a setup tool (UnSetup.exe, RKSetup.exe, UE3Redist.exe, vcredist...).
 * Steam runs these from the game folder before it starts the game itself, so one of them closing
 * doesn't mean the game has ended: Viscera Cleanup Detail's session was shut down when RKSetup.exe
 * closed, before Steam could start UDK.exe. The launch executable itself always counts.
 */
private fun windowIsSetupProgram(window: Window): Boolean =
    listOf(window.name, window.className).any { candidate ->
        candidate.split('\u0000').any { it.isNotBlank() && SETUP_PROGRAM_NAME.containsMatchIn(normalizeProcessName(it)) }
    }

private val REAL_STEAM_PROCESSES = setOf(
    "steam",
    "steamerrorreporter",
    "steamerrorreporter64",
    "gameoverlayui",
    "gameoverlayui64",
    "steamhost32",
    "steamhost64",
)

private var realSteamGameExecutable = ""

// When this session's launch began; an Unreal crash report written after it is copied into the app log at exit.
private var sessionStartedAt = 0L

// Set by getWineStartCommand when it put the container's extra arguments on the game's own command
// line (real Steam: the wine command is steam.exe's), so they aren't appended to steam.exe too.
private var execArgsPassedToGame = false

private fun buildEssentialProcessAllowlist(realSteam: Boolean): Set<String> {
    val essentialServices = WineUtils.getEssentialServiceNames()
        .map { normalizeProcessName(it) }
    return (essentialServices + CORE_WINE_PROCESSES + (if (realSteam) REAL_STEAM_PROCESSES else emptySet())).toSet()
}

@Composable
private fun SyncGyroOverlaySuppression(suppressed: Boolean, viewKey: XServerRendererView?) {
    LaunchedEffect(suppressed, viewKey) {
        PluviaApp.inputControlsView?.setGyroOverlaySuppressed(suppressed)
    }
}

// TODO logs in composables are 'unstable' which can cause recomposition (performance issues)

internal enum class SessionDisplay { X11, GAMESCOPE }

@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun XServerScreen(
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
    appId: String,
    execArgs: String? = null,
    bootToContainer: Boolean,
    testGraphics: Boolean = false,
    diagnostics: Boolean = false,
    isOffline: Boolean = false,
    registerBackAction: ( ( ) -> Unit ) -> Unit,
    navigateBack: () -> Unit,
    onExit: (onComplete: (() -> Unit)?) -> Unit,
    onWindowMapped: ((Context, Window) -> Unit)? = null,
    onWindowUnmapped: ((Window) -> Unit)? = null,
    onGameLaunchError: ((String) -> Unit)? = null,
) {
    // Once per entry, not on every recomposition.
    LaunchedEffect(Unit) { Timber.i("Starting up XServerScreen") }
    remember { PluviaApp.awaitSystemLibraries() }
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val imm = remember(context) {
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    }

    // PluviaApp.events.emit(AndroidEvent.SetAppBarVisibility(false))
    LaunchedEffect(Unit) {
        PluviaApp.events.emit(AndroidEvent.SetSystemUIVisibility(false))
    }

    // seems to be used to indicate when a custom wine is being installed (intent extra "generate_wineprefix")
    // val generateWinePrefix = false
    var firstTimeBoot = false
    var needsUnpacking = false
    var containerVariantChanged = false
    var frameRatingWindowId = -1
    var vkbasaltConfig = ""
    var taskAffinityMask = 0
    var taskAffinityMaskWoW64 = 0

    LaunchedEffect(appId) {
        isExiting.set(false)
    }

    val container = remember(appId) {
        ContainerUtils.getContainer(context, appId)
    }
    val ui = remember { XServerScreenState(container, context) }
    val activity = remember(context) { BrightnessManager.findActivity(context) }

    DisposableEffect(activity) {
        if (activity == null) return@DisposableEffect onDispose { }

        val contentResolver = activity.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                BrightnessManager.clearDisplayBrightnessOverride(activity)
            }
        }

        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
            false,
            observer,
        )
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
            false,
            observer,
        )
        SessionWindowHints.apply(activity)

        onDispose {
            contentResolver.unregisterContentObserver(observer)
            BrightnessManager.clearDisplayBrightnessOverride(activity)
            // The rest of the app runs at the system's refresh choice again.
            GamescopePanelMode.clear(activity)
            SessionWindowHints.restore(activity)
        }
    }

    val suspendPolicy = remember(container.id) { container.suspendPolicy }
    val neverSuspend = suspendPolicy.equals(Container.SUSPEND_POLICY_NEVER, ignoreCase = true)
    val manualResumeMode = suspendPolicy.equals(Container.SUSPEND_POLICY_MANUAL, ignoreCase = true)

    SideEffect {
        PluviaApp.setActiveSuspendPolicy(suspendPolicy)
    }

    val isPortraitMode = container.isPortraitMode
    LaunchedEffect(isPortraitMode) {
        PluviaApp.events.emit(
            AndroidEvent.SetAllowedOrientation(
                if (isPortraitMode) EnumSet.of(Orientation.PORTRAIT)
                else PrefManager.allowedOrientation,
            ),
        )
    }

    val xServerState = rememberSaveable(stateSaver = XServerState.Saver) {
        mutableStateOf(
            XServerState(
                graphicsDriver = container.graphicsDriver,
                graphicsDriverVersion = container.graphicsDriverVersion,
                audioDriver = container.audioDriver,
                dxwrapper = container.dxWrapper,
                dxwrapperConfig = DXVKHelper.parseConfig(container.dxWrapperConfig),
                screenSize = container.screenSize,
            ),
        )
    }

    // val xServer by remember {
    //     val result = mutableStateOf(XServer(ScreenInfo(xServerState.value.screenSize)))
    //     Log.d("XServerScreen", "Remembering xServer as $result")
    //     result
    // }
    // var xEnvironment: XEnvironment? by remember {
    //     val result = mutableStateOf<XEnvironment?>(null)
    //     Log.d("XServerScreen", "Remembering xEnvironment as $result")
    //     result
    // }
    // var pointerEventListener by remember { mutableStateOf<Callback<MotionEvent>?>(null) }

    val gameId = remember(appId) { ContainerUtils.extractGameIdFromContainerId(appId) }
    // Looked up once per game instead of on every recomposition (these are blocking Room queries).
    val currentAppInfo = remember(gameId) { SteamService.getAppInfoOf(gameId) }
    val appLaunchInfo = remember(gameId, currentAppInfo) {
        currentAppInfo?.let { SteamService.getWindowsLaunchInfos(gameId).firstOrNull() }
    }



    val keyboardEscMenuHandler = remember(scope) { KeyboardEscMenuHandler(scope) }

    DisposableEffect(Unit) {
        onDispose {
            PluviaApp.radialMenuCoordinator?.detach()
            PluviaApp.radialMenuCoordinator = null
            ui.physicalControllerHandler?.cleanup()
            ui.physicalControllerHandler = null
            ui.exitWatchJob?.cancel()
            ui.exitWatchJob = null
            keyboardEscMenuHandler.cancel()
        }
    }
    var isKeyboardVisible = false
    // Snapshot of element positions before entering edit mode (for cancel behavior)
    var showPlayingBlockedDialog by rememberSaveable { mutableStateOf(false) }
    var steamHostFailure by remember { mutableStateOf<String?>(null) }
    var playingBlockedRemoteName by rememberSaveable { mutableStateOf<String?>(null) }
    fun shouldShowMouseCursor(): Boolean {
        return !container.isDisableMouseInput &&
            (!container.isTouchscreenMode || ui.currentGestureConfig.showCursorInTouchscreenMode)
    }
    fun applyMouseCursorVisibility() {
        ui.xServerView?.renderer?.setCursorVisible(shouldShowMouseCursor())
    }
    val clickHighlightPoints = remember { mutableStateListOf<app.gamenative.ui.component.HighlightPoint>() }
    val shouldTrackDisplayedFrames = remember { AtomicBoolean(false) }
    var fpsLimiterEnabled by rememberSaveable(container.id) { mutableStateOf(initialFpsLimiterEnabled(container)) }
    var fpsLimiterTarget by rememberSaveable(container.id) { mutableIntStateOf(initialFpsLimiterTarget(container)) }

    val gyroOverlaySuppressed = ui.showQuickMenu || ui.keepPausedForEditor || ui.showElementEditor ||
        ui.physicalControllerDialogMode != PHYSICAL_CONTROLLER_DIALOG_NONE ||
        ui.showTouchGestureDialog || ui.showShooterModeDialog ||
        showPlayingBlockedDialog || ui.isEditMode
    SyncGyroOverlaySuppression(
        suppressed = gyroOverlaySuppressed,
        viewKey = ui.xServerView,
    )

    // LSFG tab in QuickMenu only visible when enabled in container settings
    val isLsfgAvailable = LsfgQuickMenuHelper.isAvailable(container)
    val initialLsfgSettings = remember(container.id) { LsfgQuickMenuHelper.readSettings(container) }
    var lsfgMultiplier by rememberSaveable(container.id) { mutableIntStateOf(initialLsfgSettings.multiplier) }
    var lsfgFlowScale by rememberSaveable(container.id) { mutableStateOf(initialLsfgSettings.flowScale) }
    var lsfgPerformanceMode by rememberSaveable(container.id) { mutableStateOf(initialLsfgSettings.performanceMode) }
    /** The rate last reported to the daemon, so a mode nudge is only asked for when it changes. */
    var advertisedPanelHz by remember(container.id) { mutableIntStateOf(0) }

    fun persistFpsLimiterState() {
        container.putExtra(FPS_LIMITER_ENABLED_EXTRA, fpsLimiterEnabled)
        container.putExtra(FPS_LIMITER_TARGET_EXTRA, fpsLimiterTarget)
        container.saveData()
    }

    val performanceHudTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    // Pre-install steps and opening the container run on X11; a game follows the container's choice.
    val sessionDisplay = rememberSaveable(container.id, bootToContainer) {
        if (bootToContainer || resolveDisplayX11(container) ||
            PreInstallSteps.hasPendingSteps(
                container,
                appId,
                ContainerUtils.extractGameSourceFromContainerId(appId),
                hasContainerVariantChanged(container, ImageFs.find(context)),
            )
        )
            SessionDisplay.X11
        else
            SessionDisplay.GAMESCOPE
    }
    val isX11Display = sessionDisplay == SessionDisplay.X11
    val isGamescopeSession = sessionDisplay == SessionDisplay.GAMESCOPE

    // Use a central fpsProvider for 2 call sites
    val fpsProvider: () -> Float = {
        val raw = ui.frameRating?.currentFPS ?: 0f
        if (isLsfgAvailable && lsfgMultiplier >= 2 && isX11Display) {
            // Only trust the layer's own measurement; multiplying raw fabricates fps for games the layer never
            // attaches to (SHM-presenting games have no Vulkan swapchain). Under gamescope the presenter
            // generates, and every frame it publishes is counted in raw already.
            LsfgVkManager.readMeasuredFps(container) ?: raw
        } else {
            raw
        }
    }

    fun applyPerformanceHudConfig(config: PerformanceHudConfig) {
        ui.performanceHudConfig = config
        persistPerformanceHudConfig(config)
        ui.performanceHudView?.setConfig(config)
    }

    LaunchedEffect(ui.xServerView?.renderer) {
        val screenEffectsConfig = loadScreenEffectsConfig(container)
        when (val renderer = ui.xServerView?.renderer) {
            is VulkanRenderer -> {
                applyScreenEffectsConfig(renderer, screenEffectsConfig)
                if (isLsfgAvailable) LsfgVkManager.applyNativeRuntime(renderer, container, context)
            }
            is GLRenderer -> applyScreenEffectsConfig(renderer, screenEffectsConfig)
        }
    }

    /**
     * Report the rate the session's emulated display advertises: the display's own, and nothing else.
     *
     * Neither the cap nor the frame-generation multiplier enters it. The mode is the rate the
     * compositor runs at, so it belongs to the display and changes only when the display does; the
     * cap lives at acquire, before a frame is drawn, and generation inserts `multiplier - 1` frames
     * per source frame whatever the mode — a 40 cap at x4 produces and counts 160 on a 120 Hz mode.
     * Advertising the produced rate instead would make the compositor's grid follow the QuickMenu.
     */
    fun applyPanelRefresh(panelHz: Int = detectRefreshRateHz(context, ui.xServerView as? View)) {
        if (isX11Display || panelHz <= 0) return
        GameNativeDrm.nativeSetPanelRefreshHz(panelHz)
        // The daemon's connector advertises the new rate from here on, but gamescope reads the mode
        // once, when the session starts: dirty its backend so a display change becomes the mode now
        // rather than on the next launch. Only on a change — a nudge forces a modeset — and not on
        // the first report, which is the rate the session starts on anyway.
        if (advertisedPanelHz != 0 && advertisedPanelHz != panelHz) {
            GamescopeCommandQueue.nudgeDisplayMode()
        }
        advertisedPanelHz = panelHz
    }

    fun applyFpsLimiterToEngines(limit: Int) {
        if (isX11Display) {
            // With LSFG active the layer owns ALL pacing (vsync-locked via vsync.txt) and presents at limit *
            // multiplier.
            ui.xServerView?.setFrameRateLimit(if (isLsfgAvailable && lsfgMultiplier >= 2) 0 else limit)
            ui.xServerView?.getxServer()
                ?.getExtension<PresentExtension>(PresentExtension.MAJOR_OPCODE.toInt())
                ?.setFrameRateLimit(if (isLsfgAvailable && lsfgMultiplier >= 2) 0 else limit)
            // Not disarmed with LSFG: the layer only multiplies Vulkan-swapchain presents, so SHM-presenting
            // games never pass through it and would otherwise run uncapped whenever LSFG is armed.
            ShmFramePacer.setFrameRateLimit(limit)
        } else {
            // Gamescope owns the present path, so the cap goes to it instead of the X11 engines above.
            GamescopeCommandQueue.setFpsLimit(limit)
            // Put the panel on a rate the presented frames divide evenly (X11 asks SurfaceFlinger for the cap's
            // rate itself; the daemon doesn't). The display listener reports the new rate to the daemon.
            GamescopePanelMode.apply(activity, if (isLsfgAvailable && lsfgMultiplier >= 2) limit * lsfgMultiplier else limit)
            // The mode is the display's rate: the cap and the multiplier never move it.
            applyPanelRefresh()
        }

        PowerManager.targetFps = limit
        // keeps frame stats in base units while generated frames tick the ring
        PowerManager.frameSampleStride =
            if (isLsfgAvailable && lsfgMultiplier >= 2) lsfgMultiplier else 1
    }

    fun effectiveFpsLimit(): Int =
        if (fpsLimiterEnabled) fpsLimiterTarget else 0


    fun applyLsfgSettings() {
        LsfgQuickMenuHelper.applySettings(
            container,
            LsfgQuickMenuHelper.Settings(lsfgMultiplier, lsfgFlowScale, lsfgPerformanceMode),
            isX11Display = isX11Display,
            fpsLimit = effectiveFpsLimit(),
        )
    }

    fun applyFpsLimiterEnabled(enabled: Boolean) {
        fpsLimiterEnabled = enabled
        applyFpsLimiterToEngines(effectiveFpsLimit())
        persistFpsLimiterState()
        if (isLsfgAvailable && lsfgMultiplier >= 2) {
            applyLsfgSettings()
        }
    }

    fun applyFpsLimiterTarget(target: Int) {
        val sanitized = target.coerceAtLeast(5).coerceAtMost(ui.detectedMaxRefreshRateHz)
        fpsLimiterTarget = sanitized
        if (fpsLimiterEnabled) {
            applyFpsLimiterToEngines(effectiveFpsLimit())
        }
        persistFpsLimiterState()
        if (isLsfgAvailable && lsfgMultiplier >= 2) {
            applyLsfgSettings()
        }
    }

    fun applyLsfgMultiplier(mult: Int) {
        lsfgMultiplier = LsfgQuickMenuHelper.sanitizeMultiplier(mult)
        // The rate first, then the settings: the session's config carries the rate, and the shim
        // opens the generator from what the daemon holds when it is created.
        applyFpsLimiterToEngines(effectiveFpsLimit())
        applyLsfgSettings()
    }

    fun applyLsfgFlowScale(scale: Float) {
        lsfgFlowScale = LsfgQuickMenuHelper.sanitizeFlowScale(scale)
        applyLsfgSettings()
    }

    fun applyLsfgPerformanceMode(enabled: Boolean) {
        lsfgPerformanceMode = enabled
        applyLsfgSettings()
    }

    fun refreshFpsLimit(view: View?, isX11Display: Boolean) {
        val refreshHz = detectRefreshRateHz(context, view)
        // The limiter's range follows the panel's fastest mode: a gamescope session moves the panel down to the
        // cap's rate, and the range must not shrink with it.
        val maxHz = maxOf(refreshHz, GamescopePanelMode.maxRefreshHz(activity) ?: 0)
        ui.detectedMaxRefreshRateHz = maxHz * FPS_LIMITER_MAX_MULTIPLIER

        if (!isX11Display)
            applyPanelRefresh(refreshHz)
    }

    /**
     * Registers the display listener that re-reports the panel's rate when the display changes mode.
     * Called from both the view factory and its update block: a session reusing a cached view skips
     * the factory, and would otherwise run without one.
     */
    fun ensurePanelRefreshListener() {
        if (panelRefreshListener != null) return
        val displayManager = ContextCompat.getSystemService(context, DisplayManager::class.java) ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                // Report the rate once it has settled; a flip that returns to the advertised rate does nothing.
                pendingPanelRefresh?.let { panelRefreshHandler.removeCallbacks(it) }
                val refresh = Runnable {
                    pendingPanelRefresh = null
                    if (panelRefreshListener != null) {
                        refreshFpsLimit(ui.xServerView as? View, isX11Display = isX11Display)
                        SessionWindowHints.updateExternalDisplay(activity)
                    }
                }
                pendingPanelRefresh = refresh
                panelRefreshHandler.postDelayed(refresh, PANEL_REFRESH_SETTLE_MS)
            }
        }
        // Android 16+ can report refresh-rate changes as their own event; ask for them along with mode changes.
        val registered = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && runCatching {
            displayManager.registerDisplayListener(
                ContextCompat.getMainExecutor(context),
                DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or DisplayManager.EVENT_TYPE_DISPLAY_REFRESH_RATE,
                listener,
            )
        }.onFailure { Timber.w(it, "Display listener with refresh-rate events unavailable") }.isSuccess
        if (!registered) displayManager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        panelRefreshListener = displayManager to listener
    }

    LaunchedEffect(ui.xServerView) {
        // Adaptive-cap steps route through the LSFG limiter; the X-server
        // limiters must stay at 0 under LSFG.
        PowerManager.fpsCapApplier = applier@{ capFps: Int ->
            if (!isLsfgAvailable || lsfgMultiplier < 2) return@applier false
            PowerManager.targetFps = capFps
            LsfgQuickMenuHelper.applyLiveFpsCap(container, capFps)
            ShmFramePacer.setFrameRateLimit(capFps)
            true
        }
        // Scaled here, not in the resolver, which must keep returning the display's real rate.
        val detectedMax = maxOf(
            detectRefreshRateHz(context, ui.xServerView as? View),
            GamescopePanelMode.maxRefreshHz(activity) ?: 0,
        ) * FPS_LIMITER_MAX_MULTIPLIER
        ui.detectedMaxRefreshRateHz = detectedMax
        val clampedTarget = fpsLimiterTarget.coerceAtMost(detectedMax).coerceAtLeast(5)
        if (clampedTarget != fpsLimiterTarget) {
            fpsLimiterTarget = clampedTarget
        }
        applyFpsLimiterToEngines(effectiveFpsLimit())
    }

    fun restorePerformanceHudPosition() {
        val host = ui.performanceHudHost ?: return
        val hud = ui.performanceHudView ?: return
        if (host.width <= 0 || host.height <= 0 || hud.width <= 0 || hud.height <= 0) return

        val maxX = (host.width - hud.width).coerceAtLeast(0).toFloat()
        val maxY = (host.height - hud.height).coerceAtLeast(0).toFloat()
        val margin = 12 * context.resources.displayMetrics.density
        val savedX = PrefManager.performanceHudXFraction
        val savedY = PrefManager.performanceHudYFraction

        hud.x = if (savedX in 0f..1f) maxX * savedX else margin.coerceAtMost(maxX)
        hud.y = if (savedY in 0f..1f) maxY * savedY else margin.coerceAtMost(maxY)

        PrefManager.performanceHudXFraction = if (maxX > 0f) hud.x / maxX else 0f
        PrefManager.performanceHudYFraction = if (maxY > 0f) hud.y / maxY else 0f
    }

    fun movePerformanceHud(rawX: Float, rawY: Float, save: Boolean) {
        val host = ui.performanceHudHost ?: return
        val hud = ui.performanceHudView ?: return
        if (host.width <= 0 || host.height <= 0 || hud.width <= 0 || hud.height <= 0) return

        val hostLocation = IntArray(2)
        host.getLocationOnScreen(hostLocation)
        val maxX = (host.width - hud.width).coerceAtLeast(0).toFloat()
        val maxY = (host.height - hud.height).coerceAtLeast(0).toFloat()

        hud.x = (rawX - hostLocation[0] - ui.performanceHudDragOffsetX).coerceIn(0f, maxX)
        hud.y = (rawY - hostLocation[1] - ui.performanceHudDragOffsetY).coerceIn(0f, maxY)

        if (save) {
            PrefManager.performanceHudXFraction = if (maxX > 0f) hud.x / maxX else 0f
            PrefManager.performanceHudYFraction = if (maxY > 0f) hud.y / maxY else 0f
        }
    }

    fun removePerformanceHud() {
        ui.isDraggingPerformanceHud = false
        ui.isTrackingPerformanceHudTouch = false
        ui.performanceHudView?.let { hud ->
            (hud.parent as? ViewGroup)?.removeView(hud)
        }
        ui.performanceHudView = null
    }

    fun togglePerformanceHudLayout() {
        val hud = ui.performanceHudView ?: return
        val compactMode = !hud.isCompactMode()
        hud.setCompactMode(compactMode)
        PrefManager.performanceHudCompactMode = compactMode
        hud.post {
            if (ui.performanceHudView === hud && !ui.isDraggingPerformanceHud) {
                restorePerformanceHudPosition()
            }
        }
    }

    fun updatePerformanceHud(show: Boolean) {
        if (!show) {
            removePerformanceHud()
            return
        }
        if (ui.performanceHudView != null) {
            return
        }

        val targetLayout = ui.performanceHudHost ?: return
        val hud = PerformanceHudView(
            context = context,
            fpsProvider = fpsProvider,
            initialConfig = ui.performanceHudConfig,
            initialCompactMode = PrefManager.performanceHudCompactMode,
        )
        val layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        targetLayout.addView(hud, layoutParams)
        ui.performanceHudView = hud
        hud.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!ui.isDraggingPerformanceHud) restorePerformanceHudPosition()
        }
        targetLayout.post {
            if (ui.performanceHudView === hud) restorePerformanceHudPosition()
        }
        hud.bringToFront()
    }

    fun clearOverlayPauseState() {
        PluviaApp.isOverlayPaused = false
        PluviaApp.inputControlsView?.setGyroGameplayActive(true)
    }

    fun pauseForOverlayIfAllowed() {
        if (neverSuspend) {
            Timber.d("Skipping overlay suspend due to suspend policy=never")
            return
        }
        // Stop the X-server key auto-repeat (a main-thread Handler) BEFORE suspending the guest. Otherwise, if a key
        // is still "held" when the guest is SIGSTOPped, the auto-repeat's next blocking ClientSocket.write to the
        // non-draining guest hangs the UI thread -> ANR (seen when opening the SC editor with a key still down).
        runCatching { ui.xServerView?.getxServer()?.inputDeviceManager?.onGuestSuspended() }
        PluviaApp.xEnvironment?.onPause()
        PluviaApp.isOverlayPaused = true
        PluviaApp.inputControlsView?.setGyroGameplayActive(false)
    }

    fun resumeIfAllowedAfterOverlay() {
        if (!PluviaApp.isOverlayPaused) return
        if (neverSuspend) {
            clearOverlayPauseState()
            return
        }
        if (manualResumeMode) {
            Timber.d("Keeping game suspended until Resume is pressed")
            return
        }
        PluviaApp.xEnvironment?.onResume()
        clearOverlayPauseState()
    }

    fun forceResumeIfSuspended() {
        if (PluviaApp.isOverlayPaused && !neverSuspend) {
            PluviaApp.xEnvironment?.onResume()
        }
        clearOverlayPauseState()
    }

    fun resumeFromManualButton() {
        if (!PluviaApp.isOverlayPaused) return
        if (!neverSuspend) {
            PluviaApp.xEnvironment?.onResume()
        }
        ui.keepPausedForEditor = false
        clearOverlayPauseState()
    }

    fun startExitWatchForUnmappedGameWindow(window: Window) {
        val winHandler = ui.xServerView?.getxServer()?.winHandler ?: return
        if (ui.exitWatchJob?.isActive == true) return
        val targetExecutable = extractExecutableBasename(
            if (container.isLaunchRealSteam && realSteamGameExecutable.isNotEmpty()) realSteamGameExecutable else container.executablePath,
        )
        if (!windowMatchesExecutable(window, targetExecutable, LinuxFexHybrid.isEnabled(container)) &&
            !(ContainerUtils.extractGameSourceFromContainerId(appId) == GameSource.STEAM &&
                !windowIsSetupProgram(window) &&
                windowIsInstallExecutable(window, runCatching { SteamService.getAppDirPath(gameId) }.getOrDefault("")))
        ) {
            return
        }
        Timber.i("Exit watch started for $targetExecutable (unmapped class=${window.className})")

        ui.exitWatchJob = CoroutineScope(Dispatchers.IO).launch {
            val allowlist = buildEssentialProcessAllowlist(container.isLaunchRealSteam)
            val previousListener = winHandler.getOnGetProcessInfoListener()
            val lock = Any()
            var pendingSnapshot: CompletableDeferred<List<ProcessInfo>?>? = null
            var currentList = mutableListOf<ProcessInfo>()
            var expectedCount = 0

            val listener = OnGetProcessInfoListener { index, count, processInfo ->
                previousListener?.onGetProcessInfo(index, count, processInfo)
                synchronized(lock) {
                    val deferred = pendingSnapshot ?: return@synchronized
                    if (count == 0 && processInfo == null) {
                        if (!deferred.isCompleted) deferred.complete(null)
                        return@synchronized
                    }
                    if (index == 0) {
                        currentList = mutableListOf()
                        expectedCount = count
                    }
                    if (processInfo != null) {
                        currentList.add(processInfo)
                    }
                    if (currentList.size >= expectedCount && !deferred.isCompleted) {
                        deferred.complete(currentList.toList())
                    }
                }
            }

            winHandler.setOnGetProcessInfoListener(listener)
            try {
                val startTime = System.currentTimeMillis()
                while (System.currentTimeMillis() - startTime < EXIT_PROCESS_TIMEOUT_MS) {
                    val deferred = CompletableDeferred<List<ProcessInfo>?>()
                    synchronized(lock) {
                        pendingSnapshot = deferred
                    }
                    winHandler.listProcesses()
                    val snapshot = withTimeoutOrNull(EXIT_PROCESS_RESPONSE_TIMEOUT_MS) {
                        deferred.await()
                    }
                    if (snapshot == null) {
                        Timber.w("Exit watch: no process snapshot within ${EXIT_PROCESS_RESPONSE_TIMEOUT_MS}ms")
                    } else {
                        val nonEssential = snapshot.map { normalizeProcessName(it.name) }.filter { it !in allowlist }
                        Timber.i("Exit watch: ${snapshot.size} processes, non-essential=$nonEssential")
                        if (nonEssential.isEmpty()) {
                            withContext(Dispatchers.Main) {
                                exit(
                                    winHandler,
                                    ui.frameRating,
                                    currentAppInfo,
                                    container,
                                    appId,
                                    onExit,
                                    navigateBack,
                                    "processes_exited",
                                )
                            }
                            return@launch
                        }
                    }
                    delay(EXIT_PROCESS_POLL_INTERVAL_MS)
                }
                Timber.w("Exit watch for $targetExecutable ended without exiting")
            } finally {
                winHandler.setOnGetProcessInfoListener(previousListener)
                synchronized(lock) {
                    pendingSnapshot = null
                }
            }
        }
    }

    val tryCapturePointer: () -> Boolean = {
        if (!ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode &&
            !container.isTouchscreenMode) {
            PluviaApp.touchpadView?.postDelayed({
                val view = PluviaApp.touchpadView
                if (view != null) {
                    view.requestFocus()
                    view.requestPointerCapture()
                }
            }, 100)
            true
        } else {
            false
        }
    }

    fun scanForExternalDevices() {
        val deviceIds = InputDevice.getDeviceIds()
        ui.hasPhysicalKeyboard = deviceIds.any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            val isExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) device.isExternal else true
            Keyboard.isKeyboardDevice(device) && !device.isVirtual && isExternal
        }
        ui.hasPhysicalMouse = deviceIds.any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            val isMouse = device.supportsSource(InputDevice.SOURCE_MOUSE) || device.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
                          device.supportsSource(InputDevice.SOURCE_TOUCHPAD)
            val isExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) device.isExternal else true
            isMouse && !device.isVirtual && isExternal
        }
        val controllerManager = ControllerManager.getInstance()
        controllerManager.autoAssignConnectedDevices()
        ui.hasPhysicalController = controllerManager.getDetectedDevices().isNotEmpty()
        ui.controllerSlotStatusVersion++
        ui.xServerView?.getxServer()?.winHandler?.refreshControllerMappingsForHotplug()

        if (!ui.usingScreenMirror &&
            !ui.hasInternalTouchpad && !ui.hasPhysicalMouse && !ui.hasPhysicalKeyboard && !ui.hasPhysicalController &&
            !container.isTouchscreenMode) {
            val manager = PluviaApp.inputControlsManager
            val profiles = manager?.getProfiles(false) ?: listOf()

            if (profiles.isNotEmpty()) {
                // Use current profile (custom or Profile 0)
                val profileIdStr = container.getExtra("profileId", "0")
                val profileId = profileIdStr.toIntOrNull() ?: 0
                val targetProfile = if (profileId != 0) {
                    manager?.getProfile(profileId)
                } else {
                    null
                } ?: manager?.getProfile(0) ?: profiles.getOrNull(2) ?: profiles.first()

                if (!ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode) {
                    Timber.d("No external devices attached, showing on-screen controls")
                    if (!ui.areControlsVisible) {
                        showInputControls(targetProfile, ui.xServerView!!.getxServer().winHandler, container)
                        ui.areControlsVisible = true
                    }

                    PluviaApp.touchpadView?.postDelayed({
                        val view = PluviaApp.touchpadView
                        if (view != null) {
                            // Delay technically not required for the function to work but this can
                            // race against tryCapturePointer() and end up capturing after release
                            // was already called
                            view.releasePointerCapture()
                        }
                    }, 100)
                }
                ui.hasUpdatedScreenGamepad = false
            }
        }
    }

    fun evaluateDevice(device: InputDevice) {
        // Some devices advertise all its capabilities on onInputDeviceAdded callback
        // but some can also do basic advertise on onInputDeviceAdded and only expand on onInputDeviceChanged
        val isExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) device.isExternal else true
        if (!device.isVirtual && isExternal) {
            if (Keyboard.isKeyboardDevice(device)) {
                ui.hasPhysicalKeyboard = true
                if (!ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode &&
                    !container.isTouchscreenMode &&
                    !ui.hasUpdatedScreenGamepad) {
                    ui.hasUpdatedScreenGamepad = true

                    hideInputControls()
                    ui.areControlsVisible = false
                }
            }
            val isMouse = device.supportsSource(InputDevice.SOURCE_MOUSE) ||
                    device.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
                    device.supportsSource(InputDevice.SOURCE_TOUCHPAD)
            if (isMouse) {
                ui.hasPhysicalMouse = true
                if (!ui.hasUpdatedScreenGamepad && tryCapturePointer()) {
                    ui.hasUpdatedScreenGamepad = true

                    hideInputControls()
                    ui.areControlsVisible = false
                }
            }
        }
        val isGamepad = ExternalController.isGameController(device)
        if (isGamepad) {
            ControllerManager.getInstance().onDeviceConnected(device.id)
            ui.controllerSlotStatusVersion++
            ui.xServerView?.getxServer()?.winHandler?.setCurrentController(device.id)
            ui.xServerView?.getxServer()?.winHandler?.refreshControllerMappingsForHotplug()
            if (!ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode &&
                !container.isTouchscreenMode &&
                !ui.hasUpdatedScreenGamepad) {
                ui.hasUpdatedScreenGamepad = true

                hideInputControls()
                ui.areControlsVisible = false
            }
        }
    }

    val dismissOverlayMenu: () -> Unit = {
        if (!ui.keyboardRequestedFromOverlay) {
            ui.imeInputReceiver?.hideKeyboard()
        }
        ui.shouldForceResumeOnMenuClose = ui.keyboardRequestedFromOverlay && manualResumeMode && !ui.keepPausedForEditor
        ui.keyboardRequestedFromOverlay = false
        ui.showQuickMenu = false
    }

    LaunchedEffect(ui.showQuickMenu, ui.quickMenuToolsVisible, ui.xServerView) {
        if (!ui.showQuickMenu || !ui.quickMenuToolsVisible) {
            ui.quickMenuWineProcesses = emptyList()
            ui.quickMenuWineProcessesLoading = false
            return@LaunchedEffect
        }

        ui.quickMenuWineProcessesLoading = true
        while (ui.showQuickMenu && ui.quickMenuToolsVisible) {
            ui.quickMenuWineProcesses = withContext(Dispatchers.IO) {
                WineProcessSnapshotHelper.readFromProc()
            }
            ui.quickMenuWineProcessesLoading = false
            delay(QUICK_MENU_PROCESS_POLL_INTERVAL_MS)
        }
    }

    // Shows the soft keyboard, anchored to [anchor]. Handles the Android 12+
    // post-delay quirk and routes input to the external display IME when needed.
    val showSoftKeyboard: (View, String) -> Unit = { anchor, analyticsEvent ->
        anchor.post {
            if (anchor.windowToken != null) {
                val show = {
                    val isExternalDisplaySession =
                        (anchor.display?.displayId ?: Display.DEFAULT_DISPLAY) != Display.DEFAULT_DISPLAY

                    if (isExternalDisplaySession) {
                        ui.imeInputReceiver?.showKeyboard() ?: forceShowIme(imm, anchor)
                    } else {
                        forceShowIme(imm, anchor)
                    }
                }
                if (Build.VERSION.SDK_INT > 29) {
                    anchor.postDelayed({ show() }, 500)  // Pixel/Android-12+ quirk
                } else {
                    show()
                }
            }
        }
    }

    val onQuickMenuItemSelected: (Int) -> Boolean = { itemId ->
        when (itemId) {
            QuickMenuAction.KEYBOARD -> {
                ui.keyboardRequestedFromOverlay = true
                showSoftKeyboard(view, "onscreen_keyboard_enabled")
                true
            }

            QuickMenuAction.INPUT_CONTROLS -> {
                if (ui.areControlsVisible) {
                    hideInputControls()
                } else {
                    val manager = PluviaApp.inputControlsManager
                    val profiles = manager?.getProfiles(false) ?: listOf()
                    if (profiles.isNotEmpty()) {
                        // Use current profile (custom or Profile 0)
                        val profileIdStr = container.getExtra("profileId", "0")
                        val profileId = profileIdStr.toIntOrNull() ?: 0
                        val targetProfile = if (profileId != 0) {
                            manager?.getProfile(profileId)
                        } else {
                            null
                        } ?: manager?.getProfile(0) ?: profiles.getOrNull(2) ?: profiles.first()

                        showInputControls(targetProfile, ui.xServerView!!.getxServer().winHandler, container)
                    }
                }
                ui.areControlsVisible = !ui.areControlsVisible
                true
            }

            QuickMenuAction.CONTROL_PROFILE_APPLIED -> {
                val manager = PluviaApp.inputControlsManager
                val profileId = container.getExtra("profileId", "0").toIntOrNull() ?: 0
                val profile = manager?.getProfile(profileId)
                if (profile == null) {
                    Timber.w("Applied control profile %d could not be loaded", profileId)
                    false
                }
                else {
                    val wasTouchscreenMode = ui.isTouchscreenModeActive
                    ui.currentGestureConfig = app.gamenative.data.TouchGestureConfig.fromJson(container.gestureConfig)
                    ui.currentShooterConfig = ShooterModeConfig.fromJson(container.shooterConfig)
                    ui.isTouchscreenModeActive = container.isTouchscreenMode
                    ui.isShooterModeActive = container.isShooterMode

                    PluviaApp.touchpadView?.setSensitivity(profile.cursorSpeed)
                    PluviaApp.touchpadView?.setTouchscreenMode(ui.isTouchscreenModeActive)
                    PluviaApp.touchpadView?.setGestureConfig(ui.currentGestureConfig)
                    PluviaApp.inputControlsView?.setGyroSettings(GyroSettings.fromContainer(container))
                    PluviaApp.inputControlsView?.setContainerShooterMode(ui.isShooterModeActive)
                    PluviaApp.inputControlsView?.setShooterModeConfig(ui.currentShooterConfig)
                    PluviaApp.radialMenuCoordinator?.setProfile(profile)

                    val winHandler = ui.xServerView?.getxServer()?.winHandler
                    if (ui.isTouchscreenModeActive) {
                        if (ui.areControlsVisible) hideInputControls()
                        ui.areControlsVisible = false
                        loadInputControlsProfilePreservingVisibility(profile, winHandler)
                    }
                    else if (winHandler != null && shouldShowControlsAfterProfileApply(
                            wereControlsVisible = ui.areControlsVisible,
                            wasTouchscreenMode = wasTouchscreenMode,
                            isTouchscreenMode = ui.isTouchscreenModeActive,
                            isShooterMode = ui.isShooterModeActive,
                            hasOtherInputDevice = ui.hasPhysicalController || ui.hasPhysicalKeyboard ||
                                ui.hasPhysicalMouse || ui.hasInternalTouchpad,
                        )
                    ) {
                        showInputControls(profile, winHandler, container)
                        ui.areControlsVisible = true
                    }
                    else {
                        loadInputControlsProfilePreservingVisibility(profile, winHandler)
                    }
                    applyMouseCursorVisibility()
                    false
                }
            }

            QuickMenuAction.DISABLE_MOUSE -> {
                val newValue = !ui.isDisableMouseInput
                ui.isDisableMouseInput = newValue
                container.setDisableMouseInput(newValue)
                container.saveData()
                PluviaApp.touchpadView?.setTouchscreenMouseDisabled(newValue)
                if (newValue) {
                    ui.xServerView?.renderer?.setCursorVisible(false)
                } else {
                    applyMouseCursorVisibility()
                }
                true
            }

            QuickMenuAction.EDIT_CONTROLS -> {
                ui.keepPausedForEditor = true

                // Get or create profile for this container
                val manager = PluviaApp.inputControlsManager ?: InputControlsManager(context)
                val activeProfile = try {
                    ControlProfileService.ensureWorkingProfile(context, container, manager)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to create working controls profile for %s", container.name)
                    null
                }

                if (activeProfile != null) {
                    PluviaApp.inputControlsView?.setProfilePreservingOverlayVisibility(activeProfile)
                    PluviaApp.radialMenuCoordinator?.setProfile(activeProfile)
                }

                // Enable edit mode and show controls if not visible
                if (activeProfile != null) {
                    // Capture snapshot of element positions before entering edit mode
                    val profile = PluviaApp.inputControlsView?.profile
                    if (profile != null) {
                        val snapshot = mutableMapOf<com.winlator.inputcontrols.ControlElement, Pair<Int, Int>>()
                        profile.elements.forEach { element ->
                            snapshot[element] = Pair(element.x.toInt(), element.y.toInt())
                        }
                        ui.elementPositionsSnapshot = snapshot
                    }

                    ui.isEditMode = true
                    PluviaApp.inputControlsView?.setEditMode(true)
                    PluviaApp.inputControlsView?.let { icView ->
                        // Wait for view to be laid out before loading elements
                        icView.post {
                            activeProfile.loadElements(icView)
                        }
                    }

                    if (!ui.areControlsVisible) {
                        showInputControls(activeProfile, ui.xServerView!!.getxServer().winHandler, container)
                        ui.areControlsVisible = true
                    }
                }
                true
            }

            QuickMenuAction.TOUCHSCREEN_MODE -> {
                val newMode = !container.isTouchscreenMode
                container.setTouchscreenMode(newMode)
                container.saveData()
                ui.isTouchscreenModeActive = newMode

                // Notify TouchpadView of the mode change
                PluviaApp.touchpadView?.setTouchscreenMode(newMode)

                if (newMode) {
                    // Apply gesture config when enabling
                    PluviaApp.touchpadView?.setGestureConfig(ui.currentGestureConfig)

                    // Hide on-screen controls (mirrors startup priority logic)
                    if (ui.areControlsVisible) {
                        hideInputControls()
                        ui.areControlsVisible = false
                    }

                    applyMouseCursorVisibility()
                } else {
                    applyMouseCursorVisibility()

                    // Re-evaluate whether to show on-screen controls
                    // (same logic as scanForExternalDevices startup path)
                    if (!ui.hasPhysicalController && !ui.hasPhysicalKeyboard &&
                        !ui.hasPhysicalMouse && !ui.hasInternalTouchpad) {
                        val manager = PluviaApp.inputControlsManager
                        val profiles = manager?.getProfiles(false) ?: listOf()
                        if (profiles.isNotEmpty() && !ui.areControlsVisible) {
                            val profileIdStr = container.getExtra("profileId", "0")
                            val profileId = profileIdStr.toIntOrNull() ?: 0
                            val targetProfile = if (profileId != 0) {
                                manager?.getProfile(profileId)
                            } else {
                                null
                            } ?: manager?.getProfile(0) ?: profiles.getOrNull(2) ?: profiles.first()
                            showInputControls(targetProfile, ui.xServerView!!.getxServer().winHandler, container)
                            ui.areControlsVisible = true
                        }
                    }
                }
                false
            }

            QuickMenuAction.SHOOTER_MODE -> {
                val newMode = !container.isShooterMode
                container.setShooterMode(newMode)
                container.saveData()
                ui.isShooterModeActive = newMode
                if (newMode && !ui.areControlsVisible) {
                    val manager = PluviaApp.inputControlsManager
                    val profiles = manager?.getProfiles(false) ?: listOf()
                    val winHandler = ui.xServerView?.getxServer()?.winHandler
                    if (profiles.isNotEmpty() && winHandler != null) {
                        val profileId = container.getExtra("profileId", "0").toIntOrNull() ?: 0
                        val targetProfile = if (profileId != 0) {
                            manager?.getProfile(profileId)
                        } else {
                            null
                        } ?: manager?.getProfile(0) ?: profiles.getOrNull(2) ?: profiles.first()
                        showInputControls(targetProfile, winHandler, container)
                        ui.areControlsVisible = true
                    }
                }
                PluviaApp.inputControlsView?.setContainerShooterMode(newMode)
                PluviaApp.inputControlsView?.setShooterModeConfig(ui.currentShooterConfig)
                false
            }

            QuickMenuAction.EDIT_PHYSICAL_CONTROLLER -> {
                ui.keepPausedForEditor = true
                ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_BINDINGS
                true
            }

            QuickMenuAction.PHYSICAL_CONTROLLER_SETTINGS -> {
                ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_SETTINGS
                false
            }


            QuickMenuAction.RADIAL_MENU -> {
                PluviaApp.radialMenuCoordinator?.showSettingsDialog() == true
            }

            QuickMenuAction.PERFORMANCE_HUD -> {
                val enabled = !ui.isPerformanceHudEnabled
                ui.isPerformanceHudEnabled = enabled
                PrefManager.showFps = enabled
                updatePerformanceHud(enabled)
                false
            }

            QuickMenuAction.EXIT_GAME -> {
                ui.imeInputReceiver?.hideKeyboard()
                // Resume processes before exiting so they can receive SIGTERM cleanly.
                // Don't resume audio to avoid resume->suspend race condition causing ANR.
                if (PluviaApp.isOverlayPaused && !neverSuspend) {
                    PluviaApp.xEnvironment?.resumeGameProcesses()
                }
                clearOverlayPauseState()
                exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "quick_menu")
                true
            }

            else -> false
        }
    }

    val gameBack: () -> Unit = gameBack@{
        val imeVisible = ViewCompat.getRootWindowInsets(view)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true

        if (imeVisible) {
            ui.imeInputReceiver?.hideKeyboard()
            view.post {
                if (Build.VERSION.SDK_INT >= 30) {
                    view.windowInsetsController?.hide(WindowInsets.Type.ime())
                } else {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    if (view.windowToken != null) imm.hideSoftInputFromWindow(view.windowToken, 0)
                }
            }
            return@gameBack
        }

        if (ui.showQuickMenu) {
            dismissOverlayMenu()
            return@gameBack
        }

        Timber.i("BackHandler")

        val controllerManager = ControllerManager.getInstance()
        controllerManager.scanForDevices()
        ui.hasPhysicalController = controllerManager.getDetectedDevices().isNotEmpty()
        PluviaApp.touchpadView?.postDelayed({
            val view = PluviaApp.touchpadView
            if (view != null) {
                // Delay technically not required for the function to work but this can
                // race against tryCapturePointer() and end up capturing after release
                // was already called
                view.releasePointerCapture()
            }
        }, 100)

        ui.showQuickMenu = true
    }

    DisposableEffect(Unit) {
        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        val controllerManager = ControllerManager.getInstance()

        // A newly added Android input device is assigned after ControllerManager's settle delay.
        // The immediate hot-plug scan below therefore cannot always see that assignment. Refresh
        // WinHandler again when the delayed assignment changes a slot so the Wine-side virtual pad
        // is reattached without waiting for another Android input-device event.
        val slotsChangedListener = ControllerManager.OnSlotsChangedListener {
            view.post {
                ui.controllerSlotStatusVersion++
                ui.xServerView?.getxServer()?.winHandler?.refreshControllerMappingsForHotplug()
            }
        }

        val deviceListener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                controllerManager.onDeviceConnected(deviceId)
                scanForExternalDevices()
                val device = InputDevice.getDevice(deviceId) ?: return
                evaluateDevice(device)
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                ui.physicalControllerHandler?.onInputDeviceRemoved(deviceId)
                controllerManager.onDeviceDisconnected(deviceId)
                scanForExternalDevices()
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                controllerManager.onDeviceConnected(deviceId)
                scanForExternalDevices()
                val device = InputDevice.getDevice(deviceId) ?: return
                evaluateDevice(device)
            }
        }

        controllerManager.addOnSlotsChangedListener(slotsChangedListener)
        inputManager.registerInputDeviceListener(deviceListener, null)
        controllerManager.resetSessionActivity()
        scanForExternalDevices()

        onDispose {
            inputManager.unregisterInputDeviceListener(deviceListener)
            controllerManager.removeOnSlotsChangedListener(slotsChangedListener)
        }
    }

    // API 33+ routes gesture-back through OnBackInvokedDispatcher, which no longer delivers
    // KEYCODE_BACK to MainActivity.dispatchKeyEvent; BackHandler catches that path.
    BackHandler { gameBack() }

    DisposableEffect(container) {
        registerBackAction(gameBack)
        if (isLsfgAvailable) {
            LsfgVkManager.startVsyncClock(context, container)
        }
        onDispose {
            Timber.d("XServerScreen leaving, clearing back action")
            LsfgVkManager.stopVsyncClock()
            removePerformanceHud()
            ui.performanceHudHost = null
            ui.imeInputReceiver?.hideKeyboard()
            ui.imeInputReceiver = null
            if (!SteamService.keepAlive) {
                PluviaApp.clearActiveSuspendState()
            } else if (!manualResumeMode) {
                PluviaApp.isOverlayPaused = false
            }
            registerBackAction { }
        }   // preserve suspend state across activity recreation while a game is still running
    }

    // Event handlers defined in composable scope to capture latest state on each recomposition
    val onActivityDestroyed: (AndroidEvent.ActivityDestroyed) -> Unit = {
        Timber.i("onActivityDestroyed")
        exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "activity_destroyed")
    }
    val onKeyEvent: (AndroidEvent.KeyEvent) -> Boolean = {
        val isKeyboard = Keyboard.isKeyboardDevice(it.event.device)
        val isPhysicalKeyboard = isKeyboard && it.event.device?.isVirtual != true
        val isGamepad = ExternalController.isGameController(it.event.device)
        val waitingForManualResume =
            manualResumeMode &&
                PluviaApp.isOverlayPaused &&
                !ui.showQuickMenu &&
                !ui.keepPausedForEditor
        // logD("onKeyEvent(${it.event.device.sources})\n\tisGamepad: $isGamepad\n\tisKeyboard: $isKeyboard\n\t${it.event}")

        if (waitingForManualResume) {
            when (it.event.keyCode) {
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_START -> {
                    if (it.event.action == KeyEvent.ACTION_DOWN && it.event.repeatCount == 0) {
                        resumeFromManualButton()
                    }
                    true
                }
                else -> false
            }
        } else if ((ui.showElementEditor || ui.keepPausedForEditor || ui.showQuickMenu || ui.isEditMode) && (isGamepad || isKeyboard)) {
            val escPressed = !ui.keepPausedForEditor &&
                isKeyboard &&
                it.event.keyCode == KeyEvent.KEYCODE_ESCAPE
            if (escPressed) {
                keyboardEscMenuHandler.handleOverlayEsc(it.event, ui.keyboard)
                if (it.event.action == KeyEvent.ACTION_DOWN && it.event.repeatCount == 0) {
                    (context as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
                }
                true
            } else {
                // Let Compose focus system handle keyboard and gamepad navigation/selection while menu is visible.
                false
            }
        } else {
            var handled = false
            if (isGamepad) {
                val winHandler = ui.xServerView!!.getxServer().winHandler
                if (it.event.action == KeyEvent.ACTION_DOWN && it.event.repeatCount == 0 &&
                    ControllerManager.getInstance().noteGamepadButton(it.event.device.id)
                ) {
                    winHandler.refreshControllerMappingsForHotplug()
                }
                val assignedSlot = ControllerManager.getInstance().getSlotForDevice(it.event.device.id)
                if (assignedSlot > 0) {
                    handled = winHandler.onKeyEvent(it.event)
                } else {
                    winHandler.setCurrentController(it.event.device.id)
                    handled = ui.physicalControllerHandler?.onKeyEvent(it.event) == true
                    if (!handled) handled = PluviaApp.inputControlsView?.onKeyEvent(it.event) == true
                    // Final fallback to WinHandler passthrough
                    if (!handled) handled = winHandler.onKeyEvent(it.event)
                }
            }
            if (!handled && isKeyboard) {
                val isShiftEscPressed = it.event.keyCode == KeyEvent.KEYCODE_ESCAPE &&
                    it.event.isShiftPressed &&
                    it.event.action == KeyEvent.ACTION_DOWN &&
                    it.event.repeatCount == 0
                if (isShiftEscPressed &&
                    !ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode) {
                    keyboardEscMenuHandler.cancel()
                    gameBack()
                    handled = true
                } else if (isPhysicalKeyboard && keyboardEscMenuHandler.isEsc(it.event) &&
                    !ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode) {
                    handled = keyboardEscMenuHandler.handleGameEsc(
                        event = it.event,
                        keyboard = ui.keyboard,
                        canOpenMenu = { !ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode },
                        openMenu = gameBack,
                    )
                } else {
                    if (it.event.device?.isVirtual == true) {
                        handled = ui.keyboard?.onVirtualKeyEvent(it.event) == true
                    } else {
                        handled = ui.keyboard?.onKeyEvent(it.event) == true
                    }
                }
            }
            handled
        }
    }

    val onMotionEvent: (AndroidEvent.MotionEvent) -> Boolean = {
        val isGamepad = ExternalController.isGameController(it.event?.device)

        if ((ui.showElementEditor || ui.keepPausedForEditor || ui.showQuickMenu || ui.isEditMode) && isGamepad) {
            // Let Compose consume any gamepad motion while menu is visible.
            false
        } else {
            var handled = false
            if (isGamepad && it.event != null) {
                val winHandler = ui.xServerView!!.getxServer().winHandler
                ControllerManager.getInstance().noteGamepadActivity(it.event)
                val assignedSlot = ControllerManager.getInstance().getSlotForDevice(it.event.device.id)
                if (assignedSlot > 0) {
                    handled = winHandler.onGenericMotionEvent(it.event)
                } else {
                    winHandler.setCurrentController(it.event.device.id)
                    handled = ui.physicalControllerHandler?.onGenericMotionEvent(it.event) == true
                    if (!handled) handled = PluviaApp.inputControlsView?.onGenericMotionEvent(it.event) == true
                    // Final fallback to WinHandler passthrough
                    if (!handled) handled = winHandler.onGenericMotionEvent(it.event)
                }
            }
            if (PluviaApp.touchpadView?.hasPointerCapture() != true && !PluviaApp.isOverlayPaused) {
                if ((it.event != null) && (it.event.device != null)) {
                    val device = it.event.device
                    val isExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) device.isExternal else true
                    if (device.supportsSource(InputDevice.SOURCE_TOUCHPAD) &&
                        !isExternal) {
                        // Samsung DeX Touchpad app
                        ui.hasInternalTouchpad = true
                        if (!ui.showElementEditor && !ui.keepPausedForEditor && !ui.showQuickMenu && !ui.isEditMode &&
                            !ui.hasUpdatedScreenGamepad) {
                            ui.hasUpdatedScreenGamepad = true
                            hideInputControls()
                            ui.areControlsVisible = false
                        }
                    }
                    tryCapturePointer()
                }
            }
            val event = it.event
            val device = event?.device
            if (!ui.usingScreenMirror && device?.name == "scrcpy") {
                ui.usingScreenMirror = true
            }
            handled
        }
    }
    val onGuestProgramTerminated: (AndroidEvent.GuestProgramTerminated) -> Unit = {
        Timber.i("onGuestProgramTerminated")
        SteamHostStatusWatch.stop()
        // steamhost quits right after reporting a failure; the session ends when its dialog is closed.
        if (steamHostFailure == null) {
            exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "guest_terminated")
        }
    }
    val onForceCloseApp: (SteamEvent.ForceCloseApp) -> Unit = {
        Timber.i("onForceCloseApp")
        exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "force_close")
    }
    val onPlayingBlocked: (SteamEvent.PlayingBlocked) -> Unit = { event ->
        if (isOffline || container.isSteamOfflineMode()) {
            Timber.i("onPlayingBlocked suppressed (offline=$isOffline, containerOffline=${container.isSteamOfflineMode()})")
        } else {
            Timber.i("onPlayingBlocked remoteAppName=${event.remoteAppName}")
            playingBlockedRemoteName = event.remoteAppName
            showPlayingBlockedDialog = true
        }
    }
    val onSteamHostFailed: (AndroidEvent.SteamHostFailed) -> Unit = { event ->
        Timber.i("onSteamHostFailed")
        steamHostFailure = event.message
    }
    val debugCallback = Callback<String> { outputLine ->
        if (ProcessHelper.echoToLogcat) Timber.i(outputLine ?: "")
    }

    DisposableEffect(Unit) {
        PluviaApp.events.on<AndroidEvent.ActivityDestroyed, Unit>(onActivityDestroyed)
        PluviaApp.events.on<AndroidEvent.KeyEvent, Boolean>(onKeyEvent)
        PluviaApp.events.on<AndroidEvent.MotionEvent, Boolean>(onMotionEvent)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(onGuestProgramTerminated)
        PluviaApp.events.on<SteamEvent.ForceCloseApp, Unit>(onForceCloseApp)
        PluviaApp.events.on<SteamEvent.PlayingBlocked, Unit>(onPlayingBlocked)
        PluviaApp.events.on<AndroidEvent.SteamHostFailed, Unit>(onSteamHostFailed)
        ProcessHelper.addDebugCallback(debugCallback)

        onDispose {
            PluviaApp.events.off<AndroidEvent.ActivityDestroyed, Unit>(onActivityDestroyed)
            PluviaApp.events.off<AndroidEvent.KeyEvent, Boolean>(onKeyEvent)
            PluviaApp.events.off<AndroidEvent.MotionEvent, Boolean>(onMotionEvent)
            PluviaApp.events.off<AndroidEvent.GuestProgramTerminated, Unit>(onGuestProgramTerminated)
            PluviaApp.events.off<SteamEvent.ForceCloseApp, Unit>(onForceCloseApp)
            PluviaApp.events.off<SteamEvent.PlayingBlocked, Unit>(onPlayingBlocked)
            PluviaApp.events.off<AndroidEvent.SteamHostFailed, Unit>(onSteamHostFailed)
            ProcessHelper.removeDebugCallback(debugCallback)
        }
    }

    DisposableEffect(lifecycleOwner, ui.xServerView) {
        val currentXServerView = ui.xServerView
        val currentXServerViewAsView = currentXServerView as? View
        if (currentXServerView == null || currentXServerViewAsView == null) {
            onDispose { }
        } else {
            fun syncRendererToCurrentLifecycleState() {
                val lifecycleState = lifecycleOwner.lifecycle.currentState
                if (lifecycleState == Lifecycle.State.DESTROYED) {
                    PluviaApp.inputControlsView?.setGyroForeground(false)
                }
                if (!currentXServerViewAsView.isAttachedToWindow) return

                when {
                    lifecycleState == Lifecycle.State.DESTROYED -> {
                        currentXServerView.onPause()
                    }
                    lifecycleState.isAtLeast(Lifecycle.State.RESUMED) -> {
                        Timber.d("Synchronizing XServerView renderer to current resumed lifecycle state")
                        PluviaApp.inputControlsView?.setGyroForeground(true)
                        currentXServerView.onResume()
                    }
                    else -> {
                        Timber.d("Synchronizing XServerView renderer to current paused lifecycle state")
                        PluviaApp.inputControlsView?.setGyroForeground(false)
                        currentXServerView.onPause()
                    }
                }
            }

            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE,
                    Lifecycle.Event.ON_RESUME -> {
                        Timber.d("Synchronizing XServerView renderer for lifecycle event: $event")
                        syncRendererToCurrentLifecycleState()
                        if (event == Lifecycle.Event.ON_RESUME) {
                            ui.xServerView?.getxServer()?.winHandler?.reassertPrimaryController()
                        }
                    }
                    else -> Unit
                }
            }
            val attachStateListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    syncRendererToCurrentLifecycleState()
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            }

            lifecycleOwner.lifecycle.addObserver(observer)
            currentXServerViewAsView.addOnAttachStateChangeListener(attachStateListener)
            syncRendererToCurrentLifecycleState()
            onDispose {
                currentXServerViewAsView.removeOnAttachStateChangeListener(attachStateListener)
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    DisposableEffect(lifecycleOwner, ui.performanceHudView) {
        val hud = ui.performanceHudView
        if (hud != null) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                hud.resume()
            } else {
                hud.pause()
            }

            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        Timber.d("Pausing PerformanceHudView for lifecycle event: $event")
                        hud.pause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        Timber.d("Resuming PerformanceHudView for lifecycle event: $event")
                        hud.resume()
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        } else {
            onDispose { }
        }
    }

    val isPortrait = container.isPortraitMode
    // var launchedView by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize()) {
        key(isPortrait) {
        AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .pointerHoverIcon(PointerIcon.Default)
            .pointerInteropFilter { event ->
                val hud = ui.performanceHudView
                if (hud != null) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            if (hud.isShown && hud.width > 0 && hud.height > 0) {
                                val hudLocation = IntArray(2)
                                hud.getLocationOnScreen(hudLocation)
                                val insideHud =
                                    event.rawX >= hudLocation[0] &&
                                        event.rawX <= hudLocation[0] + hud.width &&
                                        event.rawY >= hudLocation[1] &&
                                        event.rawY <= hudLocation[1] + hud.height
                                if (insideHud) {
                                    ui.performanceHudTouchDownRawX = event.rawX
                                    ui.performanceHudTouchDownRawY = event.rawY
                                    ui.performanceHudDragOffsetX = event.rawX - hudLocation[0]
                                    ui.performanceHudDragOffsetY = event.rawY - hudLocation[1]
                                    ui.isTrackingPerformanceHudTouch = true
                                    ui.isDraggingPerformanceHud = false
                                    return@pointerInteropFilter true
                                }
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (ui.isTrackingPerformanceHudTouch) {
                                if (!ui.isDraggingPerformanceHud) {
                                    val deltaX = event.rawX - ui.performanceHudTouchDownRawX
                                    val deltaY = event.rawY - ui.performanceHudTouchDownRawY
                                    val distanceSquared = (deltaX * deltaX) + (deltaY * deltaY)
                                    if (distanceSquared >= performanceHudTouchSlop * performanceHudTouchSlop) {
                                        ui.isDraggingPerformanceHud = true
                                    }
                                }
                                if (ui.isDraggingPerformanceHud) {
                                    movePerformanceHud(event.rawX, event.rawY, save = false)
                                    return@pointerInteropFilter true
                                }
                            }
                        }
                        MotionEvent.ACTION_POINTER_DOWN,
                        MotionEvent.ACTION_POINTER_UP,
                        -> {
                            if (ui.isTrackingPerformanceHudTouch || ui.isDraggingPerformanceHud) {
                                ui.isTrackingPerformanceHudTouch = false
                                ui.isDraggingPerformanceHud = false
                                return@pointerInteropFilter true
                            }
                        }
                        MotionEvent.ACTION_UP -> {
                            if (ui.isTrackingPerformanceHudTouch) {
                                if (ui.isDraggingPerformanceHud) {
                                    movePerformanceHud(event.rawX, event.rawY, save = true)
                                } else {
                                    hud.performClick()
                                    togglePerformanceHudLayout()
                                }
                                ui.isTrackingPerformanceHudTouch = false
                                ui.isDraggingPerformanceHud = false
                                return@pointerInteropFilter true
                            }
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            if (ui.isTrackingPerformanceHudTouch || ui.isDraggingPerformanceHud) {
                                if (ui.isDraggingPerformanceHud) {
                                    movePerformanceHud(event.rawX, event.rawY, save = true)
                                }
                                ui.isTrackingPerformanceHudTouch = false
                                ui.isDraggingPerformanceHud = false
                                return@pointerInteropFilter true
                            }
                        }
                    }
                }

                val radialMenuHandled = PluviaApp.radialMenuCoordinator?.onHostTouchEvent(event) == true
                if (radialMenuHandled) return@pointerInteropFilter true

                if (isPortrait) {
                    ui.gameRoot?.dispatchTouchEvent(event)
                } else {
                    val controlsHandled = if (ui.areControlsVisible) {
                        PluviaApp.inputControlsView?.onTouchEvent(event) ?: false
                    } else {
                        false
                    }
                    if (!controlsHandled) {
                        PluviaApp.touchpadView?.onTouchEvent(event)
                    }
                }
                true
            },
        factory = { context ->
            Timber.i("Creating XServerView and XServer")
            val dm = context.resources.displayMetrics
            val screenWidth = if (isPortrait) minOf(dm.widthPixels, dm.heightPixels) else dm.widthPixels
            val controlsHeightPortrait = screenWidth * 9 / 16
            val mainRoot = if (isPortrait) {
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.TRANSPARENT)
                }
            } else {
                FrameLayout(context)
            }
            val frameLayout = if (isPortrait) {
                val top = FrameLayout(context)
                top.setBackgroundColor(Color.BLACK)
                mainRoot.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                top
            } else {
                mainRoot as FrameLayout
            }
            ui.performanceHudHost = frameLayout
            val appId = appId
            val mouseDragCompatibility = GameInputCompatibility.needsMouseDragCompatibility(appId)
            val existingXServer =
                PluviaApp.xEnvironment
                    ?.getComponent<XServerComponent>(XServerComponent::class.java)
                    ?.xServer
            val xServerToUse = existingXServer ?: XServer(
                ScreenInfo(xServerState.value.screenSize),
                mouseDragCompatibility,
            )
            xServerToUse.setForceRelativeMouseMovement(GameInputCompatibility.needsWin32RelativeMouse(appId))
            xServerToUse.setFreeExtensionResourcesOnClose(LinuxFexHybrid.isEnabled(container))

            // VirGL containers always need GL (shared EGL context for the
            // VirGL passthrough). Default to the legacy GL renderer for all
            // other containers as well. Uncheck the per-container useLegacyRenderer
            // setting to switch to the Vulkan renderer.
            val useGLRenderer = isX11Display && (container.graphicsDriver == "virgl" || container.displayRenderer.equals("gl", true))
            // Before the first drawable: the SurfaceFlinger display renderer hands its window buffers to
            // surfaceflinger, so they follow the same scan-out layout rule as the gamescope daemon's pool.
            if (isX11Display) AHBImage.setCpuScanoutRgba(resolveScanoutLayout(container) == "rgba")
            val xServerViewInstance: XServerRendererView = if (useGLRenderer) {
                XServerViewGL(context, xServerToUse)
            } else {
                XServerView(context, xServerToUse, if (isGamescopeSession) "vulkan" else container.displayRenderer)
            }

            // Install (or clear, when reusing a cached XServer) the input retarget sink.
            when (sessionDisplay) {
                SessionDisplay.X11 -> {
                    (xServerViewInstance as? XServerView)?.isGamescopeMode = false
                    xServerToUse.setInputEventSink(null)
                }
                SessionDisplay.GAMESCOPE -> {
                    (xServerViewInstance as XServerView).isGamescopeMode = true
                    xServerViewInstance.setScanoutLayoutOverride(
                        EnvVars(container.envVars).get("GNDRM_SCANOUT_LAYOUT"),
                    )
                    xServerToUse.setInputEventSink(GamescopeInputSink(xServerToUse.screenInfo))
                    // Ahead of nativeStart: the daemon's mode is the Upscaling Resolution.
                    GamescopeSettings.scanoutSize(container)?.let {
                        GameNativeDrm.nativeSetScanoutGeometry(it[0], it[1])
                    } ?: GameNativeDrm.nativeSetScanoutGeometry(0, 0)
                    // The presenter opens its frame-generation session on the first
                    // present, from whatever the daemon holds: without this the daemon
                    // has nothing until the first Quick Menu change.
                    applyLsfgSettings()
                }
            }

            // Always refresh FPS Limit, Both X11 and Gamescope should refresh the fps limit when display is changed
            refreshFpsLimit(xServerViewInstance as? View, isX11Display = sessionDisplay == SessionDisplay.X11)
            ensurePanelRefreshListener()

            val xServerView = xServerViewInstance.apply {
                ui.xServerView = this
                setFrameRateLimit(if (fpsLimiterEnabled) fpsLimiterTarget else 0)
                val renderer = this.renderer
                if (!useGLRenderer && renderer is VulkanRenderer) {
                    renderer.setFrameGenerationArmed(isLsfgAvailable)
                    val pm = container.rendererPresentMode.ifEmpty { "mailbox" }
                    val vkMode = when (pm.lowercase(Locale.getDefault())) {
                        "mailbox" -> 1
                        "immediate" -> 0
                        "relaxed" -> 3
                        else -> 2
                    }
                    renderer.setVkPresentMode(vkMode)
                }
                if (renderer is ASurfaceRenderer) {
                    renderer.setSfCompatMode(container.sfCompatMode)
                }
                applyMouseCursorVisibility()
                renderer.setOnFrameRenderedListener {
                    if (shouldTrackDisplayedFrames.get()) {
                        // FrameRating.update is thread-safe and posts its own text refresh; no main-thread hop per frame.
                        ui.frameRating?.update(SystemClock.elapsedRealtime())
                    }
                }
                getxServer().renderer = renderer
                PluviaApp.touchpadView = TouchpadView(context, getxServer(), PrefManager.getBoolean("capture_pointer_on_external_mouse", true))
                PluviaApp.touchpadView?.setMoveCursorToTouchpoint(PrefManager.getBoolean("move_cursor_to_touchpoint", false))
                SessionWindowHints.requestUnbufferedInput(PluviaApp.touchpadView)

                // Wire keyboard toggle callback for gesture "Show Keyboard" action.
                // Mirrors the QuickMenuAction.KEYBOARD external-display routing
                // (uses imeInputReceiver on external displays) but skips the
                // 500ms post-delay used by the menu path — a gesture is already
                // a direct touch interaction and should respond immediately.
                PluviaApp.touchpadView?.setShowKeyboardCallback {
                    val anchor = PluviaApp.touchpadView ?: return@setShowKeyboardCallback
                    anchor.post {
                        if (anchor.windowToken == null) return@post
                        val isExternalDisplaySession =
                            (anchor.display?.displayId ?: android.view.Display.DEFAULT_DISPLAY) != android.view.Display.DEFAULT_DISPLAY
                        if (isExternalDisplaySession) {
                            ui.imeInputReceiver?.showKeyboard()
                                ?: forceShowIme(imm, anchor)
                        } else {
                            forceShowIme(imm, anchor)
                        }
                    }
                }

                // Wire click highlight + gesture debug listener
                PluviaApp.touchpadView?.setClickHighlightListener(object : com.winlator.widget.TouchpadView.ClickHighlightListener {
                    override fun onClickAt(screenX: Float, screenY: Float) {
                        PluviaApp.touchpadView?.post {
                            if (ui.currentGestureConfig.showClickHighlight) {
                                clickHighlightPoints.add(
                                    app.gamenative.ui.component.HighlightPoint(
                                        screenX, screenY,
                                        androidx.compose.animation.core.Animatable(0.5f),
                                    ),
                                )
                            }
                        }
                    }
                    override fun onGestureTriggered(gestureName: String) {
                        PluviaApp.touchpadView?.post {
                            if (ui.currentGestureConfig.showGestureDebugOverlay) {
                                ui.debugGestureName = gestureName
                                ui.debugGestureKey++
                            }
                        }
                    }
                })

                // Add invisible IME receiver to capture system keyboard input when keyboard is on external display
                val imeDisplayContext = context.display.let { display ->
                    context.createDisplayContext(display)
                } ?: context

                val imeReceiver = app.gamenative.externaldisplay.IMEInputReceiver(
                    context = context,
                    displayContext = imeDisplayContext,
                    xServer = getxServer(),
                ).apply {
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    alpha = 0f
                    isClickable = false
                }
                frameLayout.addView(imeReceiver)
                ui.imeInputReceiver = imeReceiver

                getxServer().winHandler = WinHandler(getxServer(), this)
                ui.win32AppWorkarounds = Win32AppWorkarounds(getxServer())
                ui.touchMouse = TouchMouse(getxServer())
                ui.keyboard = Keyboard(getxServer())
                if (!bootToContainer) {
                    renderer.setUnviewableWMClasses("explorer.exe")
                    // TODO: make 'force fullscreen' be an option of the app being launched
                    if (container.executablePath.isNotBlank()) {
                        renderer.forceFullscreenWMClass = Paths.get(container.executablePath).name
                    }
                    // Here, Ludashi calls setDriverInfo to use Adrenotools for the compositor
                    // We are not doing that because it caused a race and crash in some games (eg Balatro)
                    // Unless booted from the container - and I didn't know the benefit of custom driver
                    // on the compositor. I may be wrong though.
                }
                // Remove any previous listener before adding a new one (handles key(isPortrait) recreation)
                ui.windowModificationListener?.let {
                    getxServer().windowManager.removeOnWindowModificationListener(it)
                }
                val wmListener = object : WindowManager.OnWindowModificationListener {
                        private fun describeFrameRatingWindow(window: Window): String {
                            return "id=${window.id}, name=${window.name}, class=${window.className}, pid=${window.processId}"
                        }

                        private fun findTopmostApplicationWindow(window: Window): Window? {
                            val children = window.children
                            for (i in children.indices.reversed()) {
                                val child = children[i]
                                if (!child.attributes.isMapped()) continue
                                val topmostInChild = findTopmostApplicationWindow(child)
                                if (topmostInChild != null) return topmostInChild
                                if (child.isApplicationWindow() && child.isRenderable()) {
                                    return child
                                }
                            }
                            return null
                        }

                        private fun refreshTouchTransform() {
                            PluviaApp.touchpadView?.let { view -> view.post { view.refreshTransform() } }
                        }

                        private fun refreshFrameRatingTracking(reason: String) {
                            val rating = ui.frameRating ?: return
                            if (!getxServer().isFlatPresentationEnabled) return
                            val topmost = findTopmostApplicationWindow(getxServer().windowManager.rootWindow)
                            val nextId = topmost?.id ?: -1
                            if (frameRatingWindowId == nextId) return

                            if (topmost == null) {
                                if (frameRatingWindowId != -1) {
                                    Timber.i(
                                        "FrameRating tracking cleared (%s); no topmost application window remains",
                                        reason,
                                    )
                                }
                                frameRatingWindowId = -1
                                (context as? Activity)?.runOnUiThread {
                                    rating.visibility = View.GONE
                                }
                                return
                            }

                            frameRatingWindowId = nextId
                            Timber.i(
                                "FrameRating tracking attached (%s) to topmost app window %s",
                                reason,
                                describeFrameRatingWindow(topmost),
                            )
                            (context as? Activity)?.runOnUiThread {
                                rating.reset()
                                rating.visibility = View.VISIBLE
                            }
                        }

                        override fun onUpdateWindowContent(window: Window) {
                            if (!xServerState.value.winStarted && window.isApplicationWindow()) {
                                if (shouldShowMouseCursor()) renderer?.setCursorVisible(true)
                                xServerState.value.winStarted = true
                            }
                            if (!getxServer().isFlatPresentationEnabled) return
                            if (frameRatingWindowId == -1 && window.isApplicationWindow()) {
                                refreshFrameRatingTracking("content-update")
                            }
                            if (window.id == frameRatingWindowId) {
                                ui.frameRating?.update(SystemClock.elapsedRealtime())
                            }
                        }

                        override fun onModifyWindowProperty(window: Window, property: Property) {
                            if (window.id == frameRatingWindowId || window.isApplicationWindow()) {
                                refreshFrameRatingTracking("property:${property.nameAsString()}")
                            }
                        }

                        override fun onMapWindow(window: Window) {
                            if (getxServer().isDesktopWindow(window)) refreshTouchTransform()
                            if (LinuxFexHybrid.isEnabled(container)) rememberX64WindowProcess(window)
                            Timber.i(
                                "onMapWindow:" +
                                        "\n\twindowName: ${window.name}" +
                                        "\n\twindowClassName: ${window.className}" +
                                        "\n\tprocessId: ${window.processId}" +
                                        "\n\thasParent: ${window.parent != null}" +
                                        "\n\tchildrenSize: ${window.children.size}",
                            )
                            refreshFrameRatingTracking("map-window")
                            ui.win32AppWorkarounds?.applyWindowWorkarounds(window)
                            onWindowMapped?.invoke(context, window)
                        }

                        override fun onUnmapWindow(window: Window) {
                            if (getxServer().isDesktopWindow(window)) refreshTouchTransform()
                            Timber.i(
                                "onUnmapWindow:" +
                                        "\n\twindowName: ${window.name}" +
                                        "\n\twindowClassName: ${window.className}" +
                                        "\n\tprocessId: ${window.processId}" +
                                        "\n\thasParent: ${window.parent != null}" +
                                        "\n\tchildrenSize: ${window.children.size}",
                            )
                            refreshFrameRatingTracking("unmap-window")
                            startExitWatchForUnmappedGameWindow(window)
                            onWindowUnmapped?.invoke(window)
                        }

                        override fun onChangeWindowZOrder(window: Window) {
                            refreshFrameRatingTracking("z-order")
                        }

                        override fun onUpdateWindowGeometry(window: Window, resized: Boolean) {
                            if (resized && getxServer().isDesktopWindow(window)) refreshTouchTransform()
                            if (window.id == frameRatingWindowId || window.isApplicationWindow()) {
                                refreshFrameRatingTracking(if (resized) "geometry-resize" else "geometry-move")
                            }
                        }
                    }
                getxServer().windowManager.addOnWindowModificationListener(wmListener)
                ui.windowModificationListener = wmListener
                mainRoot.tag = XServerViewReleaseBinding(this, wmListener, screenWidth = screenWidth)

                if (PluviaApp.xEnvironment == null) {
                    // Launch all blocking wine setup operations on a background thread to avoid blocking main thread
                    val setupExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                        Thread(r, "WineSetup-Thread").apply { isDaemon = false }
                    }

                    setupExecutor.submit {
                        try {
                            val containerManager = ContainerManager(context)
                            // Configure WinHandler with container's input API settings
                            val handler = getxServer().winHandler
                            if (container.inputType !in 0..3) {
                                container.inputType = PreferredInputApi.BOTH.ordinal
                                container.saveData()
                            }
                            handler.setPreferredInputApi(PreferredInputApi.values()[container.inputType])
                            handler.setDInputMapperType(container.dinputMapperType)
                            handler.setVibrationIntensity(container.getExtra("vibrationIntensity", "100").toIntOrNull() ?: 100)
                            if (container.isDisableMouseInput()) {
                                PluviaApp.touchpadView?.setTouchscreenMouseDisabled(true)
                            } else if (container.isTouchscreenMode()) {
                                PluviaApp.touchpadView?.setTouchscreenMode(true)
                                // Apply per-game gesture configuration
                                val gestureConfig = app.gamenative.data.TouchGestureConfig.fromJson(container.getGestureConfig())
                                PluviaApp.touchpadView?.setGestureConfig(gestureConfig)
                            }
                            Timber.d("WinHandler configured: preferredInputApi=%s, dinputMapperType=0x%02x", PreferredInputApi.values()[container.inputType], container.dinputMapperType)
                            // Timber.d("1 Container drives: ${container.drives}")
                            containerManager.activateContainer(container)
                            // Timber.d("2 Container drives: ${container.drives}")
                            val imageFs = ImageFs.find(context)

                            taskAffinityMask = ProcessHelper.getAffinityMask(container.getCPUList(true)).toShort().toInt()
                            taskAffinityMaskWoW64 = ProcessHelper.getAffinityMask(container.getCPUListWoW64(true)).toShort().toInt()
                            ui.win32AppWorkarounds?.setTaskAffinityMasks(taskAffinityMask, taskAffinityMaskWoW64)
                            // A list counts as set only when it differs from the default, so a container
                            // saved with the defaults keeps today's behaviour.
                            val explicitMask = explicitAffinityMask(container.getCPUList(false), Container.getFallbackCPUList(), Container.getAllCPUList())
                            val explicitMaskWoW64 = explicitAffinityMask(container.getCPUListWoW64(false), Container.getFallbackCPUListWoW64())
                            ui.win32AppWorkarounds?.setExplicitTaskAffinityMaskWoW64(explicitMaskWoW64)
                            if (isGamescopeSession) {
                                ContainerAffinity.arm(
                                    getxServer().winHandler,
                                    explicitMask,
                                    ContainerAffinity.gamescopeMaskWoW64(explicitMask, explicitMaskWoW64),
                                )
                            } else {
                                ContainerAffinity.disarm()
                            }
                            containerVariantChanged = hasContainerVariantChanged(container, imageFs)
                            firstTimeBoot = container.getExtra("appVersion").isEmpty() || containerVariantChanged
                            needsUnpacking = container.isNeedsUnpacking
                            Timber.i("First time boot: $firstTimeBoot")

                            val wineVersion = container.wineVersion
                            Timber.i("Wine version is: $wineVersion")
                            val contentsManager = ContentsManager(context)
                            contentsManager.syncContents()
                            val wineInfo = WineInfo.fromIdentifier(context, contentsManager, wineVersion)
                            Timber.i("Wine info is: $wineInfo")
                            xServerState.value = xServerState.value.copy(wineInfo = wineInfo)
                            Timber.i("xServerState.value.wineInfo is: " + xServerState.value.wineInfo)
                            Timber.i("WineInfo.MAIN_WINE_VERSION is: " + WineInfo.MAIN_WINE_VERSION)
                            Timber.i("Wine path for wineinfo is " + xServerState.value.wineInfo.path)

                            if (!xServerState.value.wineInfo.isMainWineVersion()) {
                                Timber.i("Settings wine path to: ${xServerState.value.wineInfo.path}")
                                imageFs.setWinePath(xServerState.value.wineInfo.path)
                            } else {
                                imageFs.setWinePath(imageFs.rootDir.path + "/opt/wine")
                            }

                            val onExtractFileListener = if (!xServerState.value.wineInfo.isWin64) {
                                object : OnExtractFileListener {
                                    override fun onExtractFile(destination: File?, size: Long): File? {
                                        return destination?.path?.let {
                                            if (it.contains("system32/")) {
                                                null
                                            } else {
                                                File(it.replace("syswow64/", "system32/"))
                                            }
                                        }
                                    }
                                }
                            } else {
                                null
                            }

                            vkbasaltConfig = buildVkBasaltConfig(
                                effect = container.getExtra("sharpnessEffect", "None"),
                                sharpnessLevel = container.getExtra("sharpnessLevel", "100").toIntOrNull() ?: 100,
                                sharpnessDenoise = container.getExtra("sharpnessDenoise", "100").toIntOrNull() ?: 100,
                            )

                            Timber.i("Doing things once")
                            val envVars = EnvVars()
                            RedistInstallerExtractor.clearCache()
                            // Game fixes first, on this session's container: launch prep applied them to a
                            // copy loaded earlier, and merging into or saving this older copy would drop
                            // what they set (e.g. Black Ops' native "xaudio" component) before it is installed.
                            try {
                                GameFixesRegistry.applyFor(context, appId, container)
                            } catch (e: Exception) {
                                Timber.tag("GameFixes").w(e, "Game fixes failed before wine setup")
                            }
                            // After the game fixes (they can preset the effects). Stacked post-processing effects go
                            // through a vkBasalt config file, which also
                            // carries the Sharpness effect; with none selected the inline config stays as is.
                            VkBasaltEffects.writeConfigFile(
                                context,
                                container.id,
                                container.getExtra(VkBasaltEffects.EXTRA, ""),
                                container.getExtra("sharpnessEffect", "None"),
                                container.getExtra("sharpnessLevel", "100").toIntOrNull() ?: 100,
                                container.getExtra("sharpnessDenoise", "100").toIntOrNull() ?: 100,
                            )?.let { file ->
                                envVars.put("ENABLE_VKBASALT", "1")
                                envVars.put("VKBASALT_CONFIG_FILE", file.absolutePath)
                                // the bionic launcher swaps in GameNative's vkBasalt (depth capture) for this
                                envVars.put(VkBasaltEffects.ENV_MARKER, "1")
                                vkbasaltConfig = ""
                            }
                            RedistComponents.applyForLaunch(container, appId)

                            runBlocking {
                                setupWineSystemFiles(
                                    context,
                                    firstTimeBoot,
                                    ui.xServerView!!.getxServer().screenInfo,
                                    xServerState,
                                    container,
                                    containerManager,
                                    envVars,
                                    contentsManager,
                                    onExtractFileListener,
                                    gameSession = !bootToContainer,
                                )
                            }
                            if (isGamescopeSession) {
                                runBlocking {
                                    var lastPercent = -1
                                    GamescopePayload.ensure(context) { progress ->
                                        val percent = (progress * 100).toInt()
                                        if (percent != lastPercent) {
                                            lastPercent = percent
                                            Timber.d("Downloading gamescope payload: $percent%")
                                        }
                                    }
                                }
                            }
                            if (NeuralscaleSettings.enabled(container)) {
                                runCatching { runBlocking { NeuralScalePayload.ensure(context) } }
                                    .onSuccess { payloadDir ->
                                        val filesDir = payloadDir.parentFile ?: context.filesDir
                                        if (NeuralscaleSettings.isNpu(NeuralscaleSettings.effectiveBackend(container, filesDir))) {
                                            NeuralScaleNpu.enable(payloadDir)
                                        }
                                    }
                                    .onFailure {
                                        Timber.w(
                                            it,
                                            "NeuralScale payload unavailable; launching without the upscaler",
                                        )
                                    }
                            }
                            if (xServerState.value.audioDriver == Container.AUDIO_DRIVER_GNAUDIO) {
                                GameNativeAudio.install(context, container, xServerState.value.wineInfo)
                            } else {
                                GameNativeAudio.uninstall(context)
                            }
                            extractArm64ecInputDLLs(context, container) // REQUIRED: Uses updated xinput1_3 main.c from x86_64 build, prevents crashes with 3+ players, avoids need for input shim dlls.

                            runBlocking {
                                extractGraphicsDriverFiles(
                                    context,
                                    xServerState.value.graphicsDriver,
                                    xServerState.value.dxwrapper,
                                    xServerState.value.dxwrapperConfig!!,
                                    container,
                                    envVars,
                                    firstTimeBoot,
                                    vkbasaltConfig,
                                    sessionDisplay,
                                )
                            }

                            changeWineAudioDriver(xServerState.value.audioDriver, container, ImageFs.find(context))
                            setImagefsContainerVariant(context, container)
                            PluviaApp.xEnvironment = setupXEnvironment(
                                context,
                                appId,
                                execArgs,
                                bootToContainer,
                                testGraphics,
                                diagnostics,
                                xServerState,
                                envVars,
                                container,
                                appLaunchInfo,
                                ui.xServerView!!.getxServer(),
                                containerVariantChanged,
                                sessionDisplay,
                                onGameLaunchError,
                                isOffline,
                            )

                            // Autostart performance driver after environment is set up
                            PowerManager.autoStart(container.rootDir)

                            // Pin game process to performance cores (CPUs 4-7)
                            container.executablePath
                                .substringAfterLast('/')
                                .substringAfterLast('\\')
                                .takeIf { it.isNotEmpty() }
                                ?.let { name ->
                                    // Remove .exe extension if present, then add it back
                                    val baseName = name.replace(Regex("\\.exe$", RegexOption.IGNORE_CASE), "")
                                    PowerManager.pinGameWithRetry(
                                        processName = "$baseName.exe",
                                        maxRetries = 10,
                                        retryDelayMs = 5000
                                    )
                                    Timber.tag("XServerScreen").i("Initiated CPU pinning for: $baseName.exe")
                                }

                            // Pin Background processes for better performance
                            PowerManager.pinBackgroundProcesses()

                            if (!PluviaApp.isActivityInForeground && !neverSuspend) {
                                PluviaApp.xEnvironment?.onPause()
                                if (manualResumeMode) {
                                    view.post {
                                        PluviaApp.isOverlayPaused = true
                                        Timber.d("Game paused after environment setup while app was backgrounded (manual resume required)")
                                    }
                                } else {
                                    Timber.d("Game paused after environment setup while app was backgrounded")
                                }
                            }
                        } catch (e: StaleLaunchException) {
                            // A newer launch owns the environment now; leave it and its UI alone.
                            Timber.w(e.message)
                        } catch (e: Exception) {
                            Timber.e(e, "Error during wine setup operations")
                            try {
                                PluviaApp.xEnvironment?.stopEnvironmentComponents()
                            } catch (cleanupEx: Exception) {
                                Timber.e(cleanupEx, "Error cleaning up environment after setup failure")
                            }
                            runCatching { NeuralScaleNpu.endSession() }
                                .onFailure { Timber.w(it, "Error releasing NPU session after setup failure") }
                            PluviaApp.xEnvironment = null
                            onGameLaunchError?.invoke("Failed to setup wine: ${e.message}")
                        } finally {
                            setupExecutor.shutdown()
                        }
                    }
                }
            }
            PluviaApp.xServerView = xServerView

            val gameHost = FrameLayout(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    portraitGameHostHeight(
                        isPortrait,
                        screenWidth,
                        frameLayout.height,
                        container.screenSize,
                    ),
                )
            }
            frameLayout.addView(gameHost)
            gameHost.addView(xServerView as View)
            (mainRoot.tag as? XServerViewReleaseBinding)?.let { binding ->
                binding.gameHost = gameHost
                val layoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    updatePortraitGameHostHeight(
                        gameHost,
                        isPortrait,
                        container.isPortraitBelowCutout,
                        screenWidth,
                        container.screenSize,
                    )
                }
                frameLayout.addOnLayoutChangeListener(layoutListener)
                binding.gameHostLayoutListener = layoutListener
                frameLayout.post {
                    updatePortraitGameHostHeight(
                        gameHost,
                        isPortrait,
                        container.isPortraitBelowCutout,
                        screenWidth,
                        container.screenSize,
                    )
                }
            }
            val touchpadHost = if (isPortrait) gameHost else frameLayout
            touchpadHost.addView(PluviaApp.touchpadView)

            PluviaApp.inputControlsManager = InputControlsManager(context)
            RadialMenuCoordinator.install(
                context = context,
                host = mainRoot,
                anchor = view,
                container = container,
                xServer = xServerView.getxServer(),
                showKeyboard = showSoftKeyboard,
                openQuickMenu = { ui.showQuickMenu = true },
                onSettingsVisibilityChanged = { visible ->
                    ui.keepPausedForEditor = visible
                    if (!visible) resumeIfAllowedAfterOverlay()
                },
            )

            // Store the loaded profile for auto-show logic later (declared outside apply block)
            var loadedProfile: ControlsProfile? = null

            // Create InputControlsView and add to FrameLayout
            val icView = InputControlsView(context).apply {
                // Configure InputControlsView
                setXServer(xServerView.getxServer())
                setTouchpadView(PluviaApp.touchpadView)
                setGyroSettings(GyroSettings.fromContainer(container))
                SessionWindowHints.requestUnbufferedInput(this)
                setGyroOverlaySuppressed(gyroOverlaySuppressed)

                // Load profile for this container
                val manager = PluviaApp.inputControlsManager
                val profiles = manager?.getProfiles(false) ?: listOf()
                PrefManager.init(context)

                if (profiles.isNotEmpty()) {
                    // Check if container has a custom profile associated
                    val profileIdStr = container.getExtra("profileId", "0")
                    val profileId = profileIdStr.toIntOrNull() ?: 0
                    Timber.d("=== Profile Loading Start ===")
                    Timber.d("Container: ${container.name}, ProfileID from extra: $profileId")

                    val customProfile = if (profileId != 0) manager?.getProfile(profileId) else null

                    val targetProfile = if (customProfile != null) {
                        // Use the custom profile associated with this container
                        Timber.d("Using CUSTOM profile: ${customProfile.name} (ID: ${customProfile.id})")
                        customProfile
                    } else {
                        // Use Profile 0 (Physical Controller Default) as fallback
                        val fallback = manager?.getProfile(0) ?: profiles.getOrNull(2) ?: profiles.first()
                        Timber.d("Using DEFAULT profile: ${fallback.name} (ID: ${fallback.id})")
                        fallback
                    }
                    Timber.d("Profile loaded successfully: ${targetProfile.name}")

                    // Load controllers for this profile
                    val controllers = targetProfile.loadControllers()
                    Timber.d("Controllers loaded: ${controllers.size} controller(s)")
                    controllers.forEachIndexed { index, controller ->
                        Timber.d("  [$index] ID: ${controller.id}, Name: ${controller.name}, Bindings: ${controller.controllerBindingCount}")
                    }

                    Timber.d("=== Profile Loading Complete ===")
                    setProfile(targetProfile)
                    PluviaApp.radialMenuCoordinator?.setProfile(targetProfile)

                    val radialMenuCoordinator = PluviaApp.radialMenuCoordinator
                    ui.physicalControllerHandler = PhysicalControllerHandler(
                        targetProfile,
                        xServerView.getxServer(),
                        gameBack,
                        onShowKeyboard = {
                            PluviaApp.inputControlsView?.triggerShowKeyboard()
                        },
                        onRadialMenuButtonStateChanged = radialMenuCoordinator?.let { coordinator ->
                            { isDown, commit -> coordinator.onRadialMenuButtonStateChanged(isDown, commit) }
                        },
                        onRadialMenuVectorChanged = radialMenuCoordinator?.let { it::onRadialMenuVectorChanged },
                        onGyroModifierChanged = { source, pressed ->
                            setGyroModifierPressed(source, pressed)
                        },
                        gyroStickMixer = { binding, isDown, offset, sourceKeyCode ->
                            updatePhysicalStickAndGetMixedValue(binding, isDown, offset, sourceKeyCode)
                        },
                        onMouseMovementChanged = { source, moving -> setPhysicalMouseMoving(source, moving) },
                    )
                    radialMenuCoordinator?.bindPhysicalControllerHandler(ui.physicalControllerHandler)


                    // Store profile for auto-show logic
                    loadedProfile = targetProfile
                }

                // Set overlay opacity from preferences if needed
                val opacity = PrefManager.getFloat("controls_opacity", InputControlsView.DEFAULT_OVERLAY_OPACITY)
                setOverlayOpacity(opacity)

                // Set container-level shooter mode
                setContainerShooterMode(container.isShooterMode)
                setShooterModeConfig(ui.currentShooterConfig)
            }
            PluviaApp.inputControlsView = icView

            // Wire SHOW_KEYBOARD binding callback for overlay control buttons
            icView.setShowKeyboardCallback {
                showSoftKeyboard(icView, "onscreen_keyboard_enabled_from_binding")
            }
            PluviaApp.radialMenuCoordinator?.bindInputControlsView(icView)

            xServerView.getxServer().winHandler.setInputControlsView(PluviaApp.inputControlsView)

            // Add InputControlsView (portrait: inside fixed-height container at bottom; landscape: overlay)
            if (isPortrait) {
                val controlsContainer = FrameLayout(context).apply {
                    setBackgroundColor(Color.BLACK)
                }
                mainRoot.addView(controlsContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, controlsHeightPortrait))
                controlsContainer.addView(icView)
            } else {
                frameLayout.addView(icView)
            }
            // Don't call hideInputControls() here - let the auto-show logic below handle visibility
            // so that the view gets measured/laid out and has valid dimensions for element loading

            // Auto-show on-screen controls after the view has been laid out and has proper dimensions
            icView.post {
                Timber.d("Auto-show logic running - view dimensions: ${icView.width}x${icView.height}")
                loadedProfile?.let { profile ->
                    // Load elements if not already loaded (view has dimensions now)
                    if (!profile.isElementsLoaded) {
                        Timber.d("Loading profile elements for auto-show")
                        profile.loadElements(icView)
                    }

                    // Only auto-show if profile has on-screen elements
                    Timber.d("Profile has ${profile.elements.size} elements loaded")
                    if (profile.elements.isNotEmpty()) {
                        // Check for ACTUAL physically connected controllers, not just saved bindings
                        val controllerManager = ControllerManager.getInstance()
                        controllerManager.scanForDevices()
                        val hasPhysicalController = controllerManager.getDetectedDevices().isNotEmpty()

                        // Determine if controls should be shown based on priority:
                        // 1. If touchscreen mode is true → always hide
                        // 2. Else if physical controller detected → hide
                        // 3. Else if physical mouse/keyboard detected → hide
                        // 4. Else → show
                        val shouldShowControls = when {
                            container.isTouchscreenMode -> false
                            ui.hasPhysicalController -> false
                            ui.hasPhysicalKeyboard || ui.hasPhysicalMouse -> false
                            else -> true
                        }

                        if (shouldShowControls) {
                            Timber.d("Auto-showing onscreen controls")
                            showInputControls(profile, xServerView.getxServer().winHandler, container)
                            ui.areControlsVisible = true
                        } else {
                            Timber.d("Hiding onscreen controls")
                            hideInputControls()
                            ui.areControlsVisible = false
                        }
                    } else {
                        Timber.w("Profile has no elements - cannot auto-show controls")
                    }
                }
            }
            ui.frameRating = FrameRating(context)
            ui.frameRating?.setVisibility(View.GONE)

            if (isX11Display) {
                // X11 arm: the renderer's present callbacks tick this widget (unchanged).
                xServerView.renderer.setFrameRating(ui.frameRating)
            } else {
                // Gamescope arm: the renderer never presents under gamescope, so the daemon's per-published-frame
                // upcall ticks this widget instead — register it with the integration object that owns that
                // upcall.
                GameNativeDrm.setFrameRating(ui.frameRating)
            }

            if (ui.isPerformanceHudEnabled) {
                frameLayout.post {
                    updatePerformanceHud(true)
                }
            }

            if (container.isDisableMouseInput){
                PluviaApp.touchpadView?.setTouchscreenMouseDisabled(true);
            }

            mainRoot

            // } else {
            //     Log.d("XServerScreen", "Creating XServerView without creating XServer")
            //     xServerView = XServerView(context, PluviaApp.xServer)
            // }
            // xServerView
        },
        update = { view ->
            ui.gameRoot = view
            val binding = view.tag as? XServerViewReleaseBinding
            val gameHost = binding?.gameHost
            if (binding != null && gameHost != null) {
                updatePortraitGameHostHeight(
                    gameHost,
                    isPortrait,
                    container.isPortraitBelowCutout,
                    binding.screenWidth,
                    container.screenSize,
                )
            }
        },
        onRelease = { view ->
            PluviaApp.inputControlsView?.setGyroForeground(false)
            ui.gameRoot = null
            removePerformanceHud()
            ui.performanceHudHost = null
            shouldTrackDisplayedFrames.set(false)
            ShmFramePacer.setFrameRateLimit(0)

            // FrameRating teardown (gamescope)
            if (!isX11Display) {
                GameNativeDrm.setFrameRating(null)
            }

            // A view released without exit() (the activity-destroyed fallback, a restart) still ends
            // the session, so the panel listener goes with it; exit() calls this too, harmlessly.
            releasePanelRefreshListener()
            GamescopePanelMode.clear(activity)

            val releaseBinding = view.tag as? XServerViewReleaseBinding
            releaseBinding?.let { binding ->
                // Remove the WindowManager listener associated with the released AndroidView.
                binding.xServerView.renderer.setOnFrameRenderedListener(null)

                // FrameRating teardown (x11)
                if (isX11Display) {
                    binding.xServerView.renderer.setFrameRating(null)
                }

                binding.xServerView.getxServer().windowManager.removeOnWindowModificationListener(binding.windowModificationListener)
                binding.gameHostLayoutListener?.let { listener ->
                    (binding.gameHost?.parent as? View)?.removeOnLayoutChangeListener(listener)
                }
                if (PluviaApp.xServerView === binding.xServerView) {
                    PluviaApp.xServerView = null
                }
            }
            view.tag = null
        },
    )
        }

        // Click highlight overlay (gesture overhaul)
        if (ui.currentGestureConfig.showClickHighlight && clickHighlightPoints.isNotEmpty()) {
            app.gamenative.ui.component.ClickHighlightOverlay(points = clickHighlightPoints)
        }

        // Debug gesture name overlay (gesture overhaul)
        if (ui.currentGestureConfig.showGestureDebugOverlay && ui.debugGestureName.isNotEmpty()) {
            LaunchedEffect(ui.debugGestureKey) {
                kotlinx.coroutines.delay(1200)
                ui.debugGestureName = ""
            }
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 48.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                androidx.compose.material3.Text(
                    text = ui.debugGestureName,
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 18.sp,
                    modifier = Modifier
                        .background(
                            androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Floating toolbar for edit mode (always visible in edit mode)
        if (ui.isEditMode && ui.areControlsVisible) {
            EditModeToolbar(
                onAdd = {
                    if (PluviaApp.inputControlsView?.addElement() == true) {
                        // Element was added, refresh the view
                        PluviaApp.inputControlsView?.invalidate()
                    }
                },
                onEdit = {
                    val selectedElement = PluviaApp.inputControlsView?.getSelectedElement()
                    if (selectedElement != null) {
                        ui.elementToEdit = selectedElement
                        ui.showElementEditor = true
                    }
                },
                onDelete = {
                    PluviaApp.inputControlsView?.removeElement()
                },
                onSave = {
                    // Save profile changes
                    PluviaApp.inputControlsView?.profile?.save()
                    PluviaApp.inputControlsView?.onControlsProfileContentChanged(false)
                    // Clear snapshot since changes were accepted
                    ui.elementPositionsSnapshot = emptyMap()
                    // Exit edit mode
                    ui.isEditMode = false
                    PluviaApp.inputControlsView?.setEditMode(false)
                    // Force redraw on next frame to ensure grid is removed
                    PluviaApp.inputControlsView?.post {
                        PluviaApp.inputControlsView?.invalidate()
                    }
                    ui.keepPausedForEditor = false
                    resumeIfAllowedAfterOverlay()
                },
                onClose = {
                    // Restore element positions from snapshot (cancel behavior)
                    if (ui.elementPositionsSnapshot.isNotEmpty()) {
                        ui.elementPositionsSnapshot.forEach { (element, position) ->
                            element.setX(position.first)
                            element.setY(position.second)
                        }
                        ui.elementPositionsSnapshot = emptyMap()
                    }

                    // Exit edit mode without saving
                    ui.isEditMode = false
                    PluviaApp.inputControlsView?.setEditMode(false)
                    // Force redraw on next frame to ensure grid is removed
                    PluviaApp.inputControlsView?.post {
                        PluviaApp.inputControlsView?.profile?.loadElements(PluviaApp.inputControlsView)
                        PluviaApp.inputControlsView?.profile?.save()
                        PluviaApp.inputControlsView?.invalidate()
                    }
                    ui.keepPausedForEditor = false
                    resumeIfAllowedAfterOverlay()
                },
            )
        }

        QuickMenu(
            isVisible = ui.showQuickMenu,
            onDismiss = dismissOverlayMenu,
            onItemSelected = onQuickMenuItemSelected,
            renderer = ui.xServerView?.renderer as? VulkanRenderer,
            glRenderer = ui.xServerView?.renderer as? GLRenderer,
            container = container,
            isGamescopeSession = isGamescopeSession,
            wineProcesses = ui.quickMenuWineProcesses,
            isWineProcessesLoading = ui.quickMenuWineProcessesLoading,
            onToolsVisibilityChanged = { ui.quickMenuToolsVisible = it },
            onEndWineProcess = { process ->
                val killed = runCatching {
                    ProcessHelper.killProcess(process.pid)
                }.onFailure { error ->
                    Timber.w(error, "Failed to kill Wine process pid=%d", process.pid)
                }.isSuccess

                if (killed) {
                    ui.quickMenuWineProcesses = ui.quickMenuWineProcesses.filterNot { it.pid == process.pid }
                }
            },
            performance = PerformanceQuickMenuState(
                hudEnabled = ui.isPerformanceHudEnabled,
                hudConfig = ui.performanceHudConfig,
                fpsLimiterEnabled = fpsLimiterEnabled,
                fpsLimiterTarget = fpsLimiterTarget,
                fpsLimiterMax = ui.detectedMaxRefreshRateHz,
                onHudConfigChanged = ::applyPerformanceHudConfig,
                onFpsLimiterEnabledChanged = ::applyFpsLimiterEnabled,
                onFpsLimiterChanged = ::applyFpsLimiterTarget,
            ),
            hasPhysicalController = ui.hasPhysicalController,
            isTouchscreenModeActive = ui.isTouchscreenModeActive,
            onTouchGestureSettingsClick = {
                ui.currentGestureConfig = app.gamenative.data.TouchGestureConfig.fromJson(container.gestureConfig)
                ui.showTouchGestureDialog = true
            },
            isShooterModeActive = ui.isShooterModeActive,
            onShooterModeSettingsClick = {
                ui.currentShooterConfig = ShooterModeConfig.fromJson(container.shooterConfig)
                ui.showShooterModeDialog = true
            },
            activeToggleIds = buildSet {
                if (ui.areControlsVisible) add(QuickMenuAction.INPUT_CONTROLS)
                if (ui.isTouchscreenModeActive) add(QuickMenuAction.TOUCHSCREEN_MODE)
                if (ui.isShooterModeActive) add(QuickMenuAction.SHOOTER_MODE)
                if (ui.isDisableMouseInput) add(QuickMenuAction.DISABLE_MOUSE)
            },
            // LSFG hot-reload (tab only visible when enabled in container settings)
            lsfg = LsfgQuickMenuState(
                isAvailable = isLsfgAvailable,
                multiplier = lsfgMultiplier,
                flowScale = lsfgFlowScale,
                performanceMode = lsfgPerformanceMode,
                onMultiplierChanged = ::applyLsfgMultiplier,
                onFlowScaleChanged = ::applyLsfgFlowScale,
                onPerformanceModeChanged = ::applyLsfgPerformanceMode,
            ),
            onAnimationComplete = { isMenuVisible ->
                if (isMenuVisible) {
                    pauseForOverlayIfAllowed()
                } else {
                    if (ui.shouldForceResumeOnMenuClose) {
                        forceResumeIfSuspended()
                        ui.shouldForceResumeOnMenuClose = false
                    } else if (!ui.keepPausedForEditor) {
                        resumeIfAllowedAfterOverlay()
                    }
                }
            },
        )

        if (ui.showQuickMenu && PrefManager.showControllerDebugMenu) {
            ControllerSlotStatusOverlay(
                container = container,
                areControlsVisible = ui.areControlsVisible,
                refreshKey = ui.controllerSlotStatusVersion,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp),
            )
        }

        if (manualResumeMode && PluviaApp.isOverlayPaused && !ui.showQuickMenu && !ui.keepPausedForEditor) {
            ManualResumeOverlay(onResume = ::resumeFromManualButton)
        }
    }

    // Element Editor Dialog
    if (ui.showElementEditor && ui.elementToEdit != null && PluviaApp.inputControlsView != null) {
        app.gamenative.ui.component.dialog.ElementEditorDialog(
            element = ui.elementToEdit!!,
            view = PluviaApp.inputControlsView!!,
            onDismiss = {
                ui.showElementEditor = false
                // Keep edit mode active so user can edit other elements
            },
            onSave = {
                ui.showElementEditor = false
                // Keep edit mode active so user can edit other elements
            }
        )
    }

    // Touch Gesture Settings Dialog
    if (ui.showTouchGestureDialog) {
        app.gamenative.ui.component.dialog.TouchGestureSettingsDialog(
            gestureConfig = ui.currentGestureConfig,
            onDismiss = { ui.showTouchGestureDialog = false },
            onSave = { newConfig ->
                ui.currentGestureConfig = newConfig
                container.setGestureConfig(newConfig.toJson())
                container.saveData()
                PluviaApp.touchpadView?.setGestureConfig(newConfig)
                applyMouseCursorVisibility()
                ui.showTouchGestureDialog = false
            },
        )
    }

    if (ui.showShooterModeDialog) {
        app.gamenative.ui.component.dialog.ShooterModeSettingsDialog(
            shooterConfig = ui.currentShooterConfig,
            defaultJoystickOpacity = PrefManager.getFloat(
                "controls_opacity",
                InputControlsView.DEFAULT_OVERLAY_OPACITY,
            ),
            onDismiss = { ui.showShooterModeDialog = false },
            onSave = { newConfig ->
                ui.currentShooterConfig = newConfig
                container.setShooterConfig(newConfig.toJson())
                container.saveData()
                PluviaApp.inputControlsView?.setShooterModeConfig(newConfig)
                ui.showShooterModeDialog = false
            },
        )
    }

    if (showPlayingBlockedDialog) {
        val remoteName = playingBlockedRemoteName ?: stringResource(R.string.main_app_running_unknown_game)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text(text = stringResource(R.string.main_app_running_title)) },
            text = { Text(text = stringResource(R.string.main_app_running_message, remoteName)) },
            confirmButton = {
                TextButton(onClick = {
                    showPlayingBlockedDialog = false
                    playingBlockedRemoteName = null
                    SteamService.clearPlayingConflict()
                    scope.launch {
                        SteamService.kickPlayingSession(onlyGame = true)
                    }
                }) {
                    Text(text = stringResource(R.string.main_play_anyway))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPlayingBlockedDialog = false
                    playingBlockedRemoteName = null
                    exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "playing_blocked")
                }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
        )
    }

    steamHostFailure?.let { message ->
        val closeSession = {
            steamHostFailure = null
            exit(ui.xServerView?.getxServer()?.winHandler, ui.frameRating, currentAppInfo, container, appId, onExit, navigateBack, "steamhost_failed")
        }
        MessageDialog(
            visible = true,
            onDismissRequest = closeSession,
            onDismissClick = closeSession,
            dismissBtnText = stringResource(R.string.ok),
            title = stringResource(R.string.library_source_steam),
            message = message,
        )
    }

    // Physical Controller bindings editor or stick settings page
    if (ui.physicalControllerDialogMode != PHYSICAL_CONTROLLER_DIALOG_NONE) {
        // Get profile from container settings, not from InputControlsView
        // (InputControlsView.profile is null when on-screen controls are hidden)
        val manager = PluviaApp.inputControlsManager ?: InputControlsManager(context)
        val profile = try {
            ControlProfileService.ensureWorkingProfile(context, container, manager)
        } catch (e: Exception) {
            Timber.e(e, "Failed to create working controls profile for ${container.name}")
            null
        }

        if (profile != null) {
            when (ui.physicalControllerDialogMode) {
                PHYSICAL_CONTROLLER_DIALOG_BINDINGS -> {
                    androidx.compose.ui.window.Dialog(
                        onDismissRequest = {
                            ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_NONE
                            ui.keepPausedForEditor = false
                            resumeIfAllowedAfterOverlay()
                        }
                    ) {
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.95f))
                        ) {
                            app.gamenative.ui.component.dialog.PhysicalControllerConfigSection(
                                profile = profile,
                                onDismiss = {
                                    ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_NONE
                                    ui.keepPausedForEditor = false
                                    resumeIfAllowedAfterOverlay()
                                },
                                onSave = {
                                    // Ensure controllersLoaded is true before saving
                                    // (addController sets the flag even if controller already exists)
                                    profile.addController("*")

                                    // Save profileId to container so it persists across launches
                                    container.putExtra("profileId", profile.id.toString())
                                    container.saveData()

                                    profile.loadControllers()

                                    // Keep gyro and binding inspection on the reloaded profile without
                                    // unintentionally showing controls that were hidden for a controller.
                                    PluviaApp.inputControlsView?.setProfilePreservingOverlayVisibility(profile)
                                    PluviaApp.radialMenuCoordinator?.setProfile(profile)
                                    ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_NONE
                                    ui.keepPausedForEditor = false
                                    resumeIfAllowedAfterOverlay()
                                }
                            )
                        }
                    }
                }

                PHYSICAL_CONTROLLER_DIALOG_SETTINGS -> {
                    app.gamenative.ui.component.dialog.PhysicalControllerSettingsDialog(
                        profile = profile,
                        onDismiss = {
                            ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_NONE
                        },
                        onSave = saveSettings@{
                            if (!profile.save()) {
                                Timber.e("Failed to save physical controller stick settings for ${profile.name}")
                                return@saveSettings false
                            }
                            PluviaApp.inputControlsView?.setProfilePreservingOverlayVisibility(profile)
                            PluviaApp.radialMenuCoordinator?.setProfile(profile)
                            ui.physicalControllerDialogMode = PHYSICAL_CONTROLLER_DIALOG_NONE
                            true
                        },
                    )
                }
            }
        }
    }

    // var ranSetup by rememberSaveable { mutableStateOf(false) }
    // LaunchedEffect(lifecycleOwner) {
    //     if (!ranSetup) {
    //         ranSetup = true
    //
    //
    //     }
    // }
}

/** Lives outside XServerScreen because that composable sits at the dex verifier's 255-register
 * limit — its FocusRequester/effect locals tripped a runtime VerifyError when inlined there. */

// The game surface is not a text editor, so showSoftInput() would not open the IME; only the
// legacy forced toggle does. The toggle stays the first try (it also hides an open keyboard); if it
// was meant to open the keyboard and nothing appeared, ask through the window insets API instead.
@Suppress("DEPRECATION")
private fun forceShowIme(imm: InputMethodManager, anchor: View) {
    val wasVisible = ViewCompat.getRootWindowInsets(anchor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
    if (wasVisible || Build.VERSION.SDK_INT < 30) return
    anchor.postDelayed({
        if (anchor.windowToken == null) return@postDelayed
        val visible = ViewCompat.getRootWindowInsets(anchor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (!visible) {
            val target = anchor.rootView?.findFocus() ?: anchor
            runCatching { target.windowInsetsController?.show(WindowInsets.Type.ime()) }
                .onFailure { Timber.w(it, "IME show via insets failed") }
        }
    }, IME_SHOW_FALLBACK_DELAY_MS)
}

private const val IME_SHOW_FALLBACK_DELAY_MS = 300L

@Composable
private fun ManualResumeOverlay(onResume: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .background(
                    color = androidx.compose.ui.graphics.Color.White,
                    shape = androidx.compose.foundation.shape.CircleShape,
                )
                .clickable(onClick = onResume),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = stringResource(R.string.resume_game),
                tint = androidx.compose.ui.graphics.Color.Black,
                modifier = Modifier.size(40.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditModeToolbar(
    onAdd: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    var toolbarOffsetX by remember { mutableStateOf(0f) }
    var toolbarOffsetY by remember { mutableStateOf(0f) }
    val density = LocalDensity.current

    Box(
        contentAlignment = androidx.compose.ui.Alignment.TopCenter,
        modifier = Modifier
            .offset(x = toolbarOffsetX.dp, y = toolbarOffsetY.dp)
            .fillMaxWidth()
            .wrapContentHeight()
            .padding(top = 16.dp)
            .pointerInput(density) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    toolbarOffsetX += dragAmount.x / density.density
                    toolbarOffsetY += dragAmount.y / density.density
                }
            }
    ) {
        Row(
            modifier = Modifier
                .wrapContentSize()
                .background(
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Drag handle indicator
            Icon(
                imageVector = Icons.Default.Menu,
                contentDescription = "Drag to move",
                tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f),
                modifier = Modifier.padding(end = 4.dp)
            )

            // Add button
            TextButton(onClick = onAdd) {
                Icon(Icons.Default.Add, contentDescription = "Add", tint = androidx.compose.ui.graphics.Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.add), color = androidx.compose.ui.graphics.Color.White)
            }

            // Edit button
            TextButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = androidx.compose.ui.graphics.Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.edit), color = androidx.compose.ui.graphics.Color.White)
            }

            // Delete button
            TextButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = androidx.compose.ui.graphics.Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.delete), color = androidx.compose.ui.graphics.Color.White)
            }

            // Save button
            TextButton(onClick = onSave) {
                Icon(Icons.Default.Check, contentDescription = "Save", tint = androidx.compose.ui.graphics.Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.save), color = androidx.compose.ui.graphics.Color.White)
            }

            // Close button
            TextButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = androidx.compose.ui.graphics.Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.close), color = androidx.compose.ui.graphics.Color.White)
            }
        }
    }
}

private fun showInputControls(profile: ControlsProfile, winHandler: WinHandler, container: Container) {
    PluviaApp.radialMenuCoordinator?.setProfile(profile)

    PluviaApp.inputControlsView?.let { icView ->
        icView.setContainerShooterMode(container.isShooterMode)
        icView.setShooterModeConfigJson(container.getShooterConfig())
        // Check if we need to load/reload elements with valid dimensions
        if (!profile.isElementsLoaded || icView.width == 0 || icView.height == 0) {
            if (icView.width == 0 || icView.height == 0) {
                // View has no dimensions yet - wait for layout before loading elements
                Timber.d("Deferring element loading until view has dimensions")
                icView.post {
                    Timber.d("Loading elements after layout: ${icView.width}x${icView.height}")
                    profile.loadElements(icView)
                    icView.setProfile(profile)
                    icView.setShowTouchscreenControls(true)
                    icView.setVisibility(View.VISIBLE)
                    icView.requestFocus()
                    icView.invalidate()
                    ensureVirtualGamepadSlot(profile, container, winHandler)
                    winHandler.refreshControllerMappings()
                }
            } else {
                // View has dimensions but elements not loaded - load them now
                Timber.d("Loading elements with dimensions: ${icView.width}x${icView.height}")
                profile.loadElements(icView)
                icView.setProfile(profile)
                icView.setShowTouchscreenControls(true)
                icView.setVisibility(View.VISIBLE)
                icView.requestFocus()
                icView.invalidate()
                ensureVirtualGamepadSlot(profile, container, winHandler)
                winHandler.refreshControllerMappings()
            }
        } else {
            // Elements already loaded with valid dimensions - just show
            Timber.d("Elements already loaded, showing controls")
            icView.setProfile(profile)
            icView.setShowTouchscreenControls(true)
            icView.setVisibility(View.VISIBLE)
            icView.requestFocus()
            icView.invalidate()
            ensureVirtualGamepadSlot(profile, container, winHandler)
            winHandler.refreshControllerMappings()
        }
    }

    PluviaApp.touchpadView?.setSensitivity(profile.cursorSpeed)

}

private fun loadInputControlsProfilePreservingVisibility(
    profile: ControlsProfile,
    winHandler: WinHandler?,
) {
    PluviaApp.inputControlsView?.let { controlsView ->
        controlsView.post {
            profile.loadElements(controlsView)
            controlsView.setProfilePreservingOverlayVisibility(profile)
            controlsView.invalidate()
            winHandler?.refreshControllerMappingsForHotplug()
        }
    }
}

private fun ensureVirtualGamepadSlot(
    profile: ControlsProfile,
    container: Container,
    winHandler: WinHandler,
) {
    if (container.containerVariant.equals(Container.BIONIC) && profile.isVirtualGamepad()) {
        val controllerManager: ControllerManager = ControllerManager.getInstance()

        // Ensure Player 1 slot is enabled so a vjoy device is created for it.
        controllerManager.setSlotEnabled(0, true)

        // Clear any physical device from P1 to prevent conflicts.
        controllerManager.unassignSlot(0)

        // Tell WinHandler to update its internal state.
        winHandler.refreshControllerMappings()
    }
}

private fun hideInputControls() {
    PluviaApp.inputControlsView?.setShowTouchscreenControls(false)
    PluviaApp.inputControlsView?.setVisibility(View.GONE)
    PluviaApp.inputControlsView?.hideProfileForOverlay()
    PluviaApp.xServerView?.getxServer()?.winHandler?.refreshControllerMappingsForHotplug()

    PluviaApp.touchpadView?.setSensitivity(ControlsProfile.DEFAULT_CURSOR_SPEED)
    PluviaApp.touchpadView?.setPointerButtonLeftEnabled(true)
    PluviaApp.touchpadView?.setPointerButtonRightEnabled(true)
    PluviaApp.touchpadView?.isEnabled()?.let {
        if (!it) {
            PluviaApp.touchpadView?.setEnabled(true)
            PluviaApp.xServerView?.getRenderer()?.setCursorVisible(true)
        }
    }
    PluviaApp.inputControlsView?.invalidate()
}

@Composable
private fun ControllerSlotStatusOverlay(
    container: Container,
    areControlsVisible: Boolean,
    refreshKey: Int,
    modifier: Modifier = Modifier,
) {
    var listenerRefreshKey by remember { mutableIntStateOf(0) }
    val controllerManager = remember { ControllerManager.getInstance() }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    DisposableEffect(controllerManager) {
        val listener = ControllerManager.OnSlotsChangedListener {
            mainHandler.post {
                listenerRefreshKey++
            }
        }
        controllerManager.addOnSlotsChangedListener(listener)
        onDispose {
            controllerManager.removeOnSlotsChangedListener(listener)
        }
    }

    val snapshot = remember(
        controllerManager,
        container.containerVariant,
        container.inputType,
        areControlsVisible,
        refreshKey,
        listenerRefreshKey,
    ) {
        buildControllerStatusSnapshot(
            controllerManager = controllerManager,
            container = container,
            areControlsVisible = areControlsVisible,
        )
    }

    Surface(
        modifier = modifier
            .widthIn(min = 320.dp, max = 440.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.78f),
        contentColor = androidx.compose.ui.graphics.Color.White,
        border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.18f)),
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = null,
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Controller slots",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = snapshot.guestApi,
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                snapshot.slots.forEach { slot ->
                    ControllerSlotRow(slot)
                }
            }

            HorizontalDivider(color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f))

            Text(
                text = "Connected controllers",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.86f),
            )
            if (snapshot.connectedControllers.isEmpty()) {
                Text(
                    text = "None detected",
                    style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.64f),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    snapshot.connectedControllers.forEach { controller ->
                        ConnectedControllerRow(controller)
                    }
                }
            }
        }
    }
}

@Composable
private fun ControllerSlotRow(slot: ControllerSlotUiState) {
    val accent = when {
        slot.status == "Connected" -> androidx.compose.ui.graphics.Color(0xFF8BD67D)
        slot.enabled -> androidx.compose.ui.graphics.Color(0xFFFFC857)
        else -> androidx.compose.ui.graphics.Color.White.copy(alpha = 0.44f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "P${slot.slotIndex + 1}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = accent,
            modifier = Modifier.width(28.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = slot.status,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(
                    text = slot.controllerName,
                    style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "${slot.deviceId} | ${slot.androidInputSource}",
                style = MaterialTheme.typography.labelSmall,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = slot.guestInputMethod,
                style = MaterialTheme.typography.labelSmall,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ConnectedControllerRow(controller: ConnectedControllerUiState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = controller.slotLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.width(40.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = controller.name,
                style = MaterialTheme.typography.bodySmall,
                color = androidx.compose.ui.graphics.Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${controller.deviceId} | ${controller.androidInputSource}",
                style = MaterialTheme.typography.labelSmall,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun buildControllerStatusSnapshot(
    controllerManager: ControllerManager,
    container: Container,
    areControlsVisible: Boolean,
): ControllerStatusSnapshot {
    controllerManager.autoAssignConnectedDevices()
    val guestApi = describePreferredInputApi(container)
    val slots = (0 until WinHandler.MAX_PLAYERS).map { slot ->
        val assignedDevice = controllerManager.getAssignedDeviceForSlot(slot)
        val virtualGamepadActive =
            slot == 0 &&
                areControlsVisible &&
                PluviaApp.inputControlsView?.profile?.isVirtualGamepad() == true
        val enabled = controllerManager.isSlotEnabled(slot)
        when {
            assignedDevice != null -> ControllerSlotUiState(
                slotIndex = slot,
                enabled = enabled,
                status = "Connected",
                controllerName = assignedDevice.name,
                deviceId = "deviceId=${assignedDevice.id}",
                androidInputSource = describeControllerSources(assignedDevice),
                guestInputMethod = "Physical controller -> $guestApi",
            )
            virtualGamepadActive -> ControllerSlotUiState(
                slotIndex = slot,
                enabled = enabled,
                status = "Connected",
                controllerName = PluviaApp.inputControlsView?.profile?.name ?: "On-screen controls",
                deviceId = "virtual",
                androidInputSource = "Touch controls",
                guestInputMethod = "Virtual gamepad -> $guestApi",
            )
            enabled -> ControllerSlotUiState(
                slotIndex = slot,
                enabled = true,
                status = "Waiting",
                controllerName = "No controller assigned",
                deviceId = "empty",
                androidInputSource = "No active input",
                guestInputMethod = "Provisioned for $guestApi",
            )
            else -> ControllerSlotUiState(
                slotIndex = slot,
                enabled = false,
                status = "Disabled",
                controllerName = "Slot disabled",
                deviceId = "empty",
                androidInputSource = "No active input",
                guestInputMethod = "No guest input",
            )
        }
    }
    val connectedControllers = controllerManager.getDetectedDevices().map { device ->
        val slot = controllerManager.getSlotForDevice(device.id)
        ConnectedControllerUiState(
            name = device.name,
            deviceId = "deviceId=${device.id}",
            slotLabel = if (slot >= 0) "P${slot + 1}" else "Free",
            androidInputSource = describeControllerSources(device),
        )
    }
    return ControllerStatusSnapshot(
        slots = slots,
        connectedControllers = connectedControllers,
        guestApi = guestApi,
    )
}

private fun describePreferredInputApi(container: Container): String {
    val inputType = container.inputType
    val api = PreferredInputApi.values().getOrElse(inputType) { PreferredInputApi.BOTH }
    val apiLabel = when (api) {
        PreferredInputApi.AUTO -> "Auto"
        PreferredInputApi.DINPUT -> "DirectInput"
        PreferredInputApi.XINPUT -> "XInput"
        PreferredInputApi.BOTH -> "XInput + DirectInput"
    }
    val transport = if (container.containerVariant.equals(Container.BIONIC, ignoreCase = true)) {
        "shared memory"
    } else {
        "WinHandler"
    }
    return "$apiLabel ($transport)"
}

private fun describeControllerSources(device: InputDevice): String {
    val sources = mutableListOf<String>()
    if (device.supportsSource(InputDevice.SOURCE_GAMEPAD)) sources += "Gamepad"
    if (device.supportsSource(InputDevice.SOURCE_JOYSTICK)) sources += "Joystick"
    if (device.supportsSource(InputDevice.SOURCE_KEYBOARD)) sources += "Keyboard"
    if (device.supportsSource(InputDevice.SOURCE_DPAD)) sources += "D-pad"
    return if (sources.isEmpty()) {
        "sources=0x${device.sources.toString(16)}"
    } else {
        sources.joinToString(" + ")
    }
}

/**
 * Shows or hides the onscreen controls
 */
fun showInputControls(context: Context, show: Boolean) {
    PluviaApp.inputControlsView?.let { icView ->
        if (show) {
            // Reload elements with current screen dimensions when showing controls
            icView.profile?.let { profile ->
                Timber.d("Reloading elements with dimensions: ${icView.width}x${icView.height}")
                profile.loadElements(icView)
            }
        }
        icView.setShowTouchscreenControls(show)
        icView.invalidate()
    }
}

/**
 * Changes the currently active controls profile
 */
fun selectControlsProfile(context: Context, profileId: Int) {
    PluviaApp.inputControlsManager?.getProfile(profileId)?.let { profile ->
        PluviaApp.inputControlsView?.setProfile(profile)
        PluviaApp.inputControlsView?.invalidate()
    }
}

/**
 * Sets the opacity of the onscreen controls
 */
fun setControlsOpacity(context: Context, opacity: Float) {
    PluviaApp.inputControlsView?.let { icView ->
        icView.setOverlayOpacity(opacity)
        icView.invalidate()

        // Save the preference for future sessions
        PrefManager.init(context)
        PrefManager.setFloat("controls_opacity", opacity)
    }
}

/**
 * Toggles edit mode for controls
 */
fun toggleControlsEditMode(context: Context, editMode: Boolean) {
    PluviaApp.inputControlsView?.let { icView ->
        icView.setEditMode(editMode)
        icView.invalidate()
    }
}

/**
 * Add a new control element at the current position
 */
fun addControlElement(context: Context): Boolean {
    return PluviaApp.inputControlsView?.addElement() ?: false
}

/**
 * Remove the selected control element
 */
fun removeControlElement(context: Context): Boolean {
    return PluviaApp.inputControlsView?.removeElement() ?: false
}

/**
 * Get available control profiles
 */
fun getAvailableControlProfiles(context: Context): List<String> {
    return PluviaApp.inputControlsManager?.getProfiles(false)?.map { it.getName() } ?: emptyList()
}

/** The mask of a CPU list the user set, or 0 when it is unset or the same as the default. */
internal fun explicitAffinityMask(cpuList: String?, vararg defaults: String): Int {
    if (cpuList.isNullOrEmpty()) return 0
    val mask = ProcessHelper.getAffinityMask(cpuList).toShort().toInt() and 0xFFFF
    return if (defaults.any { mask == (ProcessHelper.getAffinityMask(it).toShort().toInt() and 0xFFFF) }) 0 else mask
}

/**
 * Start the window-activation helper for a gamescope session.
 *
 * Under `explorer /desktop=shell` the guest's window is an override-redirect
 * child of the desktop, which wine never activates: the title comes up with no
 * foreground window, so injected input has nowhere to land and buttons do
 * nothing until something clicks the window. Only a Win32 call can fix that --
 * measured, X focus and the EWMH/ICCCM activation messages are all accepted and
 * leave wine's foreground at <none>.
 *
 * The helper is `bin/gn-activate.exe` from the gamescope payload: it sets the
 * foreground window, then watches for later ones. The app launches it because
 * the app is what starts a session.
 *
 * The helper is a second wine process with the plain shell environment, so it
 * must never be the one that boots the prefix: wineserver and the services it
 * starts would inherit that environment instead of the game's, and the game
 * would run without the controller shim. It is therefore started after each
 * guest launch, and only once the guest's own wineserver is up.
 *
 * It used to wait a fixed [delay] after that, and the title then took input only about 2 s after its
 * first frame (Disgaea 5: first frame 35.9 s, gn-activate 37.8 s). winhandler.exe saying INIT means the
 * prefix has booted and the desktop is up, so the helper now starts [afterInit] after that, or after
 * [delay] when no INIT arrives.
 */
private fun armGamescopeWindowHelper(
    context: Context,
    launcher: GuestProgramLauncherComponent,
    initReceivedAtMs: () -> Long,
    delay: Long = 8_000L, /** Longest wait between the guest's wineserver coming up and the helper. */
    afterInit: Long = 500L, /** Wait after winhandler.exe's INIT. */
    serverTimeout: Long = 120_000L, /** How long to wait for the guest's wineserver. */
) {
    val bionic = launcher as? BionicProgramLauncherComponent ?: return
    val exe = File(GamescopePayload.directory(context.filesDir), "bin/gn-activate.exe")
    if (!exe.isFile) {
        Timber.w("gn-activate.exe missing from the gamescope payload")
        return
    }
    val winePath = "Z:" + exe.absolutePath.replace('/', '\\')
    val launches = AtomicInteger()
    bionic.setOnGuestStarted {
        val launch = launches.incrementAndGet()
        val startedAt = SystemClock.elapsedRealtime()
        Thread {
            runCatching {
                val deadline = SystemClock.elapsedRealtime() + serverTimeout
                while (!ProcessHelper.isWineServerRunning()) {
                    if (launch != launches.get()) return@Thread
                    if (SystemClock.elapsedRealtime() > deadline) {
                        Timber.w("gn-activate not started: the guest's wineserver did not come up")
                        return@Thread
                    }
                    Thread.sleep(250)
                }
                val latest = SystemClock.elapsedRealtime() + delay
                while (initReceivedAtMs() < startedAt && SystemClock.elapsedRealtime() < latest) {
                    if (launch != launches.get()) return@Thread
                    Thread.sleep(100)
                }
                if (initReceivedAtMs() >= startedAt) Thread.sleep(afterInit)
                if (launch != launches.get() || !ProcessHelper.isWineServerRunning()) return@Thread
                bionic.execShellCommand("wine $winePath --watch")
            }.onFailure { Timber.w(it, "gn-activate spawn failed") }
        }.apply {
            name = "gn-activate"
            isDaemon = true
        }.start()
    }
}

private fun shiftXEnvironmentToContext(
    context: Context,
    xEnvironment: XEnvironment,
    xServer: XServer,
): XEnvironment {
    val environment = XEnvironment(context, xEnvironment.imageFs)
    val rootPath = xEnvironment.imageFs.rootDir.path
    xEnvironment.getComponent<SysVSharedMemoryComponent>(SysVSharedMemoryComponent::class.java).stop()
    val sysVSharedMemoryComponent = SysVSharedMemoryComponent(
        xServer,
        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH),
    )
    // val sysVSharedMemoryComponent = xEnvironment.getComponent<SysVSharedMemoryComponent>(SysVSharedMemoryComponent::class.java)
    // sysVSharedMemoryComponent.connectToXServer(xServer)
    environment.addComponent(sysVSharedMemoryComponent)
    xEnvironment.getComponent<XServerComponent>(XServerComponent::class.java).stop()
    val xServerComponent = XServerComponent(xServer, UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH))
    // val xServerComponent = xEnvironment.getComponent<XServerComponent>(XServerComponent::class.java)
    // xServerComponent.connectToXServer(xServer)
    environment.addComponent(xServerComponent)
    xEnvironment.getComponent<NetworkInfoUpdateComponent>(NetworkInfoUpdateComponent::class.java).stop()
    val networkInfoComponent = NetworkInfoUpdateComponent()
    environment.addComponent(networkInfoComponent)
    // environment.addComponent(xEnvironment.getComponent<NetworkInfoUpdateComponent>(NetworkInfoUpdateComponent::class.java))
    environment.addComponent(xEnvironment.getComponent<SteamClientComponent>(SteamClientComponent::class.java))
    val alsaComponent = xEnvironment.getComponent<ALSAServerComponent>(ALSAServerComponent::class.java)
    if (alsaComponent != null) {
        environment.addComponent(alsaComponent)
    }
    val pulseComponent = xEnvironment.getComponent<PulseAudioComponent>(PulseAudioComponent::class.java)
    if (pulseComponent != null) {
        environment.addComponent(pulseComponent)
    }
    val micComponent = xEnvironment.getComponent<MicrophoneComponent>(MicrophoneComponent::class.java)
    if (micComponent != null) {
        environment.addComponent(micComponent)
    }
    var virglComponent: VirGLRendererComponent? =
        xEnvironment.getComponent<VirGLRendererComponent>(VirGLRendererComponent::class.java)
    if (virglComponent != null) {
        virglComponent.stop()
        virglComponent = VirGLRendererComponent(
            xServer,
            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.VIRGL_SERVER_PATH),
        )
        environment.addComponent(virglComponent)
    }

    FileUtils.clear(XEnvironment.getTmpDir(context))
    sysVSharedMemoryComponent.start()
    xServerComponent.start()
    networkInfoComponent.start()
    virglComponent?.start()
    // environment.startEnvironmentComponents()

    return environment
}

private fun runSteamHostCegPass(
    appId: String,
    imageFs: ImageFs,
    launcher: GuestProgramLauncherComponent,
    onGameLaunchError: ((String) -> Unit)?,
) {
    val steamAppId = runCatching { ContainerUtils.extractGameIdFromContainerId(appId) }.getOrNull() ?: return
    val appDirPath = SteamService.getAppDirPath(steamAppId)
    if (MarkerUtils.hasMarker(appDirPath, Marker.STEAM_CEG_WRAPPED)) return
    if (!SteamUtils.hasCustomExecutables(steamAppId)) return

    if (launcher.envVars.has("STEAMHOST_OFFLINE")) return

    val resultFile = File(imageFs.wineprefix, "drive_c/Program Files (x86)/Steam/steamhost_ceg_result")
    resultFile.delete()
    val progressFile = File(imageFs.wineprefix, "drive_c/Program Files (x86)/Steam/steamhost_ceg")
    progressFile.delete()
    // steamhost reports its logon stage here (see SteamHostStatusWatch); the CEG pass used to ignore it,
    // so a stalled or failed Steam logon sat on "signing in to Steam" forever with no reason shown.
    val statusFile = File(imageFs.wineprefix, "drive_c/Program Files (x86)/Steam/steamhost_status")
    statusFile.delete()
    val abortReason = AtomicReference<String?>(null)
    val batch = File(imageFs.wineprefix, "drive_c/steamhost_ceg.bat")
    batch.writeText("@\"C:\\Program Files (x86)\\Steam\\steam.exe\"\r\n")
    PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Preparing game executable..."))
    launcher.envVars.put("STEAMHOST_CEG_ONLY", "1")
    val passStartedAt = System.currentTimeMillis()
    val pollProgress = AtomicBoolean(true)
    thread(name = "steamhost-ceg-progress") {
        var lastText = ""
        var lastSignal = ""
        var lastChangeAt = passStartedAt
        while (pollProgress.get()) {
            val status = runCatching { statusFile.readText().trim() }.getOrDefault("")
            val progress = runCatching { progressFile.readText().trim() }.getOrDefault("")
            val now = System.currentTimeMillis()
            val signal = "$status|$progress"
            if (signal != lastSignal) {
                lastSignal = signal
                lastChangeAt = now
            }
            val reason = when {
                status.startsWith("failed") -> "steamhost: $status"
                // Logon retries can keep rewriting the status, so cap the sign-in phase on its own.
                progress.isEmpty() && now - passStartedAt > CEG_STALL_TIMEOUT_MS ->
                    "Steam did not sign in within ${CEG_STALL_TIMEOUT_MS / 60_000} minutes (steamhost status: ${status.ifEmpty { "none" }})"
                now - lastChangeAt > CEG_STALL_TIMEOUT_MS ->
                    "no progress for ${CEG_STALL_TIMEOUT_MS / 60_000} minutes (steamhost status: ${status.ifEmpty { "none" }})"
                else -> null
            }
            if (reason != null) {
                // Ends the blocking pass below: steam.exe and its cmd wrapper exit with the wineserver.
                abortReason.set(reason)
                Timber.w("Aborting steamhost CEG pass: $reason")
                runCatching { launcher.execShellCommand("wineserver -k") }
                break
            }
            val text = cegSplashText(progressFile, status, passStartedAt)
            if (text != lastText) {
                lastText = text
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText(text))
            }
            Thread.sleep(500)
        }
    }
    try {
        Timber.i("Running steamhost CEG pass for $steamAppId")
        val output = launcher.execShellCommand("wine cmd /c C:\\steamhost_ceg.bat")
        Timber.i("Result of steamhost CEG pass $output")
    } catch (e: Exception) {
        Timber.e(e, "steamhost CEG pass failed to run")
    } finally {
        pollProgress.set(false)
        launcher.envVars.remove("STEAMHOST_CEG_ONLY")
    }
    try {
        launcher.execShellCommand("wineserver -k")
        launcher.execShellCommand("wineserver -w")
    } catch (e: Exception) {
        Timber.w(e, "wineserver -k after steamhost CEG pass (non-fatal)")
    }
    val result = runCatching { resultFile.readText().trim() }.getOrDefault("")
    Timber.i("steamhost CEG pass result: '$result'")
    if (result == "ok") {
        MarkerUtils.addMarker(appDirPath, Marker.STEAM_CEG_WRAPPED)
    } else {
        val reason = abortReason.get() ?: result.ifEmpty { "steamhost gave no result" }
        onGameLaunchError?.invoke("Steam could not prepare the game executable ($reason)")
    }
}

/** How long the CEG pass may go without any steamhost status or download progress before it is abandoned. */
private const val CEG_STALL_TIMEOUT_MS = 5 * 60_000L

private fun cegSplashText(progressFile: File, status: String, startedAt: Long): String {
    val elapsed = (System.currentTimeMillis() - startedAt) / 1000
    val fields = runCatching { progressFile.readText().trim().split(' ') }.getOrNull()
    if (fields == null || fields.size < 6) {
        val stage = when (status.substringBefore(' ')) {
            "connecting" -> "connecting to Steam"
            "retry" -> "retrying Steam login"
            "logon" -> "logging in to Steam"
            else -> "signing in to Steam"
        }
        return "Preparing game executable... $stage (${elapsed}s)"
    }
    val jobsDone = fields[1].toIntOrNull() ?: 0
    val jobs = fields[2].toIntOrNull() ?: 0
    val bytes = fields[3].toLongOrNull() ?: 0L
    val total = fields[4].toLongOrNull() ?: 0L
    val progress = if (total > 0) {
        "downloading %.1f / %.1f MB".format(bytes / 1_000_000.0, total / 1_000_000.0)
    } else {
        "waiting for Steam's DRM service"
    }
    val files = if (jobs > 1) ", file ${(jobsDone + 1).coerceAtMost(jobs)} of $jobs" else ""
    return "Preparing game executable... $progress$files (${elapsed}s)"
}

private fun setupXEnvironment(
    context: Context,
    appId: String,
    execArgs: String?,
    bootToContainer: Boolean,
    testGraphics: Boolean,
    diagnostics: Boolean,
    xServerState: MutableState<XServerState>,
    envVars: EnvVars,
    container: Container?,
    appLaunchInfo: LaunchInfo?,
    xServer: XServer,
    containerVariantChanged: Boolean,
    sessionDisplay: SessionDisplay,
    onGameLaunchError: ((String) -> Unit)? = null,
    offline: Boolean = false,
): XEnvironment {
    val session = guestSession.incrementAndGet()
    val isX11Display = sessionDisplay == SessionDisplay.X11
    ProcessHelper.hardKillStaleWineProcesses()

    val gameSource = ContainerUtils.extractGameSourceFromContainerId(appId)
    val lc_all = container!!.lC_ALL
    val imageFs = ImageFs.find(context)
    Timber.i("ImageFs paths:")
    Timber.i("- rootDir: ${imageFs.getRootDir().absolutePath}")
    Timber.i("- winePath: ${imageFs.winePath}")
    Timber.i("- home_path: ${imageFs.home_path}")
    Timber.i("- wineprefix: ${imageFs.wineprefix}")

    val contentsManager = ContentsManager(context)
    contentsManager.syncContents()
    envVars.put("LC_ALL", lc_all)
    envVars.put("MESA_DEBUG", "silent")
    envVars.put("MESA_NO_ERROR", "1")
    envVars.put("WINEPREFIX", imageFs.wineprefix)
    if (container.isSdlControllerAPI){
        if (container.inputType == PreferredInputApi.XINPUT.ordinal || container.inputType == PreferredInputApi.AUTO.ordinal){
            envVars.put("SDL_XINPUT_ENABLED", "1")
            envVars.put("SDL_DIRECTINPUT_ENABLED", "0")
            envVars.put("SDL_JOYSTICK_HIDAPI", "1")
        } else if (container.inputType == PreferredInputApi.DINPUT.ordinal) {
            envVars.put("SDL_XINPUT_ENABLED", "0")
            envVars.put("SDL_DIRECTINPUT_ENABLED", "1")
            envVars.put("SDL_JOYSTICK_HIDAPI", "0")
        } else if (container.inputType == PreferredInputApi.BOTH.ordinal) {
            envVars.put("SDL_XINPUT_ENABLED", "1")
            envVars.put("SDL_DIRECTINPUT_ENABLED", "1")
            envVars.put("SDL_JOYSTICK_HIDAPI", "1")
        }
        envVars.put("SDL_JOYSTICK_WGI", "0")
        envVars.put("SDL_JOYSTICK_RAWINPUT", "0")
        envVars.put("SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS", "1")
        envVars.put("SDL_HINT_FORCE_RAISEWINDOW", "0")
        envVars.put("SDL_ALLOW_TOPMOST", "0")
        envVars.put("SDL_MOUSE_FOCUS_CLICKTHROUGH", "1")
    }

    ProcessHelper.removeAllDebugCallbacks()
    // read user preferences
    val enableWineDebug = PrefManager.enableWineDebug
    val wineDebugChannels = PrefManager.wineDebugChannels
    // explicitly enable or disable Wine debug channels
    if (diagnostics) {
        envVars.put("WRAPPER_DIAG", "1")
        envVars.put("WRAPPER_DIAG_APPID", appId)
        envVars.put("WRAPPER_LOG_LEVEL", "info")
        envVars.put("VKD3D_DEBUG", "warn")
        envVars.put("DXVK_LOG_LEVEL", "info")
        envVars.put("WINEDEBUG", "+vulkan")
    } else {
        envVars.put(
            "WINEDEBUG",
            if (enableWineDebug && wineDebugChannels.isNotEmpty())
                "+" + wineDebugChannels.replace(",", ",+")
            else
                "-all",
        )
    }
    // capture debug output to file if Wine logging is enabled
    var logFile: File? = null
    val captureLogs = enableWineDebug
    ProcessHelper.echoToLogcat = captureLogs || diagnostics
    if (!captureLogs && !diagnostics) {
        // Nothing reads the guest's output with logging off: keep FEX and VKD3D quiet at the source
        // (Wine is already -all, DXVK none, Mesa silent). Values set in the container win.
        for ((name, value) in listOf("FEX_SILENTLOG" to "1", "VKD3D_DEBUG" to "none", "VKD3D_SHADER_DEBUG" to "none")) {
            if (!envVars.has(name)) envVars.put(name, value)
        }
    }
    if (captureLogs) {
        val wineLogDir = File(context.getExternalFilesDir(null), "wine_logs")
        wineLogDir.mkdirs()
        logFile = File(wineLogDir, "wine_debug.log")
        if (logFile.exists()) logFile.delete()
    }

    // One stream for the session: appendText opened and closed the file for every line, tens of
    // thousands of times with +loaddll, slowing the pump that drains Wine's output while it boots.
    // Unbuffered, so nothing is lost if the process dies.
    val logStream = if (captureLogs) logFile?.let { f ->
        runCatching { java.io.FileOutputStream(f, true) }.getOrNull()
    } else null
    ProcessHelper.addDebugCallback { line ->
        if (logStream != null) {
            try {
                logStream.write((line + "\n").toByteArray())
            } catch (e: java.io.IOException) {
                // Disk full or the file was removed: keep the session going.
            }
        }
    }

    val rootPath = imageFs.getRootDir().getPath()
    FileUtils.clear(imageFs.getTmpDir())

    val guestProgramLauncherComponent = BionicProgramLauncherComponent(
        contentsManager,
        contentsManager.getProfileByEntryName(container.wineVersion),
    )

    // The guest command/env follows the session arm, not the container's raw choice: an X11 session
    // (open-container/setup) on a gamescope container must not wrap the command with gamescope or
    // export its env.
    guestProgramLauncherComponent.setGamescopeModeOverride(!isX11Display)

    var preInstallCommands: List<PreInstallSteps.PreInstallCommand> = emptyList()
    var gameExecutable = ""

    try {
        GameFixesRegistry.applyFor(context, appId, container)
    } catch (e: Exception) {
        Timber.tag("GameFixes").w(e, "Game fixes failed before launch")
    }
    try {
        SteamInstallScriptRegistry.applyForLaunch(container, appId)
    } catch (e: Exception) {
        Timber.w(e, "Install-script registry apply failed before launch")
    }
    sessionStartedAt = System.currentTimeMillis()
    if (ContainerUtils.extractGameSourceFromContainerId(appId) == GameSource.STEAM) {
        runCatching { prewarmInstallExecutables(SteamService.getAppDirPath(ContainerUtils.extractGameIdFromContainerId(appId))) }
    }
    try {
        PreInstallSteps.getGameDir(container)?.let(DotNetBitness::applyForLaunch)
    } catch (e: Exception) {
        Timber.w(e, "Setting .NET tools to 32-bit failed before launch")
    }
    if (container.startupSelection == Container.STARTUP_SELECTION_AGGRESSIVE) {
        if (container.containerVariant.equals(Container.BIONIC)){
            Timber.d("Incorrect startup selection detected. Reverting to essential startup selection")
            container.startupSelection = Container.STARTUP_SELECTION_ESSENTIAL
            container.putExtra("startupSelection", java.lang.String.valueOf(Container.STARTUP_SELECTION_ESSENTIAL))
            container.saveData()
        } else {
            xServer.winHandler.killProcess("services.exe");
        }
    }

    val wow64Mode = container.isWoW64Mode
    guestProgramLauncherComponent.setContainer(container);
    guestProgramLauncherComponent.setWineInfo(xServerState.value.wineInfo);

    var finalExecArgs: String
    if (execArgs.isNullOrEmpty()) {
        finalExecArgs = container.execArgs
    } else {
        finalExecArgs = execArgs
        for (drive in Container.drivesIterator(container.drives)) {
            if (drive[1].isNotEmpty()) {
                finalExecArgs = finalExecArgs.replace(drive[1], "${drive[0]}:")
            }
        }
    }

    execArgsPassedToGame = false
    val startCommand = getWineStartCommand(
        context, appId, container, bootToContainer, testGraphics, appLaunchInfo, envVars,
        guestProgramLauncherComponent, gameSource, offline, finalExecArgs,
    )
    // "explorer.exe", not "explorer": Wine's loader only finds a program without its extension through
    // start.exe /exec, an extra process whose search for "explorer.*" listed all of system32 on every launch.
    gameExecutable = "wine explorer.exe /desktop=shell," + xServer.screenInfo + " " + startCommand +
        // Under real Steam the command line is steam.exe's; the arguments went to the game instead.
        (if (finalExecArgs.isNotEmpty() && !execArgsPassedToGame) " $finalExecArgs" else "")
    preInstallCommands = PreInstallSteps.getPreInstallCommands(
        container,
        appId,
        gameSource,
        xServer.screenInfo.toString(),
        containerVariantChanged,
    )
    guestProgramLauncherComponent.guestExecutable =
        preInstallCommands.firstOrNull()?.executable ?: gameExecutable
    guestProgramLauncherComponent.isWoW64Mode = wow64Mode
    if (!container.isLaunchRealSteam) envVars.put("PROTON_DISABLE_LSTEAMCLIENT", "1")
    if (!bootToContainer && !testGraphics) {
        val installDir = container.drives?.let { ContainerUtils.getADrivePath(it) }?.let { File(it) }
        if (installDir != null && runCatching { DotNetCoreDetector.isDotNetCore(installDir) }.getOrDefault(false)) {
            Timber.i(".NET Core runtime found in $installDir, applying its runtime defaults")
            DotNetCoreDetector.DEFAULT_ENV.forEach { (name, value) -> envVars.put(name, value) }
        }
    }

    envVars.putAll(container.envVars)
    if (container.isLoadMods && !bootToContainer && !testGraphics) ModDllOverrides.apply(container, envVars)
    // winemenubuilder writes desktop/menu entries for a Linux desktop that doesn't exist here.
    val dllOverrides = envVars.get("WINEDLLOVERRIDES")
    if (!dllOverrides.contains("winemenubuilder")) {
        envVars.put("WINEDLLOVERRIDES", if (dllOverrides.isEmpty()) "winemenubuilder.exe=d" else "$dllOverrides;winemenubuilder.exe=d")
    }
    // Proton's explorer starts tabtip.exe (the Steam Deck touch keyboard trigger) in every session. Nothing
    // here uses it: it was one more process to boot, and its UI Automation thread loaded oleacc and
    // uiautomationcore and queried every new game window. A container can name tabtip itself to keep it.
    val overridesWithMenu = envVars.get("WINEDLLOVERRIDES")
    if (!overridesWithMenu.contains("tabtip", ignoreCase = true)) {
        envVars.put("WINEDLLOVERRIDES", "$overridesWithMenu;tabtip.exe=d")
    }
    // No Steam overlay in any game, through the real Steam client or the steamclient loader (which loaded
    // gameoverlayrenderer64.dll into Disgaea 5 as well). Steam injects
    // gameoverlayrenderer(64).dll into the game, where it hooks every graphics API and costs time each
    // frame; under Wine it hung or crashed Black Ops, Viscera Cleanup Detail and others (seven games had
    // it turned off one by one), and it can't be opened from a touch screen. A container that needs it
    // can name gameoverlayrenderer in its own WINEDLLOVERRIDES (e.g. gameoverlayrenderer=n), which wins.
    run {
        val overrides = envVars.get("WINEDLLOVERRIDES")
        if (!overrides.contains("gameoverlayrenderer", ignoreCase = true)) {
            envVars.put("WINEDLLOVERRIDES", "$overrides;gameoverlayrenderer,gameoverlayrenderer64=d")
        }
    }
    envVars.remove("DXVK_FRAME_RATE")
    envVars.remove("VKD3D_FRAME_RATE")
    // Gamescope takes the present mode from the guest's own request, and the shim alone decides the
    // image count it advertises (3, floored). Neither variable belongs on that route: a mode would
    // have the shim declare one the guest never asked for, and a ceiling set here would compete
    // with what the surface capabilities report. Covers the container default, a best config, the
    // Environments tab and a game fix.
    if (!isX11Display) {
        envVars.remove("MESA_VK_WSI_PRESENT_MODE")
        envVars.remove("WRAPPER_MAX_IMAGE_COUNT")
    }
    if (!envVars.has("WINEESYNC")) envVars.put("WINEESYNC", "1")

    val graphicsDriverConfig = KeyValueSet(container.getGraphicsDriverConfig())
    if (graphicsDriverConfig.get("version").lowercase(Locale.getDefault()).contains("gen8")) {
        var tuDebug = envVars.get("TU_DEBUG")
        if (!tuDebug.contains("nolrz")) tuDebug = (if (!tuDebug.isEmpty()) "$tuDebug," else "") + "nolrz"
        envVars.put("TU_DEBUG", tuDebug)
    }

    // Timber.d("3 Container drives: ${container.drives}")
    val bindingPaths = mutableListOf<String>()
    for (drive in container.drivesIterator()) {
        Timber.i("Binding drive ${drive[0]} with path of ${drive[1]}")
        bindingPaths.add(drive[1])
    }
    guestProgramLauncherComponent.bindingPaths = bindingPaths.toTypedArray()
    guestProgramLauncherComponent.setFEXCorePreset(container.fexCorePreset)

    guestProgramLauncherComponent.setPreUnpack {
        // First: the launcher has just stopped every Wine process, and the steps below may start Wine again.
        if (!bootToContainer && !testGraphics) {
            FexCodeCaches.buildBeforeLaunch(context, guestProgramLauncherComponent) { false }
        }
        unpackExecutableFile(
            context = context,
            needsUnpacking = container.isNeedsUnpacking,
            container = container,
            appId = appId,
            appLaunchInfo = appLaunchInfo,
            guestProgramLauncherComponent = guestProgramLauncherComponent,
            containerVariantChanged = containerVariantChanged,
            onError = onGameLaunchError
        )
        // Hybrid runs the game's files as shipped; the pass rewrites the executable.
        if (container.isLaunchRealSteam && gameSource == GameSource.STEAM && !bootToContainer && !LinuxFexHybrid.isEnabled(container)) {
            runSteamHostCegPass(appId, imageFs, guestProgramLauncherComponent, onGameLaunchError)
        }
        if (preInstallCommands.isNotEmpty()) {
            PreInstallSteps.beforeStep(container, preInstallCommands.first().marker)
            PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Installing prerequisites..."))
        } else if (container.isLaunchRealSteam && gameSource == GameSource.STEAM && !bootToContainer) {
            PluviaApp.events.emit(AndroidEvent.SetBootingSplashText(context.getString(R.string.steam_starting)))
            SteamHostStatusWatch.start(context, imageFs, onGameLaunchError)
        } else {
            PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Launching game..."))
        }
    }

    val enableGstreamer = container.isGstreamerWorkaround()

    if (enableGstreamer) {
        for (envVar in Container.MEDIACONV_ENV_VARS) {
            val parts: Array<String?> = envVar.split("=".toRegex(), limit = 2).toTypedArray()
            if (parts.size == 2) {
                envVars.put(parts[0], parts[1])
            }
        }
    }


    val environment = XEnvironment(context, imageFs)
    environment.addComponent(
        SysVSharedMemoryComponent(
            xServer,
            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH),
        ),
    )

    when (sessionDisplay) {
        SessionDisplay.X11 ->
            environment.addComponent(XServerComponent(xServer, UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)))
        SessionDisplay.GAMESCOPE ->
            environment.addComponent(GamescopeServerComponent(context.filesDir, imageFs, container))
    }

    environment.addComponent(NetworkInfoUpdateComponent())

    if (!container.isLaunchRealSteam) {
        environment.addComponent(SteamClientComponent())
    }

    // environment.addComponent(SteamClientComponent(UnixSocketConfig.createSocket(
    //     rootPath,
    //     Paths.get(ImageFs.WINEPREFIX, "drive_c", UnixSocketConfig.STEAM_PIPE_PATH).toString()
    // )))
    // environment.addComponent(SteamClientComponent(UnixSocketConfig.createSocket(SteamService.getAppDirPath(appId), "/steam_pipe")))
    // environment.addComponent(SteamClientComponent(UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.STEAM_PIPE_PATH)))

    // Microphone support is published through PulseAudio (module-pipe-source), which Wine/Proton's
    // winepulse.drv enumerates as a normal recording device. Opt-in per container.
    val micEnabled = container.getMicEnabled() &&
        xServerState.value.audioDriver != Container.AUDIO_DRIVER_GNAUDIO &&
        PulseAudioComponent.isMicModuleAvailable(context)
    if (container.getMicEnabled() && !micEnabled) {
        Timber.w("Microphone enabled for this container but module-pipe-source.so is missing; skipping")
    }

    if (xServerState.value.audioDriver == Container.AUDIO_DRIVER_GNAUDIO) {
        envVars.put("ALSA_CONFIG_PATH", GameNativeAudio.configPath(context))
        envVars.put("GNAUDIO_LOW_LATENCY", if (container.gnaudioLowLatency) "1" else "0")
    } else if (xServerState.value.audioDriver == "alsa") {
        envVars.put("ANDROID_ALSA_SERVER", imageFs.getRootDir().getPath() + UnixSocketConfig.ALSA_SERVER_PATH)
        envVars.put("ANDROID_ASERVER_USE_SHM", "true")
        val options = ALSAClient.Options.fromKeyValueSet(null)
        environment.addComponent(ALSAServerComponent(UnixSocketConfig.createSocket(imageFs.getRootDir().getPath(), UnixSocketConfig.ALSA_SERVER_PATH), options))
        if (micEnabled) {
            // Playback stays on the ALSA server; run PulseAudio in mic-only mode (no AAudio sink, so
            // no extra output path and no added playback latency) purely to expose the capture device.
            envVars.put("PULSE_SERVER", imageFs.getRootDir().getPath() + UnixSocketConfig.PULSE_SERVER_PATH)
            environment.addComponent(PulseAudioComponent(
                UnixSocketConfig.createSocket(imageFs.getRootDir().getPath(), UnixSocketConfig.PULSE_SERVER_PATH),
                container.pulseaudioLowLatency,
                true,
                false
            ))
        }
    } else if (xServerState.value.audioDriver == "pulseaudio") {
        envVars.put("PULSE_SERVER", imageFs.getRootDir().getPath() + UnixSocketConfig.PULSE_SERVER_PATH)
        environment.addComponent(PulseAudioComponent(
            UnixSocketConfig.createSocket(imageFs.getRootDir().getPath(), UnixSocketConfig.PULSE_SERVER_PATH),
            container.pulseaudioLowLatency,
            micEnabled,
            true
        ))
    }

    if (micEnabled) {
        environment.addComponent(MicrophoneComponent(PulseAudioComponent.getMicFifoFile(context)))
    }

    if (xServerState.value.graphicsDriver == "virgl") {
        environment.addComponent(
            VirGLRendererComponent(
                xServer,
                UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.VIRGL_SERVER_PATH),
            ),
        )
    } else if (xServerState.value.graphicsDriver == "vortek" || xServerState.value.graphicsDriver == "adreno" || xServerState.value.graphicsDriver == "sd-8-elite") {
        Timber.i("Adding VortekRendererComponent to Environment")
        val gcfg = KeyValueSet(container.getGraphicsDriverConfig())
        val graphicsDriver = xServerState.value.graphicsDriver
        if (graphicsDriver == "sd-8-elite" || graphicsDriver == "adreno") {
            gcfg.put("adrenotoolsDriver", "vulkan.adreno.so")
            container.setGraphicsDriverConfig(gcfg.toString())
        }
        val options2: VortekRendererComponent.Options? = VortekRendererComponent.Options.fromKeyValueSet(context, gcfg)
        environment.addComponent(VortekRendererComponent(xServer, UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.VORTEK_SERVER_PATH), options2, context))
    }

    guestProgramLauncherComponent.envVars = EnvVars().apply { putAll(envVars) }

    val gameTerminationCallback = Callback<Int> { status ->
        if (session != guestSession.get()) {
            Timber.w("Ignoring termination of a previous game session (status %d)", status)
            return@Callback
        }
        if (status != 0) {
            Timber.e("Guest program terminated with status: $status")
            onGameLaunchError?.invoke("Game terminated with error status: $status")
        }
        PluviaApp.events.emit(AndroidEvent.GuestProgramTerminated)
    }

    fun chainPreInstallSteps(remaining: List<PreInstallSteps.PreInstallCommand>) {
        guestProgramLauncherComponent.setFEXCorePreset(
            container.fexCorePreset,
        )
        if (remaining.isEmpty()) {
            guestProgramLauncherComponent.setGuestExecutable(gameExecutable)
            guestProgramLauncherComponent.setTerminationCallback(gameTerminationCallback)
            return
        }
        guestProgramLauncherComponent.setGuestExecutable(remaining.first().executable)
        guestProgramLauncherComponent.setTerminationCallback { status ->
            if (session != guestSession.get()) {
                Timber.w("Ignoring pre-install step termination of a previous game session (status %d)", status)
                return@setTerminationCallback
            }
            // A step the player quit is not done: its marker stays off, so the next launch runs it again.
            if (isExiting.get()) {
                Timber.i("Launch exited during pre-install step %s", remaining.first().marker.name)
                return@setTerminationCallback
            }
            val current = remaining.first()
            PreInstallSteps.markStepDone(container, current.marker)
            guestProgramLauncherComponent.setPreUnpack(null)
            try {
                guestProgramLauncherComponent.execShellCommand("wineserver -k")
            } catch (e: Exception) {
                Timber.w(e, "wineserver -k between pre-install steps (non-fatal)")
            }
            PreInstallSteps.afterStep(container, current.marker)
            val nextRemaining = remaining.drop(1).filterNot { PreInstallSteps.isDone(container, it.marker) }
            nextRemaining.firstOrNull()?.let { PreInstallSteps.beforeStep(container, it.marker) }
            if (nextRemaining.isEmpty() && container.isLaunchRealSteam && gameSource == GameSource.STEAM && !bootToContainer) {
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText(context.getString(R.string.steam_starting)))
                SteamHostStatusWatch.start(context, ImageFs.find(context), onGameLaunchError)
            } else if (nextRemaining.isEmpty()) {
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Launching game..."))
            } else {
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Installing prerequisites..."))
            }
            chainPreInstallSteps(nextRemaining)
            guestProgramLauncherComponent.start()
        }
    }

    if (preInstallCommands.isNotEmpty()) {
        chainPreInstallSteps(preInstallCommands)
    } else {
        guestProgramLauncherComponent.setTerminationCallback(gameTerminationCallback)
    }

    environment.addComponent(guestProgramLauncherComponent)

    if (sessionDisplay == SessionDisplay.GAMESCOPE) {
        armGamescopeWindowHelper(context, guestProgramLauncherComponent, { xServer.winHandler.initReceivedAtMs })
    }

    environment.addComponent(WineRequestComponent())

    FEXCoreManager.ensureAppConfigOverrides(context)



    // Log container settings before starting
    Timber.i("---- Launching Container ----")
    Timber.i("ID: ${container.id}")
    Timber.i("Name: ${container.name}")
    Timber.i("Screen Size: ${container.screenSize}")
    Timber.i("Graphics Driver: ${container.graphicsDriver}")
    Timber.i("DX Wrapper: ${container.dxWrapper} (Config: '${container.dxWrapperConfig}')")
    Timber.i("Audio Driver: ${container.audioDriver}")
    Timber.i("WoW64 Mode: ${container.isWoW64Mode}")
    Timber.i("FEXCore Preset: ${container.fexCorePreset}")
    Timber.i("CPU List: ${container.cpuList}")
    Timber.i("CPU List WoW64: ${container.cpuListWoW64}")
    Timber.i("Env Vars (Container Base): ${EnvVarRedaction.redact(container.envVars)}") // Log base container vars
    Timber.i("Env Vars (Final Guest): ${EnvVarRedaction.redact(envVars)}")   // Log the actual env vars being passed
    Timber.i("Guest Executable: ${guestProgramLauncherComponent.guestExecutable}") // Log the command
    Timber.i("---------------------------")


    // Request encrypted app ticket for Steam games at launch time
    val isCustomGame = gameSource == GameSource.CUSTOM_GAME
    val gameIdForTicket = ContainerUtils.extractGameIdFromContainerId(appId)
    if (!bootToContainer && !isCustomGame && !container.isLaunchRealSteam) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val ticket = SteamService.instance?.getEncryptedAppTicket(gameIdForTicket)
                if (ticket != null) {
                    Timber.i("Successfully retrieved encrypted app ticket for app $gameIdForTicket")
                } else {
                    // SteamService already logged why (no ticket for this game, or the request failed)
                    Timber.d("No encrypted app ticket for app $gameIdForTicket")
                }
            } catch (e: Exception) {
                Timber.e(e, "Error requesting encrypted app ticket for app $gameIdForTicket")
            }
        }
    }

    if (container.wineVersion.lowercase().contains("proton-10") && container.getExtra("xaudioDllsExtracted").isEmpty()) {
        try {
            // Only proton 10 can apply this fix; gated so it only runs once per container
            // (cleared by applyGeneralPatches when it wipes system32 DLLs).
            XAudioUtils.replaceXAudioDllsFromRedistributable(context, guestProgramLauncherComponent, appId)
            container.putExtra("xaudioDllsExtracted", "1")
            container.saveData()
        } catch (e: Exception) {
            Timber.tag("replaceXAudioDllsFromRedistributable").w(e, "Failed to replace XAudio DLLs; continuing launch")
        }
    }

    // The setup thread keeps running after its screen is closed. If the user exited during setup
    // (first-time boot can take half a minute) or a newer launch has begun, starting Wine here
    // would race the newer launch's stale-process kill and fail it ("Wine processes still present").
    if (isExiting.get() || session != guestSession.get()) {
        throw StaleLaunchException("Launch of $appId superseded before Wine started (exiting=${isExiting.get()})")
    }
    xServer.winHandler.start()
    if (PrefManager.gameVpn && !bootToContainer) {
        // before Wine starts, so the game's first connection already leaves through WARP
        PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Connecting VPN…"))
        if (!WarpVpn.start(context)) {
            Timber.w("VPN: game starts without the VPN")
            if (!WarpVpn.hasConsent(context)) {
                PrefManager.gameVpn = false
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("VPN permission lost: turn the VPN setting on again"))
            }
        }
        // exit() may have run while the tunnel came up (its stop then had nothing to stop)
        if (isExiting.get() || session != guestSession.get()) WarpVpn.stop()
    }
    try {
        environment.startEnvironmentComponents()
        if (!bootToContainer) {
            CoroutineScope(Dispatchers.IO).launch { GameFileDetection.ensure(context, container) }
        }
    } catch (e: Exception) {
        Timber.e(e, "Failed to start environment components, cleaning up")
        runCatching { xServer.winHandler.stop() }
        runCatching { WarpVpn.stop() }
        try {
            environment.stopEnvironmentComponents()
        } catch (cleanupEx: Exception) {
            Timber.e(cleanupEx, "Error during environment cleanup")
        }
        throw e
    }

    // With the real Steam client in the container, it records achievements itself.
    if (gameSource == GameSource.STEAM && !container.isLaunchRealSteam) {
        Timber.tag("achievements").d("Setting up achievements for Steam appID=$appId...")
        val gameIdInt = ContainerUtils.extractGameIdFromContainerId(appId)
        val configDirectory = SteamService.findSteamSettingsDir(context, gameIdInt)
        var cachedAchAppId = SteamService.cachedAchievementsAppId

        if (configDirectory != null) {
            // Re-generate achievements (it should keep the already existing ones if they're there).
            if (cachedAchAppId != gameIdInt && SteamService.isLoggedIn) {
                try {
                    runBlocking {
                        SteamService.generateAchievements(gameIdInt, configDirectory)
                        // Update reference to new value set by generateAchievements
                        cachedAchAppId = SteamService.cachedAchievementsAppId
                    }
                } catch (e: Exception) {
                    Timber.tag("achievements").e(e, "Failed to refresh achievement cache for appId=$gameIdInt")
                }
            }

            val watchDirs = SteamService.getGseSaveDirs(context, gameIdInt)
            PluviaApp.achievementWatcher = AchievementWatcher(
                appId = gameIdInt,
                watchDirs = watchDirs,
                configDirectory = configDirectory,
            ).also { it.start() }
        } else {
            // only the Steam emulator writes steam_settings; under headless Steam, Steam itself records achievements
            Timber.tag("achievements").i("No achievement watcher for appId=$appId: no steam_settings (not running on the Steam emulator)")
        }
    }

    envVars.clear()
    xServerState.value = xServerState.value.copy(
        dxwrapperConfig = null,
    )
    return environment
}
private fun getWineStartCommand(
    context: Context,
    appId: String,
    container: Container,
    bootToContainer: Boolean,
    testGraphics: Boolean,
    appLaunchInfo: LaunchInfo?,
    envVars: EnvVars,
    guestProgramLauncherComponent: GuestProgramLauncherComponent,
    gameSource: GameSource,
    offline: Boolean,
    /** The container's (or launch request's) extra arguments, meant for the game. */
    gameArgs: String = "",
): String {
    val tempDir = File(container.getRootDir(), ".wine/drive_c/windows/temp")
    FileUtils.clear(tempDir)

    Timber.tag("XServerScreen").d("appLaunchInfo is $appLaunchInfo")

    val isCustomGame = gameSource == GameSource.CUSTOM_GAME
    val isSteamGame = gameSource == GameSource.STEAM
    val gameId = ContainerUtils.extractGameIdFromContainerId(appId)

    if (isSteamGame) {
        // Steam-specific setup
        SteamService.dropMissingExecutable(gameId, container)
        if (container.executablePath.isEmpty()){
            container.executablePath = SteamService.getInstalledExe(gameId)
            container.saveData()
        }
        if (!ContainerUtils.isAbsoluteWindowsPath(container.executablePath)){
            // Create ColdClientLoader.ini file
            SteamUtils.writeColdClientIni(gameId, container, appLaunchInfo)
        }
        val controllerVdfText = SteamService.resolveSteamControllerVdfText(gameId)
        if (controllerVdfText.isNullOrEmpty()) {
            Timber.tag("XServerScreen").i("No steam controller VDF resolved for $gameId")
        } else {
            Timber.tag("XServerScreen").i("Resolved steam controller VDF for $gameId")
        }
    }

    val args = if (testGraphics) {
        "\"Z:/opt/apps/TestD3D.exe\""
    } else if (bootToContainer) {
        "\"wfm.exe\""
    } else if (isCustomGame) {
        // For Custom Games, we can launch even without appLaunchInfo
        // Use the executable path from container config. If missing, try to auto-detect
        // a unique .exe in the game folder (ignoring installers like "unins*").
        var executablePath = container.executablePath

        // Find the A: drive (which should map to the game folder)
        var gameFolderPath: String? = null
        for (drive in Container.drivesIterator(container.drives)) {
            if (drive[0] == "A") {
                gameFolderPath = drive[1]
                break
            }
        }

        if (executablePath.isEmpty()) {
            // Attempt auto-detection only when we have the physical folder path
            if (gameFolderPath == null) {
                Timber.tag("XServerScreen").e("Could not find A: drive for Custom Game: $appId")
                return "winhandler.exe \"wfm.exe\""
            }
            val auto = CustomGameScanner.findUniqueExeRelativeToFolder(gameFolderPath)
            if (auto != null) {
                Timber.tag("XServerScreen").i("Auto-selected Custom Game exe: $auto")
                executablePath = auto
                container.executablePath = auto
                container.saveData()
            } else {
                Timber.tag("XServerScreen").w("No unique executable found for Custom Game: $appId")
                return "winhandler.exe \"wfm.exe\""
            }
        }

        if (ContainerUtils.isAbsoluteWindowsPath(executablePath)) {
            return "winhandler.exe \"$executablePath\""
        }

        if (gameFolderPath == null) {
            Timber.tag("XServerScreen").e("Could not find A: drive for Custom Game: $appId")
            return "winhandler.exe \"wfm.exe\""
        }

        // Set working directory to the game folder
        val executableDir = gameFolderPath + "/" + executablePath.substringBeforeLast("/", "")
        guestProgramLauncherComponent.workingDir = File(executableDir)

        // Normalize path separators (ensure Windows-style backslashes)
        val normalizedPath = executablePath.replace('/', '\\')
        envVars.put("WINEPATH", "A:\\")
        "\"A:\\${normalizedPath}\""
    } else if (container.executablePath.isEmpty()) {
        // For Steam games, we need appLaunchInfo
        Timber.tag("XServerScreen").w("appLaunchInfo is null for Steam game: $appId")
        "\"wfm.exe\""
    } else {
        if (ContainerUtils.isAbsoluteWindowsPath(container.executablePath)) {
            "\"${container.executablePath}\""
        } else if (container.isLaunchRealSteam) {
            val appDirPath = SteamService.getAppDirPath(gameId)
            // Mirror Steam's LaunchApp: the app's launch config supplies executable,
            // arguments and working dir; a user-chosen exe in the container wins,
            // and keeps the config's arguments only when it is the same executable.
            val launchExe = appLaunchInfo?.executable?.trim('/').orEmpty()
            val exePath = container.executablePath.ifEmpty { launchExe.ifEmpty { SteamService.getInstalledExe(gameId) } }
            val launchArgs = SteamUtils.launchConfigArguments(appLaunchInfo, exePath)
            val normalizedExe = exePath.replace('/', '\\').trimStart('\\')
            val gameFolderName = appDirPath.substringAfterLast('/').ifEmpty { gameId.toString() }
            val steamRoot = "C:\\Program Files (x86)\\Steam"
            // Workshop items GameNative downloaded aren't known to the real Steam client, so games that
            // take mods on the command line get them here (WorkshopCompatibilityOverride.launchArgs).
            val workshopArgs = runCatching {
                kotlinx.coroutines.runBlocking(Dispatchers.IO) { WorkshopManager.launchArgsFor(context, gameId) }
            }.getOrDefault("")
            val extraArgs = listOf(launchArgs, workshopArgs, gameArgs.trim()).filter { it.isNotEmpty() }.joinToString(" ")
            // Launcher chains don't always pass arguments on (Empire at War: runme2 -> swfoc -> StarWarsG).
            // A game fix DLL inside the game (gamecache) appends this when it's missing.
            if (workshopArgs.isNotEmpty()) envVars.put("GAMECACHE_ADD_ARGS", workshopArgs)
            execArgsPassedToGame = true
            val gameCmd = "\"$steamRoot\\steamapps\\common\\$gameFolderName\\$normalizedExe\"" + (if (extraArgs.isNotEmpty()) " $extraArgs" else "")
            val launchWorkDir = appLaunchInfo?.workingDir?.trim('/').orEmpty()
            val relDir = if (launchWorkDir.isNotEmpty()) launchWorkDir else exePath.replace('\\', '/').substringBeforeLast("/", "")
            val exeSubDir = relDir.replace('/', '\\')
            val gameDir = "$steamRoot\\steamapps\\common\\$gameFolderName" + (if (exeSubDir.isNotEmpty()) "\\$exeSubDir" else "")
            guestProgramLauncherComponent.workingDir = File(appDirPath + (if (relDir.isNotEmpty()) "/$relDir" else ""))
            realSteamGameExecutable = normalizedExe
            envVars.put("PROTON_DISABLE_LSTEAMCLIENT", "1")
            envVars.put("PROTON_LIMIT_ADDRESS_SPACE", "1")
            if (offline || container.isSteamOfflineMode) envVars.put("STEAMHOST_OFFLINE", "1")
            envVars.put("STEAMHOST_ACCOUNT", PrefManager.username)
            envVars.put("STEAMHOST_TOKEN", SteamHostAuth.seal(context.packageName, PrefManager.refreshToken))
            envVars.put("STEAMHOST_STEAMID64", PrefManager.steamUserSteamId64.toString())
            envVars.put("STEAMHOST_APPID", gameId.toString())
            envVars.put("STEAMHOST_GAME_CMD", gameCmd)
            envVars.put("STEAMHOST_GAME_DIR", gameDir)
            envVars.put("STEAMHOST_INSTALL_DIR", "$steamRoot\\steamapps\\common\\$gameFolderName")
            val exeRel = exePath.replace('\\', '/').trim('/')
            val launchOption = (SteamService.getWindowsLaunchInfos(gameId).firstOrNull { it.executable.trim('/').equals(exeRel, ignoreCase = true) } ?: appLaunchInfo)
                ?.option?.takeIf { it >= 0 }
            if (launchOption != null) envVars.put("STEAMHOST_LAUNCH_OPTION", launchOption.toString())
            if (SteamUtils.isSteamInputEnabled(container, gameId)) envVars.put("STEAMHOST_STEAMINPUT", "1")
            Timber.i("Real-Steam via steamhost: game=$gameCmd dir=$gameDir option=$launchOption")
            "\"C:\\\\Program Files (x86)\\\\Steam\\\\steam.exe\""
        } else {
            var executablePath = ""
            if (container.executablePath.isNotEmpty()) {
                executablePath = container.executablePath
            } else {
                executablePath = SteamService.getInstalledExe(gameId)
                container.executablePath = executablePath
                container.saveData()
            }
            if (executablePath.endsWith(".bat", ignoreCase = true)) {
                val appDirPath = SteamService.getAppDirPath(gameId)
                val executableDir = appDirPath + "/" + executablePath.substringBeforeLast("/", "")
                guestProgramLauncherComponent.workingDir = File(executableDir);
                Timber.i("Working directory is ${executableDir}")

                Timber.i("Final exe path is " + executablePath)
                val drives = container.drives
                val driveIndex = drives.indexOf(appDirPath)
                // greater than 1 since there is the drive character and the colon before the app dir path
                val drive = if (driveIndex > 1) {
                    drives[driveIndex - 2]
                } else {
                    Timber.e("Could not locate game drive")
                    'D'
                }
                if (appLaunchInfo != null){
                    envVars.put("WINEPATH", "$drive:/${appLaunchInfo.workingDir}")
                }
                "\"$drive:/${executablePath}\""
            } else {
                "\"C:\\\\Program Files (x86)\\\\Steam\\\\steamclient_loader_x64.exe\""
            }
        }
    }

    return "winhandler.exe $args"
}
private fun getSteamlessTarget(
    appId: String,
    container: Container,
    appLaunchInfo: LaunchInfo?,
): String {
    val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
    val appDirPath = SteamService.getAppDirPath(gameId)
    // Use container.executablePath if set, otherwise fall back to auto-detection
    val executablePath = if (container.executablePath.isNotEmpty()) {
        container.executablePath
    } else {
        SteamService.getInstalledExe(gameId)
    }
    val drives = container.drives
    val driveIndex = drives.indexOf(appDirPath)
    // greater than 1 since there is the drive character and the colon before the app dir path
    val drive = if (driveIndex > 1) {
        drives[driveIndex - 2]
    } else {
        Timber.e("Could not locate game drive")
        'D'
    }
    return "$drive:\\${executablePath}"
}

private fun exit(
    winHandler: WinHandler?,
    frameRating: FrameRating?,
    appInfo: SteamApp?,
    container: Container,
    appId: String,
    onExit: (onComplete: (() -> Unit)?) -> Unit,
    navigateBack: () -> Unit,
    reason: String,
) {
    Timber.i("Exit called: $reason")
    ContainerAffinity.disarm()

    if (!isExiting.compareAndSet(false, true)) {
        Timber.i("Exit already in progress, ignoring duplicate request")
        return
    }

    if (sessionStartedAt > 0L) {
        val since = sessionStartedAt
        sessionStartedAt = 0L
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                PreInstallSteps.getGameDir(container)?.let { UnrealCrashLog.logRecentCrash(it, since) }
            }.onFailure { Timber.w(it, "Could not read the game's crash log") }
        }
    }



    // Store session data in container metadata
    frameRating?.let { rating ->
        container.putSessionMetadata("avg_fps", rating.avgFPS)
        container.putSessionMetadata("session_length_sec", rating.sessionLengthSec.toInt())
        container.putSessionMetadata("total_frames", rating.totalFrames)
        container.saveData()
    }

    // only needed in exit() — OS reclaims on process death, so onDestroy fallback skips this
    try {
        winHandler?.stop()
    } catch (e: Exception) {
        Timber.e(e, "winHandler.stop() failed during exit")
    }

    // The panel listener is session-wide, so both display types drop it here.
    releasePanelRefreshListener()

    GameNativeDrm.nativeStop()
    PluviaApp.shutdownEnvironment()

    // FEX writes its code maps as it goes and flushes on a normal guest exit. Compile them into code
    // caches on the device once the environment is down; nothing is uploaded.
    (frameRating?.context ?: PluviaApp.xServerView?.context)?.applicationContext?.let { appContext ->
        val sessionLauncher = FexCodeCaches.endSession(container)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { FexCodeCaches.afterSession(appContext, container, sessionLauncher) }
                .onFailure { Timber.w(it, "Code cache compile could not start") }
        }
    }

    // empty Wine/XDG trash in background after container stops
    CoroutineScope(Dispatchers.IO).launch {
        try {
            val trashDir = File(container.rootDir, ".local/share/Trash")
            val children = trashDir.listFiles()
            if (children == null) {
                // No Trash folder is the normal case: nothing was ever deleted to it.
                if (trashDir.exists()) Timber.w("Trash dir unreadable: ${trashDir.path}")
            } else if (children.isEmpty()) {
                Timber.d("Trash empty")
            } else {
                Timber.d("Emptying trash (${children.size} items)")
                val deleted = children.count { child -> FileUtils.delete(child) }
                Timber.d("Trash cleanup done: $deleted/${children.size} items deleted")
            }
        } catch (e: Exception) {
            Timber.e(e, "Error emptying Wine/XDG trash")
        }
    }
    frameRating?.writeSessionSummary()

    if (MainActivity.wasLaunchedViaExternalIntent) {
        Timber.i("[IntentLaunch]: Waiting for exit handling before returning to external launcher")
        onExit(navigateBack)
    } else {
        onExit(null)
        navigateBack()
    }
}

/**
 * Helper data class to hold redistributable installation context
 */
private data class RedistContext(
    val commonRedistDir: File,
    val driveLetter: Char,
    val guestProgramLauncherComponent: GuestProgramLauncherComponent
)

/**
 * Gets the _CommonRedist directory and drive letter for the game
 * @return RedistContext if valid, null otherwise
 */
private fun getRedistDirectory(
    appId: String,
    container: Container,
    guestProgramLauncherComponent: GuestProgramLauncherComponent
): RedistContext? {
    val steamAppId = ContainerUtils.extractGameIdFromContainerId(appId)
    val gameDirPath = SteamService.getAppDirPath(steamAppId)
    val commonRedistDir = File(gameDirPath, "_CommonRedist")

    if (!commonRedistDir.exists() || !commonRedistDir.isDirectory()) {
        Timber.tag("installRedist").i("_CommonRedist directory not found at ${commonRedistDir.absolutePath}")
        return null
    }

    // Get the drive letter for the game directory
    val drives = container.drives
    val driveIndex = drives.indexOf(gameDirPath)
    val driveLetter = if (driveIndex > 1) {
        drives[driveIndex - 2]
    } else {
        Timber.tag("installRedist").e("Could not locate game drive for redistributables")
        return null
    }

    return RedistContext(commonRedistDir, driveLetter, guestProgramLauncherComponent)
}

/**
 * Installs redistributables from _CommonRedist folder
 * if shared depots are present and the redistributable executables exist.
 */
private fun installRedistributables(
    context: Context,
    container: Container,
    appId: String,
    guestProgramLauncherComponent: GuestProgramLauncherComponent,
    imageFs: ImageFs,
) {
    try {
        val steamAppId = ContainerUtils.extractGameIdFromContainerId(appId)

        val installedBranch = SteamService.getInstalledApp(steamAppId)?.branch ?: "public"
        val downloadableDepots = SteamService.getDownloadableDepots(steamAppId)
        val sharedDepots = downloadableDepots.filter { (_, depotInfo) ->
            val manifest = depotInfo.manifests[installedBranch]
            manifest == null || manifest.gid == 0L
        }

        if (sharedDepots.isEmpty()) {
            Timber.tag("installRedist").i("No shared depots found, skipping redistributable installation")
            return
        }

        Timber.tag("installRedist").i("Found ${sharedDepots.size} shared depot(s), checking for redistributables")

        // Get redistributable directory context
        val redistContext = getRedistDirectory(appId, container, guestProgramLauncherComponent) ?: run {
            Timber.tag("installRedist").i("Could not set up redistributable context, skipping installation")
            return
        }

        Timber.tag("installRedist").i("Finished checking for redistributables")
    } catch (e: Exception) {
        Timber.tag("installRedist").e(e, "Error in installRedistributables: ${e.message}")
    }
}

private fun unpackExecutableFile(
    context: Context,
    needsUnpacking: Boolean,
    container: Container,
    appId: String,
    appLaunchInfo: LaunchInfo?,
    guestProgramLauncherComponent: GuestProgramLauncherComponent,
    containerVariantChanged: Boolean,
    onError: ((String) -> Unit)? = null,
) {
    val imageFs = ImageFs.find(context)
    var output = StringBuilder()
    val monoMsi = File(imageFs.getRootDir(), "opt/mono-gecko-offline/wine-mono-11.0.0-x86.msi")
    WineMsiCache.deleteCachedCopies(imageFs, monoMsi)
    WineMono.ensureBase(container, monoMsi, guestProgramLauncherComponent)
    WineMono.markOwnInstall(container, imageFs)
    WineMono.ensureArm64Runtime(container, imageFs)
    if (needsUnpacking || containerVariantChanged){
        try {
            PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Installing Mono..."))
            val monoOutput = WineMono.install(container, imageFs, monoMsi, guestProgramLauncherComponent)
            output.append(monoOutput)
            Timber.i("Result of mono command " + output)
            WineMono.ensureArm64Runtime(container, imageFs)
        } catch (e: Exception) {
            Timber.e("Error during mono installation: $e")
        }

        // Install redistributables if shared depots are present
        try {
            installRedistributables(context, container, appId, guestProgramLauncherComponent, imageFs)
        } catch (e: Exception) {
            Timber.tag("installRedist").e(e, "Error installing redistributables: ${e.message}")
        }
    }
    if (!needsUnpacking || ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM){
        // We need to clear the flag here, otherwise Mono installs every boot for non-steam games
        if (needsUnpacking) {
            container.setNeedsUnpacking(false)
            container.saveData()
            Timber.d("Cleared needsUnpacking for non-Steam source after Mono/unpack pass")
        }
        return
    }
    try {
        val rootDir: File = imageFs.getRootDir()

        try {
            if (!container.isLaunchRealSteam) {
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Handling DRM..."))
            }
            // a:/.../GameDir/orig_dll_path.txt  (same dir as the EXE inside A:)
            val origTxtFile  = File("${imageFs.wineprefix}/dosdevices/a:/orig_dll_path.txt")

            if (LinuxFexHybrid.isEnabled(container)) {
                Timber.i("Skipping interface generation (hybrid launch)")
            } else if (origTxtFile.exists()) {
                val relDllPaths = origTxtFile.readLines().map { it.trim() }.filter { it.isNotBlank() }
                if (relDllPaths.isNotEmpty()) {
                    Timber.i("Found ${relDllPaths.size} DLL path(s) in orig_dll_path.txt")
                    for (relDllPath in relDllPaths) {
                        try {
                            val origDll = File("${imageFs.wineprefix}/dosdevices/a:/$relDllPath")
                            if (origDll.exists()) {
                                val genCmd = "wine cmd /c \"z:\\generate_interfaces_file.exe A:\\" + relDllPath.replace('/', '\\') + " & wineserver -k\""
                                Timber.i("Running generate_interfaces_file $genCmd")
                                val genOutput = guestProgramLauncherComponent.execShellCommand(genCmd)

                                val origSteamInterfaces = File("${imageFs.wineprefix}/dosdevices/z:/steam_interfaces.txt")
                                if (origSteamInterfaces.exists()) {
                                    val finalSteamInterfaces = File(origDll.parent, "steam_interfaces.txt")
                                    try {
                                        Files.copy(
                                            origSteamInterfaces.toPath(),
                                            finalSteamInterfaces.toPath(),
                                            StandardCopyOption.REPLACE_EXISTING,
                                        )
                                        Timber.i("Copied steam_interfaces.txt to ${finalSteamInterfaces.absolutePath}")
                                    } catch (ioe: IOException) {
                                        Timber.w(ioe, "Failed to copy steam_interfaces.txt for $relDllPath")
                                    }
                                } else {
                                    Timber.w("steam_interfaces.txt not found at $origSteamInterfaces for $relDllPath")
                                }

                                Timber.i("Result of generate_interfaces_file command $genOutput")
                            } else {
                                Timber.w("DLL specified in orig_dll_path.txt not found: $origDll")
                            }
                        } catch (e: Exception) {
                            Timber.w(e, "Failed to process DLL path $relDllPath, continuing with next path")
                        }
                    }
                } else {
                    Timber.i("orig_dll_path.txt is empty; skipping interface generation")
                }
            } else {
                Timber.i("orig_dll_path.txt not present; skipping interface generation")
            }
        } catch (e: Exception) {
            Timber.e("Error running generate_interfaces_file: $e")
        }

        output = StringBuilder()

        if (!container.isLaunchRealSteam) {
            val exePaths = if (container.isUnpackFiles) {
                val scanned = ContainerUtils.scanExecutablesInADrive(container.drives)
                val filtered = ContainerUtils.filterExesForUnpacking(scanned)
                if (filtered.isEmpty()) listOf(container.executablePath).filter { it.isNotEmpty() && !ContainerUtils.isAbsoluteWindowsPath(it) } else filtered
            } else {
                listOf(container.executablePath).filter { it.isNotEmpty() && !ContainerUtils.isAbsoluteWindowsPath(it) }
            }
            if (exePaths.isEmpty()) {
                Timber.w("No executable path set, skipping Steamless")
            } else {
                PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Handling DRM..."))
                for ((index, executablePath) in exePaths.withIndex()) {
                    if (exePaths.size > 1) {
                        PluviaApp.events.emit(AndroidEvent.SetBootingSplashText("Handling DRM (${index + 1}/${exePaths.size})"))
                    }
                    var batchFile: File? = null
                    // A leftover .unpacked.exe from an earlier pass would otherwise be copied over a
                    // freshly updated exe when Steamless finds no DRM this time (stale binary bug).
                    File(imageFs.wineprefix + "/dosdevices/a:/" + executablePath.replace('\\', '/') + ".unpacked.exe").delete()
                    try {
                        // Normalize path: use forward slashes for Unix format, backslashes for Windows
                        val normalizedPath = executablePath.replace('/', '\\')
                        val windowsPath = "A:\\$normalizedPath"

                        // Create a batch file that Wine can execute, to handle paths with spaces in them
                        batchFile = File(imageFs.getRootDir(), "tmp/steamless_wrapper.bat")
                        batchFile.parentFile?.mkdirs()
                        batchFile.writeText("@echo off\r\nz:\\Steamless\\Steamless.CLI.exe \"$windowsPath\"\r\n")

                        val slCmd = "wine z:\\tmp\\steamless_wrapper.bat"
                        val slOutput = guestProgramLauncherComponent.execShellCommand(slCmd)
                        output.append(slOutput)
                        Timber.i("Finished processing executable. Result: $output")
                    } catch (e: Exception) {
                        Timber.e(e, "Error running Steamless on $executablePath")
                        output.append("Error processing $executablePath: ${e.message}\n")
                    } finally {
                        batchFile?.delete()
                    }

                    // Process file moving for the executable
                    try {
                        val unixPath = executablePath.replace('\\', '/')
                        val exe = File(imageFs.wineprefix + "/dosdevices/a:/" + unixPath)
                        val unpackedExe = File(
                            imageFs.wineprefix + "/dosdevices/a:/" + unixPath + ".unpacked.exe",
                        )
                        val originalExe = File(
                            imageFs.wineprefix + "/dosdevices/a:/" + unixPath + ".original.exe",
                        )

                        val windowsPathForLog = "A:\\${executablePath.replace('/', '\\')}"
                        Timber.i("Moving files for $windowsPathForLog")
                        if (exe.exists() && unpackedExe.exists()) {
                            // Rename the original instead of copying it (exes can be hundreds of MB on the boot path).
                            // The .unpacked.exe stays as a cache for SteamUtils.restoreUnpackedExecutable.
                            if (originalExe.exists()) {
                                Timber.i("Original backup exists for $windowsPathForLog; skipping overwrite")
                            } else {
                                Files.move(exe.toPath(), originalExe.toPath())
                            }
                            try {
                                Files.copy(unpackedExe.toPath(), exe.toPath(), REPLACE_EXISTING)
                            } catch (e: IOException) {
                                // Never leave the game without its exe.
                                if (!exe.exists() && originalExe.exists()) Files.copy(originalExe.toPath(), exe.toPath())
                                throw e
                            }
                            Timber.i("Successfully moved files for $windowsPathForLog")
                        } else {
                            val errorMsg =
                                "Either exe or unpacked exe does not exist for $windowsPathForLog. Exe: ${exe.exists()}, Unpacked: ${unpackedExe.exists()}"
                            Timber.w(errorMsg)
                        }
                    } catch (e: Exception) {
                        Timber.e(e, "Error moving files for $executablePath")
                    }
                }
            }
        } else {
            Timber.i("Skipping Steamless (launchRealSteam=${container.isLaunchRealSteam}, useLegacyDRM=${container.isUseLegacyDRM}, unpackFiles=${container.isUnpackFiles})")
        }

        output = StringBuilder()
        try {
            val wsOutput = guestProgramLauncherComponent.execShellCommand("wineserver -k")
            output.append(wsOutput)
            Timber.i("Result of wineserver -k command " + output)
        } catch (e: Exception) {
            Timber.e("Error running wineserver: $e")
        }
        container.setNeedsUnpacking(false)
        Timber.d("Setting needs unpacking to false")
        container.saveData()
    } catch (e: Exception) {
        Timber.e("Error during unpacking: $e")
        onError?.invoke("Error during unpacking: ${e.message}")
    } finally {
        // no-op
    }
}

private fun extractArm64ecInputDLLs(context: Context, container: Container) {
    val inputAsset = "arm64ec_input_dlls.tzst"
    val wineVersion: String? = container.getWineVersion()
    if (wineVersion == null || !wineVersion.contains("proton-9.0-arm64ec")) return
    val wineFolder = File(ImageFs.find(context).getWinePath() + "/lib/wine/")
    // The asset only changes with an app update; the bundled-assets identity says whether it did.
    val signature = listOf(inputAsset, ExtractionFingerprint.bundledAssetsIdentity(context), wineFolder.path).joinToString("|")
    ExtractionFingerprint.runIfChanged(container, "arm64ec-input-dlls", signature) { recorder ->
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context.assets, inputAsset, wineFolder, recorder).also {
            if (!it) Timber.w("Failed to extract $inputAsset")
        }
    }
}

private suspend fun setupWineSystemFiles(
    context: Context,
    firstTimeBoot: Boolean,
    screenInfo: ScreenInfo,
    xServerState: MutableState<XServerState>,
    // xServerViewModel: XServerViewModel,
    container: Container,
    containerManager: ContainerManager,
    // shortcut: Shortcut?,
    envVars: EnvVars,
    contentsManager: ContentsManager,
    onExtractFileListener: OnExtractFileListener?,
    gameSession: Boolean,
) {
    val imageFs = ImageFs.find(context)
    val appVersion = AppUtils.getVersionCode(context).toString()
    val imgVersion = imageFs.getVersion().toString()
    var containerDataChanged = false

    val appliedContainerVariant = container.getExtra("appliedContainerVariant")
    val appliedWineVersion = container.getExtra("appliedWineVersion")
    val markersMissing = appliedContainerVariant.isEmpty() || appliedWineVersion.isEmpty()
    val firstBoot = container.getExtra("appVersion").isEmpty()
    val imgVersionChanged = container.getExtra("imgVersion") != imgVersion
    val variantChanged = !markersMissing && container.containerVariant != appliedContainerVariant
    val wineVersionChanged = !markersMissing && container.wineVersion != appliedWineVersion

    if (firstBoot || imgVersionChanged || variantChanged || wineVersionChanged) {
        applyGeneralPatches(context, container, imageFs, xServerState.value.wineInfo, containerManager, onExtractFileListener)
        container.putExtra("appliedContainerVariant", container.containerVariant)
        container.putExtra("appliedWineVersion", container.wineVersion)
        container.putExtra("appVersion", appVersion)
        container.putExtra("imgVersion", imgVersion)
        containerDataChanged = true
    } else if (markersMissing) {
        // Pre-existing container: trust the on-disk prefix and adopt it as-is.
        container.putExtra("appliedContainerVariant", container.containerVariant)
        container.putExtra("appliedWineVersion", container.wineVersion)
        containerDataChanged = true
    }

    check(ContainerOverlayMigrator.migrateIfNeeded(context, contentsManager, container)) {
        "No base prefix for ${container.wineVersion}, cannot launch thin container ${container.id}"
    }

    // Refresh the pulseaudio files only when this launch uses PulseAudio: the refresh deletes and re-extracts
    // the asset (and chmods it) every time, which alsa and GNAudio launches never read.
    if (xServerState.value.audioDriver == "pulseaudio") refreshComponentsFiles(context)

    // Normalize dxwrapper for state (dxvk includes version for extraction switch)
    if (xServerState.value.dxwrapper == "dxvk") {
        xServerState.value = xServerState.value.copy(
            dxwrapper = "dxvk-" + xServerState.value.dxwrapperConfig?.get("version"),
        )
    }

    // Also normalize VKD3D to include version like vkd3d-<version>
    if (xServerState.value.dxwrapper == "vkd3d") {
        xServerState.value = xServerState.value.copy(
            dxwrapper = "vkd3d-" + xServerState.value.dxwrapperConfig?.get("vkd3dVersion"),
        )
    }

    // ALWAYS_REEXTRACT guards against clobbered DLLs; skip it when the files from the last
    // extraction are provably untouched (see ExtractionFingerprint).
    val dxwrapperSignature = listOf(
        xServerState.value.dxwrapper,
        container.containerVariant,
        container.wineVersion,
        container.graphicsDriver,
        DXVKHelper.parseConfig(container.dxWrapperConfig).get("version"),
        ExtractionFingerprint.bundledAssetsIdentity(context),
        imgVersion,
    ).joinToString("|")
    val dxwrapperIntact = ALWAYS_REEXTRACT &&
        ExtractionFingerprint.isIntact(container, "dxwrapper", dxwrapperSignature)
    val needReextract = (ALWAYS_REEXTRACT && !dxwrapperIntact) || xServerState.value.dxwrapper != container.getExtra("dxwrapper") || variantChanged || wineVersionChanged

    Timber.i("needReextract is " + needReextract)
    Timber.i("xServerState.value.dxwrapper is " + xServerState.value.dxwrapper)
    Timber.i("container.getExtra(\"dxwrapper\") is " + container.getExtra("dxwrapper"))

    if (needReextract) {
        ExtractionFingerprint.clear(container, "dxwrapper")
        val recorder = ExtractionFingerprint.Recorder(onExtractFileListener)
        extractDXWrapperFiles(
            context,
            firstTimeBoot,
            container,
            containerManager,
            xServerState.value.dxwrapper,
            imageFs,
            contentsManager,
            recorder,
        )
        // Also track the wrapper DLL slots themselves: content profiles and DLL restores write
        // them without going through the extract listener.
        val windowsDir = File(imageFs.rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
        val dllSlots = DXWRAPPER_DLLS.flatMap { dll ->
            listOf(File(windowsDir, "system32/$dll"), File(windowsDir, "syswow64/$dll"))
        }
        if (!recorder.failed) {
            ExtractionFingerprint.save(
                container, "dxwrapper", dxwrapperSignature,
                recorder.files.filter { !it.isDirectory } + dllSlots,
            )
        }
        container.putExtra("dxwrapper", xServerState.value.dxwrapper)
        containerDataChanged = true
    }

    if (xServerState.value.dxwrapper == "cnc-ddraw") envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\ProgramData\\cnc-ddraw\\ddraw.ini")

    PhysXLayout.applyForLaunch(container)
    // val wincomponents = if (shortcut != null) shortcut.getExtra("wincomponents", container.winComponents) else container.winComponents
    val wincomponents = container.winComponents
    if (!wincomponents.equals(container.getExtra("wincomponents"))) {
        val previousWinComponents = container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)
        val failedWinComponents = extractWinComponentFiles(context, firstTimeBoot, imageFs, container, containerManager, onExtractFileListener)
        container.putExtra("wincomponents", WinComponentInstall.appliedValue(wincomponents, previousWinComponents, failedWinComponents))
        containerDataChanged = true
    }
    // The system.reg edits below share one editor per hive: each editor used to read (and, on a change,
    // rewrite) the multi-MB hive by itself. Nothing between here and the end of this function edits
    // system.reg any other way, so holding the edits until close() changes nothing else.
    val prefixSystemReg = File(imageFs.rootDir, ImageFs.WINEPREFIX + "/system.reg")
    val containerSystemReg = File(container.rootDir, ".wine/system.reg")
    // Normally the same file (the active-container link); kept apart if not, as the edits always were.
    val sameSystemReg = runCatching { prefixSystemReg.canonicalPath == containerSystemReg.canonicalPath }.getOrDefault(false)
    val containerSystemRegExisted = containerSystemReg.isFile
    val prefixRegEditor = WineRegistryEditor(prefixSystemReg)
    val containerRegEditor = if (sameSystemReg) prefixRegEditor else WineRegistryEditor(containerSystemReg)
    try {
        // Native XAudio only helps if Microsoft's DLLs really are in the prefix: verify them each launch,
        // repair from DirectX cabinets on disk, and re-assert the DLL overrides and COM registration.
        NativeXAudioRepair.beginLog(context, container.id)
        runCatching {
            val prefix = File(imageFs.rootDir, ImageFs.WINEPREFIX)
            NativeXAudioRepair.log(context, "prefix ${prefix.absolutePath} -> ${prefix.canonicalPath}")
            NativeXAudioRepair.log(context, "wincomponents $wincomponents")
            NativeXAudioRepair.log(context, "WINEDLLOVERRIDES=${envVars.get("WINEDLLOVERRIDES")} container env: ${container.envVars}")
            if (KeyValueSet(wincomponents).firstOrNull { it[0] == "xaudio" }?.get(1) == "1") {
                val gameDir = PreInstallSteps.getGameDir(container)
                val steamworksShared = gameDir?.parentFile?.let { File(it, "Steamworks Shared") }
                val roots = listOfNotNull(gameDir, steamworksShared)
                val windows = File(prefix, "drive_c/windows")
                // The check reads every DLL and, when one is missing, walks the game and Steamworks Shared trees for
                // cabinets. Skip it while the DLLs it left last time are untouched and those folders haven't changed
                // (a folder's mtime moves when an install adds or removes entries in it) and Wine is the same.
                fun dirState(dir: File?) = if (dir == null) "none" else "${dir.path}:${dir.isDirectory}:${dir.lastModified()}"
                val xaudioSignature = listOf("xaudio-v1", windows.path, container.wineVersion, imgVersion, dirState(gameDir), dirState(steamworksShared)).joinToString("|")
                val ran = ExtractionFingerprint.runIfChanged(container, "xaudio-native", xaudioSignature) { recorder ->
                    var native = NativeXAudioRepair.ensure(context, windows, roots)
                    if (!native) {
                        // No usable cabinet: lay the hosted component archive down again (cached after the first download)
                        // Rare path (no cabinet found); the fingerprint lambda is not a coroutine, so block for the download here.
                        val archive = kotlinx.coroutines.runBlocking { WinComponentDownloader.ensureWinComponentAvailable(context, "xaudio") { } }
                        NativeXAudioRepair.log(context, "re-extracting xaudio component archive: ${archive?.absolutePath ?: "unavailable"}")
                        if (archive != null) {
                            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, archive, windows, null)
                            native = NativeXAudioRepair.ensure(context, windows, emptyList())
                        }
                    }
                    // Only a good result is recorded, so a launch that couldn't make the DLLs native checks again.
                    recorder.files += NativeXAudioRepair.dllFiles(windows)
                    native
                }
                if (ran) NativeXAudioRepair.log(context, "XAudio DLLs native (checked, or unchanged since the last check)")
                WineUtils.overrideWinComponentDlls(context, container, "xaudio", true)
                WineUtils.setWinComponentRegistryKeys(prefixRegEditor, "xaudio", true, hasBuiltinWmDecoderDlls(imageFs))
            }
        }.onFailure { NativeXAudioRepair.log(context, "XAudio check failed: $it") }

        // every launch, not only on a wincomponents change: containers made before the Wine 10 CLSID fix still
        // carry the winegstreamer.dll value, and a Wine version change moves the right DLL under the same toggle
        WineUtils.setWinComponentRegistryKeys(
            prefixRegEditor,
            "wmdecoder",
            KeyValueSet(wincomponents).firstOrNull { it[0] == "wmdecoder" }?.get(1) == "1",
            hasBuiltinWmDecoderDlls(imageFs),
        )

        OpenALRedist.applyForLaunch(container)
        // OpenAL audio: extract native DLLs if WINEDLLOVERRIDES mentions openal32 or soft_oal
        val dllOverrides = EnvVars(container.envVars).get("WINEDLLOVERRIDES")
        val needsOpenalDlls = dllOverrides.contains("openal32") || dllOverrides.contains("soft_oal")
        val openalState = if (needsOpenalDlls) "yes" else "no"
        if (openalState != container.getExtra("openal_dlls") || firstTimeBoot) {
            if (needsOpenalDlls) {
                val windowsDir = File(imageFs.rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")

                // Download or use cached/bundled openal component
                val openalFile = WinComponentDownloader.ensureWinComponentAvailable(context, "openal") { progress ->
                    Timber.d("Downloading openal component: ${(progress * 100).toInt()}%")
                }

                if (openalFile == null) {
                    // Legacy variant: use bundled asset
                    TarCompressorUtils.extract(
                        TarCompressorUtils.Type.ZSTD, context.assets,
                        "wincomponents/openal.tzst", windowsDir, onExtractFileListener,
                    )
                } else {
                    // Modern variant: use downloaded file
                    TarCompressorUtils.extract(
                        TarCompressorUtils.Type.ZSTD, openalFile,
                        windowsDir, onExtractFileListener,
                    )
                }
            }
            container.putExtra("openal_dlls", openalState)
            containerDataChanged = true
        }

        if (container.isLaunchRealSteam) {
            extractSteamFiles(context, container, onExtractFileListener)
        }

        // Scrub files the removed bionic Steam client may have left: the Wine-side
        // lsteamclient.dll comes from Proton's own tree, and the native
        // libsteamclient.so must not be present.
        cleanupBionicSteamAssets(imageFs)

        // Better to directly update registry on every launch, no need to rely on container `desktopTheme` value
        val desktopTheme = if (gameSession) WineThemeManager.GAME_SESSION_THEME else WineThemeManager.DEFAULT_DESKTOP_THEME
        WineThemeManager.apply(context, WineThemeManager.ThemeInfo(desktopTheme), screenInfo, !gameSession)

        WineStartMenuCreator.create(context, container)
        WineUtils.createDosdevicesSymlinks(context, container)

        // Wine 11 moved TaskDialog (ordinals 344/345) into the Common-Controls 6.0 SxS assembly; heal prefixes that lack it.
        CommonControlsV6.ensureInstalled(context, container, xServerState.value.wineInfo)

        // VC++ 2005/2008 OpenMP and MFC DLLs only initialize when loaded through their SxS assembly.
        VcSideBySide.ensureInstalled(File(container.rootDir, ".wine/drive_c/windows"))

        val effectiveStartupSelection = container.startupSelection
        // ":s2" versions the service list (winebth added), so existing prefixes apply it once.
        val startupSelection = "$effectiveStartupSelection:s2"
        if (startupSelection != container.getExtra("startupSelection")) {
            WineUtils.changeServicesStatus(containerRegEditor, effectiveStartupSelection != Container.STARTUP_SELECTION_NORMAL)
            container.putExtra("startupSelection", startupSelection)
            containerDataChanged = true
        }

        // As before, only a hive that already existed is checked.
        if (containerSystemRegExisted) runCatching { WineUtils.ensureBluetoothServiceDisabled(containerRegEditor) }
    } finally {
        // One write per hive, and only when an edit changed something.
        prefixRegEditor.close()
        if (!sameSystemReg) containerRegEditor.close()
    }
    runCatching { WineUtils.removeStaleRegistrySaveTemp(container) }
        .onFailure { Timber.w(it, "Could not check the winebth service") }

    if (containerDataChanged) container.saveData()
}

private suspend fun applyGeneralPatches(
    context: Context,
    container: Container,
    imageFs: ImageFs,
    wineInfo: WineInfo,
    containerManager: ContainerManager,
    onExtractFileListener: OnExtractFileListener?,
) {
    Timber.i("Applying general patches")
    val rootDir = imageFs.getRootDir()
    val contentsManager = ContentsManager(context)
    if (!container.isOverlay) {
        Timber.i("Extracting container_pattern_common.tzst")
        containerManager.extractContainerPatternCommon(rootDir, onExtractFileListener)
    }
    if (container.isOverlay) {
        check(ContainerOverlayMigrator.migrateIfNeeded(context, contentsManager, container)) {
            "No base prefix for ${container.wineVersion}, cannot switch thin container ${container.id}"
        }
    } else {
        Timber.i("Attempting to extract _container_pattern.tzst with wine version " + container.wineVersion)
        containerManager.extractContainerPatternFile(container.wineVersion, contentsManager, container.rootDir, onExtractFileListener)
        if (container.basePrefix.isNotEmpty()) {
            container.basePrefix = ""
            container.saveData()
        }
    }
    WineUtils.applySystemTweaks(context, wineInfo)
    SteamInstallScriptRegistry.clearPrefixStamps(File(container.rootDir, ".wine"))
    container.putExtra("graphicsDriver", null)
    container.putExtra("desktopTheme", null)
    container.putExtra("xaudioDllsExtracted", null)
    container.putExtra("wincomponents", null)
    container.putExtra("audioDriver", null)
    container.putExtra("startupSelection", null)
}

private fun hasContainerVariantChanged(container: Container, imageFs: ImageFs): Boolean {
    val appliedVariantSeen = container.getExtra("appliedContainerVariant")
    val appliedWineVersionSeen = container.getExtra("appliedWineVersion")
    val markersAvail = appliedVariantSeen.isNotEmpty() && appliedWineVersionSeen.isNotEmpty()
    val variantMismatch = markersAvail && container.containerVariant != appliedVariantSeen
    val wineVersionMismatch = markersAvail && container.wineVersion != appliedWineVersionSeen
    val imgVersionMismatch = container.getExtra("imgVersion") != imageFs.getVersion().toString()
    return variantMismatch || wineVersionMismatch || imgVersionMismatch
}

/** Launch-time check that the container selects X11; */
internal fun resolveDisplayX11(container: Container?): Boolean {
    return container == null || Container.isX11Display(container.containerVariant, container.displayServer)
}

/**
 * The scan-out layout for buffers this process hands to SurfaceFlinger, "bgra" or "rgba": the container's
 * GNDRM_SCANOUT_LAYOUT override, else the gndrm daemon's device rule (RGBA on Android 16 with a GLES render
 * engine, which aborts surfaceflinger on a BGRA_8888 layer). The override is put in this process's
 * environment first, the way the daemon reads it, and cleared otherwise so an earlier session's does not linger.
 */
internal fun resolveScanoutLayout(container: Container): String {
    val override = EnvVars(container.envVars).get("GNDRM_SCANOUT_LAYOUT")
    try {
        if (override.isNotEmpty()) Os.setenv("GNDRM_SCANOUT_LAYOUT", override, true) else Os.unsetenv("GNDRM_SCANOUT_LAYOUT")
    } catch (e: ErrnoException) {
        Timber.w(e, "Could not set GNDRM_SCANOUT_LAYOUT")
    }
    val layout = try {
        GameNativeDrm.nativeScanoutLayout() ?: "bgra"
    } catch (e: LinkageError) {
        Timber.w(e, "Scan-out layout rule unavailable, assuming bgra")
        "bgra"
    }
    Timber.i("X11 scan-out layout %s (%s)", layout, if (override.isNotEmpty()) "container override" else "device rule")
    return layout
}

private fun refreshComponentsFiles(context: Context) {
    val extractionPairs = listOf(
        "pulseaudio-gamenative-20260919.tzst" to File(context.filesDir, "pulseaudio"),
    )

    AssetUtils.extractComponentsWithVersionCheck(
        extractionPairs,
        context.assets,
        TarCompressorUtils.Type.ZSTD
    )
}

/**
 * Helper function to extract a graphics driver component, downloading if needed (modern variant)
 * or using bundled assets (legacy variant).
 */
private suspend fun extractGraphicsDriverComponent(
    context: Context,
    componentId: String,
    rootDir: File,
    onExtractFileListener: OnExtractFileListener? = null
) {
    val componentFile = GraphicsDriverDownloader.ensureGraphicsDriverAvailable(context, componentId) { progress ->
        Timber.d("Downloading graphics driver $componentId: ${(progress * 100).toInt()}%")
    }

    val extracted = if (componentFile == null) {
        // Legacy variant: use bundled asset
        Timber.d("Extracting graphics driver $componentId from bundled assets")
        TarCompressorUtils.extract(
            TarCompressorUtils.Type.ZSTD, context.assets,
            "graphics_driver/$componentId.tzst", rootDir, onExtractFileListener,
        )
    } else {
        // Modern variant: use downloaded file
        Timber.d("Extracting graphics driver $componentId from downloaded file: ${componentFile.absolutePath}")
        val extractType = if (componentFile.name.endsWith(".tar.xz")) {
            TarCompressorUtils.Type.XZ
        } else {
            TarCompressorUtils.Type.ZSTD
        }
        TarCompressorUtils.extract(
            extractType, componentFile,
            rootDir, onExtractFileListener,
        )
    }
    if (!extracted) {
        Timber.w("Extracting graphics driver component $componentId failed")
        (onExtractFileListener as? ExtractionFingerprint.Recorder)?.failed = true
    }
}

/**
 * Helper function to extract a dxwrapper component, downloading if needed (modern variant)
 * or using bundled assets (legacy variant).
 */
private suspend fun extractDXWrapperComponent(
    context: Context,
    componentId: String,
    windowsDir: File,
    onExtractFileListener: OnExtractFileListener?
) {
    val componentFile = DXWrapperDownloader.ensureDXWrapperAvailable(context, componentId) { progress ->
        Timber.d("Downloading dxwrapper $componentId: ${(progress * 100).toInt()}%")
    }

    val extracted = if (componentFile == null) {
        // Legacy variant: use bundled asset
        Timber.d("Extracting dxwrapper $componentId from bundled assets")
        SharedComponents.extractAndLink(
            context, componentId, TarCompressorUtils.Type.ZSTD,
            "dxwrapper/$componentId.tzst", windowsDir, onExtractFileListener,
        )
    } else {
        // Modern variant: use downloaded file
        Timber.d("Extracting dxwrapper $componentId from downloaded file: ${componentFile.absolutePath}")
        SharedComponents.extractAndLink(
            context, componentId, TarCompressorUtils.Type.ZSTD,
            componentFile, windowsDir, onExtractFileListener,
        )
    }
    if (!extracted) {
        Timber.w("Extracting dxwrapper component $componentId failed")
        (onExtractFileListener as? ExtractionFingerprint.Recorder)?.failed = true
    }
}

private suspend fun extractDXWrapperFiles(
    context: Context,
    firstTimeBoot: Boolean,
    container: Container,
    containerManager: ContainerManager,
    dxwrapper: String,
    imageFs: ImageFs,
    contentsManager: ContentsManager,
    onExtractFileListener: OnExtractFileListener?,
) {
    val dlls = DXWRAPPER_DLLS
    val splitDxWrapper = if (dxwrapper == "cnc-ddraw" || dxwrapper.startsWith("cnc-ddraw-")) {
        "cnc-ddraw"
    } else {
        dxwrapper.substringBefore('-')
    }
    if (firstTimeBoot && splitDxWrapper != "vkd3d" && !container.isOverlay) cloneOriginalDllFiles(imageFs, *dlls)
    val rootDir = imageFs.getRootDir()
    val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")

    when (splitDxWrapper) {
        "wined3d" -> {
            restoreOriginalDllFiles(context, container, containerManager, imageFs, *dlls)
        }
        "cnc-ddraw" -> {
            restoreOriginalDllFiles(context, container, containerManager, imageFs, *dlls)
            val assetDir = "dxwrapper/cnc-ddraw-" + DefaultVersion.CNC_DDRAW
            val configFile = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/ProgramData/cnc-ddraw/ddraw.ini")
            if (!configFile.isFile) FileUtils.copy(context, "$assetDir/ddraw.ini", configFile)
            val shadersDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/ProgramData/cnc-ddraw/Shaders")
            FileUtils.delete(shadersDir)
            FileUtils.copy(context, "$assetDir/Shaders", shadersDir)
            TarCompressorUtils.extract(
                TarCompressorUtils.Type.ZSTD, context.assets,
                "$assetDir/ddraw.tzst", windowsDir, onExtractFileListener,
            )
        }
        "vkd3d" -> {
            Timber.i("Extracting VKD3D D3D12 DLLs for dxwrapper: $dxwrapper")
            val profile: ContentProfile? = contentsManager.getProfileByEntryName(dxwrapper)
            // Determine graphics driver to choose DXVK version
            val vortekLike = container.graphicsDriver == "vortek" || container.graphicsDriver == "adreno" || container.graphicsDriver == "sd-8-elite"
            val dxvkMinVersion = "2.6.1-gplasync"
            val dxwrapperConfig = DXVKHelper.parseConfig(container.dxWrapperConfig)
            val dxvkVersion = dxwrapperConfig.get("version", dxvkMinVersion)
            val dxvkVersionForVkd3d = if (vortekLike && GPUHelper.vkGetApiVersionSafe() < GPUHelper.vkMakeVersion(1, 3, 0)) {
                "1.10.3"
            } else if (ManifestComponentHelper.isAtLeastVersion(dxvkVersion, 2, 1, 0)) {
                dxvkVersion
            } else {
                dxvkMinVersion
            }
            Timber.i("Extracting VKD3D DX version for dxwrapper: $dxvkVersionForVkd3d")
            extractDXWrapperComponent(context, "dxvk-$dxvkVersionForVkd3d", windowsDir, onExtractFileListener)

            if (profile != null) {
                Timber.d("Applying user-defined VKD3D content profile: " + dxwrapper)
                contentsManager.applyContent(profile);
            } else {
                // Determine VKD3D version from state config
                Timber.i("Extracting VKD3D D3D12 DLLs version: $dxwrapper")
                extractDXWrapperComponent(context, dxwrapper, windowsDir, onExtractFileListener)
            }
        }
        else -> {
            val profile: ContentProfile? = contentsManager.getProfileByEntryName(dxwrapper)
            // This block handles dxvk-VERSION strings
            Timber.i("Extracting DXVK/D8VK DLLs for dxwrapper: $dxwrapper")
            restoreOriginalDllFiles(context, container, containerManager, imageFs, "d3d12.dll", "d3d12core.dll", "ddraw.dll")
            if (profile != null) {
                Timber.d("Applying user-defined DXVK content profile: " + dxwrapper)
                contentsManager.applyContent(profile);
            } else {
                extractDXWrapperComponent(context, dxwrapper, windowsDir, onExtractFileListener)
            }
            extractDXWrapperComponent(context, "d8vk-${DefaultVersion.D8VK}", windowsDir, onExtractFileListener)
        }
    }
}
private fun cloneOriginalDllFiles(imageFs: ImageFs, vararg dlls: String) {
    val rootDir = imageFs.rootDir
    val cacheDir = File(rootDir, ImageFs.CACHE_PATH + "/original_dlls")
    if (!cacheDir.isDirectory) cacheDir.mkdirs()
    val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
    val dirnames = arrayOf("system32", "syswow64")

    for (dll in dlls) {
        for (dirname in dirnames) {
            val dllFile = File(windowsDir, "$dirname/$dll")
            if (dllFile.isFile) FileUtils.copy(dllFile, File(cacheDir, "$dirname/$dll"))
        }
    }
}
private fun restoreOriginalDllFiles(
    context: Context,
    container: Container,
    containerManager: ContainerManager,
    imageFs: ImageFs,
    vararg dlls: String,
) {
    val rootDir = imageFs.rootDir
    if (container.isOverlay) {
        val upperDir = ContainerFiles.upperDir(container)
        for (dll in dlls) {
            ContainerFiles.removeOverride(upperDir, "drive_c/windows/system32/$dll")
            ContainerFiles.removeOverride(upperDir, "drive_c/windows/syswow64/$dll")
        }
    } else {
        val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
        var system32dlls: File? = null
        var syswow64dlls: File? = null

        if (container.wineVersion.contains("arm64ec")) system32dlls = File(imageFs.getWinePath() + "/lib/wine/aarch64-windows")
        else system32dlls = File(imageFs.getWinePath() + "/lib/wine/x86_64-windows")

        syswow64dlls = File(imageFs.getWinePath() + "/lib/wine/i386-windows")

        for (dll in dlls) {
            var srcFile = File(system32dlls, dll)
            var dstFile = File(windowsDir, "system32/" + dll)
            FileUtils.copy(srcFile, dstFile)
            srcFile = File(syswow64dlls, dll)
            dstFile = File(windowsDir, "syswow64/" + dll)
            FileUtils.copy(srcFile, dstFile)
        }
    }
}
private fun hasBuiltinWmDecoderDlls(imageFs: ImageFs): Boolean =
    File(imageFs.getWinePath(), "lib/wine/i386-windows/wmvdecod.dll").exists() &&
        File(imageFs.getWinePath(), "lib/wine/i386-windows/wmadmod.dll").exists()

private suspend fun extractWinComponentFiles(
    context: Context,
    firstTimeBoot: Boolean,
    imageFs: ImageFs,
    container: Container,
    containerManager: ContainerManager,
    // shortcut: Shortcut?,
    onExtractFileListener: OnExtractFileListener?,
): Set<String> {
    val rootDir = imageFs.rootDir
    val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
    val systemRegFile = File(rootDir, ImageFs.WINEPREFIX + "/system.reg")
    val failed = linkedSetOf<String>()

    try {
        val wincomponentsJSONObject = JSONObject(FileUtils.readString(context, "wincomponents/wincomponents.json"))
        val dlls = mutableListOf<String>()
        // val wincomponents = if (shortcut != null) shortcut.getExtra("wincomponents", container.winComponents) else container.winComponents
        val wincomponents = container.winComponents

        if (firstTimeBoot) {
            for (wincomponent in KeyValueSet(wincomponents)) {
                val dlnames = wincomponentsJSONObject.getJSONArray(wincomponent[0])
                for (i in 0 until dlnames.length()) {
                    val dlname = dlnames.getString(i)
                    dlls.add(if (!dlname.endsWith(".exe")) "$dlname.dll" else dlname)
                }
            }

            if (!container.isOverlay) cloneOriginalDllFiles(imageFs, *dlls.toTypedArray())
            dlls.clear()
        }

        val oldWinComponentsMap = KeyValueSet(container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)).associate { it[0] to it[1] }

        for (wincomponent in KeyValueSet(wincomponents)) {
            val oldValue = oldWinComponentsMap[wincomponent[0]]
            if (oldValue == null){

                Timber.d("Wincomponent ${wincomponent[0]} does not exist in oldwincomponents, skipping")
            }
            if (oldValue == wincomponent[1] && !firstTimeBoot) continue
            val identifier = wincomponent[0]
            val useNative = wincomponent[1].equals("1")
            val extractDir = if (identifier == PhysXLayout.COMPONENT) windowsDir.parentFile!! else windowsDir

            if (!container.wineVersion.contains("arm64ec") && identifier.contains("opengl") && useNative) continue

            // Note: GameNative do not bundle directinput and directinput8 dlls, need to skip them and use wine/proton dll instead
            if (useNative && (identifier != "directinput8" && identifier != "directinput")) {
                val placed = (onExtractFileListener == null && RedistInstallerExtractor.placeComponent(context, container, identifier, windowsDir)) ||
                    WinComponentInstall.attempt(identifier) {
                        // Download or use cached/bundled wincomponent
                        val componentFile = WinComponentDownloader.ensureWinComponentAvailable(
                            context, identifier
                        ) { progress ->
                            Timber.d("Downloading wincomponent $identifier: ${(progress * 100).toInt()}%")
                        }

                        if (componentFile == null) {
                            // Legacy variant: use bundled asset
                            Timber.d("Extracting wincomponent $identifier from bundled assets")
                            TarCompressorUtils.extract(
                                TarCompressorUtils.Type.ZSTD, context.assets,
                                "wincomponents/$identifier.tzst", extractDir, onExtractFileListener,
                            )
                        } else {
                            // Modern variant: use downloaded file
                            Timber.d("Extracting wincomponent $identifier from downloaded file: ${componentFile.absolutePath}")
                            TarCompressorUtils.extract(
                                TarCompressorUtils.Type.ZSTD, componentFile,
                                extractDir, onExtractFileListener,
                            )
                        }
                    }
                if (!placed) {
                    failed += identifier
                    continue
                }
                RedistInstallerExtractor.recordVcRuntime(identifier, windowsDir, systemRegFile.parentFile!!)
            } else {
                val dlnames = wincomponentsJSONObject.getJSONArray(identifier)
                for (i in 0 until dlnames.length()) {
                    val dlname = dlnames.getString(i)
                    dlls.add(if (!dlname.endsWith(".exe")) "$dlname.dll" else dlname)
                }
            }
            WineUtils.overrideWinComponentDlls(context, container, identifier, useNative)
            WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative, hasBuiltinWmDecoderDlls(imageFs))
        }

        if (!dlls.isEmpty()) restoreOriginalDllFiles(context, container, containerManager, imageFs, *dlls.toTypedArray())
    } catch (e: JSONException) {
        Timber.e("Failed to read JSON: $e")
    } finally {
        RedistInstallerExtractor.clearCache()
    }
    return failed
}

private suspend fun extractGraphicsDriverFiles(
    context: Context,
    graphicsDriver: String,
    dxwrapper: String,
    dxwrapperConfig: KeyValueSet,
    container: Container,
    envVars: EnvVars,
    firstTimeBoot: Boolean,
    vkbasaltConfig: String,
    sessionDisplay: SessionDisplay,
) {
    var adrenoToolsDriverId: String? = ""
    val selectedDriverVersion: String?
    val graphicsDriverConfig = KeyValueSet(container.getGraphicsDriverConfig())
    val imageFs = ImageFs.find(context)

    val currentWrapperVersion: String? = graphicsDriverConfig.get("version", DefaultVersion.WRAPPER)
    val isAdrenotoolsTurnip: String? = graphicsDriverConfig.get("adrenotoolsTurnip", "1") // Default to "1"

    selectedDriverVersion = currentWrapperVersion

    adrenoToolsDriverId =
        if (selectedDriverVersion!!.contains(DefaultVersion.WRAPPER)) DefaultVersion.WRAPPER else selectedDriverVersion
    Log.d("GraphicsDriverExtraction", "Adrenotools DriverID: " + adrenoToolsDriverId)

    val rootDir: File? = imageFs.getRootDir()

    if (dxwrapper.contains("dxvk")) {
        DXVKHelper.setEnvVars(context, dxwrapperConfig, envVars)
        val version = dxwrapperConfig.get("version")
        if (version == "1.11.1-sarek") {
            Timber.tag("GraphicsDriverExtraction").d("Disabling Wrapper PATCH_OPCONSTCOMP SPIR-V pass")
            envVars.put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1")
        }
    } else if (dxwrapper.contains("vkd3d")) {
        DXVKHelper.setVKD3DEnvVars(context, dxwrapperConfig, envVars)
    }

    val useDRI3: Boolean = container.isUseDRI3
    if (!useDRI3) {
        envVars.put("MESA_VK_WSI_DEBUG", "sw")
    }

    if (currentWrapperVersion.lowercase(Locale.getDefault())
            .contains("turnip") && isAdrenotoolsTurnip == "0"
    ) envVars.put("VK_ICD_FILENAMES", imageFs.getShareDir().path + "/vulkan/icd.d/freedreno_icd.aarch64.json")
    else envVars.put("VK_ICD_FILENAMES", imageFs.getShareDir().path + "/vulkan/icd.d/wrapper_icd.aarch64.json")
    envVars.put("GALLIUM_DRIVER", "zink")
    if (sessionDisplay == SessionDisplay.X11) envVars.put("LIBGL_KOPPER_DISABLE", "true")

    if (currentWrapperVersion.lowercase(Locale.getDefault()).contains("turnip")
        && GPUInformation.isAdreno710_720_732(context)) {
        var tuDebug = envVars.get("TU_DEBUG").replace("sysmem", "gmem")
        if (!tuDebug.contains("gmem")) tuDebug = (if (tuDebug.isEmpty()) "" else "$tuDebug,") + "gmem"
        envVars.put("TU_DEBUG", tuDebug)
    }

    // 1. Get the main WRAPPER selection (e.g., "Wrapper-v2") from the class field.
    val mainWrapperSelection: String = graphicsDriver

    // 2. Get the WRAPPER that was last saved to the container's settings.
    val lastInstalledMainWrapper = container.getExtra("lastInstalledMainWrapper")

    // 3. Check if we need to extract a new wrapper file. ALWAYS_REEXTRACT is skipped when the
    // files from the last extraction are provably untouched (see ExtractionFingerprint).
    val wrapperSignature = listOf(
        mainWrapperSelection,
        container.wineVersion,
        ExtractionFingerprint.bundledAssetsIdentity(context),
    ).joinToString("|")
    val wrapperIntact = ALWAYS_REEXTRACT && !firstTimeBoot &&
        mainWrapperSelection == lastInstalledMainWrapper &&
        ExtractionFingerprint.isIntact(container, "wrapper", wrapperSignature)
    if ((ALWAYS_REEXTRACT && !wrapperIntact) || firstTimeBoot || mainWrapperSelection != lastInstalledMainWrapper) {
        // We only extract if the selection is actually a wrapper file.
        if (mainWrapperSelection.lowercase(Locale.getDefault()).startsWith("wrapper")) {
            ExtractionFingerprint.clear(container, "wrapper")
            val recorder = ExtractionFingerprint.Recorder(null)
            var usedContentProfile = false
            val wrapperComponentId = mainWrapperSelection.lowercase(Locale.getDefault())
            Log.d("GraphicsDriverExtraction", "WRAPPER selection changed or first boot. Extracting: $wrapperComponentId")
            try {
                val wrapperContentsManager = ContentsManager(context)
                val wrapperProfile: ContentProfile? =
                    wrapperContentsManager.getProfileByEntryName(wrapperComponentId)
                if (wrapperProfile != null) {
                    Timber.d("Applying user-defined wrapper content profile: $wrapperComponentId")
                    wrapperContentsManager.applyContent(wrapperProfile)
                    usedContentProfile = true
                } else {
                    extractGraphicsDriverComponent(context, wrapperComponentId, rootDir!!, recorder)
                }
                // After success, save the new version so we don't re-extract next time.
                container.putExtra("lastInstalledMainWrapper", mainWrapperSelection)
                container.saveData()
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Failed to install graphics driver '$wrapperComponentId'. An internet connection is required the first time this driver is used.",
                    e,
                )
            }
            Log.d("XServerDisplayActivity", "First time container boot, extracting extra_libs.tzst")
            extractGraphicsDriverComponent(context, "extra_libs", rootDir!!, recorder)
            val renderer = GPUInformation.getRenderer(null, null)
            if (container.wineVersion.contains("arm64ec") && renderer?.contains("Mali") != true) {
                extractGraphicsDriverComponent(
                    context,
                    "zink_dlls",
                    File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows"),
                    recorder,
                )
            }
            // Content profiles write outside the extract listener, so they can't be verified; keep
            // re-extracting those every launch as before.
            if (!usedContentProfile && !recorder.failed) {
                ExtractionFingerprint.save(container, "wrapper", wrapperSignature, recorder.files.filter { !it.isDirectory })
            }
        }
    }

    if (!adrenoToolsDriverId.equals("System", ignoreCase = true)) {
        val adrenotoolsManager: AdrenotoolsManager = AdrenotoolsManager(context)
        adrenotoolsManager.setDriverById(envVars, imageFs, adrenoToolsDriverId)
    }

    var vulkanVersion = graphicsDriverConfig.get("vulkanVersion") ?: "1.0"
    val vulkanVersionPatch = GPUHelper.vkVersionPatch()

    vulkanVersion = "$vulkanVersion.$vulkanVersionPatch"
    envVars.put("WRAPPER_VK_VERSION", vulkanVersion)

    val blacklistedExtensions: String? = graphicsDriverConfig.get("blacklistedExtensions")
    envVars.put("WRAPPER_EXTENSION_BLACKLIST", blacklistedExtensions)

    val gpuName = graphicsDriverConfig.get("gpuName")
    if (gpuName != "Device") {
        envVars.put("WRAPPER_DEVICE_NAME", GPUInformation.getCardNameFromGPUName(context, gpuName))
        envVars.put("WRAPPER_DEVICE_ID", GPUInformation.getDeviceIdFromGPUName(context, gpuName))
        envVars.put("WRAPPER_VENDOR_ID", GPUInformation.getVendorIdFromGPUName(context, gpuName))
    }

    val maxDeviceMemory: String? = graphicsDriverConfig.get("maxDeviceMemory", "0")
    if ((maxDeviceMemory?.toIntOrNull() ?: 0) > 0)
        envVars.put("WRAPPER_VMEM_MAX_SIZE", maxDeviceMemory)

    val presentMode = graphicsDriverConfig.get("presentMode")
    if (presentMode.contains("immediate")) {
        envVars.put("WRAPPER_MAX_IMAGE_COUNT", "1")
    }
    envVars.put("MESA_VK_WSI_PRESENT_MODE", presentMode)

    val resourceType = graphicsDriverConfig.get("resourceType")
    envVars.put("WRAPPER_RESOURCE_TYPE", resourceType)

    val syncFrame = graphicsDriverConfig.get("syncFrame")
    if (syncFrame == "1") envVars.put("MESA_VK_WSI_DEBUG", "forcesync")

    val disablePresentWait = graphicsDriverConfig.get("disablePresentWait")
    envVars.put("WRAPPER_DISABLE_PRESENT_WAIT", disablePresentWait)

    val isWrapperGamenative = graphicsDriver.equals("wrapper-gamenative", ignoreCase = true)
    val vendorId = GPUInformation.getVendorID(null, null)
    val isAdreno = vendorId == 0x5143
    val isXclipse = vendorId == 0x144D
    val excludeBcnCompute = isAdreno || (isWrapperGamenative && isXclipse)
    val bcnEmulation = graphicsDriverConfig.get("bcnEmulation")
    val bcnEmulationType = graphicsDriverConfig.get("bcnEmulationType")
    when (bcnEmulation) {
        "auto" -> {
            if (bcnEmulationType.equals("compute") && !excludeBcnCompute) {
                envVars.put("ENABLE_BCN_COMPUTE", "1");
                envVars.put("BCN_COMPUTE_AUTO", "1");
            }
            envVars.put("WRAPPER_EMULATE_BCN", "3");
        }
        "full" -> {
            if (bcnEmulationType.equals("compute") && !excludeBcnCompute) {
                envVars.put("ENABLE_BCN_COMPUTE", "1");
                envVars.put("BCN_COMPUTE_AUTO", "0");
            }
            envVars.put("WRAPPER_EMULATE_BCN", "2");
        }
        "none" -> envVars.put("WRAPPER_EMULATE_BCN", "0")
        else -> envVars.put("WRAPPER_EMULATE_BCN", "1")
    }

    val bcnEmulationCache = graphicsDriverConfig.get("bcnEmulationCache")
    envVars.put("WRAPPER_USE_BCN_CACHE", bcnEmulationCache)

    val transcoder = graphicsDriverConfig.get("transcoder", "cpu")
    envVars.put("WRAPPER_BCN_GPU", if (transcoder.equals("gpu", ignoreCase = true)) "1" else "0")

    val wrapperQuality = graphicsDriverConfig.get("quality", "low")
    envVars.put("WRAPPER_ASTC_BLOCK", if (wrapperQuality.equals("high", ignoreCase = true)) "4x4" else "8x8")

    if (!vkbasaltConfig.isEmpty()) {
        envVars.put("ENABLE_VKBASALT", "1")
        envVars.put("VKBASALT_CONFIG", vkbasaltConfig)
    }

}

private fun buildVkBasaltConfig(
    effect: String,
    sharpnessLevel: Int,
    sharpnessDenoise: Int,
): String {
    val normalizedEffect = effect.trim().lowercase(Locale.getDefault())
    val normalizedSharpness = sharpnessLevel.coerceIn(0, 100) / 100.0
    val normalizedDenoise = sharpnessDenoise.coerceIn(0, 100) / 100.0
    return when (normalizedEffect) {
        "cas" -> "effects=cas;casSharpness=$normalizedSharpness;enableOnLaunch=True"
        "dls" -> "effects=dls;dlsSharpness=$normalizedSharpness;dlsDenoise=$normalizedDenoise;enableOnLaunch=True"
        else -> ""
    }
}

private fun extractSteamFiles(
    context: Context,
    container: Container,
    onExtractFileListener: OnExtractFileListener?,
) {
    val imageFs = ImageFs.find(context)
    val steamExe = File(
        imageFs.rootDir.absolutePath,
        ImageFs.WINEPREFIX + "/drive_c/Program Files (x86)/Steam/steam.exe",
    )

    // The real Steam client runs only headless: the current Valve client tree with the
    // headless host as steam.exe, extracted once per archive version.
    val steamhostArchive = File(imageFs.getFilesDir(), app.gamenative.ui.REAL_STEAM_CLIENT_ARCHIVE)
    if (!steamhostArchive.exists()) {
        Timber.e("${steamhostArchive.name} missing at ${steamhostArchive.absolutePath}")
        return
    }
    val steamDir = steamExe.parentFile ?: return
    val headlessMarker = File(steamDir, ".gamenative_headless")
    if (headlessMarker.isFile && headlessMarker.readText() == steamhostArchive.name) return
    // Client binaries only; per-game data (steamapps, config, userdata, logs, appcache) is kept.
    if (steamDir.isDirectory) {
        steamDir.listFiles()?.forEach { f ->
            val n = f.name.lowercase()
            if (f.isFile && (n.endsWith(".dll") || n.endsWith(".exe") || n.endsWith(".old") || n.endsWith(".crypt"))) f.delete()
            if (f.isDirectory && (n == "bin" || n == "win64")) f.deleteRecursively()
        }
    }
    Timber.i("Extracting ${steamhostArchive.name} (Valve client + headless steam.exe)")
    TarCompressorUtils.extract(
        TarCompressorUtils.Type.ZSTD,
        steamhostArchive,
        imageFs.getRootDir(),
        onExtractFileListener,
    )
    headlessMarker.writeText(steamhostArchive.name)
}

private fun cleanupBionicSteamAssets(imageFs: ImageFs) {
    val targets = listOf(
        File(imageFs.rootDir, ImageFs.WINEPREFIX + "/drive_c/windows/system32/lsteamclient.dll"),
        File(imageFs.rootDir, ImageFs.WINEPREFIX + "/drive_c/windows/syswow64/lsteamclient.dll"),
        File(imageFs.libDir, "libsteamclient.so"),
    )
    for (target in targets) {
        if (target.exists() && !target.delete()) {
            Timber.w("Failed to delete bionic-Steam asset at ${target.absolutePath}")
        }
    }
}

private fun readZipManifestNameFromAssets(context: Context, assetName: String): String? {
    return com.winlator.core.FileUtils.readZipManifestNameFromAssets(context, assetName)
}

private fun readLibraryNameFromExtractedDir(destinationDir: File): String? {
    return try {
        val manifests = destinationDir.listFiles { _, name -> name.endsWith(".json") }
        if (manifests != null && manifests.isNotEmpty()) {
            val manifest = manifests[0]
            val content = com.winlator.core.FileUtils.readString(manifest)
            val json = org.json.JSONObject(content)
            val libraryName = json.optString("libraryName", "").trim()
            if (libraryName.isNotEmpty()) libraryName else null
        } else null
    } catch (_: Exception) {
        null
    }
}
private fun changeWineAudioDriver(audioDriver: String, container: Container, imageFs: ImageFs) {
    if (audioDriver != container.getExtra("audioDriver")) {
        val rootDir = imageFs.rootDir
        val userRegFile = File(rootDir, ImageFs.WINEPREFIX + "/user.reg")
        WineRegistryEditor(userRegFile).use { registryEditor ->
            when (audioDriver) {
                "alsa", Container.AUDIO_DRIVER_GNAUDIO ->
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa")
                "pulseaudio" -> registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse")
                "disabled" -> registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "")
            }
        }
        container.putExtra("audioDriver", audioDriver)
        container.saveData()
    }
}
private fun setImagefsContainerVariant(context: Context, container: Container) {
    val imageFs = ImageFs.find(context)
    val containerVariant = container.containerVariant
    imageFs.createVariantFile(containerVariant)
}
