package app.gamenative.battlenet

import app.gamenative.utils.IntentLaunchManager
import com.winlator.container.Container
import com.winlator.core.ProcessHelper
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
class BattleNetLaunchTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val host = Container("CUSTOM_GAME_1")
    private val hearthstone = BattleNetCatalog.find("hsb", "hs_beta")!!
    private val wow = BattleNetCatalog.find("wow", "wow")!!

    private fun command(game: BattleNetGame?, mode: BattleNetLaunch.Mode = BattleNetLaunch.Mode.PLAY) =
        BattleNetLaunch.command(host, game, mode)

    @Test
    fun `an installed game is started through the launcher as one argument`() {
        val command = command(BattleNetGame(hearthstone, "C:/Hearthstone", tmp.root))
        assertEquals(BattleNetHost.LAUNCHER, command.exe)
        val line = ProcessHelper.splitCommand("winhandler.exe \"${command.exe}\" ${command.args}").toList()
        assertEquals("--exec=launch WTCG", line.last().replace("\"", ""))
        assertEquals(3, line.size)
    }

    @Test
    fun `a game that isn't installed opens its install page`() {
        assertEquals("--game=${hearthstone.uid}", command(BattleNetGame(hearthstone)).args)
        assertEquals("--game=${hearthstone.uid}", command(BattleNetGame(hearthstone, "C:/x", tmp.root), BattleNetLaunch.Mode.GAME_PAGE).args)
        assertEquals("", command(null).args)
    }

    @Test
    fun `a game with its own sign-in can start without the launcher`() {
        tmp.newFolder("_retail_").resolve("Wow.exe").writeText("MZ")
        val game = BattleNetGame(wow, "C:/Games/World of Warcraft", tmp.root)
        assertEquals("C:\\Games\\World of Warcraft\\_retail_\\Wow.exe", BattleNetLaunch.directExe(game))
        assertEquals("-launch", command(game, BattleNetLaunch.Mode.DIRECT).args)
        assertNull(BattleNetLaunch.directExe(BattleNetGame(hearthstone, "C:/x", tmp.root)))
    }

    @Test
    fun `the command survives being passed as launch arguments`() {
        for (command in listOf(
            BattleNetLaunch.Command(BattleNetHost.LAUNCHER, "--exec=\"launch WTCG\""),
            BattleNetLaunch.Command("C:\\Games\\World of Warcraft\\_retail_\\Wow.exe", "-launch"),
            BattleNetLaunch.Command(BattleNetHost.LAUNCHER, ""),
        )) {
            assertEquals(command, BattleNetLaunch.parse(BattleNetLaunch.format(command)))
        }
        assertNull(BattleNetLaunch.parse(null))
        assertNull(BattleNetLaunch.parse("-windowed"))
    }

    @Test
    fun `links and other containers can't name a program to start`() {
        val cmd = "battlenet-exe=\"C:\\windows\\system32\\cmd.exe\" /c dir"
        assertNull(IntentLaunchManager.sanitizeExecArgs(cmd))
        assertNull(IntentLaunchManager.sanitizeExecArgs(" BattleNet-exe=\"x\""))
        assertEquals("-windowed", IntentLaunchManager.sanitizeExecArgs("-windowed"))

        val launch = BattleNetLaunch.format(BattleNetLaunch.Command(BattleNetHost.LAUNCHER, ""))
        val root = tmp.newFolder("container")
        host.rootDir = root
        assertNull(BattleNetLaunch.commandFor(host, launch)) // no launcher in it
        root.resolve(".wine/drive_c/Program Files (x86)/Battle.net").apply { mkdirs() }.resolve("Battle.net.exe").writeText("MZ")
        assertEquals(BattleNetHost.LAUNCHER, BattleNetLaunch.commandFor(host, launch)?.exe)
        assertNull(BattleNetLaunch.commandFor(host, cmd))
        assertNull(BattleNetLaunch.commandFor(Container("STEAM_1").apply { rootDir = root }, launch))
        assertTrue(BattleNetLaunch.commandFor(host, "battlenet-exe=\"D:\\WoW\\_retail_\\Wow.exe\" -launch") != null)
    }

    @Test
    fun `arguments set for the launcher stay, without a request of their own`() {
        host.execArgs = "--disable-gpu --exec=\"launch WoW\""
        val command = BattleNetLaunch.Command(BattleNetHost.LAUNCHER, "--exec=\"launch WTCG\"")
        assertEquals("--disable-gpu --exec=\"launch WTCG\"", BattleNetLaunch.arguments(host, command))
        assertEquals("-launch", BattleNetLaunch.arguments(host, BattleNetLaunch.Command("C:\\Wow.exe", "-launch")))
    }

    @Test
    fun `a launcher with few processes is ready after a minute`() {
        val retry = BattleNetLaunch.Retry()
        assertFalse(retry.update(0, 2, false))
        assertFalse(retry.update(60_000, 2, false))
        assertTrue(retry.update(90_000, 2, false))
    }

    @Test
    fun `the launcher is asked again until the game runs`() {
        val retry = BattleNetLaunch.Retry()
        assertFalse(retry.update(0, launcherProcesses = 2, gameRunning = false))
        assertFalse(retry.update(10_000, 6, false))
        assertFalse(retry.update(35_000, 6, false))
        assertTrue(retry.update(41_000, 6, false))
        assertFalse(retry.update(46_000, 6, false))
        assertTrue(retry.update(101_000, 6, false))
        assertFalse(retry.isDone)
        assertFalse(retry.update(110_000, 7, gameRunning = true))
        assertTrue(retry.isDone)
        assertFalse(retry.update(500_000, 6, false))
    }

    @Test
    fun `the game's programs are the ones in its folder`() {
        tmp.newFolder("game", "_retail_").resolve("Overwatch.exe").writeText("MZ")
        tmp.root.resolve("game/Battle.net.exe").writeText("MZ")
        tmp.root.resolve("game/notes.txt").writeText("x")
        assertEquals(setOf("overwatch.exe"), BattleNetLaunch.programsIn(tmp.root.resolve("game")))
    }

    @Test
    fun `an error page is not taken for the setup`() {
        val page = tmp.newFile("a.exe").apply { writeText("<html>") }
        assertFalse(BattleNetLaunch.isWindowsProgram(page))
        val setup = tmp.newFile("b.exe").apply { writeBytes(ByteArray(1_100_000).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() }) }
        assertTrue(BattleNetLaunch.isWindowsProgram(setup))
    }
}
