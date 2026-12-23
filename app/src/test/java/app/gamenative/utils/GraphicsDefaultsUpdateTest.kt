package app.gamenative.utils

import com.winlator.core.DefaultVersion
import com.winlator.core.KeyValueSet
import com.winlator.core.envvars.EnvVars
import org.junit.Assert.assertEquals
import org.junit.Test

class GraphicsDefaultsUpdateTest {
    private val driver = "vulkanVersion=1.3,presentMode=mailbox"

    private fun versionAfter(version: String, driverConfig: String = driver): String {
        val config = GraphicsDefaultsUpdate.updatedDxConfig("version=$version,framerate=0,async=1", driverConfig)
        assertEquals("1", KeyValueSet(config).get("async"))
        return KeyValueSet(config).get("version")
    }

    @Test
    fun oldDxvkMovesToTheDefault() {
        for (old in listOf("async-1.10.3", "1.9.2", "1.11.1-sarek", "2.4.1", "2.4.1-gplasync"))
            assertEquals(DefaultVersion.DXVK, versionAfter(old))
    }

    @Test
    fun newerPinnedAndUnreadableVersionsStay() {
        for (kept in listOf("2.6.1-gplasync", "2.7.1-gplasync-arm64ec", "3.1.1", "2.7.1-1-gplasync-0", "2.4.1-wowfix-1", "custom"))
            assertEquals(kept, versionAfter(kept))
        assertEquals("", GraphicsDefaultsUpdate.updatedDxConfig("", driver))
    }

    @Test
    fun dxvkStaysWhereVulkanIsHeldBelow13() {
        assertEquals("1.10.3", versionAfter("1.10.3", "vulkanVersion=1.1,presentMode=mailbox"))
    }

    @Test
    fun onlyTheOldEnvironmentValuesChange() {
        val env = EnvVars(GraphicsDefaultsUpdate.updatedEnvVars(
            "MESA_SHADER_CACHE_MAX_SIZE=512MB MESA_VK_WSI_PRESENT_MODE=immediate PULSE_LATENCY_MSEC=144", driver))
        assertEquals("1GB", env.get("MESA_SHADER_CACHE_MAX_SIZE"))
        assertEquals("mailbox", env.get("MESA_VK_WSI_PRESENT_MODE"))
        assertEquals("144", env.get("PULSE_LATENCY_MSEC"))

        val own = "MESA_SHADER_CACHE_MAX_SIZE=2GB MESA_VK_WSI_PRESENT_MODE=fifo"
        assertEquals(own, GraphicsDefaultsUpdate.updatedEnvVars(own, driver))
    }

    @Test
    fun immediateStaysWhenTheSettingsAskForIt() {
        val env = "MESA_VK_WSI_PRESENT_MODE=immediate"
        assertEquals(env, GraphicsDefaultsUpdate.updatedEnvVars(env, "vulkanVersion=1.3,presentMode=immediate"))
    }
}
