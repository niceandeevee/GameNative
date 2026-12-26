package com.winlator.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import com.winlator.xenvironment.ImageFs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
class WineUtilsTest {
    private lateinit var context: Context
    private lateinit var container: Container
    private lateinit var rootDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        container = mockk(relaxed = true)
        rootDir = createTempDirectory(prefix = "wine-utils-test").toFile()
        File(rootDir, ".wine/dosdevices").mkdirs()
    }

    @After
    fun tearDown() {
        unmockkAll()
        rootDir.deleteRecursively()
    }

    @Test
    fun createDosdevicesSymlinks_usesCanonicalImageFsRootForZDrive() {
        val imageFs = mockk<ImageFs>()
        val nonCanonicalRoot = File(rootDir, "imagefs/../imagefs-real")
        val canonicalRoot = nonCanonicalRoot.absoluteFile.canonicalPath
        val expectedDosdevicesPath = File(rootDir, ".wine/dosdevices").path

        every { container.rootDir } returns rootDir
        every { container.drives } returns "D:/downloads;E:/storage"
        every { container.drivesIterator() } returns emptyList<Array<String>>()

        mockkStatic(ImageFs::class)
        every { ImageFs.find(context) } returns imageFs
        every { imageFs.rootDir } returns nonCanonicalRoot
        every { imageFs.getWinePath() } returns File(rootDir, "wine").path

        mockkStatic(FileUtils::class)
        every { FileUtils.symlink(any<String>(), any<String>()) } just runs

        WineUtils.createDosdevicesSymlinks(context, container)

        verify { FileUtils.symlink("../drive_c", "$expectedDosdevicesPath/c:") }
        verify { FileUtils.symlink(canonicalRoot, "$expectedDosdevicesPath/z:") }
        // Catch-all drive so host files outside every other drive still get a DOS path (WPF font URIs).
        verify { FileUtils.symlink("/", "$expectedDosdevicesPath/w:") }
    }

    private fun systemReg(start: String?, controlSet: String = "CurrentControlSet"): File = File(rootDir, ".wine/system.reg").apply {
        writeText(
            "WINE REGISTRY Version 2\n;; All keys relative to \\\\Machine\n\n" +
                "[System\\\\$controlSet\\\\Services\\\\winebth] 1700000000\n" +
                "\"DisplayName\"=\"Bluetooth\"\n" +
                (if (start != null) "\"Start\"=dword:$start\n" else "") + "\n",
        )
    }

    @Test
    fun ensureUnusedServicesDisabled_putsAnAutoStartWinebthBackToDisabled() {
        every { container.rootDir } returns rootDir
        val reg = systemReg("00000002")
        WineUtils.ensureUnusedServicesDisabled(container)
        val editor = WineRegistryEditor(reg)
        editor.use { org.junit.Assert.assertEquals(4, it.getDwordValue("System\\CurrentControlSet\\Services\\winebth", "Start")) }
    }

    @Test
    fun ensureUnusedServicesDisabled_leavesADisabledServiceUntouched() {
        every { container.rootDir } returns rootDir
        val reg = systemReg("00000004")
        val before = reg.readText()
        WineUtils.ensureUnusedServicesDisabled(container)
        org.junit.Assert.assertEquals(before, reg.readText())
    }

    @Test
    fun ensureUnusedServicesDisabled_reachesServicesUnderControlSet001() {
        every { container.rootDir } returns rootDir
        val reg = systemReg("00000002", controlSet = "ControlSet001")
        WineUtils.ensureUnusedServicesDisabled(container)
        WineRegistryEditor(reg).use {
            org.junit.Assert.assertEquals(4, it.getDwordValue("System\\ControlSet001\\Services\\winebth", "Start"))
            org.junit.Assert.assertNull(it.getDwordValue("System\\CurrentControlSet\\Services\\winebth", "Start", null))
        }
    }

    @Test
    fun changeServicesStatus_disablesServicesUnderControlSet001() {
        every { container.rootDir } returns rootDir
        val reg = systemReg("00000002", controlSet = "ControlSet001")
        WineUtils.changeServicesStatus(container, true)
        WineRegistryEditor(reg).use {
            org.junit.Assert.assertEquals(4, it.getDwordValue("System\\ControlSet001\\Services\\winebth", "Start"))
        }
        org.junit.Assert.assertFalse(reg.readText().contains("CurrentControlSet"))
    }

    @Test
    fun ensureUnusedServicesDisabled_removesTheRootWinebthDevice() {
        every { container.rootDir } returns rootDir
        val reg = File(rootDir, ".wine/system.reg").apply {
            writeText(
                "WINE REGISTRY Version 2\n;; All keys relative to \\\\Machine\n\n" +
                    "[System\\\\ControlSet001\\\\Enum\\\\ROOT\\\\WINE\\\\WINEBTH] 1700000000\n\"Service\"=\"winebth\"\n\n" +
                    "[System\\\\ControlSet001\\\\Enum\\\\ROOT\\\\WINE\\\\WINEBTH\\\\Device Parameters] 1700000000\n\n" +
                    "[System\\\\ControlSet001\\\\Enum\\\\ROOT\\\\WINE\\\\WINEBUS] 1700000000\n\"Service\"=\"winebus\"\n\n",
            )
        }
        WineUtils.ensureUnusedServicesDisabled(container)
        val text = reg.readText()
        org.junit.Assert.assertFalse(text.contains("WINEBTH"))
        org.junit.Assert.assertTrue(text.contains("WINEBUS"))
    }

    @Test
    fun removeStaleRegistrySaveTemp_deletesOnlyTheTempFile() {
        every { container.rootDir } returns rootDir
        every { container.basePrefix } returns ""
        val temp = File(rootDir, ".wine/savereg.tmp").apply { writeText("partial") }
        val reg = File(rootDir, ".wine/system.reg").apply { writeText("WINE REGISTRY Version 2\n") }
        WineUtils.removeStaleRegistrySaveTemp(container)
        org.junit.Assert.assertFalse(temp.exists())
        org.junit.Assert.assertTrue(reg.exists())
    }

    @Test
    fun ensureUnusedServicesDisabled_turnsTheEventLogOff() {
        every { container.rootDir } returns rootDir
        val reg = File(rootDir, ".wine/system.reg").apply {
            writeText(
                "WINE REGISTRY Version 2\n;; All keys relative to \\\\Machine\n\n" +
                    "[System\\\\ControlSet001\\\\Services\\\\Eventlog] 1700000000\n\"Start\"=dword:00000002\n\n",
            )
        }
        WineUtils.ensureUnusedServicesDisabled(container)
        WineRegistryEditor(reg).use {
            org.junit.Assert.assertEquals(4, it.getDwordValue("System\\ControlSet001\\Services\\Eventlog", "Start"))
        }
    }
}
