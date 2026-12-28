package com.winlator.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DXVKHelperTest {
    @Test
    fun configFileHasOneOptionPerLine() {
        assertEquals(
            "dxgi.maxDeviceMemory = 1024\nd3d9.maxAvailableMemory = 1024\n",
            DXVKHelper.toConfigFileContent("dxgi.maxDeviceMemory = 1024; d3d9.maxAvailableMemory = 1024"),
        )
    }

    /** The section must come last: every option after it would hold for Battle.net alone. */
    @Test
    fun launcherLimitIsASectionAfterTheGamesOptions() {
        assertEquals(
            "dxgi.maxDeviceMemory = 1024\n[Battle.net.exe]\ndxgi.maxFrameRate = 60\nd3d9.maxFrameRate = 60\n",
            DXVKHelper.toConfigFileContent("dxgi.maxDeviceMemory = 1024" + DXVKHelper.LAUNCHER_OPTIONS),
        )
    }

    @Test
    fun winePathIsRelativeToTheImagefsDrive() {
        val root = Files.createTempDirectory("imagefs").toFile()
        val file = File(root, "home/xuser/.config/dxvk.conf")
        assertEquals("Z:\\home\\xuser\\.config\\dxvk.conf", DXVKHelper.toWinePath(root, file))
        root.deleteRecursively()
    }

    @Test
    fun winePathOutsideImagefsUsesTheRootCatchAllDrive() {
        val root = Files.createTempDirectory("imagefs").toFile()
        val outside = Files.createTempDirectory("other").toFile()
        assertEquals("W:" + outside.canonicalPath.replace('/', '\\'), DXVKHelper.toWinePath(root, outside))
        root.deleteRecursively()
        outside.deleteRecursively()
    }

    @Test
    fun writesOptionsAndRemovesFileWhenNoneLeft() {
        val dir = Files.createTempDirectory("dxvk").toFile()
        val file = File(dir, ".config/dxvk.conf")

        DXVKHelper.writeConfigFile(file, "d3d9.maxAvailableMemory = 1024")
        assertEquals("d3d9.maxAvailableMemory = 1024\n", file.readText())

        DXVKHelper.writeConfigFile(file, "")
        assertFalse(file.exists())
        dir.deleteRecursively()
    }

    @Test
    fun compilerThreadsLeaveTwoCoresAndNeverDropBelowOne() {
        assertEquals(6, DXVKHelper.defaultCompilerThreads(8))
        assertEquals(1, DXVKHelper.defaultCompilerThreads(2))
        assertEquals(1, DXVKHelper.defaultCompilerThreads(1))
    }

    @Test
    fun videoMemorySettingReachesDirectX12Games() {
        val env = com.winlator.core.envvars.EnvVars()
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        DXVKHelper.setVKD3DEnvVars(context, KeyValueSet("maxDeviceMemory=0"), env)
        assertEquals("", env.get("DXVK_CONFIG"))
        DXVKHelper.setVKD3DEnvVars(context, KeyValueSet("maxDeviceMemory=4096"), env)
        assertEquals("dxgi.maxDeviceMemory = 4096; dxgi.maxSharedMemory = 4096", env.get("DXVK_CONFIG"))
    }

    /** An option from the app wins over DXVK's own list, so the default leaves out what that list limits for some games. */
    @Test
    fun defaultVideoMemoryLeavesDxvksOwnLimitsInPlace() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val file = File(com.winlator.xenvironment.ImageFs.find(context).config_path + "/dxvk.conf")

        val default = com.winlator.core.envvars.EnvVars()
        DXVKHelper.setEnvVars(context, KeyValueSet("version=2.7.1,maxDeviceMemory=4096"), default)
        assertFalse(default.get("DXVK_CONFIG").contains("Memory"))
        val lines = file.readLines()
        assertFalse(lines.any { it.startsWith("d3d9.maxAvailableMemory") })
        assertEquals("dxgi.maxDeviceMemory = 4096", lines.first { "maxDeviceMemory" in it })
        assertEquals("dxgi.maxDeviceMemory = 128", lines[lines.indexOf("[GTAIV.exe]") + 1])
        assertEquals("dxgi.maxFrameRate = 60", lines[lines.indexOf("[Battle.net.exe]") + 1])

        val chosen = com.winlator.core.envvars.EnvVars()
        DXVKHelper.setEnvVars(context, KeyValueSet("version=2.7.1,maxDeviceMemory=512"), chosen)
        assertEquals(true, chosen.get("DXVK_CONFIG").contains("d3d9.maxAvailableMemory = 512"))
        assertFalse(file.readText().contains("GTAIV"))
    }
}
