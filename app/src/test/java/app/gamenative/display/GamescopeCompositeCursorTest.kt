package app.gamenative.display

import com.winlator.container.Container
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GamescopeCompositeCursorTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun script(home: File) = File(home, ".config/gamescope/scripts/${GamescopeSettings.COMPOSITE_CURSOR_SCRIPT}")

    private fun container(on: String?) = Container("STEAM_803600").apply {
        setRootDir(tmp.newFolder())
        if (on != null) putExtra(GamescopeSettings.EXTRA_COMPOSITE_CURSOR, on)
    }

    @Test
    fun writes_the_script_where_gamescope_loads_user_scripts_when_on() {
        val home = tmp.newFolder("home")
        assertTrue(GamescopeSettings.syncCompositeCursorScript(container("1"), home))
        assertEquals(GamescopeSettings.COMPOSITE_CURSOR_LUA, script(home).readText())
        assertTrue(script(home).readText().contains("gamescope.convars.drm_cursor_plane"))
        assertTrue(script(home).readText().contains("gamescope.hook(\"OnPostPaint\""))
    }

    @Test
    fun removes_a_script_left_from_an_earlier_launch_when_off() {
        val home = tmp.newFolder("home")
        GamescopeSettings.syncCompositeCursorScript(container("1"), home)
        assertFalse(GamescopeSettings.syncCompositeCursorScript(container("0"), home))
        assertFalse(script(home).exists())
        assertFalse(GamescopeSettings.syncCompositeCursorScript(container(null), home))
        assertFalse(GamescopeSettings.syncCompositeCursorScript(null, home))
    }

    @Test
    fun rewrites_a_stale_script() {
        val home = tmp.newFolder("home")
        script(home).apply { parentFile!!.mkdirs(); writeText("-- old") }
        GamescopeSettings.syncCompositeCursorScript(container("1"), home)
        assertEquals(GamescopeSettings.COMPOSITE_CURSOR_LUA, script(home).readText())
    }
}
