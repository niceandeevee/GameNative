package app.gamenative.vpn

import android.content.Context
import android.net.VpnService
import app.gamenative.PrefManager
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import com.wireguard.crypto.KeyPair
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Routes GameNative's own traffic (the app's uid: Wine, the game, its servers) through Cloudflare WARP
 * over WireGuard while a game runs, so a game whose servers turn away the carrier's shared addresses
 * (BO2's Demonware login on T-Mobile's NAT64/464XLAT) connects from Cloudflare's instead. Nothing else
 * on the phone is tunnelled. The free WARP account is registered once, the way wgcf does, and kept in prefs.
 */
object WarpVpn {
    private const val API = "https://api.cloudflareclient.com/v0a1922"
    private const val DEFAULT_ENDPOINT = "162.159.192.1:2408"

    private val tunnel = object : Tunnel {
        override fun getName() = "gamenative"
        override fun onStateChange(newState: Tunnel.State) {
            Timber.i("VPN: tunnel %s", newState)
        }
    }

    @Volatile
    private var backend: GoBackend? = null

    /** True once Android has the user's VPN consent for this app (else [VpnService.prepare] gives the dialog). */
    fun hasConsent(context: Context) = VpnService.prepare(context) == null

    /** Brings the tunnel up; blocking (network + service start), call off the main thread. False if it could not. */
    @Synchronized
    fun start(context: Context): Boolean {
        if (!hasConsent(context)) {
            Timber.w("VPN: no VPN permission yet; turn the setting off and on again to grant it")
            return false
        }
        return try {
            val account = account()
            val config = buildConfig(context, account)
            val b = backend ?: GoBackend(context.applicationContext).also { backend = it }
            up(b, config)
            Timber.i("VPN: up via Cloudflare WARP (%s, %s)", account.getString("v4"), account.getString("endpoint"))
            if (verify()) return true
            // no traffic through the tunnel: the stored account may be revoked. Re-register once, with the
            // tunnel DOWN (this app's traffic, the registration included, would otherwise go into it).
            Timber.w("VPN: no traffic through WARP; re-registering")
            b.setState(tunnel, Tunnel.State.DOWN, null)
            http.connectionPool.evictAll()
            PrefManager.warpAccount = ""
            up(b, buildConfig(context, account()))
            if (verify()) return true
            Timber.e("VPN: WARP passes no traffic; taking it down so the game keeps its normal network")
            b.setState(tunnel, Tunnel.State.DOWN, null)
            false
        } catch (e: Exception) {
            Timber.e(e, "VPN: could not start")
            // a stored account that cannot make a config is dropped, so the next launch registers anew
            if (e is JSONException || e is BadConfigException) PrefManager.warpAccount = ""
            val _ = runCatching { backend?.setState(tunnel, Tunnel.State.DOWN, null) }
            false
        }
    }

    /** GoBackend waits only 2 s for its VpnService to be created on the main thread; a busy launch can miss that. */
    private fun up(b: GoBackend, config: Config) {
        try {
            b.setState(tunnel, Tunnel.State.UP, config)
        } catch (e: BackendException) {
            if (e.reason != BackendException.Reason.UNABLE_TO_START_VPN) throw e
            Timber.w("VPN: service slow to start; retrying")
            b.setState(tunnel, Tunnel.State.UP, config)
        }
    }

    /** Asks Cloudflare's trace page (through the tunnel: this app's traffic) whether we come in over WARP. */
    private fun verify(): Boolean {
        repeat(3) { attempt ->
            val trace = runCatching {
                traceHttp.newCall(Request.Builder().url("https://www.cloudflare.com/cdn-cgi/trace").build()).execute()
                    .use { it.body.string() }
            }.getOrElse { Timber.w("VPN: check %d failed: %s", attempt + 1, it.message); "" }
            parseTrace(trace)?.let { (ip, warp) ->
                Timber.i("VPN: egress %s warp=%s", ip, warp)
                if (warp == "on" || warp == "plus") return true
            }
            if (attempt < 2) Thread.sleep(1000)
        }
        return false
    }

    /** (ip, warp) from a cdn-cgi/trace body, or null. */
    internal fun parseTrace(body: String): Pair<String, String>? {
        val kv = body.lineSequence().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val warp = kv["warp"] ?: return null
        return (kv["ip"] ?: "?") to warp
    }

    @Synchronized
    fun stop() {
        val b = backend ?: return
        try {
            if (b.getState(tunnel) == Tunnel.State.UP) {
                b.setState(tunnel, Tunnel.State.DOWN, null)
                Timber.i("VPN: down")
            }
        } catch (e: Exception) {
            Timber.w(e, "VPN: stop failed")
        }
    }

    private fun buildConfig(context: Context, account: JSONObject): Config {
        val addresses = buildString {
            append(account.getString("v4")).append("/32")
            account.optString("v6").takeIf { it.isNotEmpty() }?.let { append(", ").append(it).append("/128") }
        }
        val iface = Interface.Builder()
            .parsePrivateKey(account.getString("privateKey"))
            .parseAddresses(addresses)
            .parseDnsServers("1.1.1.1, 1.0.0.1")
            .parseMtu("1280")
            .includeApplication(context.packageName)
            .build()
        val peer = Peer.Builder()
            .parsePublicKey(account.getString("peerPublicKey"))
            .parseAllowedIPs("0.0.0.0/0, ::/0")
            .parseEndpoint(account.getString("endpoint"))
            .parsePersistentKeepalive("25")
            .build()
        return Config.Builder().setInterface(iface).addPeer(peer).build()
    }

    /** The stored WARP account, registering a new one the first time. */
    private fun account(): JSONObject {
        PrefManager.warpAccount.takeIf { it.isNotEmpty() }?.let { stored ->
            runCatching { JSONObject(stored) }.getOrNull()?.takeIf { listOf("privateKey", "peerPublicKey", "v4", "endpoint").all(it::has) }
                ?.let { return it }
        }
        val keys = KeyPair()
        val tos = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val body = JSONObject()
            .put("key", keys.publicKey.toBase64())
            .put("install_id", "")
            .put("fcm_token", "")
            .put("tos", tos)
            .put("model", "PC")
            .put("serial_number", "")
            .put("locale", "en_US")
        val reg = request("POST", "$API/reg", body, null)
        val account = parseRegistration(reg, keys.privateKey.toBase64())
        // a new registration can start with WARP off; switch it on (wgcf does the same)
        runCatching {
            request("PATCH", "$API/reg/${reg.getString("id")}", JSONObject().put("warp_enabled", true), reg.getString("token"))
        }.onFailure { Timber.w(it, "VPN: enabling WARP on the new account failed; trying the tunnel anyway") }
        PrefManager.warpAccount = account.toString()
        Timber.i("VPN: registered a Cloudflare WARP account")
        return account
    }

    /** Pulls what the tunnel needs out of a /reg reply; endpoint port is always 2408 (the reply carries :0). */
    internal fun parseRegistration(reg: JSONObject, privateKey: String): JSONObject {
        val config = reg.getJSONObject("config")
        val peer = config.getJSONArray("peers").getJSONObject(0)
        val endpoint = peer.optJSONObject("endpoint")
        val v4Endpoint = endpoint?.optString("v4").orEmpty().substringBeforeLast(':')
        val addresses = config.getJSONObject("interface").getJSONObject("addresses")
        return JSONObject()
            .put("id", reg.optString("id"))
            .put("token", reg.optString("token"))
            .put("privateKey", privateKey)
            .put("peerPublicKey", peer.getString("public_key"))
            .put("endpoint", if (v4Endpoint.isNotEmpty()) "$v4Endpoint:2408" else DEFAULT_ENDPOINT)
            .put("v4", addresses.getString("v4"))
            .put("v6", addresses.optString("v6"))
    }

    private val http by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() }
    // the check runs while Wine waits on the splash: keep it short (3 tries ≈ 14 s at worst)
    private val traceHttp by lazy { http.newBuilder().callTimeout(4, TimeUnit.SECONDS).build() }

    private fun request(method: String, url: String, body: JSONObject, token: String?): JSONObject {
        val req = Request.Builder()
            .url(url)
            .method(method, body.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .header("User-Agent", "okhttp/3.12.1")
            .header("CF-Client-Version", "a-6.3-1922")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw IllegalStateException("WARP $method $url -> HTTP ${resp.code}: ${text.take(200)}")
            return JSONObject(text)
        }
    }
}
