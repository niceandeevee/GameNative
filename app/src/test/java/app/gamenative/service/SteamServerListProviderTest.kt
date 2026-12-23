package app.gamenative.service

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamServerListProviderTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `reads the saved servers in order without looking them up`() {
        val provider = SteamServerListProvider(File(folder.root, "server_list.bin"))
        provider.updateServerList(
            listOf("cm1.invalid" to 443, "cm2.invalid" to 27018).map { (host, port) ->
                SteamServerRecords.unresolved(host, port, ProtocolTypes.WEB_SOCKET)
            },
        )
        val servers = provider.fetchServerList()
        assertEquals(listOf("cm1.invalid:443", "cm2.invalid:27018"), servers.map { "${it.host}:${it.port}" })
        assertTrue(servers.all { it.endpoint.isUnresolved && ProtocolTypes.WEB_SOCKET in it.protocolTypes })
    }

    @Test
    fun `a missing or damaged list is empty`() {
        val file = File(folder.root, "server_list.bin")
        assertTrue(SteamServerListProvider(file).fetchServerList().isEmpty())
        file.writeBytes(byteArrayOf(10, 100, 1))
        assertTrue(SteamServerListProvider(file).fetchServerList().isEmpty())
    }
}
