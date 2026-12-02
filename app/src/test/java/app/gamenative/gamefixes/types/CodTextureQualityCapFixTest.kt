package app.gamenative.gamefixes

import org.junit.Assert.assertEquals
import org.junit.Test

class CodTextureQualityCapFixTest {

    @Test
    fun manualExtra_goesBackToAutomatic() {
        val config = "seta r_picmip_manual \"1\"\nseta r_picmip \"0\"\nseta r_picmip_bump \"0\"\nSETA r_picmip_spec \"0\"\n"
        assertEquals(
            "seta r_picmip_manual \"0\"\nseta r_picmip \"0\"\nseta r_picmip_bump \"0\"\nSETA r_picmip_spec \"0\"\n",
            CodTextureQualityCapFix.capTextureQuality(config),
        )
    }

    @Test
    fun manualHigh_goesBackToAutomatic() {
        val config = "seta r_picmip_manual \"1\"\nseta r_picmip \"1\"\nseta r_picmip_bump \"1\"\nseta r_picmip_spec \"1\"\n"
        assertEquals(
            "seta r_picmip_manual \"0\"\nseta r_picmip \"1\"\nseta r_picmip_bump \"1\"\nseta r_picmip_spec \"1\"\n",
            CodTextureQualityCapFix.capTextureQuality(config),
        )
    }

    @Test
    fun lowerManualChoices_areKept() {
        val config = "seta r_picmip_manual \"1\"\nseta r_picmip \"2\"\nseta r_picmip_bump \"2\"\nseta r_picmip_spec \"3\"\n"
        assertEquals(config, CodTextureQualityCapFix.capTextureQuality(config))
    }

    @Test
    fun automaticTextureQuality_isUntouched() {
        val config = "seta r_picmip_manual \"0\"\nseta r_picmip \"0\"\n"
        assertEquals(config, CodTextureQualityCapFix.capTextureQuality(config))
    }
}
