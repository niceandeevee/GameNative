package app.gamenative.utils

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestExtrasAssetTest {
    @Test
    fun bundledExtrasParseAndMerge() {
        val text = listOf("src/main/assets/manifest_extras.json", "app/src/main/assets/manifest_extras.json")
            .map(::File).first { it.isFile }.readText()
        val extras = ManifestRepository.parseManifest(text)
        assertNotNull(extras)
        val base = ManifestData(1, "x", mapOf("proton" to listOf(ManifestEntry("proton-11.0-3-arm64ec-6", "p", "u", "bionic"))))
        val merged = ManifestRepository.mergeExtras(base, extras!!)
        println(merged.items.mapValues { e -> e.value.map { it.id } })
        assertTrue(merged.items["proton"]!!.any { it.id == ContainerUtils.PROTON_TUNED })
        assertTrue(merged.items["dxvk"]!!.any { it.id == ContainerUtils.DXVK_TUNED })
        assertTrue(merged.items["fexcore"]!!.any { it.id == ContainerUtils.FEXCORE_TUNED })
    }
}
