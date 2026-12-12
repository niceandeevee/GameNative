package app.gamenative.display

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VkBasaltEffectsTest {
    private val shaders = File("/data/user/0/app.gamenative/files/reshade/Shaders")

    private val effects = listOf(
        VkBasaltEffects.Effect("smaa", "SMAA", false),
        VkBasaltEffects.Effect("fxaa", "FXAA", false),
        VkBasaltEffects.Effect("deband", "Deband", false),
        VkBasaltEffects.Effect("gamenative/Vivid.fx", "Vivid", true),
        VkBasaltEffects.Effect("gamenative/Film Grain.fx", "Grain", true),
    )

    /** vkBasalt's Config::readConfigLine (src/config.cpp), line for line. */
    private fun vkBasaltParse(text: String): Map<String, String> {
        val options = mutableMapOf<String, String>()
        for (line in text.lines()) {
            val key = StringBuilder()
            val value = StringBuilder()
            var inQuotes = false
            var foundEquals = false
            fun append(c: Char) = if (foundEquals) value.append(c) else key.append(c)
            loop@ for (c in line) {
                if (inQuotes) {
                    if (c == '"') inQuotes = false else append(c)
                    continue
                }
                when (c) {
                    '#' -> break@loop
                    '"' -> inQuotes = true
                    '\t', ' ' -> {}
                    '=' -> foundEquals = true
                    else -> append(c)
                }
            }
            if (key.isNotEmpty() && value.isNotEmpty()) options[key.toString()] = value.toString()
        }
        return options
    }

    @Test
    fun noSelectionKeepsInlineSharpnessConfig() {
        assertNull(VkBasaltEffects.buildConfig(effects, emptyList(), shaders, "cas", 80, 100))
        assertNull(VkBasaltEffects.buildConfig(effects, listOf("removed/Old.fx"), shaders, "None", 100, 100))
    }

    @Test
    fun effectsRunInListOrderWithSharpnessLast() {
        val text = VkBasaltEffects.buildConfig(
            effects, listOf("gamenative/Vivid.fx", "smaa", "removed/Old.fx"), shaders, "dls", 50, 25,
        )!!
        val opts = vkBasaltParse(text)
        assertEquals("smaa:rs_gamenative_vivid:dls", opts["effects"])
        assertEquals("$shaders/gamenative/Vivid.fx", opts["rs_gamenative_vivid"])
        assertEquals("0.5", opts["dlsSharpness"])
        assertEquals("0.25", opts["dlsDenoise"])
        assertEquals("$shaders/gamenative", opts["reshadeIncludePath"])
        assertEquals("${shaders.parentFile}/Textures", opts["reshadeTexturePath"])
        assertEquals("True", opts["enableOnLaunch"])
    }

    @Test
    fun pathsSurviveVkBasaltParsing() {
        // vkBasalt drops unquoted spaces; the quoted value keeps them.
        val text = VkBasaltEffects.buildConfig(effects, listOf("gamenative/Film Grain.fx"), shaders, "cas", 100, 100)!!
        val opts = vkBasaltParse(text)
        assertEquals("rs_gamenative_film_grain:cas", opts["effects"])
        assertEquals("$shaders/gamenative/Film Grain.fx", opts["rs_gamenative_film_grain"])
        assertEquals("1.0", opts["casSharpness"])
    }

    @Test
    fun builtInOnlyNeedsNoReshadePaths() {
        val opts = vkBasaltParse(VkBasaltEffects.buildConfig(effects, listOf("fxaa", "deband"), shaders, "None", 100, 100)!!)
        assertEquals("fxaa:deband", opts["effects"])
        assertFalse(opts.containsKey("reshadeIncludePath"))
    }

    @Test
    fun csvRoundTrip() {
        assertEquals(listOf("smaa", "gamenative/Vivid.fx"), VkBasaltEffects.parse(" smaa, gamenative/Vivid.fx,,smaa "))
        assertEquals("smaa,gamenative/Vivid.fx", VkBasaltEffects.toCsv(listOf("smaa", "gamenative/Vivid.fx")))
        assertTrue(VkBasaltEffects.parse(null).isEmpty())
    }

    @Test
    fun everyManifestEffectShipsWithItsInclude() {
        val root = listOf(File("src/main/assets/reshade"), File("app/src/main/assets/reshade")).first { it.isDirectory }
        val entries = JSONArray(File(root, "all_shaders.json").readText())
        for (i in 0 until entries.length()) {
            val fx = File(root, entries.getJSONObject(i).getString("path"))
            assertTrue("missing ${fx.path}", fx.isFile)
            assertTrue("no ReShade.fxh beside ${fx.path}", File(fx.parentFile, "ReShade.fxh").isFile)
        }
    }
}
