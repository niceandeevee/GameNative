package app.gamenative.service

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Talks to the bionic Steam host process (libsteambootstrap) over its abstract-namespace
 * command socket.
 *
 * Only meaningful while a game is running in bionic-Steam mode: the host owns the logged-in
 * Valve client. Used for the achievement unlocks the running game reports.
 */
object SteamOverlayClient {

    private const val SOCKET_NAME = "gamenative-steam-overlay"
    private const val TIMEOUT_MS = 4000
    private const val TCP_PORT = 57349
    private val MULTI_RECORD_COMMANDS = setOf("ACH")

    data class AchievementUnlock(val apiName: String, val unlockTime: Long)

    /** Whether the host process is up and serving. Cheap enough to poll before showing UI. */
    suspend fun isAvailable(): Boolean = request("PING")?.firstOrNull() == "PONG"

    /** Achievements the running game unlocked since the last call; each is reported once. */
    suspend fun pollAchievementUnlocks(): List<AchievementUnlock> {
        val lines = request("ACH", quietErrors = true) ?: return emptyList()
        return lines.mapNotNull { line ->
            // "U <apiname> <unlocktime>"
            if (!line.startsWith("U ")) return@mapNotNull null
            val parts = line.removePrefix("U ").trim().split(' ')
            val apiName = parts.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AchievementUnlock(apiName, parts.getOrNull(1)?.toLongOrNull() ?: 0L)
        }
    }

    /**
     * Runs one command and collects the reply. Multi-record replies are terminated by a lone
     * "."; single-record replies are one line. Returns null if the host is unreachable or
     * answered with an error.
     */
    /** Bionic host: abstract Unix socket. Real Steam host (steam.exe under Wine): localhost TCP. */
    private class HostConn(
        val input: java.io.InputStream,
        val output: java.io.OutputStream,
        private val closer: () -> Unit,
    ) : java.io.Closeable {
        override fun close() = closer()
    }

    private fun openHost(): HostConn {
        try {
            val local = LocalSocket()
            local.connect(LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            local.soTimeout = TIMEOUT_MS
            return HostConn(local.inputStream, local.outputStream) { local.close() }
        } catch (e: Exception) {
            val tcp = java.net.Socket()
            tcp.connect(java.net.InetSocketAddress("127.0.0.1", TCP_PORT), TIMEOUT_MS)
            tcp.soTimeout = TIMEOUT_MS
            return HostConn(tcp.getInputStream(), tcp.getOutputStream()) { tcp.close() }
        }
    }

    private suspend fun request(command: String, quietErrors: Boolean = false): List<String>? = withContext(Dispatchers.IO) {
        val multiRecord = command.substringBefore(' ') in MULTI_RECORD_COMMANDS
        try {
            openHost().use { conn ->
                conn.output.write("$command\n".toByteArray())
                conn.output.flush()

                val reader = BufferedReader(InputStreamReader(conn.input))
                val out = mutableListOf<String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line == "." -> return@withContext out
                        line.startsWith("ERR") -> {
                            if (quietErrors) {
                                Timber.d("SteamOverlayClient: '$command' -> $line")
                            } else {
                                Timber.w("SteamOverlayClient: '$command' -> $line")
                            }
                            return@withContext null
                        }
                        else -> {
                            out.add(line)
                            // Single-record replies have no terminator; don't block on more.
                            if (out.size == 1 && !multiRecord) {
                                return@withContext out
                            }
                        }
                    }
                }
                out
            }
        } catch (e: Exception) {
            if (command != "POLL") Timber.d("SteamOverlayClient: '$command' failed: ${e.message}")
            null
        }
    }
}
