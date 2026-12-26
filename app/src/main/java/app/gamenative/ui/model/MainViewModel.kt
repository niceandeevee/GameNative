package app.gamenative.ui.model

import android.content.Context
import android.os.Process
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.data.GameProcessInfo
import app.gamenative.battlenet.BattleNetCatalog
import app.gamenative.data.GameSource
import app.gamenative.data.LibraryPlayHistory
import app.gamenative.db.dao.LibraryPlayHistoryDao
import app.gamenative.di.IAppTheme
import app.gamenative.enums.AppTheme
import app.gamenative.enums.LoginResult
import app.gamenative.events.AndroidEvent
import app.gamenative.events.SteamEvent
import app.gamenative.service.ActiveGameRegistry
import app.gamenative.service.SteamService
import app.gamenative.utils.CustomGameScanner
import app.gamenative.ui.data.MainState
import app.gamenative.ui.enums.ConnectionState
import app.gamenative.ui.screen.PluviaScreen
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.GameStateHints
import app.gamenative.utils.PreInstallSteps
import app.gamenative.utils.IntentLaunchManager
import app.gamenative.utils.SteamUtils
import app.gamenative.utils.WineProcessSnapshotHelper
import app.gamenative.vpn.WarpVpn
import com.materialkolor.PaletteStyle
import com.winlator.xserver.Window
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import `in`.dragonbra.javasteam.steam.handlers.steamapps.AppProcessInfo
import java.nio.file.Paths
import javax.inject.Inject
import kotlin.io.path.name
import kotlinx.coroutines.Dispatchers
import app.gamenative.service.cloud.CloseSyncTracker
import app.gamenative.utils.LaunchSkip
import app.gamenative.service.cloud.ExitCloudSync
import app.gamenative.service.cloud.PendingSaveUploads
import app.gamenative.service.cloud.SaveUploadService
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@HiltViewModel
class MainViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val savedStateHandle: SavedStateHandle,
    private val appTheme: IAppTheme,
    private val libraryPlayHistoryDao: LibraryPlayHistoryDao,
) : ViewModel() {

    companion object {
        private const val KEY_CURRENT_SCREEN_ROUTE = "current_screen_route"
        private const val BOOT_GAME_SEEN_GRACE_MS = 15_000L

        var gamePlayedThisSession = false
            private set
    }

    private var gameSessionStartTime = 0L
    private var bootAwaitingGameWindow = false
    private var gameWindowSeen = false

    sealed class MainUiEvent {
        data object OnBackPressed : MainUiEvent()
        data object OnLoggedOut : MainUiEvent()
        data object LaunchApp : MainUiEvent()
        data class ExternalGameLaunch(val appId: String, val execArgs: String?) : MainUiEvent()
        data class OnLogonEnded(val result: LoginResult) : MainUiEvent()
        data class SteamDisconnected(val isTerminal: Boolean) : MainUiEvent()
        data object ServiceReady : MainUiEvent()
    }

    private val _state = MutableStateFlow(MainState())
    val state: StateFlow<MainState> = _state.asStateFlow()

    private val _uiEvent = Channel<MainUiEvent>()
    val uiEvent = _uiEvent.receiveAsFlow()

    private val _offline = MutableStateFlow(false)
    val isOffline: StateFlow<Boolean> get() = _offline

    fun setOffline(value: Boolean) {
        _offline.value = value
    }

    private val onSteamConnected: (SteamEvent.Connected) -> Unit = {
        Timber.i("Received is connected")
        _state.update {
            it.copy(
                isSteamConnected = true,
                connectionState = ConnectionState.CONNECTED,
            )
        }
    }

    private val onSteamDisconnected: (SteamEvent.Disconnected) -> Unit = { event ->
        Timber.i("Received disconnected from Steam (terminal=${event.isTerminal})")
        _state.update {
            it.copy(
                isSteamConnected = false,
                connectionState = if (it.connectionState != ConnectionState.OFFLINE_MODE) {
                    ConnectionState.DISCONNECTED
                } else {
                    it.connectionState // Keep offline mode if user chose it
                },
                connectionMessage = null,
            )
        }
        viewModelScope.launch { _uiEvent.send(MainUiEvent.SteamDisconnected(event.isTerminal)) }
    }

    private val onRemotelyDisconnected: (SteamEvent.RemotelyDisconnected) -> Unit = {
        Timber.i("Received remotely disconnected from Steam")
        _state.update {
            it.copy(
                isSteamConnected = false,
                connectionState = if (it.connectionState != ConnectionState.OFFLINE_MODE) {
                    ConnectionState.DISCONNECTED
                } else {
                    it.connectionState // Keep offline mode if user chose it
                },
                connectionMessage = null,
            )
        }
        viewModelScope.launch { _uiEvent.send(MainUiEvent.SteamDisconnected(isTerminal = false)) }
    }

    private val onLoggingIn: (SteamEvent.LogonStarted) -> Unit = {
        Timber.i("Received logon started")
        _state.update {
            it.copy(
                connectionMessage = null,
                isSteamConnected = true,
            )
        }
    }

    private val onBackPressed: (AndroidEvent.BackPressed) -> Unit = {
        viewModelScope.launch {
            _uiEvent.send(MainUiEvent.OnBackPressed)
        }
    }

    private val onLogonEnded: (SteamEvent.LogonEnded) -> Unit = { event ->
        Timber.tag("MainViewModel").i("Received logon ended")
        viewModelScope.launch {
            _uiEvent.send(MainUiEvent.OnLogonEnded(event.loginResult))
        }
        // Update connection state based on login result
        when (event.loginResult) {
            LoginResult.Success -> {
                _state.update {
                    it.copy(
                        connectionMessage = null,
                        connectionTimeoutSeconds = 0,
                    )
                }
            }

            LoginResult.Failed -> {
                _state.update {
                    it.copy(
                        connectionMessage = event.message, // null falls back to UI string resource
                    )
                }
            }

            else -> {
                // DeviceAuth, DeviceConfirm, EmailAuth, InProgress - keep connecting state
            }
        }
    }

    private val onLoggedOut: (SteamEvent.LoggedOut) -> Unit = {
        Timber.tag("MainViewModel").i("Received logged out")
        viewModelScope.launch {
            _uiEvent.send(MainUiEvent.OnLoggedOut)
        }
        // Session expired or user logged out - must re-authenticate
        _state.update {
            it.copy(
                connectionState = ConnectionState.LOGGED_OUT,
                connectionMessage = null,
                isSteamConnected = false,
            )
        }
    }

    private val onExternalGameLaunch: (AndroidEvent.ExternalGameLaunch) -> Unit = {
        Timber.tag("MainViewModel").i("Received external game launch event for app ${it.appId}")
        viewModelScope.launch {
            Timber.tag("MainViewModel").i("Sending ExternalGameLaunch UI event for app ${it.appId}")
            _uiEvent.send(MainUiEvent.ExternalGameLaunch(it.appId, it.execArgs))
        }
    }

    private val onServiceReady: (AndroidEvent.ServiceReady) -> Unit = {
        viewModelScope.launch {
            _uiEvent.send(MainUiEvent.ServiceReady)
        }
    }

    private val onSetBootingSplashText: (AndroidEvent.SetBootingSplashText) -> Unit = {
        setBootingSplashText(it.text)
        if (!_state.value.alreadyClearedBootingSplash)
            setShowBootingSplash(true)
    }

    /**
     * The gamescope counterpart of [onWindowMapped]'s Steam report: the game maps its window on
     * gamescope's Xwayland, which this X server never sees, so the first frame gamescope puts on
     * the panel stands in for the map.
     */
    private val onGamescopeGameContent: (AndroidEvent.GamescopeGameContent) -> Unit = {
        announceGamescopeGameToSteam()
    }

    private val onClearBootingSplash: (AndroidEvent.ClearBootingSplash) -> Unit = {
        bootAwaitingGameWindow = false
        bootingSplashTimeoutJob?.cancel()
        bootingSplashTimeoutJob = null
        setShowBootingSplash(false)
    }

    private var bootingSplashTimeoutJob: Job? = null
    private var connectionTimeoutJob: Job? = null

    init {
        // Restore persisted screen from SavedStateHandle if available
        val persistedRoute = savedStateHandle.get<String>(KEY_CURRENT_SCREEN_ROUTE)
        val restoredScreen = when (persistedRoute) {
            PluviaScreen.Home.route -> PluviaScreen.Home
            PluviaScreen.XServer.route -> PluviaScreen.XServer
            PluviaScreen.Settings.route -> PluviaScreen.Settings
            PluviaScreen.Chat.route -> PluviaScreen.Chat
            else -> null
        }

        // Determine initial connection state based on service state
        val initialConnectionState = when {
            SteamService.isConnected -> ConnectionState.CONNECTED
            else -> ConnectionState.CONNECTING
        }

        _state.update {
            it.copy(
                isSteamConnected = SteamService.isConnected,
                hasCrashedLastStart = PrefManager.recentlyCrashed,
                launchedAppId = "",
                currentScreen = restoredScreen,
                connectionState = initialConnectionState,
            )
        }

        // Register event handlers
        PluviaApp.events.on<AndroidEvent.BackPressed, Unit>(onBackPressed)
        PluviaApp.events.on<AndroidEvent.ExternalGameLaunch, Unit>(onExternalGameLaunch)
        PluviaApp.events.on<AndroidEvent.SetBootingSplashText, Unit>(onSetBootingSplashText)
        PluviaApp.events.on<AndroidEvent.ClearBootingSplash, Unit>(onClearBootingSplash)
        PluviaApp.events.on<AndroidEvent.GamescopeGameContent, Unit>(onGamescopeGameContent)
        PluviaApp.events.on<SteamEvent.Connected, Unit>(onSteamConnected)
        PluviaApp.events.on<SteamEvent.Disconnected, Unit>(onSteamDisconnected)
        PluviaApp.events.on<SteamEvent.RemotelyDisconnected, Unit>(onRemotelyDisconnected)
        PluviaApp.events.on<SteamEvent.LogonStarted, Unit>(onLoggingIn)
        PluviaApp.events.on<SteamEvent.LogonEnded, Unit>(onLogonEnded)
        PluviaApp.events.on<SteamEvent.LoggedOut, Unit>(onLoggedOut)
        PluviaApp.events.on<AndroidEvent.ServiceReady, Unit>(onServiceReady)

        // Collect theme preferences
        viewModelScope.launch {
            appTheme.themeFlow.collect { value ->
                _state.update { it.copy(appTheme = value) }
            }
        }

        viewModelScope.launch {
            appTheme.paletteFlow.collect { value ->
                _state.update { it.copy(paletteStyle = value) }
            }
        }
    }

    override fun onCleared() {
        PluviaApp.events.off<AndroidEvent.BackPressed, Unit>(onBackPressed)
        PluviaApp.events.off<AndroidEvent.ExternalGameLaunch, Unit>(onExternalGameLaunch)
        PluviaApp.events.off<AndroidEvent.SetBootingSplashText, Unit>(onSetBootingSplashText)
        PluviaApp.events.off<AndroidEvent.ClearBootingSplash, Unit>(onClearBootingSplash)
        PluviaApp.events.off<AndroidEvent.GamescopeGameContent, Unit>(onGamescopeGameContent)
        PluviaApp.events.off<SteamEvent.Connected, Unit>(onSteamConnected)
        PluviaApp.events.off<SteamEvent.Disconnected, Unit>(onSteamDisconnected)
        PluviaApp.events.off<SteamEvent.RemotelyDisconnected, Unit>(onRemotelyDisconnected)
        PluviaApp.events.off<SteamEvent.LogonStarted, Unit>(onLoggingIn)
        PluviaApp.events.off<SteamEvent.LogonEnded, Unit>(onLogonEnded)
        PluviaApp.events.off<SteamEvent.LoggedOut, Unit>(onLoggedOut)
        PluviaApp.events.off<AndroidEvent.ServiceReady, Unit>(onServiceReady)
        connectionTimeoutJob?.cancel()
    }

    fun setTheme(value: AppTheme) {
        appTheme.currentTheme = value
    }

    fun setPalette(value: PaletteStyle) {
        appTheme.currentPalette = value
    }

    fun setAnnoyingDialogShown(value: Boolean) {
        _state.update { it.copy(annoyingDialogShown = value) }
    }

    fun setLoadingDialogVisible(value: Boolean) {
        _state.update { it.copy(loadingDialogVisible = value) }
    }

    fun setLoadingDialogProgress(value: Float) {
        _state.update { it.copy(loadingDialogProgress = value) }
    }

    fun setLoadingDialogMessage(value: String) {
        _state.update { it.copy(loadingDialogMessage = value) }
    }

    fun setHasLaunched(value: Boolean) {
        _state.update { it.copy(hasLaunched = value) }
    }

    fun setShowBootingSplash(value: Boolean) {
        PluviaApp.isBootingSplashShowing = value
        GameStateHints.set(appContext, if (value) GameStateHints.Phase.LOADING else GameStateHints.Phase.PLAYING)
        if (value) {
            _state.update { it.copy(showBootingSplash = true) }
        } else {
            _state.update { it.copy(showBootingSplash = false, alreadyClearedBootingSplash = true) }
        }
    }

    fun setBootingSplashText(value: String) {
        _state.update { it.copy(bootingSplashText = value) }
    }

    fun setBootingSplashHeroImageUrl(url: String) {
        _state.update { it.copy(bootingSplashHeroImageUrl = url) }
    }

    // Connection state management

    /**
     * Called when starting a reconnection attempt.
     * Sets state to CONNECTING and starts a timeout counter.
     */
    fun startConnecting(message: String? = null) {
        connectionTimeoutJob?.cancel()
        _state.update {
            it.copy(
                connectionState = ConnectionState.CONNECTING,
                connectionMessage = message,
                connectionTimeoutSeconds = 0,
            )
        }

        // Start timeout counter
        connectionTimeoutJob = viewModelScope.launch {
            var seconds = 0
            while (seconds < 30 && _state.value.connectionState == ConnectionState.CONNECTING) {
                delay(1000)
                seconds++
                _state.update { it.copy(connectionTimeoutSeconds = seconds) }
            }
        }
    }

    /**
     * Called when user chooses to continue in offline mode.
     * Stops reconnection attempts and allows app to function offline.
     */
    fun continueOffline() {
        connectionTimeoutJob?.cancel()
        _state.update {
            it.copy(
                connectionState = ConnectionState.OFFLINE_MODE,
                connectionMessage = null,
                connectionTimeoutSeconds = 0,
            )
        }
    }

    /**
     * Called when user wants to retry connection.
     * Resets offline mode and triggers reconnection.
     */
    fun retryConnection() {
        if (_state.value.connectionState == ConnectionState.OFFLINE_MODE ||
            _state.value.connectionState == ConnectionState.DISCONNECTED
        ) {
            startConnecting()
        }
    }

    fun setCurrentScreen(currentScreen: String?) {
        // Route matching accounts for query params and path params in templates
        // e.g., "home?offline={offline}" should match Home, "chat/{id}" should match Chat
        val screen = when {
            currentScreen == null -> PluviaScreen.LoginUser
            currentScreen == PluviaScreen.LoginUser.route -> PluviaScreen.LoginUser
            currentScreen.startsWith(PluviaScreen.Home.route) -> PluviaScreen.Home
            currentScreen == PluviaScreen.XServer.route -> PluviaScreen.XServer
            currentScreen == PluviaScreen.Settings.route -> PluviaScreen.Settings
            currentScreen.startsWith("chat") -> PluviaScreen.Chat
            else -> PluviaScreen.LoginUser
        }

        setCurrentScreen(screen)
    }

    fun setCurrentScreen(value: PluviaScreen) {
        _state.update { it.copy(currentScreen = value) }
        savedStateHandle[KEY_CURRENT_SCREEN_ROUTE] = value.route
    }

    /**
     * Gets the persisted route from SavedStateHandle
     *
     * Returns the route the user was on before process death, or null if:
     * - No route was persisted
     * - The persisted route is LoginUser (not meaningful to restore)
     * - The persisted route is XServer (game session is gone after process death)
     * - The persisted route is Chat (dynamic IDs require special handling)
     *
     * Navigation decisions should be made by the caller based on the current
     * NavController destination, not by tracking internal flags.
     *
     */
    fun getPersistedRoute(): String? {
        val persistedRoute = savedStateHandle.get<String>(KEY_CURRENT_SCREEN_ROUTE)
        return when {
            persistedRoute == null -> null
            persistedRoute == PluviaScreen.LoginUser.route -> null
            persistedRoute == PluviaScreen.XServer.route -> null
            persistedRoute.startsWith("chat") -> null
            else -> persistedRoute
        }
    }

    fun clearPersistedRoute() {
        savedStateHandle[KEY_CURRENT_SCREEN_ROUTE] = PluviaScreen.LoginUser.route
    }

    fun setHasCrashedLastStart(value: Boolean) {
        if (value.not()) {
            PrefManager.recentlyCrashed = false
        }
        _state.update { it.copy(hasCrashedLastStart = value) }
    }

    fun setScreen() {
        _state.update { it.copy(resettedScreen = it.currentScreen) }
    }

    fun setLaunchedAppId(value: String) {
        _state.update { it.copy(launchedAppId = value) }
    }

    fun setExecArgs(value: String?) {
        _state.update { it.copy(execArgs = value) }
    }

    fun setBootToContainer(value: Boolean) {
        _state.update { it.copy(bootToContainer = value) }
    }

    fun setTestGraphics(value: Boolean) {
        _state.update { it.copy(testGraphics = value) }
    }

    fun setDiagnostics(value: Boolean) {
        _state.update { it.copy(diagnostics = value) }
    }

    fun launchApp(context: Context, appId: String) {
        launchAppWithArgs(context, appId, null)
    }

    /** A Battle.net game runs in the launcher's container; this puts the game itself into "recently played". */
    fun recordPlayed(appId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryPlayHistoryDao.upsert(LibraryPlayHistory(appId = appId, lastPlayed = System.currentTimeMillis()))
        }
    }

    fun launchAppWithArgs(context: Context, appId: String, execArgs: String?) {
        gameSessionStartTime = System.currentTimeMillis()
        gameWindowSeen = false
        gamePlayedThisSession = true
        PrefManager.hasAttemptedGameLaunch = true
        PendingSaveUploads.remove(context, appId)
        // Show booting splash before launching the app
        viewModelScope.launch {
            viewModelScope.launch(Dispatchers.IO) {
                libraryPlayHistoryDao.upsert(
                    LibraryPlayHistory(
                        appId = appId,
                        lastPlayed = System.currentTimeMillis(),
                    ),
                )
            }

            setShowBootingSplash(true)
            setExecArgs(execArgs)
            bootAwaitingGameWindow = false
            PluviaApp.events.emit(AndroidEvent.SetAllowedOrientation(PrefManager.allowedOrientation))

            val heroUrl = withContext(Dispatchers.IO) {
                val gameSource = ContainerUtils.extractGameSourceFromContainerId(appId)
                val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
                when (gameSource) {
                    GameSource.STEAM -> {
                        val steamApp = SteamService.getAppInfoOf(gameId)
                        steamApp?.getHeroUrl()?.ifEmpty { steamApp.headerUrl } ?: ""
                    }
                    GameSource.CUSTOM_GAME -> {
                        val folderPath = CustomGameScanner.getFolderPathFromAppId(appId) ?: return@withContext ""
                        val folder = java.io.File(folderPath)
                        val heroFile = folder.listFiles()?.firstOrNull { file ->
                            file.isFile &&
                                file.name.startsWith("steamgriddb_hero", ignoreCase = true) &&
                                !file.name.contains("grid_", ignoreCase = true) &&
                                (file.name.endsWith(".png", ignoreCase = true) ||
                                    file.name.endsWith(".jpg", ignoreCase = true) ||
                                    file.name.endsWith(".webp", ignoreCase = true))
                        }
                        heroFile?.let { android.net.Uri.fromFile(it).toString() } ?: ""
                    }
                    GameSource.BATTLE_NET -> BattleNetCatalog.find(gameId)?.heroUrl.orEmpty()
                }
            }
            setBootingSplashHeroImageUrl(heroUrl)

            val apiJob = viewModelScope.async(Dispatchers.IO) {
                val container = ContainerUtils.getOrCreateContainer(context, appId)
                val gameSource = ContainerUtils.extractGameSourceFromContainerId(appId)
                if (gameSource == GameSource.STEAM) {
                    SteamUtils.syncBaseAppLibrary(context, container, ContainerUtils.extractGameIdFromContainerId(appId))
                    if (container.isLaunchRealSteam()) {
                        SteamUtils.restoreSteamApi(context, appId)
                    } else {
                        SteamUtils.replaceSteamclientDll(context, appId, _offline.value)
                    }
                }
                container
            }

            val container = apiJob.await()
            if (container.isLaunchRealSteam && !bootAwaitingGameWindow) {
                bootAwaitingGameWindow = true
                startBootGameExitWatch(context, appId)
            }

            _uiEvent.send(MainUiEvent.LaunchApp)
        }
    }

    fun exitSteamApp(context: Context, appId: String, onComplete: (() -> Unit)? = null) {
        // the close-time sync uploads straight out of the install dir, so the store's delete joins this.
        // reserved HERE, before the launch, so an uninstall started right after exit can't miss it.
        val closeSyncKey = runCatching {
            CloseSyncTracker.keyOf(
                ContainerUtils.extractGameSourceFromContainerId(appId),
                ContainerUtils.extractGameIdFromContainerId(appId),
            )
        }.getOrDefault(appId)
        val closeSync = CloseSyncTracker.reserve(closeSyncKey)
        viewModelScope.launch {
            try {
                Timber.tag("Exit").i("Exiting, getting feedback for appId: $appId")
                bootAwaitingGameWindow = false
                bootingSplashTimeoutJob?.cancel()
                bootingSplashTimeoutJob = null
                setShowBootingSplash(false)
                GameStateHints.set(appContext, GameStateHints.Phase.NONE)
                PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                // Check if we have a temporary override before doing anything
                val hadTemporaryOverride = IntentLaunchManager.hasTemporaryOverride(appId)

                val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
                Timber.tag("Exit").i("Got game id: $gameId")
                ActiveGameRegistry.clearIfMatches(gameId)
                SteamService.gameRunning = false
                SteamService.notifyRunningProcesses()

                // read once per exit, so a failure is never left for a later game
                app.gamenative.ui.screen.xserver.SteamHostStatusWatch.takeFailure()
                handleExitCloudSync(context, appId)
                closeSync.complete()
                if (gameSourceIsCustom(appId)) {
                    // Battle.net may have installed or removed games
                    PluviaApp.events.emit(AndroidEvent.LibraryInstallStatusChanged(BattleNetCatalog.LAUNCHER_ID, GameSource.BATTLE_NET))
                }

                // Prompt user to save temporary container configuration if one was applied
                if (hadTemporaryOverride) {
                    PluviaApp.events.emit(AndroidEvent.PromptSaveContainerConfig(appId))
                    // Dialog handler in PluviaMain manages the save/discard logic
                }

                gameSessionStartTime = 0L
            } finally {
                onComplete?.invoke()
            }
        }.invokeOnCompletion {
            // backstop: a launch cancelled before it runs, or one that throws before the sync, must not
            // leave the delete waiting forever.
            closeSync.complete()
            // the game VPN goes down only now: taking it down resets this app's sockets, and the exit's
            // Steam notify and cloud-save sync above run over them
            CoroutineScope(Dispatchers.IO).launch { WarpVpn.stop() }
        }
    }

    private fun gameSourceIsCustom(appId: String) =
        ContainerUtils.extractGameSourceFromContainerId(appId) == GameSource.CUSTOM_GAME

    private suspend fun handleExitCloudSync(context: Context, appId: String) {
        if (ContainerUtils.isLocalSavesOnly(context, appId)) {
            Timber.tag("Exit").i("Local saves only for $appId — skipping cloud sync on exit")
            return
        }
        if (!ExitCloudSync.isReady(context, appId) && SaveUploadService.enqueue(context, appId)) {
            Timber.tag("Exit").i("No connection for $appId — save upload waits for one")
            return
        }
        ExitCloudSync.run(context, appId)
    }

    private fun startBootGameExitWatch(context: Context, appId: String) = viewModelScope.launch(Dispatchers.IO) {
        val exe = runCatching { ContainerUtils.getContainer(context, appId) }.getOrNull()?.executablePath
            ?.substringAfterLast('/')?.substringAfterLast('\\')?.lowercase() ?: return@launch
        if (!exe.endsWith(".exe")) return@launch
        var seenAt = 0L
        while (bootAwaitingGameWindow) {
            delay(200)
            val running = WineProcessSnapshotHelper.readFromProc().any { it.name.lowercase().endsWith(exe) }
            if (running && seenAt == 0L) seenAt = System.currentTimeMillis()
            if (seenAt != 0L && (!running || System.currentTimeMillis() - seenAt >= BOOT_GAME_SEEN_GRACE_MS)) {
                PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                return@launch
            }
        }
    }

    fun onWindowMapped(context: Context, window: Window, appId: String) {
        viewModelScope.launch {
            // Hide the booting splash when a window is mapped. While a boot card is showing,
            // explorer's desktop window maps long before the game renders, so it must not
            // end it; with no card (or outside boot) any window map hides it as before.
            if (window.isApplicationWindow() && !WineProcessSnapshotHelper.isSystemProcessName(window.className)) {
                gameWindowSeen = true
            }
            val windowClass = window.className.trim().lowercase()
            if (PreInstallSteps.keepsBootSplash()) {
                Timber.tag("BootTrace").i("ignoring window map during a pre-install step: %s", window.className)
            } else if (bootAwaitingGameWindow && (windowClass.isEmpty() || windowClass == "explorer.exe")) {
                Timber.tag("BootTrace").i("ignoring shell window map: %s", window.className)
            } else {
                bootAwaitingGameWindow = false
                bootingSplashTimeoutJob?.cancel()
                bootingSplashTimeoutJob = null
                setShowBootingSplash(false)
                PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
            }

            if (ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM) {
                return@launch
            }

            val gameId = ContainerUtils.extractGameIdFromContainerId(appId)

            SteamService.getAppInfoOf(gameId)?.let { appInfo ->
                if (ActiveGameRegistry.get()?.appId == gameId) {
                    return@launch
                }

                val matchesLaunchConfig = SteamService.getWindowsLaunchInfos(gameId).any {
                    val gameExe = Paths.get(it.executable.replace('\\', '/')).name.lowercase()
                    val windowExe = window.className.lowercase()
                    gameExe == windowExe
                }
                val isGameWindow = matchesLaunchConfig ||
                    (window.isApplicationWindow() && !WineProcessSnapshotHelper.isSystemProcessName(window.className))

                if (isGameWindow) {
                    val steamProcessId = Process.myPid()
                    val processes = mutableListOf<AppProcessInfo>()
                    var currentWindow: Window = window
                    do {
                        var parentWindow: Window? = currentWindow.parent
                        val process = if (parentWindow != null && parentWindow.className.lowercase() != "explorer.exe") {
                            val processId = currentWindow.processId
                            val parentProcessId = parentWindow.processId
                            currentWindow = parentWindow

                            AppProcessInfo(processId, parentProcessId, false)
                        } else {
                            parentWindow = null

                            AppProcessInfo(currentWindow.processId, steamProcessId, true)
                        }
                        processes.add(process)
                    } while (parentWindow != null)

                    announceSteamGame(context, appId, gameId, processes)
                }
            }
        }
    }

    /**
     * The gamescope counterpart of [onWindowMapped]'s Steam report: no game window maps on this X
     * server, so the game's process comes from the Wine process list once gamescope shows content.
     */
    private fun announceGamescopeGameToSteam() {
        viewModelScope.launch {
            val appId = _state.value.launchedAppId
            if (appId.isEmpty() || ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM) {
                return@launch
            }
            val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
            if (SteamService.getAppInfoOf(gameId) == null || ActiveGameRegistry.get()?.appId == gameId) {
                return@launch
            }
            val steamProcessId = Process.myPid()
            val processes = withContext(Dispatchers.IO) { WineProcessSnapshotHelper.readFromProc() }
                .filterNot { WineProcessSnapshotHelper.isSystemProcessName(it.name) }
                .take(1)
                .map { AppProcessInfo(it.pid, steamProcessId, true) }
            announceSteamGame(appContext, appId, gameId, processes)
        }
    }

    private suspend fun announceSteamGame(context: Context, appId: String, gameId: Int, processes: List<AppProcessInfo>) {
        val installedBranch = SteamService.getInstalledApp(gameId)?.branch ?: "public"
        val game = GameProcessInfo(appId = gameId, branch = installedBranch, processes = processes)
        // Only notify Steam if we're not using real Steam
        // When launchRealSteam is true, let the real Steam client handle the "game is running" notification
        val shouldLaunchRealSteam = try {
            val container = ContainerUtils.getContainer(context, appId)
            container.isLaunchRealSteam()
        } catch (e: Exception) {
            // Container might not exist, default to notifying Steam
            false
        }

        SteamService.gameRunning = true
        if (!shouldLaunchRealSteam) {
            ActiveGameRegistry.set(game)
            SteamService.notifyRunningProcesses(game)
        } else {
            ActiveGameRegistry.clear()
            Timber.tag("MainViewModel").i("Skipping Steam process notification - real Steam will handle this")
        }
    }

    fun onGameLaunchError(error: String) {
        viewModelScope.launch {
            // Hide the splash screen if it's still showing
            bootAwaitingGameWindow = false
            bootingSplashTimeoutJob?.cancel()
            bootingSplashTimeoutJob = null
            setShowBootingSplash(false)
            GameStateHints.set(appContext, GameStateHints.Phase.NONE)
            PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)

            // You could also show an error dialog here if needed
            Timber.tag("MainViewModel").e("Game launch error: $error")
        }
    }

    /** The splash's back button: hide the splash and close the guest the way a blocked session does. */
    fun abortBoot() {
        viewModelScope.launch {
            Timber.tag("MainViewModel").i("Boot aborted from the splash")
            // Stop a skippable launch step (the FEX code cache build) too: it otherwise keeps running its
            // Wine processes after the session is gone.
            LaunchSkip.action.value?.invoke()
            bootAwaitingGameWindow = false
            bootingSplashTimeoutJob?.cancel()
            bootingSplashTimeoutJob = null
            setShowBootingSplash(false)
            GameStateHints.set(appContext, GameStateHints.Phase.NONE)
            PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
            PluviaApp.events.emit(SteamEvent.ForceCloseApp)
        }
    }

}
