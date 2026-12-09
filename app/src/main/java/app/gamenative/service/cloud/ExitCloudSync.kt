package app.gamenative.service.cloud

import android.content.Context
import app.gamenative.NetworkMonitor
import app.gamenative.data.GameSource
import app.gamenative.enums.PathType
import app.gamenative.service.SteamService
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.SteamUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

object ExitCloudSync {

    fun isReady(context: Context, appId: String): Boolean = isReady(
        source = ContainerUtils.extractGameSourceFromContainerId(appId),
        hasInternet = NetworkMonitor.hasInternet.value,
        steamLoggedIn = SteamService.isConnected && SteamService.isLoggedIn,
    )

    internal fun isReady(
        source: GameSource,
        hasInternet: Boolean,
        steamLoggedIn: Boolean,
    ): Boolean = hasInternet && when (source) {
        GameSource.STEAM -> steamLoggedIn
        else -> true
    }

    fun canWait(context: Context, appId: String): Boolean {
        val source = ContainerUtils.extractGameSourceFromContainerId(appId)
        return when (source) {
            GameSource.STEAM -> SteamUtils.hasStoredCredentials()
            else -> false
        }
    }

    suspend fun run(context: Context, appId: String) {
        val gameSource = ContainerUtils.extractGameSourceFromContainerId(appId)
        val gameId = ContainerUtils.extractGameIdFromContainerId(appId)

        if (gameSource == GameSource.STEAM) {
            try {
                val container = withContext(Dispatchers.IO) {
                    ContainerUtils.getContainer(context, appId)
                }
                SteamService.closeApp(context, gameId, isOffline = false) { prefix ->
                    PathType.from(prefix).toAbsPath(container, gameId, SteamService.userSteamId!!.accountID)
                }.await()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Timber.tag("Steam").e(t, "[Cloud Saves] Exception during close app sync for $gameId")
            }
        }
    }
}
