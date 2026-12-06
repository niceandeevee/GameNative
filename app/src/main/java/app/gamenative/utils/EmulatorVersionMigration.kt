package app.gamenative.utils

import android.content.Context
import com.winlator.container.Container
import com.winlator.core.DefaultVersion
import timber.log.Timber

/**
 * This build runs games only through FEX under arm64ec Wine. A container still set to x86_64 Wine
 * (which needed Box64), a non-bionic variant, or a FEX build that is neither bundled, installed nor
 * installable from the manifest is moved to the current defaults before the launch installs
 * whatever the container references. The Wine change makes the launch set the prefix up again.
 */
object EmulatorVersionMigration {

    /** True when [wineVersion] is a Wine build FEX can run, i.e. an arm64ec one. */
    fun isSupportedWine(wineVersion: String?): Boolean =
        wineVersion?.contains("arm64ec", ignoreCase = true) == true

    suspend fun apply(context: Context, container: Container) {
        try {
            var changed = false

            if (!isSupportedWine(container.wineVersion)) {
                Timber.i("Wine ${container.wineVersion} needs Box64, moving container ${container.id} to ${DefaultVersion.WINE_VERSION}")
                container.wineVersion = DefaultVersion.WINE_VERSION
                changed = true
            }
            if (!container.containerVariant.equals(Container.BIONIC, ignoreCase = true)) {
                Timber.i("Moving container ${container.id} from ${container.containerVariant} to ${Container.BIONIC}")
                container.containerVariant = Container.BIONIC
                changed = true
            }

            val fex = container.fexCoreVersion.orEmpty()
            val fexAvailable = fex.isNotEmpty() && (
                runCatching { context.assets.open("fexcore/fexcore-$fex.tzst").close() }.isSuccess ||
                    ManifestComponentHelper.versionExists(
                        fex,
                        ManifestComponentHelper.loadInstalledContentLists(context).installed.fexcore,
                    ) ||
                    ManifestComponentHelper.versionExists(
                        fex,
                        runCatching { ManifestRepository.loadManifest(context) }.getOrNull()
                            ?.items?.get(ManifestContentTypes.FEXCORE).orEmpty().map { it.id },
                    )
                )
            if (!fexAvailable) {
                Timber.i("FEXCore '$fex' is not available, moving container ${container.id} to ${DefaultVersion.FEXCORE}")
                container.fexCoreVersion = DefaultVersion.FEXCORE
                changed = true
            }

            if (changed) container.saveData()
        } catch (e: Exception) {
            Timber.w(e, "Emulator version migration failed for container ${container.id}")
        }
    }
}
