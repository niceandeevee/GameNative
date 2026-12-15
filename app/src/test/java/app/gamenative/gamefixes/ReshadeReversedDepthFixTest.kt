package app.gamenative.gamefixes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReshadeReversedDepthFixTest {
    private fun fix(shared: String, own: String) = ReshadeReversedDepthFix.fixDefinitions(shared, own)

    @Test
    fun flipsTheGamesOwnValueAndKeepsTheRest() {
        val own = "FogStart = 0.4\nreshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=0,MXAO_SMOOTHNORMALS=1\nSHARP_STRENGTH = 0.4"
        assertEquals(
            "FogStart = 0.4\nreshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=1,MXAO_SMOOTHNORMALS=1\nSHARP_STRENGTH = 0.4",
            fix("", own),
        )
    }

    @Test
    fun leavesAReversedValueAlone() {
        assertNull(fix("", "reshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=1"))
        assertNull(fix("reshadePreprocessorDefinitions = \"RESHADE_DEPTH_INPUT_IS_REVERSED=1\"", "FogStart = 0.4"))
    }

    @Test
    fun overridesTheSharedValueInTheGamesFile() {
        assertEquals(
            "FogStart = 0.4\nreshadePreprocessorDefinitions = \"RESHADE_DEPTH_INPUT_IS_REVERSED=1,MXAO_SMOOTHNORMALS=1\"\n",
            fix("reshadePreprocessorDefinitions = RESHADE_DEPTH_INPUT_IS_REVERSED=0,MXAO_SMOOTHNORMALS=1", "FogStart = 0.4"),
        )
    }

    @Test
    fun addsTheLineWhenNothingSetsIt() {
        assertEquals("reshadePreprocessorDefinitions = \"RESHADE_DEPTH_INPUT_IS_REVERSED=1\"\n", fix("", ""))
    }
}
