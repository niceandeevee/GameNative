package app.gamenative.ui.screen.library.appscreen

import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.gamenative.PluviaApp
import app.gamenative.R
import app.gamenative.battlenet.BattleNetGame
import app.gamenative.battlenet.BattleNetHost
import app.gamenative.battlenet.BattleNetLaunch
import app.gamenative.battlenet.BattleNetLibrary
import app.gamenative.data.LibraryItem
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.component.dialog.FocusAlertDialog
import app.gamenative.ui.data.AppMenuOption
import app.gamenative.ui.data.GameDisplayInfo
import app.gamenative.ui.enums.AppOptionMenuType
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.StorageUtils
import com.winlator.container.ContainerData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Page of a Battle.net game. The launcher installs, updates and removes it; this starts it there. */
class BattleNetAppScreen : BaseAppScreen() {
    /** A question shown before the launcher opens; [mode] is what follows. */
    private data class Question(val title: Int, val message: Int, val confirm: Int, val mode: BattleNetLaunch.Mode)

    private val questions = mutableStateMapOf<String, Question>()

    private var play: (Boolean) -> Unit = {}

    private fun game(context: Context, libraryItem: LibraryItem): BattleNetGame? =
        BattleNetLibrary.game(context, libraryItem.appId)

    private fun start(libraryItem: LibraryItem, mode: BattleNetLaunch.Mode) {
        BattleNetLaunch.request(libraryItem.appId, mode)
        play(false)
    }

    /** Game settings are those of the container all Battle.net games share. */
    override fun containerAppId(context: Context, libraryItem: LibraryItem): String =
        BattleNetHost.find(context)?.id ?: throw ContainerUtils.ContainerCreationException("Battle.net is not installed")

    @Composable
    override fun getGameDisplayInfo(context: Context, libraryItem: LibraryItem): GameDisplayInfo {
        val game by produceState<BattleNetGame?>(null, libraryItem.appId) {
            value = withContext(Dispatchers.IO) { game(context, libraryItem) }
        }
        var size by remember(libraryItem.appId) { mutableStateOf<String?>(null) }
        LaunchedEffect(game?.installDir) {
            val dir = game?.installDir ?: return@LaunchedEffect
            size = withContext(Dispatchers.IO) { runCatching { StorageUtils.formatBinarySize(StorageUtils.getFolderSize(dir.path)) }.getOrNull() }
        }
        return GameDisplayInfo(
            name = libraryItem.name,
            developer = game?.product?.publisher?.ifBlank { null } ?: stringResource(R.string.library_source_battle_net),
            releaseDate = 0L,
            heroImageUrl = libraryItem.heroImageUrl.ifEmpty { null },
            iconUrl = libraryItem.iconHash.ifEmpty { null },
            gameId = libraryItem.gameId,
            appId = libraryItem.appId,
            installLocation = game?.installPath?.ifBlank { null }?.replace('/', '\\'),
            sizeOnDisk = size,
            capsuleUrl = libraryItem.capsuleImageUrl.ifEmpty { null },
            headerUrl = libraryItem.headerImageUrl.ifEmpty { null },
        )
    }

    override fun initialInstallFlags(context: Context, libraryItem: LibraryItem): InstallFlags = InstallFlags(
        isInstalled = libraryItem.isInstalled,
        isValidToDownload = !libraryItem.isInstalled,
        isDownloading = false,
        downloadProgress = 0f,
        hasPartialDownload = false,
        hasLeftoverInstall = false,
    )

    override suspend fun loadInstallFlags(context: Context, libraryItem: LibraryItem): InstallFlags = withContext(Dispatchers.IO) {
        val installed = isInstalled(context, libraryItem)
        initialInstallFlags(context, libraryItem).copy(isInstalled = installed, isValidToDownload = !installed)
    }

    override fun isInstalled(context: Context, libraryItem: LibraryItem): Boolean = game(context, libraryItem)?.isInstalled == true

    override fun isValidToDownload(context: Context, libraryItem: LibraryItem): Boolean = !isInstalled(context, libraryItem)

    override fun isDownloading(context: Context, libraryItem: LibraryItem): Boolean = false

    override fun getDownloadProgress(context: Context, libraryItem: LibraryItem): Float = 0f

    override fun onDownloadInstallClick(context: Context, libraryItem: LibraryItem, onClickPlay: (Boolean) -> Unit) {
        play = onClickPlay
        if (app.gamenative.battlenet.BattleNetCatalog.find(libraryItem.gameId)?.blocksWine == true) {
            questions[libraryItem.appId] = Question(
                R.string.battle_net_anticheat_title,
                R.string.battle_net_anticheat_message,
                R.string.continue_action,
                BattleNetLaunch.Mode.PLAY,
            )
        } else {
            start(libraryItem, BattleNetLaunch.Mode.PLAY)
        }
    }

    override fun onPauseResumeClick(context: Context, libraryItem: LibraryItem) = Unit

    override fun onDeleteDownloadClick(context: Context, libraryItem: LibraryItem) {
        questions[libraryItem.appId] = Question(
            R.string.battle_net_uninstall_title,
            R.string.battle_net_uninstall_message,
            R.string.option_open_in_battle_net,
            BattleNetLaunch.Mode.GAME_PAGE,
        )
    }

    override fun onUpdateClick(context: Context, libraryItem: LibraryItem) = Unit

    override fun getExportFileExtension(): String = ".battlenet"

    override fun getInstallPath(context: Context, libraryItem: LibraryItem): String? = game(context, libraryItem)?.installDir?.path

    @Composable
    override fun getResetContainerOption(context: Context, libraryItem: LibraryItem): AppMenuOption? = null

    /** Only what makes sense for a game in a shared container: resetting or exporting it would hit every game in it. */
    @Composable
    override fun getOptionsMenu(
        context: Context,
        libraryItem: LibraryItem,
        onEditContainer: () -> Unit,
        onBack: () -> Unit,
        onClickPlay: (Boolean) -> Unit,
        onTestGraphics: () -> Unit,
        onPlayWithDiagnostics: () -> Unit,
        exportFrontendLauncher: ActivityResultLauncher<String>,
        onOpenStorePage: (() -> Unit)?,
        isInstalled: Boolean,
    ): List<AppMenuOption> {
        play = onClickPlay
        val setup by produceState(false to false, libraryItem.appId, isInstalled) {
            value = withContext(Dispatchers.IO) {
                (BattleNetHost.find(context) != null) to (game(context, libraryItem)?.let(BattleNetLaunch::directExe) != null)
            }
        }
        val (hasLauncher, canStartDirectly) = setup
        return buildList {
            if (hasLauncher) {
                if (canStartDirectly) {
                    add(
                        AppMenuOption(AppOptionMenuType.PlayWithoutLauncher, onClick = {
                            questions[libraryItem.appId] = Question(
                                R.string.option_play_without_launcher,
                                R.string.battle_net_direct_message,
                                R.string.run_app,
                                BattleNetLaunch.Mode.DIRECT,
                            )
                        }),
                    )
                }
                add(AppMenuOption(AppOptionMenuType.OpenInBattleNet, onClick = { start(libraryItem, BattleNetLaunch.Mode.GAME_PAGE) }))
                add(getEditContainerOption(context, libraryItem, onEditContainer))
            }
            if (isInstalled) {
                getCreateShortcutOption(context, libraryItem)?.let(::add)
                getCopyLaunchLinkOption(context, libraryItem)?.let(::add)
            }
            add(getFavoriteOption(libraryItem))
        }
    }

    override fun loadContainerData(context: Context, libraryItem: LibraryItem): ContainerData =
        ContainerUtils.toContainerData(checkNotNull(BattleNetHost.find(context)) { "Battle.net is not installed" })

    override fun saveContainerConfig(context: Context, libraryItem: LibraryItem, config: ContainerData) {
        BattleNetHost.find(context)?.let { ContainerUtils.applyToContainer(context, it.id, config) }
    }

    override fun supportsContainerConfig(): Boolean = true

    override fun observeGameState(
        context: Context,
        libraryItem: LibraryItem,
        onStateChanged: () -> Unit,
        onProgressChanged: (Float) -> Unit,
        onHasPartialDownloadChanged: ((Boolean) -> Unit)?,
    ): (() -> Unit)? {
        val listener: (AndroidEvent.LibraryInstallStatusChanged) -> Unit = { event ->
            if (event.source == app.gamenative.data.GameSource.BATTLE_NET) onStateChanged()
        }
        PluviaApp.events.on<AndroidEvent.LibraryInstallStatusChanged, Unit>(listener)
        return { PluviaApp.events.off<AndroidEvent.LibraryInstallStatusChanged, Unit>(listener) }
    }

    @Composable
    override fun AdditionalDialogs(
        libraryItem: LibraryItem,
        onDismiss: () -> Unit,
        onEditContainer: () -> Unit,
        onBack: () -> Unit,
    ) {
        val question = questions[libraryItem.appId] ?: return
        FocusAlertDialog(
            onDismissRequest = { questions.remove(libraryItem.appId) },
            title = { Text(stringResource(question.title)) },
            text = { Text(stringResource(question.message, libraryItem.name)) },
            confirmButton = {
                RingTextButton(onClick = {
                    questions.remove(libraryItem.appId)
                    start(libraryItem, question.mode)
                }) { Text(stringResource(question.confirm)) }
            },
            dismissButton = {
                RingTextButton(onClick = { questions.remove(libraryItem.appId) }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
