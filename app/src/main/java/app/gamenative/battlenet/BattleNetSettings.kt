package app.gamenative.battlenet

import com.winlator.container.Container
import java.io.File
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import timber.log.Timber

/** The launcher's own settings (Battle.net.config). */
object BattleNetSettings {
    private const val SET_EXTRA = "battleNetClosesInGame"
    private const val CONFIG = "AppData/Roaming/Battle.net/Battle.net.config"
    private val json = Json { prettyPrint = true }

    /**
     * "When I launch a game: Exit Battle.net completely". Its browser processes otherwise take hundreds of MB next to
     * the game. Set once; what the player picks in the launcher afterwards stays. Not while the launcher runs.
     */
    fun closeLauncherInGame(host: Container) {
        if (host.getExtra(SET_EXTRA) == "1") return
        try {
            val configs = File(BattleNetHost.winePrefix(host), "drive_c/users").listFiles().orEmpty()
                .mapNotNull { BattleNetHost.resolve(it, CONFIG) }
                .distinctBy { it.canonicalPath }
            if (configs.isEmpty()) return // the launcher writes it on its first start
            for (config in configs) {
                val temp = File(config.path + ".tmp")
                temp.writeText(withExitOnLaunch(config.readText()))
                if (!temp.renameTo(config)) throw IOException("rename to ${config.name} failed")
            }
            host.putExtra(SET_EXTRA, "1")
            host.saveData()
            Timber.tag("BattleNet").i("The launcher closes when a game starts from now on")
        } catch (e: IOException) {
            Timber.tag("BattleNet").w(e, "Can't change the launcher's settings")
        } catch (e: SerializationException) {
            Timber.tag("BattleNet").w(e, "The launcher's settings are not readable")
        } catch (e: IllegalArgumentException) {
            Timber.tag("BattleNet").w(e, "The launcher's settings are not readable")
        }
    }

    internal fun withExitOnLaunch(config: String): String {
        val root = json.parseToJsonElement(config.removePrefix("\uFEFF")).jsonObject
        val client = root["Client"]?.jsonObject.orEmpty() + ("GameLaunchWindowBehavior" to JsonPrimitive("2"))
        return json.encodeToString(JsonObject.serializer(), JsonObject(root + ("Client" to JsonObject(client))))
    }
}
