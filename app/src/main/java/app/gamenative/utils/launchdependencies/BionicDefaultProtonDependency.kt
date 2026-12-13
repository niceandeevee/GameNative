package app.gamenative.utils.launchdependencies

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.service.SteamService
import app.gamenative.utils.LOADING_PROGRESS_UNKNOWN
import com.winlator.container.Container
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * Ensures the bundled-list arm64ec Proton 9 is downloaded and extracted into opt/<wineVersion> for Bionic.
 * Only runs when container variant is BIONIC and wine version is proton-9.0-arm64ec.
 */
object BionicDefaultProtonDependency : LaunchDependency {
    override fun appliesTo(container: Container, gameSource: GameSource, gameId: Int): Boolean {
        if (container.containerVariant != Container.BIONIC) return false
        val v = container.wineVersion
        return v.contains("proton-9.0-arm64ec")
    }

    override fun isSatisfied(context: Context, container: Container, gameSource: GameSource, gameId: Int): Boolean {
        val protonVersion = container.wineVersion
        val outFile = File(ImageFs.getSharedProtonDir(context), protonVersion)
        val binDir = File(outFile, "bin")
        return binDir.exists() && binDir.isDirectory
    }

    override fun getLoadingMessage(context: Context, container: Container, gameSource: GameSource, gameId: Int): String {
        return when {
            container.wineVersion.contains("proton-9.0-arm64ec") -> "Downloading arm64ec Proton"
            else -> "Extracting Proton"
        }
    }

    override suspend fun install(
        context: Context,
        container: Container,
        callbacks: LaunchDependencyCallbacks,
        gameSource: GameSource,
        gameId: Int,
    ) = coroutineScope {
        val protonVersion = container.wineVersion
        val imageFs = withContext(Dispatchers.IO) { ImageFs.find(context) }
        val archiveName = when {
            protonVersion.contains("proton-9.0-arm64ec") -> "proton-9.0-arm64ec.txz"
            else -> return@coroutineScope
        }

        val outFile = File(ImageFs.getSharedProtonDir(context), protonVersion)
        val binDir = File(outFile, "bin")
        val needsExtract = withContext(Dispatchers.IO) { !binDir.exists() || !binDir.isDirectory }
        if (!needsExtract) return@coroutineScope // already extracted; the archive may have been cleaned up

        if (!withContext(Dispatchers.IO) { SteamService.isFileInstallable(context, archiveName) }) {
            callbacks.setLoadingMessage("Downloading $protonVersion")
            withContext(Dispatchers.IO) {
                SteamService.downloadFile(
                    onDownloadProgress = { callbacks.setLoadingProgress(it) },
                    parentScope = this@coroutineScope,
                    context = context,
                    fileName = archiveName,
                ).await()
            }
        }

        run {
            Timber.i("Extracting $protonVersion to ${outFile.absolutePath}")
            callbacks.setLoadingMessage("Extracting $protonVersion")
            callbacks.setLoadingProgress(LOADING_PROGRESS_UNKNOWN)
            val downloaded = File(imageFs.getFilesDir(), archiveName)
            withContext(Dispatchers.IO) {
                val success = TarCompressorUtils.extract(
                    TarCompressorUtils.Type.XZ,
                    downloaded,
                    outFile,
                )
                if (!success) {
                    throw IllegalStateException("Failed to extract $protonVersion from ${downloaded.absolutePath}")
                }
            }
        }
    }
}
