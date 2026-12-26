package app.gamenative.utils

import com.winlator.core.DefaultVersion
import com.winlator.core.KeyValueSet
import com.winlator.fexcore.FEXCorePreset
import org.junit.Assert.assertEquals
import com.winlator.container.Container
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeedDefaultsUpdateTest {
    @get:Rule
    val tmp = TemporaryFolder()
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

    private fun container() = Container("TEST_1").apply {
        setRootDir(tmp.newFolder())
        fexCorePreset = FEXCorePreset.STABILITY
        cpuList = Container.getAllCPUList()
    }

    @Test
    fun appliesOnceAndLaterChoicesStay() {
        val c = container()
        SpeedDefaultsUpdate.apply(c)
        assertEquals(FEXCorePreset.PERFORMANCE, c.fexCorePreset)
        assertNull(c.getCPUList(false))
        c.fexCorePreset = FEXCorePreset.STABILITY
        SpeedDefaultsUpdate.apply(c)
        assertEquals(FEXCorePreset.STABILITY, c.fexCorePreset)
    }

    @Test
    fun aChoiceMadeBeforeTheUpdateRunsStays() {
        val c = container()
        val before = SpeedDefaultsUpdate.settings(c)
        c.fexCorePreset = FEXCorePreset.COMPATIBILITY
        SpeedDefaultsUpdate.keepChanges(c, before)
        SpeedDefaultsUpdate.apply(c)
        assertEquals(FEXCorePreset.COMPATIBILITY, c.fexCorePreset)
        assertNull(c.getCPUList(false))
    }

    private fun updated(wine: String) = container().apply {
        SpeedDefaultsUpdate.apply(this)
        wineVersion = wine
        putExtra("tunedProtonUpdate", null)
    }

    @Test
    fun theNewerTunedProtonReplacesThePreviousOneOnce() {
        val previous = ContainerUtils.PROTON_TUNED_PREVIOUS
        val default = DefaultVersion.WINE_VERSION
        DefaultVersion.WINE_VERSION = ContainerUtils.PROTON_TUNED
        try {
            val c = updated(previous)
            SpeedDefaultsUpdate.apply(c)
            assertEquals(ContainerUtils.PROTON_TUNED, c.wineVersion)
            c.wineVersion = previous
            SpeedDefaultsUpdate.apply(c)
            assertEquals(previous, c.wineVersion)

            val older = updated("proton-11.0-3-arm64ec-tuned-7")
            older.putExtra("speedDefaultsKept", "wine") // picked by hand while it was the newest
            SpeedDefaultsUpdate.apply(older)
            assertEquals(ContainerUtils.PROTON_TUNED, older.wineVersion)

            val other = updated("proton-11.0-3-arm64ec-tuned-6")
            SpeedDefaultsUpdate.apply(other)
            assertEquals("proton-11.0-3-arm64ec-tuned-6", other.wineVersion)

            val chosen = updated("proton-11.0-3-arm64ec-tuned-6")
            val before = SpeedDefaultsUpdate.settings(chosen)
            chosen.wineVersion = previous
            SpeedDefaultsUpdate.keepChanges(chosen, before)
            SpeedDefaultsUpdate.apply(chosen)
            assertEquals(previous, chosen.wineVersion)
        } finally {
            DefaultVersion.WINE_VERSION = default
        }
    }

    @Test
    fun theNewerTunedDxvkAndFexReplaceThePreviousOnesOnce() {
        val oldDxvk = ContainerUtils.DXVK_TUNED_PREVIOUS
        val oldFex = ContainerUtils.FEXCORE_TUNED_PREVIOUS
        fun dxvk(c: Container) = KeyValueSet(c.dxWrapperConfig).get("version")
        fun old() = container().apply {
            dxWrapperConfig = "version=$oldDxvk,async=1"
            fexCoreVersion = oldFex
        }
        val defaults = DefaultVersion.DXVK to DefaultVersion.FEXCORE
        try {
            DefaultVersion.DXVK = "2.7.1-gplasync"
            DefaultVersion.FEXCORE = ContainerUtils.FEXCORE_GENERIC
            val otherCpu = old()
            SpeedDefaultsUpdate.apply(otherCpu)
            assertEquals(oldDxvk to oldFex, dxvk(otherCpu) to otherCpu.fexCoreVersion)

            DefaultVersion.DXVK = ContainerUtils.DXVK_TUNED
            DefaultVersion.FEXCORE = ContainerUtils.FEXCORE_TUNED
            val c = old()
            SpeedDefaultsUpdate.apply(c)
            assertEquals(ContainerUtils.DXVK_TUNED to ContainerUtils.FEXCORE_TUNED, dxvk(c) to c.fexCoreVersion)
            assertEquals("1", KeyValueSet(c.dxWrapperConfig).get("async"))
            c.dxWrapperConfig = "version=$oldDxvk"
            c.fexCoreVersion = oldFex
            SpeedDefaultsUpdate.apply(c)
            assertEquals(oldDxvk to oldFex, dxvk(c) to c.fexCoreVersion)

            val chosen = container().apply { fexCoreVersion = "2611-gn-9" }
            val before = SpeedDefaultsUpdate.settings(chosen)
            chosen.dxWrapperConfig = "version=$oldDxvk"
            chosen.fexCoreVersion = oldFex
            SpeedDefaultsUpdate.keepChanges(chosen, before)
            SpeedDefaultsUpdate.apply(chosen)
            assertEquals(oldDxvk to oldFex, dxvk(chosen) to chosen.fexCoreVersion)
        } finally {
            DefaultVersion.DXVK = defaults.first
            DefaultVersion.FEXCORE = defaults.second
        }
    }

    @Test
    fun gamesWithoutAVideoMemoryLimitGetOneOnce() {
        fun limit(c: Container) = KeyValueSet(c.dxWrapperConfig).get("maxDeviceMemory")
        val c = container().apply { dxWrapperConfig = "version=2.7.1,maxDeviceMemory=0" }
        SpeedDefaultsUpdate.apply(c)
        assertEquals("4096", limit(c))
        c.dxWrapperConfig = "version=2.7.1,maxDeviceMemory=0"
        SpeedDefaultsUpdate.apply(c)
        assertEquals("0", limit(c))

        val fixed = container().apply { dxWrapperConfig = "version=2.7.1,maxDeviceMemory=1024" }
        SpeedDefaultsUpdate.apply(fixed)
        assertEquals("1024", limit(fixed))

        val chosen = container().apply { dxWrapperConfig = "version=2.7.1,maxDeviceMemory=2048" }
        val before = SpeedDefaultsUpdate.settings(chosen)
        chosen.dxWrapperConfig = "version=2.7.1,maxDeviceMemory=0"
        SpeedDefaultsUpdate.keepChanges(chosen, before)
        SpeedDefaultsUpdate.apply(chosen)
        assertEquals("0", limit(chosen))
    }
}
