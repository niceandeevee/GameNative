package app.gamenative.battlenet

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import app.gamenative.utils.Net
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * The games of a Battle.net account, from the page Blizzard shows them on. The player signs in on that
 * site itself; the app keeps only the site's cookies (in the WebView) and the list of games.
 */
object BattleNetAccount {
    const val HOST = "account.battle.net"
    const val SIGN_IN_URL = "https://$HOST/oauth2/authorization/account-settings"
    private const val GAMES_URL = "https://$HOST/api/games-and-subs"

    data class OwnedGame(val titleId: Long, val name: String)

    enum class SyncResult { SYNCED, NOT_SIGNED_IN, FAILED }

    @Volatile
    private var cached: List<OwnedGame>? = null

    /** The same for the sign-in page and the app's own requests: a session may be tied to the browser it began in. */
    fun userAgent(context: Context): String = WebSettings.getDefaultUserAgent(context).replace("; wv", "")

    private fun file(context: Context) = File(context.filesDir, "battle_net/owned_games.json")

    /** True once a sign-in worked, until the player signs out. */
    fun isSignedIn(context: Context): Boolean = file(context).isFile

    fun ownedGames(context: Context): List<OwnedGame> = cached ?: synchronized(this) {
        cached ?: runCatching {
            val saved = file(context).takeIf { it.isFile }?.let { JSONArray(it.readText()) } ?: JSONArray()
            (0 until saved.length()).map { i -> saved.getJSONObject(i).let { OwnedGame(it.getLong("id"), it.optString("name")) } }
        }.getOrElse {
            Timber.tag("BattleNet").w(it, "Could not read the saved game list")
            emptyList()
        }.also { cached = it }
    }

    private fun save(context: Context, games: List<OwnedGame>) = synchronized(this) {
        val target = file(context)
        target.parentFile?.mkdirs()
        val temp = File(target.path + ".tmp")
        temp.writeText(JSONArray(games.map { JSONObject().put("id", it.titleId).put("name", it.name) }).toString())
        check(temp.renameTo(target)) { "Could not save ${target.path}" }
        cached = games
    }

    suspend fun sync(context: Context): SyncResult = withContext(Dispatchers.IO) {
        try {
            val browser = userAgent(context)
            // Signs the site back in from the longer-lived cookies when its own session has ended.
            http.newCall(request(SIGN_IN_URL, browser)).execute().close()
            http.newCall(request(GAMES_URL, browser)).execute().use { response ->
                val body = response.body.string()
                when {
                    response.code == 401 || response.code == 403 -> SyncResult.NOT_SIGNED_IN
                    !response.isSuccessful -> SyncResult.FAILED.also { Timber.tag("BattleNet").w("Game list: HTTP ${response.code}") }
                    !body.trimStart().startsWith("{") -> SyncResult.NOT_SIGNED_IN
                    else -> {
                        val games = parseGames(body)
                        Timber.tag("BattleNet").i("The account has ${games.size} games")
                        save(context, games)
                        SyncResult.SYNCED
                    }
                }
            }
        } catch (e: Exception) {
            Timber.tag("BattleNet").w(e, "Could not load the account's games")
            SyncResult.FAILED
        }
    }

    fun signOut(context: Context) {
        synchronized(this) {
            file(context).delete()
            cached = null
        }
        val cookies = CookieManager.getInstance()
        for (url in listOf("https://$HOST/", SIGN_IN_URL, GAMES_URL, "https://battle.net/", "https://us.battle.net/login/", "https://eu.battle.net/login/")) {
            cookies.getCookie(url)?.split(';')?.forEach { pair ->
                val name = pair.substringBefore('=').trim()
                val path = url.toCookiePath()
                for (domain in listOf("", "; Domain=.battle.net")) {
                    cookies.setCookie(url, "$name=; Max-Age=0; Path=/$domain")
                    cookies.setCookie(url, "$name=; Max-Age=0; Path=$path$domain")
                }
            }
        }
        cookies.flush()
    }

    private fun String.toCookiePath() = "/" + substringAfter("://").substringAfter('/', "").substringBeforeLast('/', "")

    /** `gameAccounts[]` has one entry per game licence; a game with more than one is listed once. */
    internal fun parseGames(json: String): List<OwnedGame> {
        val accounts = JSONObject(json).optJSONArray("gameAccounts") ?: return emptyList()
        return (0 until accounts.length()).mapNotNull { i ->
            val account = accounts.optJSONObject(i) ?: return@mapNotNull null
            val standard = account.optJSONObject("standardGame")
            val id = account.optLong("titleId").takeIf { it > 0 }
                ?: standard?.optLong("titleId")?.takeIf { it > 0 }
                ?: standard?.optLong("programId")?.takeIf { it > 0 }
                ?: account.optJSONObject("gameAccountUniqueId")?.optLong("programId")?.takeIf { it > 0 }
                ?: return@mapNotNull null
            OwnedGame(id, account.optString("localizedGameName").ifBlank { standard?.optString("name").orEmpty() })
        }.distinctBy { it.titleId }
    }

    private fun request(url: String, browser: String) = Request.Builder().url(url)
        .header("User-Agent", browser)
        .header("Accept", "application/json, text/html")
        .build()

    /** The WebView's cookies, so the site sees the session the player signed in with. */
    private object WebViewCookies : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            CookieManager.getInstance().getCookie(url.toString())?.split(';')?.mapNotNull { Cookie.parse(url, it.trim()) }.orEmpty()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val manager = CookieManager.getInstance()
            cookies.forEach { manager.setCookie(url.toString(), it.toString()) }
        }
    }

    private val http: OkHttpClient by lazy {
        Net.http.newBuilder().cookieJar(WebViewCookies).callTimeout(30, TimeUnit.SECONDS).build()
    }
}
