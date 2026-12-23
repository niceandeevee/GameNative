package app.gamenative.utils

import com.winlator.core.KeyValueSet
import com.winlator.fexcore.FEXCorePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedDefaultsUpdateTest {
    private val native = ContainerUtils.DXVK_TUNED

    private fun dxvkAfter(version: String, vulkan: String = "1.3") = KeyValueSet(
        SpeedDefaultsUpdate.updatedDxConfig("version=$version,async=1", "vulkanVersion=$vulkan", native),
    ).get("version")

    @Test
    fun protonMovesOnlyWhereTheTunedBuildRuns() {
        val old = "proton-11.0-3-arm64ec-tuned-6"
        assertEquals(ContainerUtils.PROTON_TUNED, SpeedDefaultsUpdate.updatedWine(old, ContainerUtils.PROTON_TUNED))
        assertEquals(old, SpeedDefaultsUpdate.updatedWine(old, ContainerUtils.PROTON_GENERIC))
    }

    @Test
    fun dxvk26And27MoveToTheNativeBuild() {
        for (old in listOf("2.6.1-gplasync", "2.7.1", "2.7.1-gplasync", "2.7.1-gplasync-arm64ec")) assertEquals(native, dxvkAfter(old))
        for (kept in listOf("3.1.1", "2.4.1-wowfix-1", "2.7.1-1-gplasync-0", "1.10.3")) assertEquals(kept, dxvkAfter(kept))
        assertEquals("2.7.1", dxvkAfter("2.7.1", vulkan = "1.1"))
        assertEquals("", SpeedDefaultsUpdate.updatedDxConfig("", "vulkanVersion=1.3", native))
    }

    @Test
    fun slowerPresetsBecomePerformance() {
        for (old in listOf("STABILITY", "COMPATIBILITY", "INTERMEDIATE", ""))
            assertEquals(FEXCorePreset.PERFORMANCE, SpeedDefaultsUpdate.updatedPreset(old))
        for (kept in listOf("EXTREME", "DENUVO", "CUSTOM-1")) assertEquals(kept, SpeedDefaultsUpdate.updatedPreset(kept))
    }

    @Test
    fun everyCoreMeansNoList() {
        val all = "0,1,2,3,4,5,6,7"
        assertNull(SpeedDefaultsUpdate.updatedCpuList(all, all))
        assertNull(SpeedDefaultsUpdate.updatedCpuList("", all))
        assertEquals("4,5,6,7", SpeedDefaultsUpdate.updatedCpuList("4,5,6,7", all))
    }
}
