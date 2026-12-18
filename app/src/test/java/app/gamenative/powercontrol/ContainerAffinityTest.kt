package app.gamenative.powercontrol

import app.gamenative.ui.screen.xserver.explicitAffinityMask
import com.winlator.winhandler.ProcessInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerAffinityTest {
    private fun proc(name: String, wow64: Boolean, mask: Int = 0xFF, pid: Int = 100) =
        ProcessInfo(pid, name, 0, mask, wow64)

    @Test
    fun gamescopeWoW64_defaultsToCoresOutsideSlowestCluster() {
        assertEquals(0xFC, ContainerAffinity.gamescopeMaskWoW64(0, 0) { "2,3,4,5,6,7" })
    }

    @Test
    fun gamescopeWoW64_userListsWin() {
        assertEquals(0xF0, ContainerAffinity.gamescopeMaskWoW64(0, 0xF0) { "2,3,4,5,6,7" })
        // A main list the user set keeps covering 32-bit processes.
        assertEquals(0, ContainerAffinity.gamescopeMaskWoW64(0x3F, 0) { "2,3,4,5,6,7" })
    }

    @Test
    fun gamescopeWoW64_nothingWithoutAClusterSplit() {
        assertEquals(0, ContainerAffinity.gamescopeMaskWoW64(0, 0) { null })
    }

    @Test
    fun gamescope_wow64ProcessGetsWoW64List() {
        assertEquals(0xF0, ContainerAffinity.gamescopeMask(proc("payday.exe", true), 0x3F, 0xF0, null, false))
    }

    @Test
    fun gamescope_wow64ProcessFallsBackToMainListWhenWoW64Unset() {
        assertEquals(0x3F, ContainerAffinity.gamescopeMask(proc("payday.exe", true), 0x3F, 0, null, false))
    }

    @Test
    fun gamescope_64bitProcessWithOnlyWoW64ListSetIsLeftAlone() {
        assertNull(ContainerAffinity.gamescopeMask(proc("game.exe", false), 0, 0xF0, null, false))
    }

    @Test
    fun gamescope_skipsSteamAndWineServices() {
        for (name in listOf("steam.exe", "STEAM.EXE", "services.exe", "explorer.exe", " winedevice.exe ", "")) {
            assertNull(name, ContainerAffinity.gamescopeMask(proc(name, false), 0x3F, 0xF0, null, false))
        }
    }

    @Test
    fun gamescope_skipsGameHeldByPowerControl() {
        assertNull(ContainerAffinity.gamescopeMask(proc("Payday.exe", true), 0x3F, 0xF0, "payday.exe", true))
        // Not held: the pinned name alone does not skip it.
        assertEquals(0xF0, ContainerAffinity.gamescopeMask(proc("payday.exe", true), 0x3F, 0xF0, "payday.exe", false))
    }

    @Test
    fun window_usesExplicitWoW64ListOnlyFor32bit() {
        assertEquals(0xF0, ContainerAffinity.windowProcessMask(proc("a.exe", true), 0xFF, 0xF0))
        assertEquals(0xFF, ContainerAffinity.windowProcessMask(proc("a.exe", false), 0xFF, 0xF0))
        // No reply from the winhandler: the main list, as before.
        assertEquals(0xFF, ContainerAffinity.windowProcessMask(null, 0xFF, 0xF0))
        assertNull(ContainerAffinity.windowProcessMask(proc("a.exe", false), 0, 0xF0))
    }

    @Test
    fun sameMask_ignoresUpperBits() {
        assertTrue(ContainerAffinity.sameMask(0x100F0, 0xF0))
        assertFalse(ContainerAffinity.sameMask(0xFF, 0xF0))
    }

    @Test
    fun explicitMask_defaultsCountAsUnset() {
        assertEquals(0, explicitAffinityMask(null, "4,5,6,7"))
        assertEquals(0, explicitAffinityMask("", "4,5,6,7"))
        assertEquals(0, explicitAffinityMask("4,5,6,7", "4,5,6,7"))
        assertEquals(0, explicitAffinityMask("7,6,5,4", "4,5,6,7"))
        assertEquals(0xE0, explicitAffinityMask("5,6,7", "4,5,6,7"))
        assertEquals(0xFF, explicitAffinityMask("0,1,2,3,4,5,6,7", "4,5,6,7"))
    }
}
