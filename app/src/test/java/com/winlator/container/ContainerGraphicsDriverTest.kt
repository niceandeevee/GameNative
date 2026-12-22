package com.winlator.container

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
}
