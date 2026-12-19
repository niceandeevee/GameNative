package app.gamenative.service

import android.content.Context
import app.gamenative.PrefManager
import app.gamenative.utils.StorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object DownloadService {
    @Volatile private var lastUpdateTime: Long = 0
    @Volatile private var downloadDirectoryApps: MutableList<String>? = null
    var baseDataDirPath: String = ""
        private set(value) {
            field = value
        }
    var baseCacheDirPath: String = ""
        private set(value) {
            field = value
        }
    // Base path to the app-specific external storage directory (Android/data/<package>)
    var baseExternalAppDirPath: String = ""
        private set(value) {
            field = value
        }

    // All mounted install target volumes (SD cards, USB, and adopted primary storage), discovered at init.
    // Found off the main thread at app start; a read before that finishes waits for it.
    @Volatile private var externalVolumePathsValue: List<String> = emptyList()
    @Volatile private var externalVolumesReady: CountDownLatch? = null

    val externalVolumePaths: List<String>
        get() {
            externalVolumesReady?.let { latch ->
                try {
                    if (!latch.await(VOLUME_SCAN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                        Timber.w("External volume scan still running, using the volumes found so far")
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            return externalVolumePathsValue
        }

    private const val VOLUME_SCAN_WAIT_SECONDS = 15L

    fun populateDownloadService(context: Context) {
        baseDataDirPath = context.dataDir.path
        baseCacheDirPath = context.cacheDir.path
        // Prefer the parent of external files dir (Android/data/<package>) so we can create siblings of /files
        val extFiles = context.getExternalFilesDir(null)
        baseExternalAppDirPath = extFiles?.parentFile?.path ?: ""

        // Only rewrites the pref when it still names an Android/data path, so after the first run this is a string check
        migrateExternalStoragePath()

        // The volume walk touches every mounted volume (and may create dirs on them); keep it off the main thread
        val latch = CountDownLatch(1)
        externalVolumesReady = latch
        val appContext = context.applicationContext ?: context
        Thread({
            try {
                val appFilesDirs = StorageUtils.getExternalInstallTargets(appContext)
                // both layouts per volume: legacy Android/data (existing installs) + public root (new installs)
                externalVolumePathsValue = appFilesDirs
                    .flatMap { dir -> listOfNotNull(dir.absolutePath, StorageUtils.publicInstallRoot(dir)?.absolutePath) }
                    .distinct()
            } catch (e: Exception) {
                Timber.e(e, "External volume scan failed")
            } finally {
                latch.countDown()
            }
        }, "external-volume-scan").start()
    }

    // Android/data paths pay a ~1000x FUSE metadata penalty (MediaProvider disables kernel
    // caching there); repoint the install pref at the public root so new installs avoid it
    private fun migrateExternalStoragePath() {
        val pref = PrefManager.externalStoragePath
        if (pref.isBlank() || !pref.contains("/Android/data/")) return
        val public = StorageUtils.publicInstallRoot(File(pref)) ?: return
        if (StorageUtils.ensureInstallRoot(public)) {
            Timber.i("Migrating external install root from $pref to ${public.absolutePath}")
            PrefManager.externalStoragePath = public.absolutePath
        }
    }

    @Synchronized
    fun invalidateCache() {
        lastUpdateTime = 0
    }

    @Synchronized
    fun getDownloadDirectoryApps (): MutableList<String> {
        // What apps have folders in the download area?
        // Isn't checking for "complete" marker - incomplete is accepted

        // Only update if cache is over N milliseconds old
        val time = System.currentTimeMillis()
        if (lastUpdateTime < (time - 5 * 1000) || lastUpdateTime > time) {
            lastUpdateTime = time

            // scan all install paths, deduplicate across volumes
            val dirs = mutableSetOf<String>()
            for (installPath in SteamService.allInstallPaths) {
                dirs += getSubdirectories(installPath)
            }

            downloadDirectoryApps = dirs.toMutableList()
        }

        return downloadDirectoryApps ?: mutableListOf()
    }

    private fun getSubdirectories (path: String): MutableList<String> {
        // Names of immediate subdirectories
        val subDir = File(path).list() { dir, name -> File(dir, name).isDirectory}
        if (subDir == null) {
            return emptyList<String>().toMutableList()
        }
        return subDir.toMutableList()
    }

    fun getSizeFromStoreDisplay (appId: Int, branch: String = "public"): String {
        val depots = SteamService.getDownloadableDepots(appId)
        val installBytes = depots.values.sumOf { (it.manifests[branch] ?: it.manifests["public"])?.size ?: 0L }
        return StorageUtils.formatBinarySize(installBytes)
    }

    suspend fun getSizeOnDiskDisplay (appId: Int, setResult: (String) -> Unit) {
        // Outputs "3.76GiB" etc to the result lambda without locking up the main thread
        withContext(Dispatchers.IO) {
            // Do it async
            if (SteamService.isAppInstalled(appId)) {
                val appSizeText = StorageUtils.formatBinarySize(
                    StorageUtils.getFolderSize(SteamService.getAppDirPath(appId))
                )

                Timber.d("Finding $appId size on disk $appSizeText")
                setResult(appSizeText)
            }
        }
    }
}
