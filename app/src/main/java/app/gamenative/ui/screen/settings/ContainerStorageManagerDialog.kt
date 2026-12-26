package app.gamenative.ui.screen.settings

import app.gamenative.ui.component.dialog.dialogScrollKeys
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Storage
import app.gamenative.ui.component.dialog.FocusAlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.ui.component.RingFilledTonalButton
import app.gamenative.ui.component.RingIconButton
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.component.focusOnOpen
import app.gamenative.ui.component.focusRing
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.coil.CoilImage
import app.gamenative.data.GameSource
import app.gamenative.ui.screen.library.GameMigrationDialog
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.utils.ContainerStorageManager
import app.gamenative.utils.StorageUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@Stable
class ContainerStorageManagerUiState internal constructor(
    private val appContext: Context,
    private val scope: CoroutineScope,
) {
    var entries by mutableStateOf<List<ContainerStorageManager.Entry>>(emptyList())
        private set

    var volumeInfo by mutableStateOf<List<ContainerStorageManager.VolumeInfo>>(emptyList())
        private set

    var isLoadingExternalVolume by mutableStateOf(false)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var hasLoaded by mutableStateOf(false)
        private set

    var pendingRemoval by mutableStateOf<ContainerStorageManager.Entry?>(null)
        private set

    var pendingUninstall by mutableStateOf<ContainerStorageManager.Entry?>(null)
        private set

    /** Leftover containers waiting on the user's confirmation to remove them all. */
    var pendingLeftoverRemoval by mutableStateOf<List<ContainerStorageManager.Entry>>(emptyList())
        private set

    var isRemovingLeftovers by mutableStateOf(false)
        private set

    /** Computed off the main thread with [entries]: the check reads the download database. */
    var leftovers by mutableStateOf<List<ContainerStorageManager.Entry>>(emptyList())
        private set

    var movingEntryName by mutableStateOf<String?>(null)
        private set

    /** Everything in the app's own storage, measured on disk (null until measured). */
    var appFiles by mutableStateOf<app.gamenative.utils.AppFilesInventory.Report?>(null)
        private set

    var isMeasuringAppFiles by mutableStateOf(false)
        private set

    var confirmAppFilesCleanup by mutableStateOf(false)
        private set

    var isCleaningAppFiles by mutableStateOf(false)
        private set

    var confirmRemovedFeatureCleanup by mutableStateOf(false)
        private set

    fun requestRemovedFeatureCleanup() {
        if (!isCleaningAppFiles && (appFiles?.leftoverBytes ?: 0L) > 0L) confirmRemovedFeatureCleanup = true
    }

    fun dismissRemovedFeatureCleanup() {
        confirmRemovedFeatureCleanup = false
    }

    fun confirmRemovedFeatureCleanup() {
        confirmRemovedFeatureCleanup = false
        scope.launch {
            isCleaningAppFiles = true
            try {
                val freed = withContext(Dispatchers.IO) { app.gamenative.utils.AppFilesInventory.removeLeftovers(appContext) }
                SnackbarManager.show(
                    appContext.getString(R.string.app_files_cleaned, StorageUtils.formatBinarySize(freed)),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Removed-feature cleanup failed")
                SnackbarManager.show(e.message ?: appContext.getString(R.string.container_storage_unknown_error))
            } finally {
                isCleaningAppFiles = false
                refresh()
            }
        }
    }

    val logBytes: Long
        get() = appFiles?.items?.find { it.kind == app.gamenative.utils.AppFilesInventory.Kind.LOGS }?.bytes ?: 0L

    var confirmLogRemoval by mutableStateOf(false)
        private set

    fun requestLogRemoval() {
        if (!isCleaningAppFiles && logBytes > 0L) confirmLogRemoval = true
    }

    fun dismissLogRemoval() {
        confirmLogRemoval = false
    }

    fun confirmLogRemoval() {
        confirmLogRemoval = false
        scope.launch {
            isCleaningAppFiles = true
            try {
                val freed = withContext(Dispatchers.IO) { app.gamenative.utils.AppFilesInventory.deleteLogs(appContext) }
                SnackbarManager.show(appContext.getString(R.string.app_files_cleaned, StorageUtils.formatBinarySize(freed)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Deleting the logs failed")
                SnackbarManager.show(e.message ?: appContext.getString(R.string.container_storage_unknown_error))
            } finally {
                isCleaningAppFiles = false
                refresh()
            }
        }
    }

    /** A Proton build or game folder waiting for the user to confirm its removal (isProton tells which). */
    var pendingFolderRemoval by mutableStateOf<Pair<Boolean, app.gamenative.utils.AppFilesInventory.Folder>?>(null)
        private set

    /** Each installed game's install path and name, so the app files card can tell which folder is whose. */
    private fun installedGameMap(): Map<String, String> =
        entries.mapNotNull { e -> e.installPath?.let { it to e.displayName } }.toMap()

    fun requestFolderRemoval(isProton: Boolean, folder: app.gamenative.utils.AppFilesInventory.Folder) {
        if (!isCleaningAppFiles && !isMoving && folder.removable) pendingFolderRemoval = isProton to folder
    }

    fun dismissFolderRemoval() {
        pendingFolderRemoval = null
    }

    fun confirmFolderRemoval() {
        val (isProton, folder) = pendingFolderRemoval ?: return
        pendingFolderRemoval = null
        val installed = installedGameMap()
        scope.launch {
            isCleaningAppFiles = true
            try {
                val ok = withContext(Dispatchers.IO) {
                    if (isProton) {
                        app.gamenative.utils.AppFilesInventory.removeProtonBuild(appContext, folder.name)
                    } else {
                        app.gamenative.utils.AppFilesInventory.removeGameFolder(appContext, folder.name, installed)
                    }
                }
                SnackbarManager.show(
                    if (ok) {
                        appContext.getString(R.string.app_files_cleaned, StorageUtils.formatBinarySize(folder.bytes))
                    } else {
                        appContext.getString(R.string.app_files_folder_remove_failed, folder.name)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Removing %s failed", folder.path)
                SnackbarManager.show(e.message ?: appContext.getString(R.string.container_storage_unknown_error))
            } finally {
                isCleaningAppFiles = false
                refresh()
            }
        }
    }

    private fun measureAppFiles() {
        if (isMeasuringAppFiles) return
        scope.launch {
            isMeasuringAppFiles = true
            try {
                val installed = installedGameMap()
                appFiles = withContext(Dispatchers.IO) { app.gamenative.utils.AppFilesInventory.measure(appContext, installed) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to measure app files")
            } finally {
                isMeasuringAppFiles = false
            }
        }
    }

    fun requestAppFilesCleanup() {
        if (!isCleaningAppFiles && (appFiles?.cleanableBytes ?: 0L) > 0L) confirmAppFilesCleanup = true
    }

    fun dismissAppFilesCleanup() {
        confirmAppFilesCleanup = false
    }

    fun confirmAppFilesCleanup() {
        confirmAppFilesCleanup = false
        scope.launch {
            isCleaningAppFiles = true
            try {
                val freed = withContext(Dispatchers.IO) { app.gamenative.utils.AppFilesInventory.cleanUp(appContext) }
                SnackbarManager.show(
                    appContext.getString(R.string.app_files_cleaned, StorageUtils.formatBinarySize(freed)),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "App files cleanup failed")
                SnackbarManager.show(e.message ?: appContext.getString(R.string.container_storage_unknown_error))
            } finally {
                isCleaningAppFiles = false
                refresh()
            }
        }
    }

    var moveProgress by mutableFloatStateOf(0f)
        private set

    var moveCurrentFile by mutableStateOf("")
        private set

    var moveMovedFiles by mutableIntStateOf(0)
        private set

    var moveTotalFiles by mutableIntStateOf(0)
        private set

    val isMoving: Boolean
        get() = movingEntryName != null

    fun ensureLoaded() {
        if (!hasLoaded && !isLoading) {
            refresh()
        }
    }

    fun refresh() {
        if (isLoading) return

        scope.launch {
            isLoading = true

            val internal = ContainerStorageManager.getInternalVolumeInfo(appContext)
            volumeInfo = listOfNotNull(internal)

            val externalConfigured = ContainerStorageManager.isExternalStorageConfigured()
            isLoadingExternalVolume = externalConfigured
            val externalJob = launch {
                try {
                    val external = ContainerStorageManager.getExternalVolumeInfo(appContext)
                    if (external != null) {
                        volumeInfo = volumeInfo + external
                    }
                } finally {
                    isLoadingExternalVolume = false
                }
            }

            try {
                val loaded = ContainerStorageManager.loadEntries(appContext)
                leftovers = withContext(Dispatchers.IO) { loaded.filter(ContainerStorageManager::isLeftover) }
                entries = loaded
                hasLoaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                hasLoaded = false
                Timber.e(e, "Failed to load storage inventory")
                SnackbarManager.show(
                    e.message ?: appContext.getString(R.string.container_storage_unknown_error),
                )
            }

            externalJob.join()
            isLoading = false
            measureAppFiles()
        }
    }

    fun requestRemove(entry: ContainerStorageManager.Entry) {
        if (isMoving) return
        pendingRemoval = entry
    }

    fun dismissRemove() {
        pendingRemoval = null
    }

    fun confirmRemove() {
        val entry = pendingRemoval ?: return
        pendingRemoval = null
        val entryName = entry.displayName.ifBlank {
            appContext.getString(R.string.container_storage_unknown_container)
        }

        scope.launch {
            val removed = ContainerStorageManager.removeContainer(appContext, entry.containerId)
            if (removed) {
                SnackbarManager.show(
                    appContext.getString(R.string.container_storage_remove_success, entryName),
                )
                refresh()
            } else {
                SnackbarManager.show(appContext.getString(R.string.container_storage_remove_failed))
            }
        }
    }

    fun requestRemoveLeftovers() {
        if (isMoving || isRemovingLeftovers) return
        pendingLeftoverRemoval = leftovers
    }

    fun dismissRemoveLeftovers() {
        pendingLeftoverRemoval = emptyList()
    }

    fun confirmRemoveLeftovers() {
        val targets = pendingLeftoverRemoval
        pendingLeftoverRemoval = emptyList()
        if (targets.isEmpty()) return

        scope.launch {
            isRemovingLeftovers = true
            try {
                var removed = 0
                var freedBytes = 0L
                for (entry in targets) {
                    // Re-check: a download may have started since the list was shown.
                    if (!withContext(Dispatchers.IO) { ContainerStorageManager.isLeftover(entry) }) continue
                    if (ContainerStorageManager.removeContainer(appContext, entry.containerId)) {
                        removed++
                        freedBytes += entry.containerSizeBytes
                    }
                }
                val failed = targets.size - removed
                SnackbarManager.show(
                    if (failed == 0) {
                        appContext.getString(
                            R.string.container_storage_leftovers_removed,
                            removed,
                            StorageUtils.formatBinarySize(freedBytes),
                        )
                    } else {
                        appContext.getString(R.string.container_storage_leftovers_partial, removed, failed)
                    },
                )
            } finally {
                isRemovingLeftovers = false
                refresh()
            }
        }
    }

    fun requestUninstall(entry: ContainerStorageManager.Entry) {
        if (isMoving) return
        pendingUninstall = entry
    }

    fun dismissUninstall() {
        pendingUninstall = null
    }

    fun confirmUninstall() {
        val entry = pendingUninstall ?: return
        pendingUninstall = null
        val entryName = entry.displayName.ifBlank {
            appContext.getString(R.string.container_storage_unknown_container)
        }

        scope.launch {
            val result = ContainerStorageManager.uninstallGameAndContainer(appContext, entry)
            if (result.isSuccess) {
                SnackbarManager.show(
                    appContext.getString(R.string.container_storage_uninstall_success, entryName),
                )
                refresh()
            } else {
                SnackbarManager.show(
                    appContext.getString(
                        R.string.container_storage_uninstall_failed,
                        result.exceptionOrNull()?.message
                            ?: appContext.getString(R.string.container_storage_unknown_error),
                    ),
                )
            }
        }
    }

    fun startMove(
        entry: ContainerStorageManager.Entry,
        target: ContainerStorageManager.MoveTarget,
    ) {
        if (isMoving) return

        if (target == ContainerStorageManager.MoveTarget.EXTERNAL && !ContainerStorageManager.isExternalStorageConfigured()) {
            SnackbarManager.show(appContext.getString(R.string.container_storage_move_external_disabled))
            return
        }

        val entryName = entry.displayName.ifBlank {
            appContext.getString(R.string.container_storage_unknown_container)
        }

        movingEntryName = entryName
        moveProgress = 0f
        moveCurrentFile = entryName
        moveMovedFiles = 0
        moveTotalFiles = 1

        scope.launch {
            val result = try {
                ContainerStorageManager.moveGame(
                    context = appContext,
                    entry = entry,
                    target = target,
                    onProgressUpdate = { currentFile, fileProgress, movedFiles, totalFiles ->
                        moveCurrentFile = currentFile
                        moveProgress = fileProgress
                        moveMovedFiles = movedFiles
                        moveTotalFiles = totalFiles
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                movingEntryName = null
            }

            if (result.isSuccess) {
                SnackbarManager.show(
                    appContext.getString(
                        R.string.container_storage_move_success,
                        entryName,
                        appContext.getString(
                            if (target == ContainerStorageManager.MoveTarget.EXTERNAL) {
                                R.string.container_storage_location_external
                            } else {
                                R.string.container_storage_location_internal
                            },
                        ),
                    ),
                )
                refresh()
            } else {
                SnackbarManager.show(
                    appContext.getString(
                        R.string.container_storage_move_failed,
                        entryName,
                        result.exceptionOrNull()?.message
                            ?: appContext.getString(R.string.container_storage_unknown_error),
                    ),
                )
            }
        }
    }
}

@Composable
fun rememberContainerStorageManagerUiState(): ContainerStorageManagerUiState {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        ContainerStorageManagerUiState(
            appContext = context,
            scope = scope,
        )
    }
}

@Composable
fun ContainerStorageManagerTransientUi(
    state: ContainerStorageManagerUiState,
) {
    state.pendingRemoval?.let { entry ->
        val entryName = entry.displayName.ifBlank {
            stringResource(R.string.container_storage_unknown_container)
        }
        val removeScroll = rememberScrollState()
        FocusAlertDialog(
            onDismissRequest = state::dismissRemove,
            modifier = Modifier.dialogScrollKeys(removeScroll),
            title = { Text(stringResource(R.string.container_storage_remove_title)) },
            text = {
                Text(
                    text = stringResource(R.string.container_storage_remove_message, entryName),
                    modifier = Modifier.verticalScroll(removeScroll),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmRemove) {
                    Text(
                        text = stringResource(R.string.container_storage_remove_button),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissRemove) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    state.pendingFolderRemoval?.let { (isProton, folder) ->
        FocusAlertDialog(
            onDismissRequest = state::dismissFolderRemoval,
            title = { Text(stringResource(R.string.app_files_folder_remove_title, folder.name)) },
            text = {
                Text(
                    stringResource(
                        if (isProton) R.string.app_files_proton_remove_message else R.string.app_files_game_remove_message,
                        StorageUtils.formatBinarySize(folder.bytes),
                    ),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmFolderRemoval) {
                    Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissFolderRemoval) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (state.confirmRemovedFeatureCleanup) {
        FocusAlertDialog(
            onDismissRequest = state::dismissRemovedFeatureCleanup,
            title = { Text(stringResource(R.string.app_files_leftovers_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.app_files_leftovers_message,
                        StorageUtils.formatBinarySize(state.appFiles?.leftoverBytes ?: 0L),
                    ),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmRemovedFeatureCleanup) {
                    Text(stringResource(R.string.app_files_leftovers_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissRemovedFeatureCleanup) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (state.confirmLogRemoval) {
        FocusAlertDialog(
            onDismissRequest = state::dismissLogRemoval,
            title = { Text(stringResource(R.string.app_files_logs_title)) },
            text = { Text(stringResource(R.string.app_files_logs_message, StorageUtils.formatBinarySize(state.logBytes))) },
            confirmButton = {
                RingTextButton(onClick = state::confirmLogRemoval) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissLogRemoval) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (state.confirmAppFilesCleanup) {
        FocusAlertDialog(
            onDismissRequest = state::dismissAppFilesCleanup,
            title = { Text(stringResource(R.string.app_files_cleanup_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.app_files_cleanup_message,
                        StorageUtils.formatBinarySize(state.appFiles?.cleanableBytes ?: 0L),
                    ),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmAppFilesCleanup) {
                    Text(stringResource(R.string.app_files_cleanup_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissAppFilesCleanup) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (state.pendingLeftoverRemoval.isNotEmpty()) {
        val targets = state.pendingLeftoverRemoval
        FocusAlertDialog(
            onDismissRequest = state::dismissRemoveLeftovers,
            title = { Text(stringResource(R.string.container_storage_leftovers_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.container_storage_leftovers_message,
                        targets.size,
                        StorageUtils.formatBinarySize(targets.sumOf { it.containerSizeBytes }),
                        targets.joinToString(", ") { it.displayName.ifBlank { it.containerId } },
                    ),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmRemoveLeftovers) {
                    Text(
                        text = stringResource(R.string.container_storage_remove_button),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissRemoveLeftovers) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    state.pendingUninstall?.let { entry ->
        val entryName = entry.displayName.ifBlank {
            stringResource(R.string.container_storage_unknown_container)
        }
        FocusAlertDialog(
            onDismissRequest = state::dismissUninstall,
            title = {
                Text(
                    stringResource(
                        if (entry.hasContainer) {
                            R.string.container_storage_uninstall_title
                        } else {
                            R.string.container_storage_uninstall_game_only_title
                        },
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (entry.hasContainer) {
                            R.string.container_storage_uninstall_message
                        } else {
                            R.string.container_storage_uninstall_game_only_message
                        },
                        entryName,
                    ),
                )
            },
            confirmButton = {
                RingTextButton(onClick = state::confirmUninstall) {
                    Text(
                        text = stringResource(R.string.container_storage_uninstall_button),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                RingTextButton(onClick = state::dismissUninstall) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (state.isMoving) {
        GameMigrationDialog(
            progress = state.moveProgress,
            currentFile = state.moveCurrentFile,
            movedFiles = state.moveMovedFiles,
            totalFiles = state.moveTotalFiles,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContainerStorageManagerContent(
    state: ContainerStorageManagerUiState,
    modifier: Modifier = Modifier,
    onDismissRequest: (() -> Unit)? = null,
    onOpenGame: ((GameSource, String, String, String) -> Unit)? = null,
) {
    LaunchedEffect(state) {
        state.ensureLoaded()
    }

    Column(
        modifier = modifier.fillMaxSize(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.isLoading && !state.hasLoaded) {
                        stringResource(R.string.container_storage_loading)
                    } else {
                        stringResource(
                            R.string.container_storage_summary,
                            state.entries.size,
                            StorageUtils.formatBinarySize(inventorySummaryBytes(state.entries)),
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.volumeInfo.isNotEmpty() || state.isLoadingExternalVolume) {
                    Spacer(modifier = Modifier.height(2.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        state.volumeInfo.forEach { vol ->
                            Text(
                                text = stringResource(
                                    R.string.storage_free_of_total,
                                    vol.label,
                                    StorageUtils.formatBinarySize(vol.freeBytes, decimalPlaces = 1),
                                    StorageUtils.formatBinarySize(vol.totalBytes, decimalPlaces = 1),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        if (state.isLoadingExternalVolume) {
                            Text(
                                text = stringResource(
                                    R.string.storage_calculating,
                                    stringResource(R.string.storage_external),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }

            if (onDismissRequest != null) {
                RingIconButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.focusOnOpen(),
                    enabled = !state.isMoving,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }
        }

        val leftovers = state.leftovers
        if (leftovers.isNotEmpty() || state.isRemovingLeftovers) {
            Spacer(modifier = Modifier.height(10.dp))
            StorageActionButton(
                text = if (state.isRemovingLeftovers) {
                    stringResource(R.string.container_storage_leftovers_removing)
                } else {
                    stringResource(
                        R.string.container_storage_leftovers_button,
                        leftovers.size,
                        StorageUtils.formatBinarySize(leftovers.sumOf { it.containerSizeBytes }),
                    )
                },
                icon = Icons.Default.Delete,
                onClick = state::requestRemoveLeftovers,
                enabled = !state.isMoving && !state.isRemovingLeftovers && !state.isLoading,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
        Spacer(modifier = Modifier.height(16.dp))

        when {
            state.isLoading && state.entries.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = stringResource(R.string.container_storage_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            state.entries.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                            modifier = Modifier.size(64.dp),
                        )
                        Text(
                            text = stringResource(R.string.container_storage_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item(key = "app_files") {
                        AppFilesCard(state)
                    }
                    items(state.entries, key = { it.containerId }) { entry ->
                        StorageEntryCard(
                            entry = entry,
                            actionsEnabled = !state.isMoving,
                            onOpenGame = onOpenGame,
                            onMoveToExternal = {
                                state.startMove(entry, ContainerStorageManager.MoveTarget.EXTERNAL)
                            },
                            onMoveToInternal = {
                                state.startMove(entry, ContainerStorageManager.MoveTarget.INTERNAL)
                            },
                            onRemove = { state.requestRemove(entry) },
                            onUninstall = { state.requestUninstall(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ContainerStorageManagerDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    state: ContainerStorageManagerUiState = rememberContainerStorageManagerUiState(),
) {
    if (!visible) return

    ContainerStorageManagerTransientUi(state)

    Dialog(
        onDismissRequest = {
            if (!state.isMoving) {
                onDismissRequest()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .statusBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.96f)
                    .widthIn(max = 1100.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
            ) {
                ContainerStorageManagerContent(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PluviaTheme.colors.surfacePanel)
                        .padding(20.dp),
                    onDismissRequest = onDismissRequest,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageEntryCard(
    entry: ContainerStorageManager.Entry,
    actionsEnabled: Boolean,
    onOpenGame: ((GameSource, String, String, String) -> Unit)?,
    onMoveToExternal: () -> Unit,
    onMoveToInternal: () -> Unit,
    onRemove: () -> Unit,
    onUninstall: () -> Unit,
) {
    val context = LocalContext.current
    val displayName = entry.displayName.ifBlank {
        stringResource(R.string.container_storage_unknown_container)
    }
    val storageLocation = ContainerStorageManager.getStorageLocation(context, entry)
    val canMoveToExternal = ContainerStorageManager.canMoveToExternal(context, entry)
    val canMoveToInternal = ContainerStorageManager.canMoveToInternal(context, entry)
    val canOpenGame = onOpenGame != null && entry.gameSource != null && !entry.appId.isNullOrBlank()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StorageArtworkButton(
                    imageUrl = entry.iconUrl,
                    contentDescription = displayName,
                    enabled = canOpenGame,
                    onClick = {
                        val gameSource = entry.gameSource
                        val appId = entry.appId
                        if (gameSource != null && !appId.isNullOrBlank()) {
                            onOpenGame?.invoke(gameSource, appId, displayName, entry.iconUrl)
                        }
                    },
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = entry.containerId,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                entry.combinedSizeBytes?.let {
                    MetadataChip(
                        text = StorageUtils.formatBinarySize(it),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetadataChip(
                    text = gameSourceLabel(entry.gameSource),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                MetadataChip(
                    text = statusLabel(entry.status),
                    containerColor = statusContainerColor(entry.status),
                    contentColor = statusContentColor(entry.status),
                )
                if (storageLocation != ContainerStorageManager.StorageLocation.UNKNOWN) {
                    MetadataChip(
                        text = storageLocationLabel(storageLocation),
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = sizeBreakdown(entry),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val canRemoveContainer = entry.hasContainer
            if (canMoveToExternal || canMoveToInternal || entry.canUninstallGame || canRemoveContainer) {
                Spacer(modifier = Modifier.height(14.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canMoveToExternal) {
                        StorageActionButton(
                            text = stringResource(R.string.container_storage_move_to_external_button),
                            icon = Icons.Default.ArrowDownward,
                            onClick = onMoveToExternal,
                            enabled = actionsEnabled,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (canMoveToInternal) {
                        StorageActionButton(
                            text = stringResource(R.string.container_storage_move_to_internal_button),
                            icon = Icons.Default.ArrowUpward,
                            onClick = onMoveToInternal,
                            enabled = actionsEnabled,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (entry.canUninstallGame) {
                        StorageActionButton(
                            text = stringResource(R.string.container_storage_uninstall_button),
                            icon = Icons.Default.DeleteForever,
                            onClick = onUninstall,
                            enabled = actionsEnabled,
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (canRemoveContainer) {
                        StorageActionButton(
                            text = stringResource(R.string.container_storage_remove_button),
                            icon = Icons.Default.Delete,
                            onClick = onRemove,
                            enabled = actionsEnabled,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppFilesCard(state: ContainerStorageManagerUiState) {
    val report = state.appFiles
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            // The translucent colour isn't one of the theme's, so the text would otherwise be black.
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (report == null) {
                    stringResource(R.string.app_files_measuring)
                } else {
                    stringResource(R.string.app_files_title, StorageUtils.formatBinarySize(report.totalBytes))
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (report == null) {
                Text(
                    text = stringResource(R.string.app_files_measuring_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            report.items.forEach { item ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(appFilesKindLabel(item.kind)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = StorageUtils.formatBinarySize(item.bytes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (report.protonBuilds.isNotEmpty()) {
                FolderSection(
                    title = stringResource(R.string.app_files_proton_title),
                    folders = report.protonBuilds,
                    state = state,
                    isProton = true,
                    describe = { f ->
                        when {
                            f.usedBy.isNotEmpty() -> stringResource(R.string.app_files_proton_used_by, f.usedBy.joinToString(", "))
                            f.isDefault -> stringResource(R.string.app_files_proton_default)
                            f.movesOff.isNotEmpty() -> stringResource(R.string.app_files_proton_moves_off, f.movesOff.joinToString(", "))
                            else -> stringResource(R.string.app_files_proton_unused)
                        }
                    },
                )
            }
            if (report.gameFolders.isNotEmpty()) {
                FolderSection(
                    title = stringResource(R.string.app_files_games_title),
                    folders = report.gameFolders,
                    state = state,
                    isProton = false,
                    describe = { f ->
                        if (f.usedBy.isNotEmpty()) {
                            stringResource(R.string.app_files_game_owner, f.usedBy.joinToString(", "))
                        } else {
                            stringResource(R.string.app_files_game_unowned)
                        }
                    },
                )
            }
            if (report.leftoverBytes > 0L && !state.isCleaningAppFiles) {
                Spacer(modifier = Modifier.height(6.dp))
                StorageActionButton(
                    text = stringResource(R.string.app_files_leftovers_action, StorageUtils.formatBinarySize(report.leftoverBytes)),
                    icon = Icons.Default.DeleteForever,
                    onClick = state::requestRemovedFeatureCleanup,
                    enabled = !state.isMoving && !state.isLoading,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (state.logBytes >= MIN_LOG_BYTES && !state.isCleaningAppFiles) {
                Spacer(modifier = Modifier.height(6.dp))
                StorageActionButton(
                    text = stringResource(R.string.app_files_logs_action, StorageUtils.formatBinarySize(state.logBytes)),
                    icon = Icons.Default.Delete,
                    onClick = state::requestLogRemoval,
                    enabled = !state.isMoving && !state.isLoading,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (report.cleanableBytes > 0L || state.isCleaningAppFiles) {
                Spacer(modifier = Modifier.height(6.dp))
                StorageActionButton(
                    text = if (state.isCleaningAppFiles) {
                        stringResource(R.string.app_files_cleaning)
                    } else {
                        stringResource(R.string.app_files_cleanup_action, StorageUtils.formatBinarySize(report.cleanableBytes))
                    },
                    icon = Icons.Default.Delete,
                    onClick = state::requestAppFilesCleanup,
                    enabled = !state.isCleaningAppFiles && !state.isMoving && !state.isLoading,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

/** Folders alone take a few KB. */
private const val MIN_LOG_BYTES = 64 * 1024L

@Composable
private fun FolderSection(
    title: String,
    folders: List<app.gamenative.utils.AppFilesInventory.Folder>,
    state: ContainerStorageManagerUiState,
    isProton: Boolean,
    describe: @Composable (app.gamenative.utils.AppFilesInventory.Folder) -> String,
) {
    Spacer(modifier = Modifier.height(8.dp))
    Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    folders.forEach { f ->
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = f.name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = describe(f),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (f.removable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = StorageUtils.formatBinarySize(f.bytes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (f.removable) {
                RingIconButton(
                    onClick = { state.requestFolderRemoval(isProton, f) },
                    enabled = !state.isCleaningAppFiles && !state.isMoving && !state.isLoading,
                ) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.app_files_folder_remove_title, f.name))
                }
            }
        }
    }
}

private fun appFilesKindLabel(kind: app.gamenative.utils.AppFilesInventory.Kind): Int = when (kind) {
    app.gamenative.utils.AppFilesInventory.Kind.GAMES -> R.string.app_files_kind_games
    app.gamenative.utils.AppFilesInventory.Kind.CONTAINERS -> R.string.app_files_kind_containers
    app.gamenative.utils.AppFilesInventory.Kind.CONTAINER_FEX_CACHE -> R.string.app_files_kind_container_fex
    app.gamenative.utils.AppFilesInventory.Kind.CONTAINER_SHADER_CACHE -> R.string.app_files_kind_container_shader
    app.gamenative.utils.AppFilesInventory.Kind.SYSTEM_IMAGE -> R.string.app_files_kind_system_image
    app.gamenative.utils.AppFilesInventory.Kind.PROTON -> R.string.app_files_kind_proton
    app.gamenative.utils.AppFilesInventory.Kind.COMPONENTS -> R.string.app_files_kind_components
    app.gamenative.utils.AppFilesInventory.Kind.CONTENTS -> R.string.app_files_kind_contents
    app.gamenative.utils.AppFilesInventory.Kind.ARCHIVES -> R.string.app_files_kind_archives
    app.gamenative.utils.AppFilesInventory.Kind.DOWNLOAD_CACHE -> R.string.app_files_kind_download_cache
    app.gamenative.utils.AppFilesInventory.Kind.ANTICHEAT -> R.string.app_files_kind_anticheat
    app.gamenative.utils.AppFilesInventory.Kind.MODS -> R.string.app_files_kind_mods
    app.gamenative.utils.AppFilesInventory.Kind.STEAM_STAGING -> R.string.app_files_kind_steam_staging
    app.gamenative.utils.AppFilesInventory.Kind.REMOVED_FEATURES -> R.string.app_files_kind_removed_features
    app.gamenative.utils.AppFilesInventory.Kind.APP_CACHE -> R.string.app_files_kind_app_cache
    app.gamenative.utils.AppFilesInventory.Kind.LOGS -> R.string.app_files_kind_logs
    app.gamenative.utils.AppFilesInventory.Kind.OTHER -> R.string.app_files_kind_other
}

@Composable
private fun StorageArtworkButton(
    imageUrl: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val accentColor = PluviaTheme.colors.accentPurple

    Box(
        modifier = Modifier
            .size(52.dp)
            .background(
                color = if (isFocused) {
                    accentColor.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                },
                shape = RoundedCornerShape(10.dp),
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
            .selectable(
                selected = isFocused,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .focusRing(interactionSource, RoundedCornerShape(10.dp), width = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl.isNotBlank()) {
            CoilImage(
                imageModel = { imageUrl },
                imageOptions = ImageOptions(
                    contentScale = ContentScale.Crop,
                    contentDescription = contentDescription,
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Icon(
                imageVector = Icons.Default.Storage,
                contentDescription = contentDescription,
                tint = if (enabled && isFocused) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun StorageActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val accentColor = PluviaTheme.colors.accentPurple

    RingFilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        interactionSource = interactionSource,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (isFocused) accentColor.copy(alpha = 0.18f) else containerColor,
            contentColor = if (isFocused) accentColor else contentColor,
        ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(text = text)
    }
}

@Composable
private fun MetadataChip(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun inventorySummaryBytes(entries: List<ContainerStorageManager.Entry>): Long {
    val containerBytes = entries
        .filter { it.hasContainer }
        .sumOf { it.containerSizeBytes }
    val gameBytes = entries
        .mapNotNull { entry ->
            val installPath = entry.installPath ?: return@mapNotNull null
            val gameSize = entry.gameInstallSizeBytes ?: return@mapNotNull null
            installPath to gameSize
        }
        .distinctBy { it.first }
        .sumOf { it.second }
    return containerBytes + gameBytes
}

private fun sizeBreakdown(entry: ContainerStorageManager.Entry): String {
    val parts = mutableListOf<String>()

    entry.gameInstallSizeBytes?.let {
        parts += "Game ${StorageUtils.formatBinarySize(it)}"
    }

    if (entry.hasContainer) {
        parts += "Container ${StorageUtils.formatBinarySize(entry.containerSizeBytes)}"
    }

    if (entry.hasContainer && entry.gameInstallSizeBytes != null) {
        entry.combinedSizeBytes?.let {
            parts += "Total ${StorageUtils.formatBinarySize(it)}"
        }
    }

    return parts.joinToString(" • ")
}

@Composable
private fun gameSourceLabel(gameSource: GameSource?): String = when (gameSource) {
    GameSource.STEAM -> stringResource(R.string.library_source_steam)
    GameSource.CUSTOM_GAME -> stringResource(R.string.library_source_custom)
    GameSource.BATTLE_NET -> stringResource(R.string.library_source_battle_net)
    null -> stringResource(R.string.container_storage_source_unknown)
}

@Composable
private fun storageLocationLabel(location: ContainerStorageManager.StorageLocation): String = when (location) {
    ContainerStorageManager.StorageLocation.INTERNAL -> stringResource(R.string.container_storage_location_internal)
    ContainerStorageManager.StorageLocation.EXTERNAL -> stringResource(R.string.container_storage_location_external)
    ContainerStorageManager.StorageLocation.UNKNOWN -> stringResource(R.string.container_storage_location_unknown)
}

@Composable
private fun statusLabel(status: ContainerStorageManager.Status): String = when (status) {
    ContainerStorageManager.Status.READY -> stringResource(R.string.container_storage_status_ready)
    ContainerStorageManager.Status.NO_CONTAINER -> stringResource(R.string.container_storage_status_no_container)
    ContainerStorageManager.Status.GAME_FILES_MISSING -> stringResource(R.string.container_storage_status_game_files_missing)
    ContainerStorageManager.Status.ORPHANED -> stringResource(R.string.container_storage_status_orphaned)
    ContainerStorageManager.Status.UNREADABLE -> stringResource(R.string.container_storage_status_unreadable)
}

@Composable
private fun statusContainerColor(status: ContainerStorageManager.Status) = when (status) {
    ContainerStorageManager.Status.READY -> MaterialTheme.colorScheme.secondaryContainer
    ContainerStorageManager.Status.NO_CONTAINER -> MaterialTheme.colorScheme.primaryContainer
    ContainerStorageManager.Status.GAME_FILES_MISSING -> MaterialTheme.colorScheme.tertiaryContainer
    ContainerStorageManager.Status.ORPHANED -> MaterialTheme.colorScheme.errorContainer
    ContainerStorageManager.Status.UNREADABLE -> MaterialTheme.colorScheme.surfaceContainerHighest
}

@Composable
private fun statusContentColor(status: ContainerStorageManager.Status) = when (status) {
    ContainerStorageManager.Status.READY -> MaterialTheme.colorScheme.onSecondaryContainer
    ContainerStorageManager.Status.NO_CONTAINER -> MaterialTheme.colorScheme.onPrimaryContainer
    ContainerStorageManager.Status.GAME_FILES_MISSING -> MaterialTheme.colorScheme.onTertiaryContainer
    ContainerStorageManager.Status.ORPHANED -> MaterialTheme.colorScheme.onErrorContainer
    ContainerStorageManager.Status.UNREADABLE -> MaterialTheme.colorScheme.onSurface
}
