package app.gamenative.utils

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class ManifestEntry(
    val id: String,
    val name: String,
    val url: String,
    val variant: String? = null,
    val arch: String? = null,
    /** One of this build's own components (manifest_extras.json): listed before the shared upstream ones. */
    @Transient val pinned: Boolean = false,
)

@Serializable
data class ManifestData(
    val version: Int?,
    val updatedAt: String?,
    val items: Map<String, List<ManifestEntry>>,
) {
    companion object {
        fun empty(): ManifestData = ManifestData(null, null, emptyMap())
    }
}

object ManifestContentTypes {
    const val DRIVER = "driver"
    const val DXVK = "dxvk"
    const val VKD3D = "vkd3d"
    const val FEXCORE = "fexcore"
    const val WINE = "wine"
    const val PROTON = "proton"
}
