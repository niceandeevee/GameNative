package app.gamenative.ui.component.dialog

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.BuildConfig
import app.gamenative.R
import app.gamenative.data.DepotInfo
import app.gamenative.data.ManifestInfo
import app.gamenative.service.SteamService
import app.gamenative.utils.DepotManifestFiles
import app.gamenative.service.SteamService.Companion.INVALID_APP_ID
import app.gamenative.ui.component.BaselineListItem
import app.gamenative.ui.component.LoadingScreen
import app.gamenative.ui.component.topbar.BackButton
import app.gamenative.ui.data.GameDisplayInfo
import app.gamenative.ui.internal.fakeAppInfo
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.utils.SteamUtils
import app.gamenative.utils.StorageUtils
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.coil.CoilImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.collections.orEmpty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstallSizeInfo(
    val downloadSize: String,
    val installSize: String,
    val availableSpace: String,
    val installBytes: Long,
    val availableBytes: Long,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameManagerDialog(
    visible: Boolean,
    onGetDisplayInfo: @Composable (Context) -> GameDisplayInfo,
    branch: String? = null,
    onInstall: (List<Int>) -> Unit,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    val downloadableDepots = remember { mutableStateMapOf<Int, DepotInfo>() }
    val allDownloadableApps = remember { mutableStateListOf<Pair<Int, DepotInfo>>() }
    val selectedAppIds = remember { mutableStateMapOf<Int, Boolean>() }
    val enabledAppIds = remember { mutableStateMapOf<Int, Boolean>() }
    // Owned DLC with no download of its own: the content ships in the base game.
    val includedDlcApps = remember { mutableStateListOf<Pair<Int, String>>() }
    // DLC app names, loaded off the main thread with the depots (was a blocking DB read per row per recomposition).
    val dlcAppNames = remember { mutableStateMapOf<Int, String>() }

    val displayInfo = onGetDisplayInfo(context)
    val gameId = displayInfo.gameId

    val isBaseGameInstalled = remember(gameId) {
        SteamService.isAppInstalled(gameId)
    }
    val installedApp = remember(gameId, isBaseGameInstalled) {
        if (isBaseGameInstalled) SteamService.getInstalledApp(gameId) else null
    }
    val installedDlcIds = installedApp?.dlcDepots.orEmpty()

    val indirectDlcAppIds = remember(gameId) {
        SteamService.getDownloadableDlcAppsOf(gameId).orEmpty().map { it.id }
    }

    LaunchedEffect(visible) {
        // Keep the scroll off the critical path: with a controller D-pad the focus
        // system scrolls the dialog as it opens, cancelling this animation and killing the
        // depot load below, which left the dialog at 0 B with Install disabled.
        launch { scrollState.scrollTo(0) }

        downloadableDepots.clear()
        allDownloadableApps.clear()
        includedDlcApps.clear()
        dlcAppNames.clear()

        // Get Downloadable Depots
        val allPossibleDownloadableDepots = withContext(Dispatchers.IO) { SteamService.getDownloadableDepots(gameId) }
        downloadableDepots.putAll(allPossibleDownloadableDepots)

        // Get Optional DLC IDs
        val optionalDlcIds = allPossibleDownloadableDepots
            .filter { it.value.optionalDlcId == it.value.dlcAppId }
            .map { it.value.dlcAppId }

        // Depots this game's folder records as installed. A DLC's own app dir can resolve to the same
        // shared folder (Black Ops II's three apps share one), so its download marker says nothing about
        // whether THIS game's depots for it are installed: judge a DLC by its depots instead.
        val recordedDepots = withContext(Dispatchers.IO) {
            runCatching { DepotManifestFiles.installedManifests(SteamService.getAppDirPath(gameId)).keys }
                .getOrDefault(emptySet())
        }
        fun dlcInstalled(dlcAppId: Int): Boolean {
            if (recordedDepots.isEmpty()) {
                // Installs from before the per-depot record: fall back to the old markers.
                return SteamService.isAppInstalled(dlcAppId) || installedDlcIds.contains(dlcAppId)
            }
            val dlcDepotIds = allPossibleDownloadableDepots.values.filter { it.dlcAppId == dlcAppId }.map { it.depotId }
            return dlcDepotIds.isNotEmpty() && recordedDepots.containsAll(dlcDepotIds)
        }

        val dlcDepots = allPossibleDownloadableDepots
            .toSortedMap()
            .filter { (_, depot) ->
                return@filter depot.dlcAppId != INVALID_APP_ID // Skip Main App
            }.values
                .groupBy { it.dlcAppId }
                .mapValues { it.value.first() }
                .toMap()

        // Install markers and names come from disk/DB: read them on IO before the rows are shown.
        val (dlcInstalledById, dlcNamesById) = withContext(Dispatchers.IO) {
            val ids = dlcDepots.values.map { it.dlcAppId }
            ids.associateWith { dlcInstalled(it) } to
                ids.mapNotNull { id -> SteamService.getAppInfoOfSuspend(id)?.let { id to it.name } }.toMap()
        }
        dlcAppNames.putAll(dlcNamesById)

        // Add DLCs
        dlcDepots
            .forEach { (_, depotInfo) ->
                allDownloadableApps.add(Pair(depotInfo.dlcAppId, depotInfo))
                val installed = dlcInstalledById[depotInfo.dlcAppId] == true
                selectedAppIds[depotInfo.dlcAppId] =
                        installed ||
                        ( !indirectDlcAppIds.contains(depotInfo.dlcAppId) && !optionalDlcIds.contains(depotInfo.dlcAppId) ) // Not in indirect DLC and not in optional DLC ids

                enabledAppIds[depotInfo.dlcAppId] = !installed
            }

        allDownloadableApps.sortBy { it.first }

        // Add Base Game
        val baseDepot = downloadableDepots.values.firstOrNull { it.dlcAppId == INVALID_APP_ID }
        if (baseDepot != null) {
            allDownloadableApps.add(0, Pair(gameId, baseDepot))
            selectedAppIds[gameId] = true
            enabledAppIds[gameId] = false
        }

        val included = withContext(Dispatchers.IO) {
            val dlcIdsWithContent = SteamService.getAppDlc(gameId).values
                .filter { it.manifests.isNotEmpty() || it.encryptedManifests.isNotEmpty() }
                .map { it.dlcAppId }
                .toSet()
            SteamService.getHiddenDlcAppsOf(gameId).orEmpty()
                .filter { it.id != gameId && it.id !in dlcIdsWithContent }
                .map { Pair(it.id, it.name.ifBlank { "DLC ${it.id}" }) }
        }
        val listedAppIds = allDownloadableApps.map { it.first }.toSet()
        includedDlcApps.addAll(included.filter { it.first !in listedAppIds }.sortedBy { it.first })
    }

    fun getDepotAppName(depotInfo: DepotInfo): String {
        if (depotInfo.dlcAppId == INVALID_APP_ID) {
            return displayInfo.name
        }

        dlcAppNames[depotInfo.dlcAppId]?.let { return it }

        return "DLC ${depotInfo.dlcAppId}"
    }

    val selectedBranch = branch ?: installedApp?.branch ?: "public"

    fun manifestFor(depot: DepotInfo): ManifestInfo? =
        depot.manifests[selectedBranch]
            ?: depot.encryptedManifests[selectedBranch]
            ?: depot.manifests["public"]

    fun getSizeInfo(dlcAppId: Int): Pair<String, String> {
        if (dlcAppId == INVALID_APP_ID || dlcAppId == gameId) {
            val depotsForBaseGame = downloadableDepots.filter { (_, depot) ->
                depot.dlcAppId == INVALID_APP_ID
            }

            val installBytes = depotsForBaseGame.values.sumOf {
                manifestFor(it)?.size ?: 0
            }
            val downloadBytes = depotsForBaseGame.values.sumOf {
                SteamUtils.getDownloadBytes(manifestFor(it))
            }

            return Pair(
                StorageUtils.formatBinarySize(downloadBytes),
                StorageUtils.formatBinarySize(installBytes)
            )
        }

        val depotsForDlc = downloadableDepots.filter { (_, depot) ->
            depot.dlcAppId == dlcAppId
        }

        val installBytes = depotsForDlc.values.sumOf {
            manifestFor(it)?.size ?: 0
        }
        val downloadBytes = depotsForDlc.values.sumOf {
            SteamUtils.getDownloadBytes(manifestFor(it))
        }

        return Pair(
            StorageUtils.formatBinarySize(downloadBytes),
            StorageUtils.formatBinarySize(installBytes)
        )
    }

    fun getInstallSizeInfo(): InstallSizeInfo {
        val availableBytes = StorageUtils.getAvailableSpaceForUncreatedPath(SteamService.getAppDirPath(gameId))

        val baseGameInstallBytes = if (!isBaseGameInstalled) {
            downloadableDepots
                .filter { (_, depot) ->
                    depot.dlcAppId == INVALID_APP_ID
                }.values.sumOf { manifestFor(it)?.size ?: 0 }
        } else {
            0L
        }

        val baseGameDownloadBytes = if (!isBaseGameInstalled) {
            downloadableDepots
                .filter { (_, depot) ->
                    depot.dlcAppId == INVALID_APP_ID
                }.values.sumOf {
                    SteamUtils.getDownloadBytes(manifestFor(it))
                }
        } else {
            0L
        }

        val selectedInstallBytes = downloadableDepots
            .filter { (_, depot) ->
                selectedAppIds[depot.dlcAppId] == true && enabledAppIds[depot.dlcAppId] == true
            }
            .values.sumOf { manifestFor(it)?.size ?: 0 }

        val selectedDownloadBytes = downloadableDepots
            .filter { (_, depot) ->
                selectedAppIds[depot.dlcAppId] == true && enabledAppIds[depot.dlcAppId] == true
            }
            .values.sumOf {
                SteamUtils.getDownloadBytes(manifestFor(it))
            }

        return InstallSizeInfo(
            downloadSize = StorageUtils.formatBinarySize(baseGameDownloadBytes + selectedDownloadBytes),
            installSize = StorageUtils.formatBinarySize(baseGameInstallBytes + selectedInstallBytes),
            availableSpace = StorageUtils.formatBinarySize(availableBytes),
            installBytes = baseGameInstallBytes + selectedInstallBytes,
            availableBytes = availableBytes
        )
    }

    val selectableAppIds by remember(enabledAppIds.toMap()) {
        derivedStateOf {
            enabledAppIds.filter { it.value }.keys.toList()
        }
    }

    val allSelectableSelected by remember(selectedAppIds.toMap(), selectableAppIds) {
        derivedStateOf {
            selectableAppIds.isNotEmpty() && selectableAppIds.all { selectedAppIds[it] == true }
        }
    }

    val installSizeInfo by remember(downloadableDepots.keys.toSet(), selectedAppIds.toMap(), enabledAppIds.toMap()) {
        derivedStateOf { getInstallSizeInfo() }
    }

    fun installSizeDisplay() : String {
        return context.getString(
            R.string.steam_install_space,
            installSizeInfo.downloadSize,
            installSizeInfo.installSize,
            installSizeInfo.availableSpace
        )
    }

    fun installButtonEnabled() : Boolean {
        if (installSizeInfo.availableBytes < installSizeInfo.installBytes) {
            return false
        }

        if (isBaseGameInstalled) {
            // Something not yet installed is selected: installed DLC rows are disabled.
            return selectedAppIds.any { (id, selected) -> selected && id != gameId && enabledAppIds[id] == true }
        }

        return selectedAppIds.filter { it.value }.isNotEmpty()
    }

    when {
        visible -> {
            Dialog(
                onDismissRequest = onDismissRequest,
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnClickOutside = false,
                ),
                content = {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .verticalScroll(scrollState),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        // Hero Section with Game Image Background
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(250.dp)
                        ) {
                            // Hero background image
                            if (displayInfo.heroImageUrl != null) {
                                CoilImage(
                                    modifier = Modifier.fillMaxSize(),
                                    imageModel = { displayInfo.heroImageUrl },
                                    imageOptions = ImageOptions(contentScale = ContentScale.Crop),
                                    loading = { LoadingScreen() },
                                    failure = {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            // Gradient background as fallback
                                            Surface(
                                                modifier = Modifier.fillMaxSize(),
                                                color = MaterialTheme.colorScheme.primary
                                            ) { }
                                        }
                                    },
                                )
                            } else {
                                // Fallback gradient background when no hero image
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.primary
                                ) { }
                            }

                            // Gradient overlay
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.8f)
                                            )
                                        )
                                    )
                            )

                            // Back button (top left)
                            Box(
                                modifier = Modifier
                                    .padding(20.dp)
                                    .background(
                                        color = Color.Black.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                            ) {
                                BackButton(onClick = onDismissRequest)
                            }

                            // Game title and subtitle
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(20.dp)
                            ) {
                                Text(
                                    text = displayInfo.name,
                                    style = MaterialTheme.typography.headlineLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        shadow = Shadow(
                                            color = Color.Black.copy(alpha = 0.5f),
                                            offset = Offset(0f, 2f),
                                            blurRadius = 10f
                                        )
                                    ),
                                    color = Color.White
                                )

                                Text(
                                    text = "${displayInfo.developer} • ${
                                        remember(displayInfo.releaseDate) {
                                            if (displayInfo.releaseDate > 0) {
                                                SimpleDateFormat("yyyy", Locale.getDefault()).format(Date(displayInfo.releaseDate * 1000))
                                            } else {
                                                ""
                                            }
                                        }
                                    }",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.9f)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (branch != null && branch != "public") {
                                Text(
                                    text = "Installing the \"$branch\" branch",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }

                            // Select All toggle
                            if (selectableAppIds.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Button(
                                        onClick = {
                                            val newState = !allSelectableSelected
                                            selectableAppIds.forEach { appId ->
                                                selectedAppIds[appId] = newState
                                            }
                                        }
                                    ) {
                                        Text(
                                            text = if (allSelectableSelected) "Deselect all" else "Select all"
                                        )
                                    }
                                }
                            }

                            allDownloadableApps.forEach { (dlcAppId, depotInfo) ->
                                val checked = selectedAppIds[dlcAppId] ?: false
                                val enabled = enabledAppIds[dlcAppId] ?: false

                                BaselineListItem(
                                    headlineContent = {
                                        Column {
                                            Text(
                                                text = getDepotAppName(depotInfo)
                                            )
                                            // Add size display
                                            val (downloadSize, installSize) = getSizeInfo(dlcAppId)
                                            Text(
                                                text = "$downloadSize download • $installSize install",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                            )
                                        }
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = checked,
                                            enabled = enabled,
                                            onCheckedChange = { isChecked ->
                                                // Update the local (unsaved) state only
                                                selectedAppIds[dlcAppId] = isChecked
                                            }
                                        )
                                    },
                                    modifier = Modifier.clickable(enabled = enabled) {
                                        // Toggle checkbox when ListItem is clicked
                                        selectedAppIds[dlcAppId] = !checked
                                    }
                                )

                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                )
                            }

                            includedDlcApps.forEach { (_, name) ->
                                BaselineListItem(
                                    headlineContent = {
                                        Column {
                                            Text(text = name)
                                            Text(
                                                text = stringResource(R.string.steam_dlc_included_with_game),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                            )
                                        }
                                    },
                                    trailingContent = {
                                        Checkbox(
                                            checked = true,
                                            enabled = false,
                                            onCheckedChange = null,
                                        )
                                    },
                                )

                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, start = 8.dp, bottom = 8.dp, end = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    modifier = Modifier.weight(0.5f),
                                    text = installSizeDisplay()
                                )

                                Button(
                                    enabled = installButtonEnabled(),
                                    onClick = {
                                        onInstall(selectedAppIds
                                            .filter { selectedId -> selectedId.key in enabledAppIds.filter { enabledId -> enabledId.value } }
                                            .filter { selectedId -> selectedId.value }.keys.toList())
                                    }
                                ) {
                                    Text(stringResource(R.string.install))
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

@Preview(uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL)
@Composable
fun Preview_GameManagerDialog() {
    val fakeApp = fakeAppInfo(1)
    val displayInfo = GameDisplayInfo(
        name = fakeApp.name,
        developer = fakeApp.developer,
        releaseDate = fakeApp.releaseDate,
        heroImageUrl = fakeApp.getHeroUrl(),
        iconUrl = fakeApp.iconUrl,
        gameId = fakeApp.id,
        appId = "STEAM_${fakeApp.id}",
        installLocation = null,
        sizeOnDisk = null,
        sizeFromStore = null,
        lastPlayedText = null,
        playtimeText = null,
    )

    PluviaTheme {
        GameManagerDialog(
            visible = true,
            onGetDisplayInfo = {
                return@GameManagerDialog displayInfo
            },
            onInstall = {},
            onDismissRequest = {}
        )
    }
}
