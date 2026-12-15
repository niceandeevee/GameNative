package app.gamenative.gamefixes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReshadeSettingsPresetFixTest {
    private val values = mapOf("gi_strength" to "0.8", "FogFactor" to "0.2")

    @Test
    fun replacesExistingValuesAndAddsMissingOnes() {
        val text = "gi_strength = 0.4\nreshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=1\n"
        assertEquals(
            "gi_strength = 0.8\nreshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=1\nFogFactor = 0.2\n# GameNative preset v2\n",
            ReshadeSettingsPresetFix.applyPreset(text, "v2", values),
        )
    }

    @Test
    fun appliesOnlyOncePerVersion() {
        val once = ReshadeSettingsPresetFix.applyPreset("", "v2", values)!!
        assertNull(ReshadeSettingsPresetFix.applyPreset(once.replace("0.8", "0.5"), "v2", values))
    }
}
