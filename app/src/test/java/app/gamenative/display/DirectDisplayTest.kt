package app.gamenative.display

import com.winlator.core.envvars.EnvVars
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectDisplayTest {
    @Test
    fun onlyZeroSwitchesItOff() {
        assertFalse(DirectDisplay.isSwitchedOff(EnvVars("")))
        assertFalse(DirectDisplay.isSwitchedOff(EnvVars("GN_DIRECT_DISPLAY=1")))
        assertTrue(DirectDisplay.isSwitchedOff(EnvVars("GN_DIRECT_DISPLAY=0")))
        assertFalse(DirectDisplay.isAllowed(EnvVars("GN_DIRECT_DISPLAY=0")))
    }

    @Test
    fun manifestNamesTheLayerAndItsLibrary() {
        val layer = JSONObject(DirectDisplay.layerManifest("/data/app/lib/libgn_present.so")).getJSONObject("layer")
        assertEquals("VK_LAYER_GN_present", layer.getString("name"))
        assertEquals("/data/app/lib/libgn_present.so", layer.getString("library_path"))
        assertEquals("gnPresent_GetInstanceProcAddr", layer.getJSONObject("functions").getString("vkGetInstanceProcAddr"))
    }
}
