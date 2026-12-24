package app.gamenative.ui.screen.library.appscreen

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import app.gamenative.ui.component.dialog.FocusAlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import app.gamenative.ui.component.NoExtractOutlinedTextField
import androidx.compose.material3.Text
import app.gamenative.ui.component.RingTextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import app.gamenative.PrefManager
import app.gamenative.PluviaApp

import app.gamenative.R
import app.gamenative.data.GameSource
import app.gamenative.data.LibraryItem
import app.gamenative.data.SteamApp
import app.gamenative.enums.LoginResult
import app.gamenative.data.StoreGameDetails
import app.gamenative.enums.Marker
import app.gamenative.enums.PathType
import app.gamenative.enums.SyncResult
import app.gamenative.events.AndroidEvent
import app.gamenative.events.SteamEvent
import app.gamenative.launch.BaseAppResolver
import app.gamenative.service.ActiveGameRegistry
import app.gamenative.service.DownloadService
import app.gamenative.service.SteamService
import app.gamenative.service.SteamService.Companion.getAppDirPath
import app.gamenative.service.download.SteamDownloadMode
import app.gamenative.ui.component.dialog.MessageDialog
import app.gamenative.ui.component.dialog.LoadingDialog
import app.gamenative.ui.component.dialog.state.MessageDialogState
import app.gamenative.ui.data.Achievement
import app.gamenative.ui.data.AppMenuOption
import app.gamenative.ui.data.GameDisplayInfo
import app.gamenative.ui.enums.AppOptionMenuType
import app.gamenative.ui.enums.DialogType
import app.gamenative.utils.CloudSaveBackupManager
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.MarkerUtils
import app.gamenative.utils.SteamUtils
import app.gamenative.utils.StorageUtils
import app.gamenative.store.StorePageResolver
import app.gamenative.workshop.WorkshopManager
import app.gamenative.NetworkMonitor
import app.gamenative.service.SteamService.Companion.getInstalledApp
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.container.ContainerManager
import com.winlator.xenvironment.ImageFsInstaller
import java.nio.file.Paths
import kotlin.io.path.pathString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.gamenative.ui.component.dialog.GameManagerDialog
import app.gamenative.ui.component.dialog.WorkshopManagerDialog
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.screen.library.GameMigrationDialog
import app.gamenative.ui.component.dialog.state.GameManagerDialogState
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.ui.util.SteamSaveTransfer
import app.gamenative.utils.ContainerUtils.getContainer
import timber.log.Timber
import java.io.File

private data class InstallSizeInfo(
    val downloadSize: String,
    val installSize: String,
    val availableSpace: String,
    val installBytes: Long,
    val availableBytes: Long,
)

private fun buildInstallPromptState(context: Context, info: InstallSizeInfo): MessageDialogState {
    val message = context.getString(
        R.string.steam_install_space_prompt,
        info.downloadSize,
        info.installSize,
        info.availableSpace,
    )
    return MessageDialogState(
        visible = true,
        type = DialogType.INSTALL_APP,
        title = context.getString(R.string.download_prompt_title),
        message = message,
        confirmBtnText = context.getString(R.string.proceed),
        dismissBtnText = context.getString(R.string.cancel),
    )
}

private fun buildNotEnoughSpaceState(context: Context, info: InstallSizeInfo): MessageDialogState {
    val message = context.getString(
        R.string.steam_install_not_enough_space,
        info.installSize,
        info.availableSpace,
    )
    return MessageDialogState(
        visible = true,
        type = DialogType.NOT_ENOUGH_SPACE,
        title = context.getString(R.string.not_enough_space),
        message = message,
        confirmBtnText = context.getString(R.string.acknowledge),
    )
}

/**
 * Steam-specific implementation of BaseAppScreen
 */
class SteamAppScreen : BaseAppScreen() {
    companion object {
        // Shared state for uninstall dialog - list of appIds that should show the dialog
        private val uninstallDialogAppIds = mutableStateListOf<String>()

        fun showUninstallDialog(appId: String) {
            if (!uninstallDialogAppIds.contains(appId)) {
                uninstallDialogAppIds.add(appId)
            }
        }

        fun hideUninstallDialog(appId: String) {
            uninstallDialogAppIds.remove(appId)
        }

        fun shouldShowUninstallDialog(appId: String): Boolean {
            return uninstallDialogAppIds.contains(appId)
        }

        // Shared state for install dialog - map of gameId to MessageDialogState
        private val installDialogStates = mutableStateMapOf<Int, MessageDialogState>()

        fun showInstallDialog(gameId: Int, state: MessageDialogState) {
            installDialogStates[gameId] = state
        }

        fun hideInstallDialog(gameId: Int) {
            installDialogStates.remove(gameId)
        }

        fun getInstallDialogState(gameId: Int): MessageDialogState? {
            return installDialogStates[gameId]
        }

        private val gameManagerDialogStates = mutableStateMapOf<Int, GameManagerDialogState>()

        fun showGameManagerDialog(gameId: Int, state: GameManagerDialogState) {
            gameManagerDialogStates[gameId] = state
        }

        fun hideGameManagerDialog(gameId: Int) {
            gameManagerDialogStates.remove(gameId)
        }

        fun getGameManagerDialogState(gameId: Int): GameManagerDialogState? {
            return gameManagerDialogStates[gameId]
        }

        private val workshopDialogVisible = mutableStateMapOf<Int, Boolean>()

        fun showWorkshopDialog(gameId: Int) {
            workshopDialogVisible[gameId] = true
        }

        fun hideWorkshopDialog(gameId: Int) {
            workshopDialogVisible.remove(gameId)
        }

        fun isWorkshopDialogVisible(gameId: Int): Boolean {
            return workshopDialogVisible[gameId] == true
        }

        private val branchDialogVisibleIds = mutableStateListOf<Int>()

        fun showBranchDialog(gameId: Int) {
            if (gameId !in branchDialogVisibleIds) branchDialogVisibleIds.add(gameId)
        }

        fun hideBranchDialog(gameId: Int) {
            branchDialogVisibleIds.remove(gameId)
        }

        fun shouldShowBranchDialog(gameId: Int): Boolean = gameId in branchDialogVisibleIds

        // Shared state for update/verify operation - map of gameId to AppOptionMenuType
        private val pendingUpdateVerifyOperations = mutableStateMapOf<Int, AppOptionMenuType>()

        fun setPendingUpdateVerifyOperation(gameId: Int, operation: AppOptionMenuType?) {
            if (operation != null) {
                pendingUpdateVerifyOperations[gameId] = operation
            } else {
                pendingUpdateVerifyOperations.remove(gameId)
            }
        }

        fun getPendingUpdateVerifyOperation(gameId: Int): AppOptionMenuType? {
            return pendingUpdateVerifyOperations[gameId]
        }

        // Shared state for deletion progress dialog
        var showDeletingDialog by mutableStateOf(false)
    }

    @Composable
    override fun getGameDisplayInfo(
        context: Context,
        libraryItem: LibraryItem,
    ): GameDisplayInfo {
        val gameId = libraryItem.gameId
        // Bumped on install-status events so the IO load below re-runs.
        var installStatusVersion by remember(libraryItem.appId) { mutableIntStateOf(0) }
        DisposableEffect(gameId) {
            val listener: (AndroidEvent.LibraryInstallStatusChanged) -> Unit = { event ->
                if (event.appId == gameId) installStatusVersion++
            }
            PluviaApp.events.on<AndroidEvent.LibraryInstallStatusChanged, Unit>(listener)
            onDispose {
                PluviaApp.events.off<AndroidEvent.LibraryInstallStatusChanged, Unit>(listener)
            }
        }
        // App row, install state, dir and its mtime: loaded together on IO instead of
        // several blocking DB lookups during composition.
        val loaded by produceState<DisplayLoad?>(initialValue = null, libraryItem.appId, installStatusVersion) {
            value = withContext(Dispatchers.IO) {
                val app = SteamService.getAppInfoOfSuspend(gameId) ?: return@withContext null
                val installedApp = SteamService.getInstalledAppSuspend(gameId)
                val dirPath = SteamService.getAppDirPath(app, installedApp)
                val installed = MarkerUtils.hasMarker(dirPath, Marker.DOWNLOAD_COMPLETE_MARKER)
                val dir = File(dirPath)
                val lastModified = if (installed && dir.exists()) dir.lastModified() else null
                DisplayLoad(app, installed, dirPath, lastModified)
            }
        }
        val appInfo = loaded?.app ?: return GameDisplayInfo(
            name = libraryItem.name,
            developer = "",
            releaseDate = 0L,
            heroImageUrl = null,
            iconUrl = null,
            gameId = gameId,
            appId = libraryItem.appId,
            storePageTarget = StorePageResolver.steam(gameId),
        )

        val isInstalled = loaded?.isInstalled == true

        // Get hero image URL
        val heroImageUrl = remember(appInfo.id) {
            appInfo.getHeroUrl()
        }

        // Get icon URL
        val iconUrl = remember(appInfo.id) {
            if (appInfo.clientIconHash.isNotEmpty()) {
                appInfo.clientIconUrl
            } else{
                appInfo.iconUrl
            }
        }

        // Get install location
        val installLocation = if (isInstalled) loaded?.dirPath else null

        // Get size on disk (async, will update via state)
        var sizeOnDisk by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(isInstalled, gameId) {
            if (isInstalled) {
                DownloadService.getSizeOnDiskDisplay(gameId) {
                    sizeOnDisk = it
                }
            } else {
                sizeOnDisk = null
            }
        }

        // Get size from store (async, will update via state)
        var sizeFromStore by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(isInstalled, gameId) {
            if (!isInstalled) {
                // Load size from store on IO, assign on Main to respect Compose threading
                val size = withContext(Dispatchers.IO) {
                    DownloadService.getSizeFromStoreDisplay(gameId)
                }
                sizeFromStore = size
            } else {
                sizeFromStore = null
            }
        }

        // Get last played text
        val dirLastModified = loaded?.dirLastModified
        val lastPlayedText = remember(isInstalled, dirLastModified) {
            if (isInstalled && dirLastModified != null) {
                SteamUtils.fromSteamTime((dirLastModified / 1000).toInt())
            } else {
                context.getString(R.string.steam_never)
            }
        }

        // Get playtime text
        var playtimeText by remember { mutableStateOf("0 hrs") }
        LaunchedEffect(gameId) {
            val steamID = SteamService.userSteamId?.convertToUInt64()
            if (steamID != null) {
                val games = SteamService.getOwnedGames(steamID, listOf(gameId))
                val game = games.firstOrNull { it.appId == gameId }
                playtimeText = if (game != null) {
                    SteamUtils.formatPlayTime(game.playtimeForever) + " hrs"
                } else {
                    "0 hrs"
                }
            }
        }

        return GameDisplayInfo(
            name = appInfo.name,
            developer = appInfo.developer,
            releaseDate = appInfo.releaseDate,
            heroImageUrl = heroImageUrl,
            iconUrl = iconUrl,
            gameId = gameId,
            appId = libraryItem.appId,
            installLocation = installLocation,
            sizeOnDisk = sizeOnDisk,
            sizeFromStore = sizeFromStore,
            lastPlayedText = lastPlayedText,
            playtimeText = playtimeText,
            storeDetails = StoreGameDetails(
                reviewPercentage = appInfo.reviewPercentage.toInt().takeIf { it in 1..100 },
            ),
            storePageTarget = StorePageResolver.steam(gameId),
        )
    }

    private data class DisplayLoad(
        val app: SteamApp,
        val isInstalled: Boolean,
        val dirPath: String,
        val dirLastModified: Long?,
    )

    // First frame: in-memory values only (list's install state, live download job). The real
    // values come from loadInstallFlags right after.
    override fun initialInstallFlags(context: Context, libraryItem: LibraryItem): BaseAppScreen.InstallFlags =
        BaseAppScreen.InstallFlags(
            isInstalled = libraryItem.isInstallComplete,
            isValidToDownload = false,
            isDownloading = isDownloading(context, libraryItem),
            downloadProgress = getDownloadProgress(context, libraryItem),
            hasPartialDownload = false,
            hasLeftoverInstall = false,
        )

    // One steam_app + one app_info read on IO; every flag is derived from them (same results as
    // the individual isInstalled / isValidToDownload / hasPartialDownload / hasLeftoverInstall).
    override suspend fun loadInstallFlags(context: Context, libraryItem: LibraryItem): BaseAppScreen.InstallFlags {
        val gameId = libraryItem.gameId
        return withContext(Dispatchers.IO) {
            val app = SteamService.getAppInfoOfSuspend(gameId)
            val installedApp = SteamService.getInstalledAppSuspend(gameId)
            val dirPath = SteamService.getAppDirPath(app, installedApp)
            val installed = MarkerUtils.hasMarker(dirPath, Marker.DOWNLOAD_COMPLETE_MARKER)
            BaseAppScreen.InstallFlags(
                isInstalled = installed,
                isValidToDownload = app?.depots?.isNotEmpty() == true,
                isDownloading = isDownloading(context, libraryItem),
                downloadProgress = getDownloadProgress(context, libraryItem),
                hasPartialDownload = SteamService.hasPartialDownloadSuspend(gameId, dirPath),
                hasLeftoverInstall = installedApp != null && !installed,
            )
        }
    }

    override fun isInstalled(context: Context, libraryItem: LibraryItem): Boolean {
        return SteamService.isAppInstalled(libraryItem.gameId)
    }

    override fun isValidToDownload(context: Context, libraryItem: LibraryItem): Boolean {
        val appInfo = SteamService.getAppInfoOf(libraryItem.gameId) ?: return false
        return appInfo.depots.isNotEmpty()
    }

    override fun isDownloading(context: Context, libraryItem: LibraryItem): Boolean {
        val downloadInfo = SteamService.getAppDownloadInfo(libraryItem.gameId) ?: return false
        return downloadInfo.isPostInstallSyncing() || downloadInfo.isActive()
    }

    override fun getDownloadProgress(context: Context, libraryItem: LibraryItem): Float {
        val downloadInfo = SteamService.getAppDownloadInfo(libraryItem.gameId)
        return downloadInfo?.getProgress() ?: 0f
    }

    override fun hasLeftoverInstall(context: Context, libraryItem: LibraryItem): Boolean {
        val gameId = libraryItem.gameId
        return SteamService.getInstalledApp(gameId) != null && !SteamService.isAppInstalled(gameId)
    }

    override fun hasPartialDownload(context: Context, libraryItem: LibraryItem): Boolean {
        // Use Steam's more accurate check that looks for marker files
        return SteamService.hasPartialDownload(libraryItem.gameId)
    }

    override fun observeGameState(
        context: Context,
        libraryItem: LibraryItem,
        onStateChanged: () -> Unit,
        onProgressChanged: (Float) -> Unit,
        onHasPartialDownloadChanged: ((Boolean) -> Unit)?,
    ): (() -> Unit)? {
        val appId = libraryItem.gameId
        val disposables = mutableListOf<() -> Unit>()

        var progressDisposer = attachDownloadProgressListener(appId, onProgressChanged)

        val installListener: (AndroidEvent.LibraryInstallStatusChanged) -> Unit = { event ->
            if (event.appId == appId) {
                onStateChanged()
            }
        }
        PluviaApp.events.on<AndroidEvent.LibraryInstallStatusChanged, Unit>(installListener)
        disposables += { PluviaApp.events.off<AndroidEvent.LibraryInstallStatusChanged, Unit>(installListener) }

        val downloadStatusListener: (AndroidEvent.DownloadStatusChanged) -> Unit = { event ->
            if (event.appId == appId) {
                if (event.isDownloading) {
                    progressDisposer?.invoke()
                    progressDisposer = attachDownloadProgressListener(appId, onProgressChanged)
                    onHasPartialDownloadChanged?.invoke(true)
                } else {
                    progressDisposer?.invoke()
                    progressDisposer = null
                    if (SteamService.isAppInstalled(appId)) {
                        onHasPartialDownloadChanged?.invoke(false)
                    }
                }
                onStateChanged()
            }
        }
        PluviaApp.events.on<AndroidEvent.DownloadStatusChanged, Unit>(downloadStatusListener)
        disposables += { PluviaApp.events.off<AndroidEvent.DownloadStatusChanged, Unit>(downloadStatusListener) }

        val connectivityListener: (AndroidEvent.DownloadPausedDueToConnectivity) -> Unit = { event ->
            if (event.appId == appId) {
                onStateChanged()
            }
        }
        PluviaApp.events.on<AndroidEvent.DownloadPausedDueToConnectivity, Unit>(connectivityListener)
        disposables += { PluviaApp.events.off<AndroidEvent.DownloadPausedDueToConnectivity, Unit>(connectivityListener) }

        val postInstallSyncListener: (AndroidEvent.PostInstallSyncStatusChanged) -> Unit = { event ->
            if (event.appId == appId) {
                onStateChanged()
            }
        }
        PluviaApp.events.on<AndroidEvent.PostInstallSyncStatusChanged, Unit>(postInstallSyncListener)
        disposables += { PluviaApp.events.off<AndroidEvent.PostInstallSyncStatusChanged, Unit>(postInstallSyncListener) }

        return {
            progressDisposer?.invoke()
            disposables.forEach { it() }
        }
    }

    private fun attachDownloadProgressListener(
        appId: Int,
        onProgressChanged: (Float) -> Unit,
    ): (() -> Unit)? {
        val downloadInfo = SteamService.getAppDownloadInfo(appId) ?: return null
        val listener: (Float) -> Unit = { progress ->
            onProgressChanged(progress)
        }
        downloadInfo.addProgressListener(listener)
        onProgressChanged(downloadInfo.getProgress())
        return { downloadInfo.removeProgressListener(listener) }
    }

    override suspend fun isUpdatePendingSuspend(context: Context, libraryItem: LibraryItem): Boolean {
        val branch = SteamService.getInstalledApp(libraryItem.gameId)?.branch ?: "public"
        return SteamService.isUpdatePending(libraryItem.gameId, branch)
    }

    override fun getInstallPath(context: Context, libraryItem: LibraryItem): String? {
        // Only return path if game is installed
        if (isInstalled(context, libraryItem)) {
            return getAppDirPath(libraryItem.gameId)
        }
        return null
    }

    override fun onRunContainerClick(
        context: Context,
        libraryItem: LibraryItem,
        onClickPlay: (Boolean) -> Unit,
    ) {
        val gameId = libraryItem.gameId
        val appInfo = SteamService.getAppInfoOf(gameId)
        super.onRunContainerClick(context, libraryItem, onClickPlay)
    }

    /** Resumes a paused workshop download for [gameId], if one exists. */
    private fun resumeWorkshopDownload(gameId: Int, context: Context) {
        val appDao = SteamService.instance?.appDao
        CoroutineScope(Dispatchers.IO).launch {
            val enabledIds = WorkshopManager.parseEnabledIds(
                appDao?.getEnabledWorkshopItemIds(gameId),
            )
            if (enabledIds.isNotEmpty()) {
                WorkshopManager.startWorkshopDownload(gameId, enabledIds, context)
            }
        }
    }

    override fun onDownloadInstallClick(
        context: Context,
        libraryItem: LibraryItem,
        onClickPlay: (Boolean) -> Unit,
    ) {
        val gameId = libraryItem.gameId
        val isDownloading = isDownloading(context, libraryItem)
        val isInstalled = SteamService.isAppInstalled(gameId)

        if (isDownloading) {
            // Show cancel download dialog
            showInstallDialog(
                gameId,
                MessageDialogState(
                    visible = true,
                    type = DialogType.CANCEL_APP_DOWNLOAD,
                    title = context.getString(R.string.cancel_download_prompt_title),
                    message = if (isInstalled) {
                        context.getString(R.string.library_cancel_download_keep_game_message, libraryItem.name)
                    } else {
                        context.getString(R.string.steam_cancel_download_message)
                    },
                    confirmBtnText = context.getString(R.string.yes),
                    dismissBtnText = context.getString(R.string.no),
                ),
            )
        } else if (SteamService.workshopPausedApps.remove(gameId)) {
            resumeWorkshopDownload(gameId, context)
        } else if (SteamService.hasPartialDownload(gameId)) {
            CoroutineScope(Dispatchers.IO).launch {
                // Resuming an interrupted transfer keeps the mode it was started with (an
                // interrupted verify stays a verify; an install stays an install).
                SteamService.downloadApp(gameId, SteamService.resumeModeFor(gameId))
            }
        } else if (!isInstalled) {
            // Request storage permissions first, then show install dialog
            // This will be handled by the permission launcher in AdditionalDialogs
            showGameManagerDialog(
                gameId,
                GameManagerDialogState(
                    visible = true
                )
            )
        } else {
            onClickPlay(false)
        }
    }

    override fun onPauseResumeClick(context: Context, libraryItem: LibraryItem) {
        val gameId = libraryItem.gameId
        val downloadInfo = SteamService.getAppDownloadInfo(gameId)

        if (downloadInfo != null) {
            downloadInfo.cancel()
        } else if (SteamService.workshopPausedApps.remove(gameId)) {
            resumeWorkshopDownload(gameId, context)
        } else {
            CoroutineScope(Dispatchers.IO).launch {
                // Resume of an interrupted run: the download record remembers its mode.
                SteamService.downloadApp(gameId, SteamService.resumeModeFor(gameId))
            }
        }
    }

    override fun onDeleteDownloadClick(context: Context, libraryItem: LibraryItem) {
        val gameId = libraryItem.gameId
        val isInstalled = SteamService.isAppInstalled(gameId)
        val isDownloading = isDownloading(context, libraryItem)

        if (isDownloading || SteamService.hasPartialDownload(gameId)) {
            // Show cancel download dialog when downloading
            showInstallDialog(
                gameId,
                MessageDialogState(
                    visible = true,
                    type = DialogType.CANCEL_APP_DOWNLOAD,
                    title = context.getString(R.string.cancel_download_prompt_title),
                    message = if (isInstalled) {
                        context.getString(R.string.library_cancel_download_keep_game_message, libraryItem.name)
                    } else {
                        context.getString(R.string.steam_delete_download_message)
                    },
                    confirmBtnText = context.getString(R.string.yes),
                    dismissBtnText = context.getString(R.string.no),
                ),
            )
        } else if (isInstalled || SteamService.getInstalledApp(gameId) != null) {
            // Show uninstall dialog when installed, or to clean up a leftover install record
            showUninstallDialog(libraryItem.appId)
        }
    }

    override fun onUpdateClick(context: Context, libraryItem: LibraryItem) {
        CoroutineScope(Dispatchers.IO).launch {
            SteamService.downloadApp(libraryItem.gameId, SteamDownloadMode.UPDATE)
        }
    }

    /**
     * Override Edit Container to check for ImageFS installation first
     */
    @Composable
    override fun getEditContainerOption(
        context: Context,
        libraryItem: LibraryItem,
        onEditContainer: () -> Unit,
    ): AppMenuOption {
        val gameId = libraryItem.gameId
        val appId = libraryItem.appId
        val scope = rememberCoroutineScope()

        return AppMenuOption(
            optionType = AppOptionMenuType.EditContainer,
            onClick = {
                scope.launch {
                    val container = try {
                        withContext(Dispatchers.IO) { ContainerUtils.getOrCreateContainer(context, appId) }
                    } catch (e: ContainerUtils.ContainerCreationException) {
                        Timber.e(e, "Could not create the container for $appId")
                        SnackbarManager.show(context.getString(R.string.container_create_failed_title))
                        return@launch
                    }
                    val variant = container.containerVariant

                    if (!SteamService.isImageFsInstalled(context)) {
                        if (!SteamService.isImageFsInstallable(context)) {
                            showInstallDialog(
                                gameId,
                                MessageDialogState(
                                    visible = true,
                                    type = DialogType.INSTALL_IMAGEFS,
                                    title = context.getString(R.string.steam_imagefs_download_install_title),
                                    message = context.getString(R.string.steam_imagefs_download_install_message),
                                    confirmBtnText = context.getString(R.string.proceed),
                                    dismissBtnText = context.getString(R.string.cancel),
                                ),
                            )
                        } else {
                            showInstallDialog(
                                gameId,
                                MessageDialogState(
                                    visible = true,
                                    type = DialogType.INSTALL_IMAGEFS,
                                    title = context.getString(R.string.steam_imagefs_install_title),
                                    message = context.getString(R.string.steam_imagefs_install_message),
                                    confirmBtnText = context.getString(R.string.proceed),
                                    dismissBtnText = context.getString(R.string.cancel),
                                ),
                            )
                        }
                    } else {
                        onEditContainer()
                    }
                }
            },
        )
    }

    /**
     * Override Reset Container to show confirmation dialog
     */
    @Composable
    override fun getResetContainerOption(
        context: Context,
        libraryItem: LibraryItem,
    ): AppMenuOption {
        val gameId = libraryItem.gameId
        var showResetConfirmDialog by remember { mutableStateOf(false) }

        if (showResetConfirmDialog) {
            ResetConfirmDialog(
                onConfirm = {
                    showResetConfirmDialog = false
                    resetContainerToDefaults(context, libraryItem)
                },
                onDismiss = { showResetConfirmDialog = false },
            )
        }

        return AppMenuOption(
            AppOptionMenuType.ResetToDefaults,
            onClick = { showResetConfirmDialog = true },
        )
    }

    override fun supportsSaveTransfer(libraryItem: LibraryItem): Boolean {
        return libraryItem.gameSource == app.gamenative.data.GameSource.STEAM
    }

    override suspend fun resolveSaveBackupTarget(context: Context, libraryItem: LibraryItem): SaveBackupTarget? {
        if (libraryItem.gameSource != GameSource.STEAM) return null
        return SaveBackupTarget(CloudSaveBackupManager.PROVIDER_STEAM, libraryItem.gameId.toString())
    }

    override fun isGameRunningForSaveRestore(libraryItem: LibraryItem): Boolean =
        super.isGameRunningForSaveRestore(libraryItem) || ActiveGameRegistry.get()?.appId == libraryItem.gameId

    override suspend fun exportSaves(
        context: Context,
        libraryItem: LibraryItem,
        uri: Uri,
    ): Boolean {
        val container = withContext(Dispatchers.IO) { ContainerUtils.getOrCreateContainer(context, libraryItem.appId) }
        return SteamSaveTransfer.exportSaves(context, container, libraryItem.gameId, uri)
    }

    override suspend fun importSaves(
        context: Context,
        libraryItem: LibraryItem,
        uri: Uri,
    ): Boolean {
        val container = withContext(Dispatchers.IO) { ContainerUtils.getOrCreateContainer(context, libraryItem.appId) }
        return SteamSaveTransfer.importSaves(context, container, libraryItem.gameId, uri)
    }

    @Composable
    override fun getSourceSpecificMenuOptions(
        context: Context,
        libraryItem: LibraryItem,
        onEditContainer: () -> Unit,
        onBack: () -> Unit,
        onClickPlay: (Boolean) -> Unit,
        isInstalled: Boolean,
    ): List<AppMenuOption> {
        val gameId = libraryItem.gameId
        val appId = libraryItem.appId
        // Room reads off the main thread. Re-read when the install state or the live download job changes,
        // which is when these values can change. Until loaded, no Steam options are shown (as when appInfo is null).
        val hasDownloadJob = SteamService.getAppDownloadInfo(gameId) != null
        val steamMenuState by produceState<Pair<Boolean, Boolean>?>(null, gameId, isInstalled, hasDownloadJob) {
            value = Pair(
                SteamService.getAppInfoOfSuspend(gameId) != null,
                SteamService.getDownloadingAppInfoOfSuspend(gameId) != null,
            )
        }
        val (hasAppInfo, isDownloadInProgress) = steamMenuState ?: return emptyList()
        if (!hasAppInfo) return emptyList()
        val scope = rememberCoroutineScope()
        val options = mutableListOf<AppMenuOption>(
            AppMenuOption(
                AppOptionMenuType.BrowseOnlineSaves,
                onClick = {
                    val browserIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://store.steampowered.com/account/remotestorageapp/?appid=$gameId"),
                    )
                    context.startActivity(browserIntent)
                },
            ),
            AppMenuOption(
                AppOptionMenuType.ChangeBranch,
                onClick = {
                    showBranchDialog(gameId)
                },
            ),
        )

        if (!isInstalled || isDownloadInProgress) {
            return options
        }

        // Steam-specific options that only make sense once the game is installed.
        options += listOf(
            AppMenuOption(
                AppOptionMenuType.ResetDrm,
                onClick = {
                    MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_REPLACED)
                    MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_RESTORED)
                    MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_COLDCLIENT_USED)
                    if (ContainerUtils.hasContainer(context, appId)) {
                        val container = ContainerUtils.getContainer(context, appId)
                        container.isNeedsUnpacking = true
                        container.saveData()
                    }
                },
            ),
            AppMenuOption(
                AppOptionMenuType.ManageGameContent,
                onClick = {
                    showGameManagerDialog(
                        gameId,
                        GameManagerDialogState(
                            visible = true,
                        )
                    )
                }
            ),
            AppMenuOption(
                AppOptionMenuType.ManageWorkshop,
                onClick = {
                    showWorkshopDialog(gameId)
                }
            ),
            AppMenuOption(
                AppOptionMenuType.VerifyFiles,
                onClick = {
                    // Show confirmation dialog before verifying
                    setPendingUpdateVerifyOperation(gameId, AppOptionMenuType.VerifyFiles)
                    showInstallDialog(
                        gameId,
                        MessageDialogState(
                            visible = true,
                            type = DialogType.UPDATE_VERIFY_CONFIRM,
                            title = context.getString(R.string.steam_verify_files_title),
                            message = context.getString(R.string.steam_verify_files_message),
                            confirmBtnText = context.getString(R.string.steam_continue),
                            dismissBtnText = context.getString(R.string.cancel),
                        ),
                    )
                },
            ),
            AppMenuOption(
                AppOptionMenuType.Update,
                onClick = {
                    // Show confirmation dialog before updating
                    setPendingUpdateVerifyOperation(gameId, AppOptionMenuType.Update)
                    showInstallDialog(
                        gameId,
                        MessageDialogState(
                            visible = true,
                            type = DialogType.UPDATE_VERIFY_CONFIRM,
                            title = context.getString(R.string.steam_update_title),
                            message = context.getString(R.string.steam_update_message),
                            confirmBtnText = context.getString(R.string.steam_continue),
                            dismissBtnText = context.getString(R.string.cancel),
                        ),
                    )
                },
            ),
        )

        options += listOf(
            AppMenuOption(
                AppOptionMenuType.ForceCloudSync,
                onClick = {
                    CoroutineScope(Dispatchers.IO).launch {
                        SnackbarManager.show(context.getString(R.string.library_cloud_sync_starting))

                        val steamId = SteamService.userSteamId
                        if (steamId == null) {
                            SnackbarManager.show(context.getString(R.string.steam_not_logged_in))
                            return@launch
                        }

                        val container = try {
                            ContainerUtils.getOrCreateContainer(context, appId)
                        } catch (e: ContainerUtils.ContainerCreationException) {
                            Timber.e(e, "Could not create the container for $appId")
                            SnackbarManager.show(context.getString(R.string.container_create_failed_title))
                            return@launch
                        }

                        val prefixToPath: (String) -> String = { prefix ->
                            PathType.from(prefix).toAbsPath(container, gameId, steamId.accountID)
                        }
                        val syncResult = SteamService.forceSyncUserFiles(
                            appId = gameId,
                            prefixToPath = prefixToPath,
                        ).await()

                        when (syncResult.syncResult) {
                            SyncResult.Success -> {
                                SnackbarManager.show(context.getString(R.string.library_cloud_sync_success))
                            }

                            SyncResult.UpToDate -> {
                                SnackbarManager.show(context.getString(R.string.library_cloud_sync_up_to_date))
                            }

                            else -> {
                                SnackbarManager.show(
                                    context.getString(
                                        R.string.library_cloud_sync_error,
                                        syncResult.syncResult,
                                    ),
                                )
                            }
                        }
                    }
                },
            ),
        )

        return options
    }

    override fun loadContainerData(context: Context, libraryItem: LibraryItem): ContainerData {
        val container = ContainerUtils.getOrCreateContainer(context, libraryItem.appId)
        return ContainerUtils.toContainerData(container)
    }

    override fun saveContainerConfig(context: Context, libraryItem: LibraryItem, config: ContainerData) {
        val container = getContainer(context, libraryItem.appId)
        ContainerUtils.applyToContainer(context, libraryItem.appId, config)

        if (container.language != config.language) {
            CoroutineScope(Dispatchers.IO).launch {
                SteamService.downloadApp(libraryItem.gameId, SteamDownloadMode.UPDATE)
            }
        }
    }

    override fun supportsContainerConfig(): Boolean = true

    override fun getExportFileExtension(): String = ".steam"

    @Composable
    override fun AdditionalDialogs(
        libraryItem: LibraryItem,
        onDismiss: () -> Unit,
        onEditContainer: () -> Unit,
        onBack: () -> Unit,
    ) {
        val context = LocalContext.current
        val gameId = libraryItem.gameId
        val appInfo by produceState<SteamApp?>(null, libraryItem.appId) {
            value = withContext(Dispatchers.IO) { SteamService.getAppInfoOf(gameId) }
        }

        // Track uninstall dialog state
        var showUninstallDialog by remember { mutableStateOf(shouldShowUninstallDialog(libraryItem.appId)) }

        LaunchedEffect(libraryItem.appId) {
            snapshotFlow { shouldShowUninstallDialog(libraryItem.appId) }
                .collect { shouldShow ->
                    showUninstallDialog = shouldShow
                }
        }

        // Track install dialog state
        var installDialogState by remember(gameId) {
            mutableStateOf(getInstallDialogState(gameId) ?: MessageDialogState(false))
        }

        LaunchedEffect(gameId) {
            snapshotFlow { getInstallDialogState(gameId) }
                .collect { state ->
                    installDialogState = state ?: MessageDialogState(false)
                }
        }

        var gameManagerDialogState by remember(gameId) {
            mutableStateOf(getGameManagerDialogState(gameId) ?: GameManagerDialogState(false))
        }

        LaunchedEffect(gameId) {
            snapshotFlow { getGameManagerDialogState(gameId) }
                .collect { state ->
                    gameManagerDialogState = state ?: GameManagerDialogState(false)
                }
        }

        // Migration state
        val scope = rememberCoroutineScope()
        var showMoveDialog by remember { mutableStateOf(false) }
        var current by remember { mutableStateOf("") }
        var progress by remember { mutableFloatStateOf(0f) }
        var moved by remember { mutableIntStateOf(0) }
        var total by remember { mutableIntStateOf(0) }
        val oldGamesDirectory = remember {
            Paths.get(SteamService.defaultAppInstallPath).pathString
        }
        val initialStoragePermissionGranted = true
        var hasStoragePermission by remember { mutableStateOf(initialStoragePermissionGranted) }
        var installSizeInfo by remember(gameId) { mutableStateOf<InstallSizeInfo?>(null) }

        // Permission launcher for game migration
        val permissionMovingInternalLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
            onResult = { permission ->
                scope.launch {
                    showMoveDialog = true
                    StorageUtils.moveGamesFromOldPath(
                        Paths.get(Environment.getExternalStorageDirectory().absolutePath, "GameNative", "Steam").pathString,
                        oldGamesDirectory,
                        onProgressUpdate = { currentFile, fileProgress, movedFiles, totalFiles ->
                            current = currentFile
                            progress = fileProgress
                            moved = movedFiles
                            total = totalFiles
                        },
                        onComplete = {
                            showMoveDialog = false
                        },
                    )
                }
            },
        )

        // Launcher for MANAGE_EXTERNAL_STORAGE settings (API 30+)
        val manageStorageLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val granted = Environment.isExternalStorageManager()
                hasStoragePermission = granted
                if (!granted) {
                    SnackbarManager.show(context.getString(R.string.steam_storage_permission_required))
                    hideInstallDialog(gameId)
                    hideGameManagerDialog(gameId)
                }
            }
        }

        // Permission launcher for storage permissions (pre-API 30)
        val permissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            val writePermissionGranted = permissions[Manifest.permission.WRITE_EXTERNAL_STORAGE] ?: false
            val readPermissionGranted = permissions[Manifest.permission.READ_EXTERNAL_STORAGE] ?: false
            val granted = writePermissionGranted && readPermissionGranted
            hasStoragePermission = granted
            if (!granted) {
                // Permissions denied
                SnackbarManager.show(context.getString(R.string.steam_storage_permission_required))
                hideInstallDialog(gameId)
                hideGameManagerDialog(gameId)
            }
        }

        LaunchedEffect(gameId, hasStoragePermission) {
            if (!hasStoragePermission) {
                installSizeInfo = null
                return@LaunchedEffect
            }
            try {
                val info = withContext(Dispatchers.IO) {
                    val container = ContainerManager(context).getContainerById("STEAM_$gameId")
                    val language = container?.language ?: PrefManager.containerLanguage
                    val depots = SteamService.getDownloadableDepots(gameId, language)
                    Timber.i("There are ${depots.size} depots belonging to ${libraryItem.appId}")
                    val branch = SteamService.getInstalledApp(gameId)?.branch ?: "public"
                    val availableBytes = StorageUtils.getAvailableSpaceForUncreatedPath(SteamService.getAppDirPath(gameId))
                    val downloadBytes = depots.values.sumOf {
                        SteamUtils.getDownloadBytes(it.manifests[branch])
                    }
                    val installBytes = depots.values.sumOf { it.manifests[branch]?.size ?: 0 }
                    InstallSizeInfo(
                        downloadSize = StorageUtils.formatBinarySize(downloadBytes),
                        installSize = StorageUtils.formatBinarySize(installBytes),
                        availableSpace = StorageUtils.formatBinarySize(availableBytes),
                        installBytes = installBytes,
                        availableBytes = availableBytes,
                    )
                }
                installSizeInfo = info
            } catch (e: Exception) {
                Timber.e(e, "Failed to calculate install sizes for gameId=$gameId")
                installSizeInfo = null
            }
        }

        LaunchedEffect(installDialogState.visible, installDialogState.type, hasStoragePermission, installSizeInfo) {
            if (!installDialogState.visible) return@LaunchedEffect
            if (installDialogState.type != DialogType.INSTALL_APP_PENDING) return@LaunchedEffect

            if (!hasStoragePermission) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    manageStorageLauncher.launch(intent)
                } else {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ),
                    )
                }
            } else {
                val info = installSizeInfo ?: return@LaunchedEffect
                val state = if (info.availableBytes < info.installBytes) {
                    buildNotEnoughSpaceState(context, info)
                } else {
                    buildInstallPromptState(context, info)
                }
                showInstallDialog(gameId, state)
            }
        }

        LaunchedEffect(gameManagerDialogState.visible, hasStoragePermission) {
            if (!gameManagerDialogState.visible) return@LaunchedEffect
            if (!hasStoragePermission) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    manageStorageLauncher.launch(intent)
                } else {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ),
                    )
                }
            }
        }

        // Install dialog (INSTALL_APP, NOT_ENOUGH_SPACE, CANCEL_APP_DOWNLOAD)
        if (installDialogState.visible) {
            val onDismissRequest: (() -> Unit)? = {
                hideInstallDialog(gameId)
            }
            val onDismissClick: (() -> Unit)? = {
                hideInstallDialog(gameId)
            }
            val onConfirmClick: (() -> Unit)? = when (installDialogState.type) {
                DialogType.INSTALL_APP_PENDING -> null

                DialogType.INSTALL_APP -> {
                    {
                        hideInstallDialog(gameId)
                        CoroutineScope(Dispatchers.IO).launch {
                            // UPDATE, not INSTALL: this dialog confirms an install, but the run
                            // must re-hash any leftover files and re-check every depot (INSTALL
                            // skips depots the app already records as downloaded, which would
                            // leave a half-broken install half-broken).
                            SteamService.downloadApp(gameId, SteamDownloadMode.UPDATE)
                        }
                    }
                }

                DialogType.NOT_ENOUGH_SPACE -> {
                    {
                        hideInstallDialog(gameId)
                    }
                }

                DialogType.CANCEL_APP_DOWNLOAD -> {
                    {
                        val downloadInfo = SteamService.getAppDownloadInfo(gameId)
                        downloadInfo?.cancel()
                        SteamService.workshopPausedApps.remove(gameId)
                        hideInstallDialog(gameId)
                        showDeletingDialog = true
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                if (SteamService.isAppInstalled(gameId)) {
                                    SteamService.cancelDownloadKeepingGame(gameId)
                                } else {
                                    SteamService.deleteApp(gameId)
                                }
                                DownloadService.invalidateCache()
                                PluviaApp.events.emit(AndroidEvent.LibraryInstallStatusChanged(gameId, GameSource.STEAM))
                            } finally {
                                withContext(NonCancellable + Dispatchers.Main) {
                                    showDeletingDialog = false
                                }
                            }
                        }
                    }
                }

                DialogType.UPDATE_VERIFY_CONFIRM -> {
                    {
                        hideInstallDialog(gameId)
                        val operation = getPendingUpdateVerifyOperation(gameId)
                        setPendingUpdateVerifyOperation(gameId, null)

                        if (operation != null) {
                            CoroutineScope(Dispatchers.IO).launch {
                                // Verifying only needs the game's files. Use the container if it
                                // already exists; building one here ran in this unguarded scope, so a
                                // failed creation (STEAM_42710) crashed the app mid-verify. A game
                                // with no container gets one, and its saves, on first launch.
                                val container = runCatching {
                                    ContainerManager(context).getContainerById(libraryItem.appId)
                                }.onFailure { Timber.w(it, "Could not read the container for %s", libraryItem.appId) }
                                    .getOrNull()
                                // "Verify Files" repairs the installed build (pinned to the
                                // manifest this app recorded as installed); "Update" fetches the
                                // current one. Both used to run the same update-all path, so
                                // verifying silently upgraded the game.
                                val mode = if (operation == AppOptionMenuType.VerifyFiles) {
                                    SteamDownloadMode.VERIFY
                                } else {
                                    SteamDownloadMode.UPDATE
                                }
                                val downloadInfo = SteamService.downloadApp(gameId, mode)
                                if (downloadInfo == null) {
                                    // Every refusal inside downloadApp is silent (no app info, no
                                    // depots, nothing recorded to verify), which looked like the button
                                    // doing nothing. Say so, and leave the install and markers alone.
                                    val reason = when (SteamService.takeDownloadRefusal(gameId)) {
                                        app.gamenative.service.DownloadRefusal.WIFI_ONLY -> R.string.steam_verify_update_wifi_only
                                        app.gamenative.service.DownloadRefusal.NO_APP_INFO -> R.string.steam_verify_update_no_app_info
                                        app.gamenative.service.DownloadRefusal.NO_DEPOTS -> R.string.steam_verify_update_no_depots
                                        null -> R.string.steam_verify_update_not_started
                                    }
                                    SnackbarManager.show(context.getString(reason))
                                    return@launch
                                }
                                MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_REPLACED)
                                MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_RESTORED)
                                MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_COLDCLIENT_USED)

                                if (operation == AppOptionMenuType.VerifyFiles) {
                                    MarkerUtils.clearInstalledPrerequisiteMarkers(getAppDirPath(gameId))
                                    val steamId = SteamService.userSteamId
                                    if (container == null) {
                                        Timber.i("No container for %s yet; saves sync on first launch", libraryItem.appId)
                                    } else if (steamId != null) {
                                        val prefixToPath: (String) -> String = { prefix ->
                                            PathType.from(prefix).toAbsPath(container, gameId, steamId.accountID)
                                        }
                                        SteamService.forceSyncUserFiles(
                                            appId = gameId,
                                            prefixToPath = prefixToPath,
                                            overrideLocalChangeNumber = -1,
                                        ).await()
                                    } else {
                                        SnackbarManager.show(context.getString(R.string.steam_not_logged_in))
                                    }
                                }

                                container?.let {
                                    it.isNeedsUnpacking = true
                                    it.saveData()
                                }
                            }
                        }
                    }
                }

                DialogType.INSTALL_IMAGEFS -> {
                    {
                        hideInstallDialog(gameId)
                        // Install ImageFS with loading progress
                        // Note: This should ideally show a loading dialog, but for now we'll do it in the background
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                val container = ContainerUtils.getOrCreateContainer(context, libraryItem.appId)
                                if (!SteamService.isImageFsInstallable(context)) {
                                    SteamService.downloadImageFs(
                                        onDownloadProgress = { /* TODO: Update loading dialog progress */ },
                                        this,
                                        context = context,
                                    ).await()
                                }
                                if (!SteamService.isImageFsInstalled(context)) {
                                    ImageFsInstaller.installIfNeededFuture(context, context.assets, container) { progress ->
                                        // TODO: Update loading dialog progress
                                    }.get()
                                }
                                // After installation, trigger container edit
                                SnackbarManager.show(context.getString(R.string.steam_imagefs_installed))
                            } catch (e: Exception) {
                                SnackbarManager.show(
                                    context.getString(
                                        R.string.steam_imagefs_install_failed,
                                        e.message ?: "",
                                    ),
                                )
                            }
                        }
                    }
                }

                else -> null
            }

            MessageDialog(
                visible = installDialogState.visible,
                onDismissRequest = onDismissRequest,
                onConfirmClick = onConfirmClick,
                onDismissClick = onDismissClick,
                confirmBtnText = installDialogState.confirmBtnText,
                dismissBtnText = installDialogState.dismissBtnText,
                title = installDialogState.title,
                message = installDialogState.message,
                defaultFocus = installDialogState.type.defaultFocus,
            )
        }

        // Uninstall confirmation dialog
        if (showUninstallDialog) {
            // installed add-ons that run on this game stop working without it
            val dependentNames by produceState(emptyList<String>(), gameId) {
                value = withContext(Dispatchers.IO) {
                    val appDao = SteamService.instance?.appDao ?: return@withContext emptyList<String>()
                    val base = appDao.findApp(gameId) ?: return@withContext emptyList<String>()
                    appDao.findAppsRequiringApp(gameId)
                        .filter { BaseAppResolver.runsOn(it, base) && SteamService.isAppInstalled(it.id) }
                        .map { it.name.ifBlank { it.id.toString() } }
                }
            }
            FocusAlertDialog(
                onDismissRequest = {
                    hideUninstallDialog(libraryItem.appId)
                },
                title = { Text(stringResource(R.string.steam_uninstall_game_title)) },
                text = {
                    val gameName = appInfo?.name ?: libraryItem.name
                    val confirmation = stringResource(R.string.steam_uninstall_confirmation_message, gameName)
                    Text(
                        text = if (dependentNames.isEmpty()) {
                            confirmation
                        } else {
                            confirmation + "\n\n" + stringResource(
                                R.string.base_game_uninstall_dependents,
                                gameName,
                                dependentNames.joinToString(", "),
                            )
                        },
                    )
                },
                confirmButton = {
                    RingTextButton(
                        onClick = {
                            hideUninstallDialog(libraryItem.appId)
                            showDeletingDialog = true

                            CoroutineScope(Dispatchers.IO).launch {
                                try {
                                    val installedAppInfo = getInstalledApp(libraryItem.gameId)
                                    val gameRootDir = getInstallPath(context, libraryItem)?.let(::File)

                                    val success = SteamService.deleteApp(gameId)
                                    DownloadService.invalidateCache()
                                    if (success) {
                                        cleanupNexusModsForApp(context, libraryItem, gameRootDir)
                                    }
                                    withContext(Dispatchers.Main) {
                                        ContainerUtils.deleteContainer(context, libraryItem.appId)
                                    }
                                    withContext(Dispatchers.Main) {
                                        if (success) {
                                            PluviaApp.events.emit(AndroidEvent.LibraryInstallStatusChanged(gameId, GameSource.STEAM))
                                            SnackbarManager.show(
                                                context.getString(
                                                    R.string.steam_uninstall_success,
                                                    appInfo?.name ?: libraryItem.name,
                                                ),
                                            )
                                        } else {
                                            SnackbarManager.show(context.getString(R.string.steam_uninstall_failed))
                                        }
                                    }

                                    // Back to home screen as the game is imported
                                    if (success && installedAppInfo?.isImported == true) {
                                        withContext(Dispatchers.Main) {
                                            onBack()
                                        }
                                    }
                                } finally {
                                    withContext(NonCancellable + Dispatchers.Main) {
                                        showDeletingDialog = false
                                    }
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.uninstall), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    RingTextButton(onClick = {
                        hideUninstallDialog(libraryItem.appId)
                    }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }

        if (showMoveDialog) {
            GameMigrationDialog(
                progress = progress,
                currentFile = current,
                movedFiles = moved,
                totalFiles = total,
            )
        }

        // Deletion progress dialog
        if (showDeletingDialog) {
            LoadingDialog(
                visible = true,
                progress = -1f,
                message = stringResource(R.string.deleting),
            )
        }

        if (gameManagerDialogState.visible) {
            GameManagerDialog(
                visible = true,
                onGetDisplayInfo = { context ->
                    return@GameManagerDialog getGameDisplayInfo(context, libraryItem)
                },
                branch = gameManagerDialogState.branch,
                onInstall = { dlcAppIds ->
                    val branch = gameManagerDialogState.branch
                        ?: SteamService.getInstalledApp(gameId)?.branch
                        ?: "public"
                    hideGameManagerDialog(gameId)

                    val installedApp = SteamService.getInstalledApp(gameId)
                    if (installedApp != null) {
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_REPLACED)
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_RESTORED)
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_COLDCLIENT_USED)
                    }

                    CoroutineScope(Dispatchers.IO).launch {
                        SteamService.downloadApp(gameId, dlcAppIds, branch = branch, mode = SteamDownloadMode.INSTALL)
                    }
                },
                onDismissRequest = {
                    hideGameManagerDialog(gameId)
                }
            )
        }

        var workshopDialogShown by remember(gameId) {
            mutableStateOf(isWorkshopDialogVisible(gameId))
        }
        LaunchedEffect(gameId) {
            snapshotFlow { isWorkshopDialogVisible(gameId) }
                .collect { workshopDialogShown = it }
        }

        if (workshopDialogShown) {
            val appDao = remember { SteamService.instance?.appDao }
            var currentEnabledIds by remember { mutableStateOf<Set<Long>?>(null) }

            // Load container for mod path override
            val containerId = "STEAM_$gameId"
            var workshopModPath by remember(gameId) { mutableStateOf("") }
            val wsGameRootDir = remember(gameId) {
                if (SteamService.isAppInstalled(gameId)) File(SteamService.getAppDirPath(gameId)) else null
            }
            val wsWinePrefix = remember(gameId) {
                runCatching {
                    val container = ContainerUtils.getContainer(context, containerId)
                    container.getRootDir()?.let { File(it, ".wine").absolutePath } ?: ""
                }.getOrDefault("")
            }

            LaunchedEffect(gameId) {
                val idsString = withContext(Dispatchers.IO) {
                    appDao?.getEnabledWorkshopItemIds(gameId)
                }
                currentEnabledIds = WorkshopManager.parseEnabledIds(idsString)
                // Load saved mod path override
                withContext(Dispatchers.IO) {
                    val _ = runCatching {
                        val container = ContainerUtils.getContainer(context, containerId)
                        workshopModPath = container.getExtra("workshopModPath", "")
                    }
                }
            }

            val loadedIds = currentEnabledIds
            if (loadedIds != null) {
                WorkshopManagerDialog(
                    visible = true,
                    currentEnabledIds = loadedIds,
                    workshopModPath = workshopModPath,
                    gameRootDir = wsGameRootDir,
                    winePrefix = wsWinePrefix,
                    onGetDisplayInfo = { context ->
                        return@WorkshopManagerDialog getGameDisplayInfo(context, libraryItem)
                    },
                    onSave = { enabledIds ->
                        hideWorkshopDialog(gameId)
                        val idsString = enabledIds.joinToString(",")
                        CoroutineScope(Dispatchers.IO).launch {
                            appDao?.updateWorkshopState(gameId, enabledIds.isNotEmpty(), idsString)
                            if (enabledIds.isNotEmpty()
                                && SteamService.isAppInstalled(gameId)
                                && NetworkMonitor.hasInternet.value
                            ) {
                                WorkshopManager.startWorkshopDownload(gameId, enabledIds, context)
                            } else if (enabledIds.isEmpty() && SteamService.isAppInstalled(gameId)) {
                                // User deselected all mods — remove downloaded files and symlinks
                                val gameRootDir = File(SteamService.getAppDirPath(gameId))
                                val gameName = SteamService.getAppInfoOf(gameId)?.name ?: ""
                                WorkshopManager.deleteWorkshopMods(
                                    context = context,
                                    containerId = gameId.toString(),
                                    gameRootDir = gameRootDir,
                                    gameName = gameName,
                                )
                            }
                        }
                    },
                    onModPathChanged = { newPath ->
                        workshopModPath = newPath
                        CoroutineScope(Dispatchers.IO).launch {
                            val _ = runCatching {
                                val container = ContainerUtils.getContainer(context, containerId)
                                container.putExtra("workshopModPath", if (newPath.isEmpty()) null else newPath)
                                container.saveData()
                                Timber.tag("Workshop").i("Workshop mod path override set to: '$newPath' for gameId=$gameId")
                            }
                        }
                    },
                    onDismissRequest = {
                        hideWorkshopDialog(gameId)
                    }
                )
            }
        }

        // Branch change dialog
        var showBranchDialogState by remember(gameId) {
            mutableStateOf(shouldShowBranchDialog(gameId))
        }
        LaunchedEffect(gameId) {
            snapshotFlow { shouldShowBranchDialog(gameId) }
                .collect { showBranchDialogState = it }
        }

        if (showBranchDialogState) {
            val publicBranches = remember(gameId, appInfo) {
                appInfo?.branches
                    ?.filter { (_, info) -> !info.pwdRequired }
                    ?.keys
                    ?.sorted()
                    .orEmpty()
            }
            var steamUnlockedBranchNames by remember(gameId) { mutableStateOf<List<String>>(emptyList()) }
            LaunchedEffect(gameId) {
                steamUnlockedBranchNames = SteamService.getSteamUnlockedBranches(gameId).map { it.branchName }
            }
            val availableBranches = remember(publicBranches, steamUnlockedBranchNames) {
                (publicBranches + steamUnlockedBranchNames).distinct().sorted()
            }
            val currentBranch = remember(gameId) {
                SteamService.getInstalledApp(gameId)?.branch ?: "public"
            }
            SteamChangeBranchDialog(
                availableBranches = availableBranches,
                currentBranch = currentBranch,
                onCheckPassword = { password ->
                    val result = SteamService.checkPrivateBranchPassword(gameId, password)
                    if (result.isNotEmpty()) {
                        val branches = SteamService.getSteamUnlockedBranches(gameId).map { it.branchName }
                        steamUnlockedBranchNames = branches
                        branches
                    } else {
                        emptyList()
                    }
                },
                onConfirm = { selectedBranch ->
                    hideBranchDialog(gameId)
                    if (SteamService.getInstalledApp(gameId) == null) {
                        showGameManagerDialog(
                            gameId,
                            GameManagerDialogState(visible = true, branch = selectedBranch),
                        )
                    } else {
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_REPLACED)
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_DLL_RESTORED)
                        MarkerUtils.removeMarker(getAppDirPath(gameId), Marker.STEAM_COLDCLIENT_USED)
                        CoroutineScope(Dispatchers.IO).launch {
                            val container = try {
                                ContainerUtils.getOrCreateContainer(context, libraryItem.appId)
                            } catch (e: ContainerUtils.ContainerCreationException) {
                                Timber.e(e, "Could not create the container for ${libraryItem.appId}")
                                SnackbarManager.show(context.getString(R.string.container_create_failed_title))
                                return@launch
                            }
                            val dlcAppIds = SteamService.getInstalledApp(gameId)
                                ?.dlcDepots.orEmpty()
                            // Switching branch: take that branch's CURRENT manifests (an update
                            // against the newly selected branch), not the installed build's.
                            SteamService.downloadApp(
                                gameId,
                                dlcAppIds,
                                branch = selectedBranch,
                                mode = SteamDownloadMode.UPDATE,
                            )
                            container.isNeedsUnpacking = true
                            container.saveData()
                        }
                    }
                },
                onDismissRequest = { hideBranchDialog(gameId) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SteamChangeBranchDialog(
    availableBranches: List<String>,
    currentBranch: String,
    onCheckPassword: suspend (password: String) -> List<String>,
    onConfirm: (selectedBranch: String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var selectedBranch by remember { mutableStateOf(currentBranch) }
    var privateBranchPassword by remember { mutableStateOf("") }
    var privateBranchPasswordError by remember { mutableStateOf(false) }
    var privateBranchPasswordSuccess by remember { mutableStateOf(false) }
    var privateBranchPasswordChecking by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    FocusAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.change_branch)) },
        text = {
            var branchExpanded by remember { mutableStateOf(false) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.change_branch_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(modifier = Modifier.height(16.dp))
                ExposedDropdownMenuBox(
                    expanded = branchExpanded,
                    onExpandedChange = { branchExpanded = it },
                ) {
                    NoExtractOutlinedTextField(
                        value = selectedBranch,
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = branchExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = branchExpanded,
                        onDismissRequest = { branchExpanded = false },
                    ) {
                        availableBranches.forEach { branch ->
                            DropdownMenuItem(
                                text = { Text(branch) },
                                onClick = {
                                    selectedBranch = branch
                                    branchExpanded = false
                                },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                NoExtractOutlinedTextField(
                    value = privateBranchPassword,
                    onValueChange = {
                        privateBranchPassword = it
                        privateBranchPasswordError = false
                        privateBranchPasswordSuccess = false
                    },
                    label = { Text(stringResource(R.string.private_branch_password_hint)) },
                    singleLine = true,
                    isError = privateBranchPasswordError,
                    supportingText = when {
                        privateBranchPasswordError -> ({ Text(stringResource(R.string.private_branch_password_invalid)) })
                        privateBranchPasswordSuccess -> ({ Text(stringResource(R.string.private_branch_password_success)) })
                        else -> null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    enabled = privateBranchPassword.isNotBlank() && !privateBranchPasswordChecking,
                    onClick = {
                        privateBranchPasswordChecking = true
                        privateBranchPasswordError = false
                        privateBranchPasswordSuccess = false
                        coroutineScope.launch {
                            val result = onCheckPassword(privateBranchPassword)
                            if (result.isNotEmpty()) {
                                privateBranchPasswordSuccess = true
                            } else {
                                privateBranchPasswordError = true
                            }
                            privateBranchPasswordChecking = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.private_branch_password_check))
                }
            }
        },
        confirmButton = {
            RingTextButton(
                enabled = selectedBranch != currentBranch,
                onClick = { onConfirm(selectedBranch) },
            ) {
                Text(stringResource(R.string.install))
            }
        },
        dismissButton = {
            RingTextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL)
@Composable
private fun Preview_SteamChangeBranchDialog() {
    PluviaTheme {
        SteamChangeBranchDialog(
            availableBranches = listOf("beta", "experimental", "public"),
            currentBranch = "public",
            onCheckPassword = { emptyList() },
            onConfirm = {},
            onDismissRequest = {},
        )
    }
}
