package app.gamenative.battlenet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BattleNetSettingsTest {
    @Test
    fun `the launcher closes in game and keeps its other settings`() {
        val before = """{"Client":{"Version":"2.40","GameLaunchWindowBehavior":"0","Install":{"DefaultInstallPath":"D:/Games"}},"Games":{"wow":{"ServerUid":"wow"}}}"""
        val after = Json.parseToJsonElement(BattleNetSettings.withExitOnLaunch(before)).jsonObject
        val client = after.getValue("Client").jsonObject
        assertEquals("2", client.getValue("GameLaunchWindowBehavior").jsonPrimitive.content)
        assertEquals("2.40", client.getValue("Version").jsonPrimitive.content)
        val old = Json.parseToJsonElement(before).jsonObject
        assertEquals(old["Games"], after["Games"])
        assertEquals(old.getValue("Client").jsonObject["Install"], client["Install"])
        assertEquals(listOf("Client", "Games"), after.keys.toList())
    }

    @Test
    fun `works without a Client section`() {
        val after = Json.parseToJsonElement(BattleNetSettings.withExitOnLaunch("{}")).jsonObject
        assertEquals("2", after.getValue("Client").jsonObject.getValue("GameLaunchWindowBehavior").jsonPrimitive.content)
    }

    @Test
    fun `tells a game's window from the launcher's`() {
        assertTrue(BattleNetLaunch.isGameWindow("BlackOps4.exe"))
        assertTrue(BattleNetLaunch.isGameWindow("diablo iii64.exe\u0000Diablo III64.exe"))
        for (other in listOf("battle.net.exe", "Battle.net Launcher.exe", "Agent.exe", "explorer.exe", "winhandler.exe", "")) {
            assertFalse(other, BattleNetLaunch.isGameWindow(other))
        }
    }
}
