package app.gamenative.battlenet

import com.google.protobuf.CodedOutputStream
import com.winlator.container.Container
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BattleNetLibraryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun message(write: CodedOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { out -> CodedOutputStream.newInstance(out).apply(write).flush() }.toByteArray()

    private fun install(uid: String, code: String, path: String, installed: Boolean, playable: Boolean): ByteArray = message {
        writeString(1, uid)
        writeString(2, code)
        writeByteArray(3, message { writeString(1, path); writeString(2, "eu") })
        writeByteArray(
            4,
            message {
                writeByteArray(1, message { writeBool(1, installed); writeBool(2, playable); writeString(7, "1.2.3") })
            },
        )
    }

    private fun container(id: String, launcher: Boolean = true): Container {
        val root = tmp.newFolder(id)
        if (launcher) {
            File(root, ".wine/drive_c/Program Files (x86)/Battle.net/Battle.net.exe").apply { parentFile!!.mkdirs(); writeText("MZ") }
        }
        return Container(id).apply { rootDir = root }
    }

    @Test
    fun `library ids are unique and title ids spell the launch code`() {
        val ids = BattleNetCatalog.products.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it > 0 })
        assertEquals(1465140039, BattleNetCatalog.idOf("WTCG"))
        assertEquals("WTCG", BattleNetCatalog.codeOf(1465140039))
        assertEquals("WoW", BattleNetCatalog.codeOf(BattleNetCatalog.idOf("WoW").toLong()))
        assertNull(BattleNetCatalog.codeOf(0))
        assertNull(BattleNetCatalog.codeOf(Long.MAX_VALUE))
    }

    @Test
    fun `product db lists the installed games`() {
        val db = message {
            writeByteArray(1, install("hs_beta", "hsb", "C:/Program Files (x86)/Hearthstone", installed = true, playable = true))
            writeByteArray(1, install("battle.net", "bna", "C:/Program Files (x86)/Battle.net", installed = true, playable = true))
            writeByteArray(1, install("wow", "wow", "C:/Games/WoW", installed = false, playable = false))
        }
        val entries = BattleNetProductDb.parse(db)
        val hearthstone = entries.single { it.uid == "hs_beta" }
        assertEquals("C:/Program Files (x86)/Hearthstone", hearthstone.installPath)
        assertEquals("1.2.3", hearthstone.version)

        val dir = tmp.newFolder("game")
        val games = BattleNetLibrary.merge(entries, emptyList()) { dir }
        assertEquals(listOf("WTCG"), games.map { it.product.code })
        assertTrue(games.single().isInstalled)
    }

    @Test
    fun `a damaged product db is an empty list`() {
        val file = tmp.newFile("product.db").apply { writeBytes(byteArrayOf(10, 127, 1, 2)) }
        assertEquals(emptyList<BattleNetProductDb.Entry>(), BattleNetProductDb.read(file))
        assertEquals(emptyList<BattleNetProductDb.Entry>(), BattleNetProductDb.read(File(tmp.root, "none")))
    }

    @Test
    fun `owned games are listed once and never replace the installed one`() {
        val dir = tmp.newFolder("hs")
        val entries = listOf(BattleNetProductDb.Entry("hs_beta", "hsb", "C:/Hearthstone", true, true, "1"))
        val owned = listOf(
            BattleNetAccount.OwnedGame(1465140039, "Hearthstone"),
            BattleNetAccount.OwnedGame(BattleNetCatalog.idOf("ZZZ9").toLong(), "Something New"),
        )
        val games = BattleNetLibrary.merge(entries, owned) { dir }
        assertEquals(listOf(true, false), games.map { it.isInstalled })
        assertEquals("Something New", games[1].product.name)
        assertEquals("BATTLE_NET_1465140039", BattleNetLibrary.toLibraryItem(games[0]).appId)
        assertEquals(1465140039, BattleNetLibrary.toLibraryItem(games[0]).gameId)
    }

    @Test
    fun `account page games are read whichever field holds the id`() {
        val json = """{"gameAccounts":[
            {"titleId":1465140039,"localizedGameName":"Hearthstone"},
            {"titleId":1465140039,"localizedGameName":"Hearthstone"},
            {"localizedGameName":"World of Warcraft","gameAccountUniqueId":{"programId":5730135}},
            {"localizedGameName":"No id"}]}"""
        assertEquals(
            listOf(BattleNetAccount.OwnedGame(1465140039, "Hearthstone"), BattleNetAccount.OwnedGame(5730135, "World of Warcraft")),
            BattleNetAccount.parseGames(json),
        )
        assertNull(BattleNetAccount.parseGames(JSONObject().toString()))
        assertEquals(emptyList<BattleNetAccount.OwnedGame>(), BattleNetAccount.parseGames("""{"gameAccounts":[]}"""))
    }

    @Test
    fun `the host is the custom game container with the launcher used last`() {
        val old = container("CUSTOM_GAME_1")
        val recent = container("CUSTOM_GAME_2")
        File(BattleNetHost.winePrefix(recent), BattleNetProductDb.PATH).apply { parentFile!!.mkdirs(); writeText("x") }
        val others = listOf(container("STEAM_3"), container("CUSTOM_GAME_4", launcher = false))
        assertEquals("CUSTOM_GAME_2", BattleNetHost.pick(others + old + recent)?.id)
        assertNull(BattleNetHost.pick(others))
    }

    @Test
    fun `windows paths are found whatever the case`() {
        val host = container("CUSTOM_GAME_5")
        assertEquals(
            File(BattleNetHost.winePrefix(host), "drive_c/Program Files (x86)/Battle.net/Battle.net.exe"),
            BattleNetHost.toFile(host, "c:\\program files (x86)\\BATTLE.NET\\battle.net.exe"),
        )
        assertNull(BattleNetHost.toFile(host, "C:/Program Files (x86)/../x"))
        assertNull(BattleNetHost.toFile(host, "Q:/Games"))
    }
}
