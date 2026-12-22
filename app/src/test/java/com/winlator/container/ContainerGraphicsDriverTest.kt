package com.winlator.container

import app.gamenative.utils.BestConfigService
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContainerGraphicsDriverTest {

    private fun load(graphicsDriver: String, graphicsDriverConfig: String = "vkMaxVersion=1.3"): JSONObject {
        val data = JSONObject()
            .put("graphicsDriver", graphicsDriver)
            .put("graphicsDriverConfig", graphicsDriverConfig)
        Container.checkObsoleteOrMissingProperties(data)
        return data
    }

    @Test
    fun `removed drivers load as the default Wrapper driver and config`() {
        for (driver in listOf("vortek", "virgl", "llvmpipe", "zink", "adreno", "sd-8-elite", "sd-8-elite-2.1-22.2.5", "Wrapper-gamenative")) {
            val data = load(driver)
            assertEquals(driver, Container.getDefaultGraphicsDriver(), data.getString("graphicsDriver"))
            assertEquals(driver, Container.getDefaultGraphicsDriverConfig(), data.getString("graphicsDriverConfig"))
        }
    }

    @Test
    fun `kept drivers are left as saved`() {
        for (driver in listOf("Wrapper", "Wrapper-v2", "Wrapper-leegao", "Wrapper-legacy", "turnip")) {
            val data = load(driver, "version=System")
            assertEquals(driver, data.getString("graphicsDriver"))
            assertEquals("version=System", data.getString("graphicsDriverConfig"))
        }
        assertEquals("turnip", load("turnip-zink").getString("graphicsDriver"))
    }

    @Test
    fun `saved preferences map removed drivers to Wrapper with the default config`() {
        for (driver in listOf("vortek", "VirGL", "sd-8-elite-800.51", "adreno", "wrapper-gamenative")) {
            assertEquals(driver, Container.getDefaultGraphicsDriver(), Container.migrateGraphicsDriver(driver))
            assertEquals(
                driver,
                Container.getDefaultGraphicsDriverConfig(),
                Container.migrateGraphicsDriverConfig(driver, "vkMaxVersion=1.3"),
            )
        }
        assertEquals("Wrapper-v2", Container.migrateGraphicsDriver("Wrapper-v2"))
        assertEquals("version=System", Container.migrateGraphicsDriverConfig("Wrapper", "version=System"))
    }

    @Test
    fun `best configs with a removed driver get Wrapper with the default config`() {
        val removed = BestConfigService.migrateRemovedGraphicsDriver(
            JSONObject().put("graphicsDriver", "sd-8-elite").put("graphicsDriverConfig", "adrenotoolsDriver=vulkan.adreno.so"),
        )
        assertEquals(Container.getDefaultGraphicsDriver(), removed.getString("graphicsDriver"))
        assertEquals(Container.getDefaultGraphicsDriverConfig(), removed.getString("graphicsDriverConfig"))

        val noConfig = BestConfigService.migrateRemovedGraphicsDriver(JSONObject().put("graphicsDriver", "vortek"))
        assertEquals(Container.getDefaultGraphicsDriverConfig(), noConfig.getString("graphicsDriverConfig"))

        val kept = BestConfigService.migrateRemovedGraphicsDriver(
            JSONObject().put("graphicsDriver", "Wrapper").put("graphicsDriverConfig", "version=System"),
        )
        assertEquals("Wrapper", kept.getString("graphicsDriver"))
        assertEquals("version=System", kept.getString("graphicsDriverConfig"))

        val absent = BestConfigService.migrateRemovedGraphicsDriver(JSONObject().put("dxwrapper", "dxvk"))
        assertEquals(false, absent.has("graphicsDriver"))
    }
}
