package app.gamenative.utils

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WineMonoTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fragments = ".mono-wine-mono-11.0.0-x86.msi"
    private val sections = "[Software\\\\Wine\\\\Mono] 1\n\"ProductName\"=\"Wine Mono Runtime\"\n\n"

    private fun base(proton: String) = File(tmp.root, "$proton/base_prefix/.wine").apply {
        mkdirs()
        File(this, "system.reg").writeText("WINE REGISTRY Version 2\n\n[Own] 1\n\"a\"=\"b\"\n")
        File(this, "user.reg").writeText("WINE REGISTRY Version 2\n")
    }

    private fun withMono(proton: String, dll: String, time: Long) = base(proton).also { wine ->
        File(wine, "drive_c/windows/mono/mono-2.0/bin/libmono-2.0-x86.dll").apply { parentFile!!.mkdirs() }.writeText(dll)
        File(wine, "drive_c/windows/Microsoft.NET/Framework/v2.0.50727/csc.exe").apply { parentFile!!.mkdirs() }.writeText("csc")
        File(wine.parentFile, "$fragments/system.reg").apply { parentFile!!.mkdirs() }.writeText(sections)
        File(wine.parentFile, fragments).setLastModified(time)
    }

    @Test
    fun `takes Mono from the newest Proton for the same kind of CPU`() {
        val target = base("proton-11.0-3-arm64ec-tuned-12")
        assertNull(WineMono.donorFor(target, fragments))
        withMono("proton-9.0-x86_64", "x64", 3_000_000)
        assertNull(WineMono.donorFor(target, fragments))
        withMono("proton-11.0-3-arm64ec-tuned-10", "ten", 1_000_000)
        val newest = withMono("proton-11.0-3-arm64ec-tuned-11", "eleven", 2_000_000)
        // Cut off before it was complete
        base("proton-11.0-3-arm64ec-tuned-9").resolve("drive_c/windows/mono/mono-2.0").mkdirs()
        assertEquals(newest, WineMono.donorFor(target, fragments))
    }

    @Test
    fun `copies the files and the registry, and marks it complete last`() {
        val donor = withMono("proton-11.0-3-arm64ec-tuned-11", "eleven", 2_000_000)
        val target = base("proton-11.0-3-arm64ec-tuned-12")
        val fragmentDir = File(target.parentFile, fragments)

        assertTrue(WineMono.copyFromBase(donor, target, fragmentDir))

        assertEquals("eleven", File(target, "drive_c/windows/mono/mono-2.0/bin/libmono-2.0-x86.dll").readText())
        assertTrue(File(target, "drive_c/windows/Microsoft.NET/Framework/v2.0.50727/csc.exe").isFile)
        val registry = File(target, "system.reg").readText()
        assertTrue(registry, registry.contains("[Own]") && registry.contains("Wine Mono Runtime"))
        assertTrue(WineMono.isRegistered(target))
        assertEquals("disable", File(target, ".update-timestamp").readText())
        assertEquals(sections, File(fragmentDir, "system.reg").readText())
        assertFalse(File(fragmentDir.path + ".tmp").exists())
    }

    @Test
    fun `installs normally when there is no registry to add to`() {
        val donor = withMono("proton-11.0-3-arm64ec-tuned-11", "eleven", 2_000_000)
        val target = base("proton-11.0-3-arm64ec-tuned-12")
        File(target, "system.reg").delete()
        val fragmentDir = File(target.parentFile, fragments)
        assertFalse(WineMono.copyFromBase(donor, target, fragmentDir))
        assertFalse(fragmentDir.exists())
    }
}
