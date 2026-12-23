package app.gamenative.service

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.protobufs.steam.discovery.BasicServerListProtos.BasicServerList
import `in`.dragonbra.javasteam.steam.discovery.FileServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.IServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.time.Instant

/**
 * JavaSteam's saved server list, read without a DNS lookup per server.
 *
 * [FileServerListProvider] builds each record with a resolved address, one lookup after another, so a fresh
 * process spent 0.2 to 5.5 seconds on the ~40 saved servers before it connected to the first of them. The
 * connection only uses the host name (the WebSocket client resolves it itself), so the records stay unresolved.
 */
class SteamServerListProvider(private val file: File) : IServerListProvider {
    private val delegate = FileServerListProvider(file)

    override val lastServerListRefresh: Instant
        get() = delegate.lastServerListRefresh

    override fun fetchServerList(): List<ServerRecord> = read(file)

    override fun updateServerList(endpoints: List<ServerRecord>) = delegate.updateServerList(endpoints)

    companion object {
        private fun read(file: File): List<ServerRecord> {
            if (!file.isFile) return emptyList()
            return try {
                val saved = file.inputStream().buffered().use { BasicServerList.parseFrom(it) }
                saved.serversList.flatMap { server ->
                    ProtocolTypes.from(server.protocol).map { SteamServerRecords.unresolved(server.address, server.port, it) }
                }
            } catch (e: IOException) {
                Timber.w(e, "Could not read the saved Steam server list")
                emptyList()
            }
        }

        /** Looks up the server the next connection tries first, so its address is cached by then. Blocks. */
        fun prefetchFirstServer(file: File) {
            val host = read(file).firstOrNull()?.host ?: return
            try {
                val _ = InetAddress.getAllByName(host)
            } catch (e: IOException) {
                Timber.d("Steam server lookup ahead of the connection failed: ${e.message}")
            }
        }
    }
}
