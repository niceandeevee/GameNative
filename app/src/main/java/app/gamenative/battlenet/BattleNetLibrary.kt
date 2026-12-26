package app.gamenative.battlenet

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.data.LibraryItem
import com.winlator.container.Container
import java.io.File

data class BattleNetGame(
    val product: BattleNetProduct,
    /** Windows path of the install folder; empty when it isn't installed. */
    val installPath: String = "",
    val installDir: File? = null,
    val version: String = "",
) {
    val isInstalled: Boolean get() = installDir != null
}

/** Battle.net games for the library: what the launcher has installed, plus what the signed-in account owns. */
object BattleNetLibrary {
    private const val PREFIX = "BATTLE_NET_"

    /** Opens the launcher itself (and sets it up the first time). */
    val launcherAppId = "$PREFIX${BattleNetCatalog.LAUNCHER_ID}"

    fun isBattleNet(appId: String): Boolean = appId.startsWith(PREFIX)

    fun appId(product: BattleNetProduct): String = "$PREFIX${product.id}"

    fun games(context: Context, host: Container? = BattleNetHost.find(context)): List<BattleNetGame> {
        val entries = host?.let { BattleNetProductDb.read(File(BattleNetHost.winePrefix(it), BattleNetProductDb.PATH)) }.orEmpty()
        return merge(entries, BattleNetAccount.ownedGames(context)) { path -> host?.let { BattleNetHost.toFile(it, path) } }
    }

    fun game(context: Context, appId: String): BattleNetGame? {
        val id = appId.removePrefix(PREFIX).toIntOrNull() ?: return null
        return games(context).firstOrNull { it.product.id == id } ?: BattleNetCatalog.find(id)?.let { BattleNetGame(it) }
    }

    internal fun merge(
        entries: List<BattleNetProductDb.Entry>,
        owned: List<BattleNetAccount.OwnedGame>,
        locate: (String) -> File?,
    ): List<BattleNetGame> {
        val games = LinkedHashMap<Int, BattleNetGame>()
        for (entry in entries) {
            // a game being downloaded is neither yet
            if (!entry.installed && !entry.playable) continue
            val dir = locate(entry.installPath)?.takeIf { it.isDirectory } ?: continue
            val product = BattleNetCatalog.find(entry.productCode, entry.uid)
                ?: BattleNetCatalog.unknown(
                    entry.productCode.uppercase(),
                    entry.installPath.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\'),
                )
            games[product.id] = BattleNetGame(product, entry.installPath, dir, entry.version)
        }
        for (game in owned) {
            val code = BattleNetCatalog.codeOf(game.titleId) ?: continue
            val product = BattleNetCatalog.find(BattleNetCatalog.idOf(code)) ?: BattleNetCatalog.unknown(code, game.name)
            if (product.id !in games) games[product.id] = BattleNetGame(product)
        }
        return games.values.toList()
    }

    fun toLibraryItem(game: BattleNetGame): LibraryItem = LibraryItem(
        appId = appId(game.product),
        name = game.product.name,
        iconHash = game.product.iconUrl.ifEmpty { game.product.coverUrl },
        capsuleImageUrl = game.product.coverUrl.ifEmpty { game.product.heroUrl },
        headerImageUrl = game.product.heroUrl.ifEmpty { game.product.coverUrl },
        heroImageUrl = game.product.heroUrl.ifEmpty { game.product.coverUrl },
        gameSource = GameSource.BATTLE_NET,
        isInstalled = game.isInstalled,
        isInstallComplete = game.isInstalled,
    )
}
