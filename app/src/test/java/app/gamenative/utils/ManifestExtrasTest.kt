package app.gamenative.utils

import app.gamenative.utils.downloader.DXWrapperDownloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestExtrasTest {
    private fun entry(id: String) = ManifestEntry(id = id, name = id, url = "https://example.invalid/$id.zip")

    @Test
    fun extrasAreAppendedToTheirType() {
        val base = ManifestData(1, "x", mapOf("driver" to listOf(entry("A"))))
        val extras = ManifestData(1, "y", mapOf("driver" to listOf(entry("B")), "vkd3d" to listOf(entry("3.2"))))
        val merged = ManifestRepository.mergeExtras(base, extras)
        assertEquals(listOf("B", "A"), merged.items["driver"]!!.map { it.id })
        assertTrue(merged.items["driver"]!![0].pinned)
        assertFalse(merged.items["driver"]!![1].pinned)
        assertEquals(listOf("3.2"), merged.items["vkd3d"]!!.map { it.id })
        assertEquals(1, merged.version)
        assertEquals("x", merged.updatedAt)
    }

    @Test
    fun fetchedEntryWinsOverExtraWithSameId() {
        val fetched = entry("Turnip X").copy(url = "https://fetched.invalid/x.zip")
        val base = ManifestData(1, "x", mapOf("driver" to listOf(fetched)))
        val extras = ManifestData(1, "y", mapOf("driver" to listOf(entry("turnip x"))))
        val merged = ManifestRepository.mergeExtras(base, extras)
        assertEquals(listOf(fetched), merged.items["driver"])
    }

    @Test
    fun emptyExtrasReturnBase() {
        val base = ManifestData(1, "x", mapOf("driver" to listOf(entry("A"))))
        assertSame(base, ManifestRepository.mergeExtras(base, ManifestData.empty()))
    }

    @Test
    fun onlyMirrorUrlsUseTheMirrorDownload() {
        assertTrue(DXWrapperDownloader.isGameNativeHosted("https://downloads.gamenative.app/dxwrapper/vkd3d-2.14.1.tzst"))
        assertTrue(DXWrapperDownloader.isGameNativeHosted(""))
        assertFalse(
            DXWrapperDownloader.isGameNativeHosted(
                "https://github.com/niceandeevee/GameNative/releases/download/components-2026-12/vkd3d-3.2.tzst",
            ),
        )
    }

    @Test
    fun pinnedEntriesComeFirstInVersionLists() {
        val upstream = entry("2611-gn-13")
        val ours = entry("2612-full-lto-1").copy(pinned = true)
        val list = ManifestComponentHelper.buildVersionOptionList(listOf("base"), listOf("2611-gn-9", "2612-full-lto-1"), listOf(ours, upstream))
        assertEquals(listOf("2612-full-lto-1", "base", "2611-gn-9", "2611-gn-13"), list.ids)
        assertEquals(listOf(false, false, false, true), list.muted)
    }
}
