package app.gamenative.utils

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.events.AndroidEvent
import app.gamenative.mods.WindowsTargetNamespace
import com.winlator.container.Container
import com.winlator.container.ContainerOverlay
import com.winlator.contents.ContentsManager
import com.winlator.core.ProcessHelper
import com.winlator.core.envvars.EnvVars
import com.winlator.fexcore.FEXCoreManager
import com.winlator.fexcore.FEXCorePresetManager
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.components.BionicProgramLauncherComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FEX code caches compiled on the device from its own code maps (FexCodeMaps). After a session the
 * maps FEX wrote are moved into an inbox, merged into one cumulative map per image (a session that
 * loaded a cache records only the misses, so the union is what the cache must cover), and the pack's
 * FEXOfflineCompiler runs under the session's own launcher environment, through `wine cmd /c` on a
 * batch file in the prefix. That build runs in the background right after a session; when the app went
 * to the background meanwhile, it goes on once the app is open again and no game runs. The booting
 * screen builds only large images that have no cache at all ([preLaunchImages], with a Skip button);
 * the rest waits for the build after that session. Wine's own 32-bit DLLs are cached too
 * ([wineBuiltinStamp]). Each image is recompiled only when its cumulative map grew by
 * [REBUILD_GROWTH_PERCENT]; a new FEX build or FEX setting deletes every cache, because FEX does not
 * check that a cache matches the build that loads it.
 *
 * Adapted from upstream GameNative (#2358, #2416, #2517) without the code map upload: nothing leaves the device.
 */
object FexCodeCaches {

    private const val TAG = "FexCodeCache"
    private const val FEX_DIR = ".wine/drive_c/users/xuser/AppData/Local/fex-emu"
    private const val WIN_WORK_DIR = "C:\\users\\xuser\\AppData\\Local\\fex-emu\\gamenative"
    private const val STATE_FILE = ".gamenative/fex-codecache.json"

    // The compiler's output for the last run with failures, added to every exported app log: logcat had
    // already dropped it by the time a log was exported.
    private const val FAILURE_REPORT = "fex-codecache-failures.txt"
    private const val REPORT_LINES_PER_IMAGE = 40

    // FEXOfflineCompiler names caches <image>-<file id>-<config id> and always writes config id 0.
    private const val CACHE_SUFFIX = "-0000000000000000"

    // About 1,250 blocks a second on a Snapdragon 8 Gen 2, so this covers maps far larger than the
    // biggest seen (327k blocks for one exe).
    private const val COMPILE_TIMEOUT_MS = 10 * 60 * 1000L
    private const val STOP_WAIT_MS = 5_000L
    private const val WINE_EXIT_WAIT_MS = 15_000L
    private const val POLL_MS = 250L
    private const val HEARTBEAT_MS = 30_000L

    // An image that takes far longer than the compiler's speed allows (about 1,250 blocks/s) is stuck:
    // a compiler that dies under Wine can wait forever instead of exiting. 45 s plus 4 ms a block is
    // five times the expected time for the largest images.
    private const val STALL_BASE_MS = 45_000L
    private const val STALL_MS_PER_BLOCK = 4L

    // Failures in one container, with no cache ever built under the current FEX build, after which the
    // compiler is taken to be unusable for that build (a broken pack fails every image). A FEX build
    // change clears the marks, so the next build is tried again.
    private const val UNUSABLE_COMPILER_FAILURES = 3

    // Raised to retry, once, the images whose compile failed under an earlier app version.
    private const val FAIL_GEN = 3
    private const val FAIL_GEN_KEY = "failGen"

    // One large game's exe is about 240 MB of cache; the base cap keeps it plus its own DLLs and the Steam
    // client's. The cap grows to a quarter of the storage the caches could use (their own size plus the
    // free space), up to the max, so a full container keeps more when the device has room. Every cache
    // can be rebuilt from the maps, so eviction only costs compile time.
    private const val BASE_CAP_BYTES = 512L * 1024 * 1024
    private const val MAX_CAP_BYTES = 4096L * 1024 * 1024

    // A cache is rebuilt once its image recorded this many percent more blocks than it was built from.
    private const val REBUILD_GROWTH_PERCENT = 10
    private const val MAX_INBOX_FILES = 20

    // The build before a launch takes only images with no cache and at least this many blocks: a phone built
    // steamclient.dll (10-11k blocks) in 1.0-1.3 s and AA.exe (11k) in 2.8 s, but d3d9.dll (2k) took 3.3-6.5 s
    // and saves about 0.7 s. At the 2,000-4,000 blocks a second measured there, the total stays near 6-12 s.
    internal const val PRE_LAUNCH_MIN_BLOCKS = 5_000
    internal const val PRE_LAUNCH_MAX_BLOCKS = 25_000

    // A session loads about 60 of Wine's DLLs and runs a handful of blocks from most of them, which are
    // translated faster than a cache file is opened and mapped.
    internal const val BUILTIN_MIN_BLOCKS = 64
    private const val PROTON_KEY = "proton"

    // FEX copies a whole cache into the memory of every process that loads the image. A cache above the first limit
    // and many times the size of its image comes from a map recorded without Multiblock: every basic block is an entry,
    // and each is compiled again as a full multiblock (libcef.dll: 49 MB from a normal map, 708 MB from such a one).
    private const val OVERSIZED_CACHE_BYTES = 32L * 1024 * 1024
    private const val OVERSIZED_CACHE_RATIO = 3
    private const val MAP_MULTIBLOCK_KEY = "mapsMultiblock"
    private const val REMAPPED_KEY = "remapped"
    private const val MAX_MAP_BYTES = 8L * 1024 * 1024
    private const val STALE_IMAGE_MS = 60L * 24 * 60 * 60 * 1000
    private const val LOG_TAIL_LINES = 12

    // FEX options that change generated code, by the name of their environment variable.
    private val CODEGEN_OPTIONS = listOf(
        "Multiblock", "MaxInst", "HostFeatures", "SmallTSCScale", "HideHybrid", "SoftwareRNG", "CPUFeatureRegisters",
        "DisableL2Cache", "DynamicL1Cache", "SMCChecks", "TSOEnabled", "VectorTSOEnabled", "MemcpySetTSOEnabled",
        "HalfBarrierTSOEnabled", "StrictInProcessSplitLocks", "KernelUnalignedAtomicBackpatching", "VolatileMetadata",
        "ExtendedVolatileMetadata", "X87ReducedPrecision", "HideHypervisorBit", "MonoHacks", "ForceSVEWidth",
    ).associateBy { "FEX_" + it.uppercase(Locale.ROOT) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var job: Job? = null
    private var jobBeforeLaunch = false

    @Volatile
    private var stopReason: String? = null

    // The compile a launch asked to stop and when the launch stops waiting for it, shared by every stop of that launch.
    private var stoppedJob: Job? = null
    private var stopDeadline = 0L

    @Volatile
    private var sessionLauncher: BionicProgramLauncherComponent? = null

    // The launcher of the starting session when its container records code maps.
    @Volatile
    private var captureLauncher: BionicProgramLauncherComponent? = null

    private class Mode(
        val beforeLaunch: Boolean,
        val stopRequested: () -> String?,
        val onProgress: (done: Int, total: Int, image: String, seconds: Int) -> Unit,
    )

    /** An after-session build that the app going to the background stopped or kept from starting. */
    private class PendingBuild(val context: Context, val container: Container, val launcher: BionicProgramLauncherComponent?)

    // Guarded by [lock]; forgotten as soon as a launch is requested, and never outlives the process.
    private var pendingBuild: PendingBuild? = null

    private class Outcome(val images: Int, val produced: Int, val ended: String?)

    // Set while the app is in the background: the compile after a session stops (or does not start) then,
    // and goes on when the app is back in front (see [pendingBuild]).
    @Volatile
    private var appInBackground = false

    // Whether the running after-session compile saw [appInBackground].
    @Volatile
    private var stoppedInBackground = false

    private val afterSessionMode = Mode(
        false,
        {
            stopReason ?: when {
                sessionLauncher != null -> "a game is starting"
                appInBackground -> {
                    stoppedInBackground = true
                    "the app went to the background"
                }
                else -> null
            }
        },
        { _, _, _, _ -> },
    )

    /** The compiler's output from the last run in which an image failed; missing when none has. */
    fun failureReport(context: Context) = File(context.filesDir, FAILURE_REPORT)

    private fun fexDir(container: Container) = File(container.rootDir, FEX_DIR)
    private fun cacheDir(container: Container) = File(fexDir(container), "cache")
    private fun workDir(container: Container) = File(fexDir(container), "gamenative")
    private fun inboxDir(container: Container) = File(workDir(container), "inbox")
    private fun mapsDir(container: Container) = File(workDir(container), "maps")
    private fun stagingDir(container: Container) = File(workDir(container), "staging")
    private fun logsDir(container: Container) = File(workDir(container), "logs")

    /**
     * Called by the launcher when it starts, before the pre-launch steps: stops a compile still
     * running from the last session, remembers the launcher for the builds before and after this
     * session, and deletes caches this launch must not load: those built for another FEX build or
     * other FEX settings, or all of them while code caches are off. Never throws.
     */
    @JvmStatic
    fun onGuestStarting(context: Context, contentsManager: ContentsManager, launcher: BionicProgramLauncherComponent, gameStart: Boolean) {
        try {
            stopForLaunch("a game is starting")
            synchronized(lock) { sessionLauncher = launcher }
            captureLauncher = null
            val container = launcher.container ?: return
            if (!FexCodeMaps.supportsCodeMaps(context, contentsManager, container)) return
            // A prerequisite installer can run with other FEX settings; only the game's own start may judge the caches.
            if (!gameStart) return
            val state = readState(container)
            val droppedHelpers = dropHelperImages(container, state)
            val droppedMismatched = dropMismatchedImages(container, state, protonDlls(context))
            val droppedOversized = dropOversizedMaps(container, state)
            val (_, config) = buildOf(context, container, launcher)
            val droppedBlockMaps = dropMapsWithoutMultiblock(container, state, config["Multiblock"] != "0")
            val changed = if (PrefManager.fexCodeCacheEnabled) {
                invalidateIfBuildChanged(container, state, buildId(context, container, launcher))
            } else {
                deleteCachesWhileOff(container, state)
            }
            if (changed || droppedHelpers || droppedMismatched || droppedOversized || droppedBlockMaps) writeState(container, state)
            if (PrefManager.fexCodeCacheEnabled) captureLauncher = launcher
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Code cache check before launch failed")
        }
    }

    /** Called by the launcher right before the guest process starts: logs the caches this launch loads. Never throws. */
    @JvmStatic
    fun onGuestReady(launcher: BionicProgramLauncherComponent) {
        try {
            if (launcher !== captureLauncher) return
            val container = launcher.container ?: return
            val caches = cacheDir(container).listFiles { f -> f.isFile }.orEmpty()
            if (caches.isEmpty()) {
                Timber.tag(TAG).i("Launch with no code caches for ${container.id}")
            } else {
                Timber.tag(TAG).i(
                    "Launch with ${caches.size} code caches (${mb(caches.sumOf { it.length() })}) for ${container.id}: " +
                        caches.joinToString { "${it.name} (${it.length()} B)" },
                )
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Code cache listing before launch failed")
        }
    }

    /**
     * Stops a compile left running from the last session and waits for it for at most [STOP_WAIT_MS]
     * in total over every stop of the same compile; its unfinished images stay pending. A build waiting
     * for the app to come back to the front is given up. Never throws.
     */
    @JvmStatic
    fun stopForLaunch(reason: String) {
        try {
            val (running, deadline) = synchronized(lock) {
                pendingBuild = null
                val running = job?.takeIf { it.isActive && !jobBeforeLaunch } ?: return
                if (stoppedJob !== running) {
                    stoppedJob = running
                    stopDeadline = SystemClock.elapsedRealtime() + STOP_WAIT_MS
                }
                stopReason = reason
                running to stopDeadline
            }
            Timber.tag(TAG).i("Stopping the code cache compile: $reason")
            val wait = deadline - SystemClock.elapsedRealtime()
            val ended = if (wait > 0) runBlocking { withTimeoutOrNull(wait) { running.join() } } else null
            if (ended == null) Timber.tag(TAG).w("Code cache compile still running $STOP_WAIT_MS ms after the stop")
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Could not stop the code cache compile")
        }
    }

    /**
     * Called when the app goes to the background: a compile running after a session stops at its next
     * check and kills its Wine processes; [onAppForegrounded] goes on with its unfinished images. The
     * build before a launch is not affected. Returns at once; never throws.
     */
    @JvmStatic
    fun onAppBackgrounded() {
        appInBackground = true
        try {
            val running = synchronized(lock) { job?.isActive == true && !jobBeforeLaunch }
            if (running) Timber.tag(TAG).i("Stopping the code cache compile: the app went to the background")
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Could not stop the code cache compile")
        }
    }

    /**
     * Called when the app is back in front: goes on with the after-session build that going to the background
     * stopped or kept from starting, unless a launch was requested since. Returns at once; never throws.
     */
    @JvmStatic
    fun onAppForegrounded() {
        appInBackground = false
        try {
            val container = synchronized(lock) {
                // A compile still unwinding from the stop sees the flag above and goes on by itself.
                if (job?.isActive == true) return
                val pending = pendingBuild ?: return
                pendingBuild = null
                if (sessionLauncher != null || PluviaApp.xEnvironment != null) return
                if (!PrefManager.fexCodeCacheEnabled || !pending.container.rootDir.isDirectory) return
                startAfterSessionBuild(pending)
                pending.container
            }
            Timber.tag(TAG).i("The app is open again: going on with the code cache build for ${container.id}")
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Could not go on with the code cache build")
        }
    }

    /** Starts the after-session build in the background. Called with [lock] held and no compile running. */
    private fun startAfterSessionBuild(build: PendingBuild) {
        stopReason = null
        jobBeforeLaunch = false
        job = scope.launch {
            while (true) {
                stoppedInBackground = false
                try {
                    compileAfterSession(build.context, build.container, build.launcher)
                } catch (e: Exception) {
                    Timber.tag(TAG).w(e, "Code cache compile for ${build.container.id} failed")
                }
                val again = synchronized(lock) {
                    if (!stoppedInBackground || stopReason != null || sessionLauncher != null) return@synchronized false
                    if (!appInBackground) return@synchronized true
                    pendingBuild = build
                    job = null
                    false
                }
                if (!again) break
            }
        }
    }

    /**
     * Hands over the launcher of the session that is ending and forgets it. Called on the exit path
     * before anything runs asynchronously, so a later launch's launcher is never taken.
     */
    fun endSession(container: Container): BionicProgramLauncherComponent? = synchronized(lock) {
        sessionLauncher?.takeIf { it.container?.id == container.id }?.also { sessionLauncher = null }
    }

    /**
     * Called once the session's environment is down, with the launcher [endSession] returned. Moves this
     * session's maps into the inbox and starts the background compile;
     * returns at once. Does nothing while code caches are off.
     */
    fun afterSession(context: Context, container: Container, launcher: BionicProgramLauncherComponent?) {
        try {
            if (!PrefManager.fexCodeCacheEnabled) return
            if (!FexCodeMaps.captureEnabled(context, container)) {
                Timber.tag(TAG).i("Skip compile for ${container.id}: FEX code map recording is off or the FEX pack has no offline compiler")
                return
            }
            linkSessionMaps(container)
            synchronized(lock) {
                if (job?.isActive == true) {
                    Timber.tag(TAG).i("Skip compile for ${container.id}: another compile is running; the maps wait in the inbox")
                    return
                }
                pendingBuild = null
                startAfterSessionBuild(PendingBuild(context.applicationContext, container, launcher))
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Code cache step after the session failed")
        }
    }

    private fun linkSessionMaps(container: Container) {
        val maps = FexCodeMaps.codeMapDir(container).listFiles { f -> f.isFile && f.name.endsWith(".bin") }.orEmpty()
        if (maps.isEmpty()) {
            Timber.tag(TAG).i("No code maps from this session")
            return
        }
        val inbox = inboxDir(container).apply { mkdirs() }
        var linked = 0
        for (map in maps) {
            val target = File(inbox, map.name)
            try {
                // Nothing else reads the originals (no upload), so they move instead of piling up.
                if (!target.exists() && !map.renameTo(target)) map.copyTo(target, overwrite = true)
                linked++
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Could not keep code map ${map.name}")
            } finally {
                map.delete()
            }
        }
        inbox.listFiles { f -> f.isFile }.orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_INBOX_FILES).forEach {
            Timber.tag(TAG).w("Dropping code map ${it.name} from the inbox: more than $MAX_INBOX_FILES waiting")
            it.delete()
        }
        Timber.tag(TAG).i("Kept $linked of ${maps.size} code maps from this session for the compile")
    }

    private suspend fun compileAfterSession(context: Context, container: Container, launcher: BionicProgramLauncherComponent?) {
        val state = readState(container)
        mergeAndPrune(container, state, protonDlls(context))
        if (!PrefManager.fexCodeCacheEnabled) return skip(container, "FEX code caches are off; the maps are kept for a later build")
        if (launcher == null) return skip(container, "no launcher from this session")
        compile(context, container, launcher, state, afterSessionMode)
    }

    /**
     * Pre-launch step: merges the inbox and compiles the large images that have no cache yet
     * ([preLaunchImages]) before the guest starts, so this launch already loads the result. Blocking;
     * shows its progress on the booting splash and offers Skip. Skip or [isCancelled] stops the compile
     * at once; finished caches are kept and the rest stays pending. Decides that there is nothing to do
     * from the state file and directory listings alone. Never throws.
     */
    @JvmStatic
    fun buildBeforeLaunch(context: Context, launcher: BionicProgramLauncherComponent, isCancelled: () -> Boolean) {
        if (launcher !== captureLauncher || !PrefManager.fexCodeCacheEnabled) return
        val container = launcher.container ?: return
        val skipped = AtomicBoolean(false)
        val started = SystemClock.elapsedRealtime()
        try {
            val inbox = inboxDir(container).listFiles { f -> f.isFile && f.name.endsWith(".bin") }.orEmpty()
            if (inbox.isEmpty()) {
                val selection = selectImages(container, readState(container), log = false)
                if (withCompiler(container, selection.images, log = false).isEmpty()) return nothingToBuild(container, selection)
            }
            val mode = Mode(
                beforeLaunch = true,
                stopRequested = {
                    when {
                        skipped.get() -> "skipped by the player"
                        isCancelled() -> "the launch was cancelled"
                        else -> null
                    }
                },
                onProgress = { done, total, image, seconds -> showProgress(context, (done + 1).coerceAtMost(total), total, image, seconds) },
            )
            val work = synchronized(lock) {
                if (job?.isActive == true) return@synchronized null
                jobBeforeLaunch = true
                scope.launch {
                    try {
                        buildForLaunch(context, container, launcher, mode, skipped, started)
                    } catch (e: Exception) {
                        Timber.tag(TAG).w(e, "Pre-launch build for ${container.id} failed")
                    }
                }.also { job = it }
            }
            if (work == null) {
                Timber.tag(TAG).i("Skip pre-launch build for ${container.id}: the compile from the last session is still running")
                return
            }
            LaunchSkip.offer(skipped) { skipped.set(true) }
            runBlocking { work.join() }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Pre-launch build for ${container.id} failed")
        } finally {
            LaunchSkip.withdraw(skipped)
        }
    }

    private suspend fun buildForLaunch(
        context: Context,
        container: Container,
        launcher: BionicProgramLauncherComponent,
        mode: Mode,
        skipped: AtomicBoolean,
        started: Long,
    ) {
        val state = readState(container)
        mergeAndPrune(container, state, protonDlls(context))
        if (state.optString("build") == buildId(context, container, launcher) && compilerUnusable(state)) {
            Timber.tag(TAG).i("Pre-launch build for ${container.id} skipped: ${unusableReason(container)}")
            return
        }
        val selection = selectImages(container, state, log = false)
        val pending = withCompiler(container, selection.images, log = false)
        if (pending.isEmpty()) return nothingToBuild(container, selection)
        val now = preLaunchImages(pending) { entry -> hasCache(container, entry) }
        if (now.isEmpty()) {
            Timber.tag(TAG).i(
                "Pre-launch build for ${container.id} deferred: none of ${pending.size} images is worth waiting for; " +
                    "they are built after this session",
            )
            return
        }
        Timber.tag(TAG).i(
            "Pre-launch build for ${container.id}: ${now.size} images, ${now.sumOf { it.second.optInt("blocks") }} blocks; " +
                "${pending.size - now.size} more are built after this session",
        )
        showProgress(context, 1, now.size)
        val outcome = compile(context, container, launcher, state, mode, now.map { it.first }.toSet())
        val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
        val done = outcome?.produced ?: 0
        val total = outcome?.images ?: now.size
        when {
            outcome != null && outcome.ended == null -> Timber.tag(TAG).i("Pre-launch build finished in %.1f s".format(Locale.ROOT, seconds))
            skipped.get() -> Timber.tag(TAG).i("Pre-launch build skipped by the player after %.1f s: %d of %d images done".format(Locale.ROOT, seconds, done, total))
            else -> Timber.tag(TAG).i(
                "Pre-launch build ended early after %.1f s (%s): %d of %d images done"
                    .format(Locale.ROOT, seconds, outcome?.ended ?: mode.stopRequested() ?: "not started", done, total),
            )
        }
    }

    /**
     * The images of [pending] worth making a launch wait for: no cache at all, at least [PRE_LAUNCH_MIN_BLOCKS],
     * largest first while the total stays within [PRE_LAUNCH_MAX_BLOCKS]. An image whose cache only grew loads
     * that cache now, and the missing blocks are translated as before.
     */
    internal fun preLaunchImages(
        pending: List<Pair<String, JSONObject>>,
        hasCache: (JSONObject) -> Boolean,
    ): List<Pair<String, JSONObject>> {
        var total = 0
        return pending.sortedByDescending { it.second.optInt("blocks") }.filter { (_, entry) ->
            val blocks = entry.optInt("blocks")
            val take = blocks >= PRE_LAUNCH_MIN_BLOCKS && total + blocks <= PRE_LAUNCH_MAX_BLOCKS && !hasCache(entry)
            if (take) total += blocks
            take
        }
    }

    private fun hasCache(container: Container, entry: JSONObject): Boolean {
        val name = entry.optString("cacheName")
        return name.isNotEmpty() && File(cacheDir(container), name).isFile
    }

    private fun nothingToBuild(container: Container, selection: Selection) {
        val waiting = if (selection.waitingBlocks > 0) " (${selection.waitingBlocks} new blocks below the rebuild threshold)" else ""
        Timber.tag(TAG).i("Nothing to build for ${container.id}$waiting")
    }

    private fun showProgress(context: Context, current: Int, total: Int) {
        PluviaApp.events.emit(AndroidEvent.SetBootingSplashText(context.getString(R.string.fex_code_cache_building, current, total)))
    }

    private fun showProgress(context: Context, current: Int, total: Int, image: String, seconds: Int) {
        PluviaApp.events.emit(
            AndroidEvent.SetBootingSplashText(context.getString(R.string.fex_code_cache_building_image, current, total, image, seconds)),
        )
    }

    private fun mergeAndPrune(container: Container, state: JSONObject, protonDlls: File) {
        mergeInbox(container, state, protonDlls)
        pruneStaleImages(container, state)
        writeState(container, state)
    }

    private fun skip(container: Container, reason: String) {
        Timber.tag(TAG).i("Skip compile for ${container.id}: $reason")
    }

    private class Offsets {
        var values = IntArray(1024)
        var size = 0

        fun add(value: Int) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun sortedDistinct(): IntArray {
            val sorted = values.copyOf(size).also { it.sort() }
            if (sorted.isEmpty()) return sorted
            var n = 1
            for (i in 1 until sorted.size) if (sorted[i] != sorted[n - 1]) sorted[n++] = sorted[i]
            return sorted.copyOf(n)
        }
    }

    /** [proton] is the image's [wineBuiltinStamp], or null when it is not one of Wine's own. */
    private class SessionImage(val record: ByteArray, val path: String, val bits: Int, val proton: String?) {
        val offsets = Offsets()
    }

    /**
     * Folds every inbox map into the cumulative map of each image it touched. Wine's own images that
     * [wineBuiltinStamp] does not vouch for and processes FEX runs with their own app config are left out.
     */
    private fun mergeInbox(container: Container, state: JSONObject, protonDlls: File) {
        val files = inboxDir(container).listFiles { f -> f.isFile && f.name.endsWith(".bin") }.orEmpty().sortedBy { it.name }
        if (files.isEmpty()) return
        val images = HashMap<Long, SessionImage>()
        var builtins = 0
        var mismatched = 0
        for (file in files) {
            try {
                val info = if (file.length() <= MAX_MAP_BYTES) FexCodeMaps.readInfo(file) else null
                if (info == null && file.length() == 0L) {
                    // the process ended before FEX wrote any block: an empty map, nothing to merge
                    Timber.tag(TAG).i("Code map ${file.name} is empty, nothing to merge")
                    continue
                }
                if (info == null) {
                    Timber.tag(TAG).w("Ignoring unreadable code map ${file.name} (${file.length()} B)")
                    continue
                }
                if (FEXCoreManager.findAppConfigExeName(info.mainExe) != null) {
                    Timber.tag(TAG).i("Ignoring code map ${file.name}: ${info.mainExe} runs with its own FEX config")
                    continue
                }
                val libraries = HashMap<Long, ByteArray>()
                val blocks = HashMap<Long, Offsets>()
                FexCodeMaps.forEachRecord(file.readBytes()) { fileId, blockOffset, raw ->
                    when {
                        fileId != FexCodeMaps.RESERVED_FILE_ID -> blocks.getOrPut(fileId) { Offsets() }.add(blockOffset)
                        blockOffset == FexCodeMaps.LOAD_EXTERNAL_LIBRARY -> {
                            libraries[ByteBuffer.wrap(raw, FexCodeMaps.ENTRY_BYTES, 8).order(ByteOrder.LITTLE_ENDIAN).long] = raw
                        }
                    }
                }
                for ((fileId, record) in libraries) {
                    val offsets = blocks[fileId] ?: continue
                    val path = recordPath(record)
                    if (isUncachedImage(path)) continue
                    var proton: String? = null
                    if (fileId !in images) {
                        if (isWineImage(container, path)) {
                            proton = wineBuiltinStamp(container, protonDlls, fileId, path, info.bitness)
                            if (proton == null) {
                                builtins++
                                continue
                            }
                        } else if (!matchesFile(container, fileId, path)) {
                            mismatched++
                            continue
                        }
                    }
                    val image = images.getOrPut(fileId) { SessionImage(record, path, info.bitness, proton) }
                    for (i in 0 until offsets.size) image.offsets.add(offsets.values[i])
                }
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Could not read code map ${file.name}")
            }
        }

        val entries = imagesOf(state)
        val now = System.currentTimeMillis()
        mapsDir(container).mkdirs()
        for ((fileId, image) in images) {
            val key = fileIdHex(fileId)
            val mapFile = File(mapsDir(container), "$key.bin")
            // What an earlier Proton build recorded or built under this id is not for this one.
            entries.optJSONObject(key)?.takeIf { it.optString(PROTON_KEY) != image.proton.orEmpty() }?.let { forgetMap(container, key, it) }
            val before = readMapBlocks(mapFile, fileId)
            val merged = Offsets()
            before.forEach { merged.add(it) }
            for (i in 0 until image.offsets.size) merged.add(image.offsets.values[i])
            val all = merged.sortedDistinct()
            val entry = entries.optJSONObject(key) ?: JSONObject().also { entries.put(key, it) }
            entry.put("path", image.path).put("name", imageName(image.path)).put("bits", image.bits).put("lastSeen", now)
                .put(PROTON_KEY, image.proton)
            if (all.size > before.size || !mapFile.isFile) {
                writeMap(mapFile, fileId, image.record, all)
                Timber.tag(TAG).i("Merged ${imageName(image.path)} ($key, ${image.bits}-bit): +${all.size - before.size} new blocks, ${all.size} total")
            }
            entry.put("blocks", all.size)
        }
        files.forEach { it.delete() }
        Timber.tag(TAG).i("Merged ${files.size} code maps: ${images.size} images, $builtins of Wine's own images left out, $mismatched left out because the file at their path is another image")
    }

    /** The path in a library-load record: after the 12-byte entry and the 8-byte file id, up to the NUL. */
    private fun recordPath(record: ByteArray): String {
        val start = FexCodeMaps.ENTRY_BYTES + 8
        var end = start
        while (end < record.size && record[end] != 0.toByte()) end++
        return String(record, start, end - start, Charsets.UTF_8)
    }

    /** Whether [path] holds one of Wine's own images; a file that can't be read counts as one in the Windows folder only. */
    private fun isWineImage(container: Container, path: String): Boolean {
        val file = resolveImageFile(container, path) ?: return path.lowercase(Locale.ROOT).contains(":\\windows\\")
        return isWineBuiltinFile(file)
    }

    /** Where the running Proton keeps its 32-bit x86 DLLs. */
    private fun protonDlls(context: Context) = File(ImageFs.find(context).winePath, "lib/wine/i386-windows")

    /**
     * What identifies the build of Wine's own image at [path], or null when it must not be cached.
     *
     * For a file with Wine's builtin marker, Wine maps the DLL of that name from the running Proton instead
     * (ntdll load_builtin), in a game and in FEXOfflineCompiler alike, and the compiler names the cache after
     * the recorded id without checking what it mapped. So the prefix's copy says nothing: a copy left by an
     * earlier Proton would give a cache with the new Proton's code under the old id, which crashes once that
     * Proton runs again. Proton's own file must carry the recorded id. That id is only the name, size and
     * link stamp, so the entry also keeps the Proton version and the file's length and time, and a change of
     * any of them drops the map and the cache ([dropMismatchedImages]).
     *
     * Only plain i386 images qualify: Proton's 64-bit ones are ARM64X, which FEX runs only in part, and a
     * placeholder has no code of its own.
     */
    internal fun wineBuiltinStamp(container: Container, protonDlls: File, fileId: Long, path: String, bits: Int): String? {
        if (bits != 32) return null
        val inPrefix = resolveImageFile(container, path) ?: return null
        val name = imageName(path)
        val own = File(protonDlls, name).takeIf { it.isFile } ?: File(protonDlls, name.lowercase(Locale.ROOT))
        if (listOf(inPrefix, own).any { wineMarker(it)?.startsWith(BUILTIN_MARKER) != true || peMachine(it) != MACHINE_I386 }) return null
        if (FexImageId.of(own, name) != fileId) return null
        return "${container.wineVersion}/${own.length()}/${own.lastModified()}"
    }

    /** The machine in [file]'s PE header, or null when it has none. */
    private fun peMachine(file: File): Int? = try {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(0x3C)
            raf.seek(Integer.reverseBytes(raf.readInt()).toLong())
            if (raf.readInt() != PE_SIGNATURE) null else java.lang.Short.reverseBytes(raf.readShort()).toInt() and 0xFFFF
        }
    } catch (e: Exception) {
        null
    }

    private const val PE_SIGNATURE = 0x50450000
    private const val MACHINE_I386 = 0x14c
    private const val BUILTIN_MARKER = "Wine builtin DLL"

    /**
     * Whether [file] is one of Wine's: builtin and placeholder PE files carry "Wine builtin DLL" / "Wine
     * placeholder DLL" at offset 64 (the DOS stub). Files under the Windows folder that aren't Wine's own
     * (DXVK's d3d11/dxgi, GameNative's winhandler.exe) are cached like a game's. A file that can't be read
     * counts as Wine's.
     */
    internal fun isWineBuiltinFile(file: File?): Boolean {
        val marker = file?.let { wineMarker(it) } ?: return true
        return marker.startsWith(BUILTIN_MARKER) || marker.startsWith("Wine placeholder DLL")
    }

    /** The text where [file] would carry Wine's marker, or null when the file can't be read or is too short. */
    private fun wineMarker(file: File): String? = try {
        RandomAccessFile(file, "r").use { raf ->
            val marker = ByteArray(WINE_MARKER_BYTES)
            raf.seek(WINE_MARKER_OFFSET)
            raf.readFully(marker)
            String(marker, Charsets.ISO_8859_1)
        }
    } catch (e: Exception) {
        null
    }

    private const val WINE_MARKER_OFFSET = 64L
    private const val WINE_MARKER_BYTES = 20

    /**
     * The helper DLLs game fixes place next to a game (GameDirAssetFix: steamcache's xinput1_3.dll,
     * gamecache's powrprof.dll). They are never cached: a launch of Black Ops II Zombies that loaded
     * the first cache compiled for steamcache's xinput1_3.dll overflowed the stack while the game's
     * DLLs initialised (wow64 "stack overflow" right after binkw32/d3d11/imm32 loaded) and never
     * opened a window, on two launches in a row; the session before, without that cache, ran. The
     * DLLs are small and patch other modules' code at load, so a cache buys nothing for them. Wine's own
     * DLLs of these names are left out with them: [dropHelperImages] goes by the name of the cache file.
     */
    private val GAMENATIVE_HELPER_DLLS = setOf("xinput1_3.dll", "powrprof.dll")

    /** Only the launcher, which runs without code caches (FEXCoreManager), loads what is in its own folders. */
    private val BATTLE_NET_FOLDER = Regex(""":\\(Program Files( \(x86\))?|ProgramData)\\Battle\.net\\""", RegexOption.IGNORE_CASE)

    private fun isGameNativeHelper(path: String): Boolean =
        imageName(path).lowercase(Locale.ROOT) in GAMENATIVE_HELPER_DLLS

    /** Programs with their own FEX app config run with code caching off, so a cache built for them is never loaded. */
    internal fun isUncachedImage(path: String): Boolean =
        isGameNativeHelper(path) || BATTLE_NET_FOLDER.containsMatchIn(path) || FEXCoreManager.hasOwnAppConfig(imageName(path))

    /**
     * Deletes the maps and caches of GameNative's helper DLLs and of programs with their own FEX app config,
     * left from earlier builds. Returns whether [state] changed.
     */
    private fun dropHelperImages(container: Container, state: JSONObject): Boolean {
        var changed = false
        val entries = imagesOf(state)
        for (key in entries.keys().asSequence().toList()) {
            val entry = entries.getJSONObject(key)
            if (!isUncachedImage(entry.optString("path"))) continue
            File(mapsDir(container), "$key.bin").delete()
            entry.optString("cacheName").takeIf { it.isNotEmpty() }?.let { File(cacheDir(container), it).delete() }
            entries.remove(key)
            changed = true
            Timber.tag(TAG).i("Dropped ${entry.optString("name")} ($key): not cached")
        }
        cacheDir(container).listFiles().orEmpty().filter { f ->
            GAMENATIVE_HELPER_DLLS.any { f.name.lowercase(Locale.ROOT).startsWith("$it-") } ||
                cachedImageName(f.name)?.let { FEXCoreManager.hasOwnAppConfig(it) } == true
        }.forEach { f ->
            if (f.delete()) Timber.tag(TAG).i("Deleted code cache ${f.name}: not cached")
        }
        return changed
    }

    /**
     * Whether the file at [path] is the image FEX recorded as [fileId]. FEXOfflineCompiler builds a cache
     * from the file at the recorded path, and FEX applies a cache to any image with the same id, so a
     * cache is only safe when the two agree. They do not when Wine loads a builtin under a game-directory
     * path: PAYDAY: The Heist with a mod loader's dinput8.dll next to it and no native override loaded
     * Wine's builtin dinput8 as "...\payday the heist\dinput8.dll" (id fa6b881495347a25, the builtin's
     * SizeOfImage 0x37000 and TimeDateStamp 0x6b007d89). The cache compiled from the mod's file under that
     * id then ran in place of the builtin's code on every launch, and dinput8 crashed in DllMain (c0000005).
     */
    private fun matchesFile(container: Container, fileId: Long, path: String): Boolean {
        val file = resolveImageFile(container, path)
        val actual = file?.let { FexImageId.of(it, imageName(path)) }
        if (actual == fileId) return true
        if (file != null && actual != null) {
            // expected: Wine ran its builtin under this path, or the file was replaced since the run; the
            // check exists to keep a cache built from this file off the other image
            Timber.tag(TAG).i(
                "Left out ${imageName(path)} (${fileIdHex(fileId)}): the image FEX ran is not the file at $path (${fileIdHex(actual)})",
            )
        } else {
            Timber.tag(TAG).w(
                "Left out ${imageName(path)} (${fileIdHex(fileId)}): " +
                    (if (file == null) "no readable file at $path" else "the file at $path is not a PE image"),
            )
        }
        return false
    }

    /**
     * The file behind a Windows path from a code map, or null when it cannot be found. A drive can map to
     * more than one place: an overlay container's Wine sees Z: as "/" (BasePrefix) while the container's own
     * dosdevices/z: points at the imagefs root, so every candidate root is tried.
     */
    private fun resolveImageFile(container: Container, path: String): File? {
        val normalized = path.removePrefix("\\??\\").replace('\\', '/')
        if (normalized.length < 4 || normalized[1] != ':' || normalized[2] != '/') return null
        val letter = normalized[0].lowercaseChar()
        val roots = buildList {
            if (letter == 'c') add(File(container.rootDir, ".wine/drive_c"))
            if (letter == 'z') add(File("/"))
            add(File(container.rootDir, ".wine/dosdevices/$letter:"))
            Container.drivesIterator(container.drives).firstOrNull { it[0].equals(letter.toString(), ignoreCase = true) }
                ?.let { add(File(it[1])) }
        }
        val relative = normalized.substring(3)
        return roots.asSequence().filter { it.isDirectory }.mapNotNull { root ->
            runCatching { WindowsTargetNamespace(root).resolve(relative).file }.getOrNull()?.takeIf { it.isFile }
        }.firstOrNull()
    }

    /**
     * Deletes the maps and caches of images whose recorded id is not that of the file at their path
     * (see [matchesFile]), those of Wine's own images from another Proton build (see [wineBuiltinStamp]), and
     * caches no image entry names, which nothing vouches for. Returns whether [state] changed.
     */
    internal fun dropMismatchedImages(container: Container, state: JSONObject, protonDlls: File): Boolean {
        var changed = false
        val entries = imagesOf(state)
        for (key in entries.keys().asSequence().toList()) {
            val entry = entries.getJSONObject(key)
            val fileId = key.toULongOrNull(16)?.toLong()
            val path = entry.optString("path")
            val proton = entry.optString(PROTON_KEY)
            val valid = when {
                fileId == null -> false
                proton.isNotEmpty() -> wineBuiltinStamp(container, protonDlls, fileId, path, entry.optInt("bits")) == proton
                else -> !isWineImage(container, path) && matchesFile(container, fileId, path)
            }
            if (valid) continue
            File(mapsDir(container), "$key.bin").delete()
            entry.optString("cacheName").takeIf { it.isNotEmpty() }?.let { File(cacheDir(container), it).delete() }
            entries.remove(key)
            changed = true
            // Also when the file is gone: Wine's builtin of the same name keeps the recorded id, so the cache would still apply to it.
            Timber.tag(TAG).i("Dropped ${entry.optString("name")} ($key): ${if (proton.isEmpty()) "no file with this id at its path any more" else "Proton's own file is another build"}")
        }
        val known = entries.keys().asSequence().mapNotNull { entries.getJSONObject(it).optString("cacheName").takeIf(String::isNotEmpty) }.toSet()
        cacheDir(container).listFiles().orEmpty().filter { it.isFile && cachedImageName(it.name) != null && it.name !in known }.forEach { f ->
            if (f.delete()) Timber.tag(TAG).i("Deleted code cache ${f.name}: no recorded image owns it")
        }
        return changed
    }

    private val CACHE_FILE_NAME = Regex("^(.+)-[0-9a-f]{16}-[0-9a-f]{16}$")

    /** The image name in a code cache file name ("<image>-<file id>-<config hash>"), or null. */
    private fun cachedImageName(fileName: String): String? = CACHE_FILE_NAME.matchEntire(fileName)?.groupValues?.get(1)

    private fun imageName(path: String): String = path.substringAfterLast('\\').substringAfterLast('/')

    private fun fileIdHex(fileId: Long) = "%016x".format(fileId)

    private fun readMapBlocks(file: File, fileId: Long): IntArray {
        if (!file.isFile) return IntArray(0)
        val offsets = Offsets()
        FexCodeMaps.forEachRecord(file.readBytes()) { id, blockOffset, _ -> if (id == fileId) offsets.add(blockOffset) }
        return offsets.sortedDistinct()
    }

    /** A map in the layout FEXOfflineCompiler writes for one library: its load record, then its blocks. */
    private fun writeMap(file: File, fileId: Long, record: ByteArray, offsets: IntArray) {
        val buf = ByteBuffer.allocate(record.size + offsets.size * FexCodeMaps.ENTRY_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(record)
        offsets.forEach { buf.putLong(fileId).putInt(it) }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(buf.array())
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IllegalStateException("cannot move ${tmp.path} into place")
        }
    }

    private fun pruneStaleImages(container: Container, state: JSONObject) {
        val entries = imagesOf(state)
        val cutoff = System.currentTimeMillis() - STALE_IMAGE_MS
        for (key in entries.keys().asSequence().toList()) {
            val entry = entries.getJSONObject(key)
            if (entry.optLong("lastSeen") >= cutoff) continue
            File(mapsDir(container), "$key.bin").delete()
            entry.optString("cacheName").takeIf { it.isNotEmpty() }?.let { File(cacheDir(container), it).delete() }
            entries.remove(key)
            Timber.tag(TAG).i("Dropped ${entry.optString("name")} ($key): not loaded for 60 days")
        }
    }

    internal fun isOversized(cacheBytes: Long, imageBytes: Long): Boolean =
        cacheBytes > OVERSIZED_CACHE_BYTES && cacheBytes > imageBytes * OVERSIZED_CACHE_RATIO

    /**
     * Forgets the map and cache of every image whose cache is far too large for it (see [isOversized]), once per image:
     * the next session records it again, and what that gives is kept. Returns whether [state] changed.
     */
    internal fun dropOversizedMaps(container: Container, state: JSONObject): Boolean {
        val entries = imagesOf(state)
        var dropped = false
        for (key in entries.keys().asSequence().toList()) {
            val entry = entries.getJSONObject(key)
            val cache = entry.optString("cacheName").takeIf { it.isNotEmpty() }?.let { File(cacheDir(container), it) } ?: continue
            val bytes = cache.length()
            if (bytes <= OVERSIZED_CACHE_BYTES || entry.optBoolean(REMAPPED_KEY)) continue
            val image = resolveImageFile(container, entry.optString("path")) ?: continue
            if (!isOversized(bytes, image.length())) continue
            Timber.tag(TAG).i("Dropped the map and cache of ${entry.optString("name")} ($key): ${mb(bytes)} of cache for a ${mb(image.length())} image")
            forgetMap(container, key, entry)
            entry.put(REMAPPED_KEY, true)
            dropped = true
        }
        return dropped
    }

    /**
     * Forgets the maps recorded while Multiblock was off once it is on again (see [OVERSIZED_CACHE_BYTES]), the ones
     * still waiting to be merged included. Returns whether [state] changed.
     */
    internal fun dropMapsWithoutMultiblock(container: Container, state: JSONObject, multiblock: Boolean): Boolean {
        val recorded = if (state.has(MAP_MULTIBLOCK_KEY)) state.getBoolean(MAP_MULTIBLOCK_KEY) else null
        if (recorded == multiblock) return false
        state.put(MAP_MULTIBLOCK_KEY, multiblock)
        if (recorded == false) {
            val entries = imagesOf(state)
            entries.keys().asSequence().toList().forEach { forgetMap(container, it, entries.getJSONObject(it)) }
            inboxDir(container).listFiles { f -> f.isFile }.orEmpty().forEach { it.delete() }
            Timber.tag(TAG).i("Multiblock is on again: the code maps recorded without it are recorded anew")
        }
        return true
    }

    private fun forgetMap(container: Container, key: String, entry: JSONObject) {
        File(mapsDir(container), "$key.bin").delete()
        entry.optString("cacheName").takeIf { it.isNotEmpty() }?.let { File(cacheDir(container), it).delete() }
        entry.put("blocks", 0)
        for (name in listOf("builtBlocks", "cacheName", "cacheSize", "failedBlocks", "evictedAtBlocks")) entry.remove(name)
    }

    private suspend fun compile(
        context: Context,
        container: Container,
        launcher: BionicProgramLauncherComponent,
        state: JSONObject,
        mode: Mode,
        only: Set<String>? = null,
    ): Outcome? {
        fun skipped(reason: String): Outcome? {
            skip(container, reason)
            return null
        }
        mode.stopRequested()?.let { return skipped(it) }
        if (!PrefManager.fexCodeCacheEnabled) return skipped("FEX code caches are off")
        if (!mode.beforeLaunch && PluviaApp.xEnvironment != null) return skipped("a game session is active")
        if (!waitForWineToExit(container, mode.stopRequested)) return null
        mode.stopRequested()?.let { return skipped(it) }

        val (build, config) = buildOf(context, container, launcher)
        invalidateIfBuildChanged(container, state, build)
        if (compilerUnusable(state)) {
            writeState(container, state)
            return skipped(unusableReason(container))
        }

        // Files can have changed since the maps were merged: a launch extracts DXVK before its build.
        dropMismatchedImages(container, state, protonDlls(context))
        val selected = selectImages(container, state).images.filter { only == null || it.first in only }
        val images = withCompiler(container, selected, log = true)
        writeState(container, state)
        if (images.isEmpty()) return skipped("nothing new to compile")

        val work = workDir(container)
        val staging = stagingDir(container)
        val logs = logsDir(container)
        listOf(staging, logs).forEach { dir ->
            dir.mkdirs()
            dir.listFiles().orEmpty().forEach { it.delete() }
        }
        File(work, "Config.json").writeText(
            JSONObject().put(
                "Config",
                JSONObject().apply {
                    config.forEach { (name, value) -> put(name, value) }
                    put("EnableCodeCachingWIP", "1")
                    put("SilentLog", "0")
                },
            ).toString(),
        )
        val lines = mutableListOf("@echo off")
        for ((key, entry) in images) {
            val compiler = "C:\\windows\\system32\\FEXOfflineCompiler${entry.optInt("bits")}.exe"
            lines += "$compiler generate --fileid $key --outdir $WIN_WORK_DIR\\staging/ $WIN_WORK_DIR\\maps\\$key.bin" +
                " > $WIN_WORK_DIR\\logs\\$key.out.txt 2> $WIN_WORK_DIR\\logs\\$key.err.txt"
            lines += "echo %ERRORLEVEL% > $WIN_WORK_DIR\\logs\\$key.exit.txt"
        }
        File(work, "compile.bat").writeText(lines.joinToString("\r\n", postfix = "\r\n"))

        Timber.tag(TAG).i(
            "Compile started for ${container.id}, FEX ${container.fexCoreVersion}, config $config: ${images.size} images: " +
                images.joinToString { (key, entry) -> "${entry.optString("name")} ($key, ${entry.optInt("blocks")} blocks, ${entry.optInt("bits")}-bit)" },
        )
        val started = SystemClock.elapsedRealtime()
        val env = EnvVars().apply {
            // The real prefix path, not the home symlink, which a launch of another container repoints. The
            // overlay only covers its upper dir and the aliases it was given; a spelling it does not know is
            // not overlaid, so Wine sees no base prefix and cannot load kernel32.
            put("WINEPREFIX", ContainerOverlay.canonicalHostPath(File(container.rootDir, ".wine")))
            put("FEX_APP_CONFIG_LOCATION", "$WIN_WORK_DIR\\")
            put("WINEDEBUG", "+err")
        }
        // The compiler cannot start the thread that writes FEX's disk cache: with FEX_DISKCACHE=1, which several
        // game fixes set, it stops at "Frontend didn't setup thread creation!" and spins until it is killed.
        val unset = arrayOf("FEX_ENABLECODECACHINGWIP", "FEX_DISKCACHE")
        val run = scope.async { launcher.execShellCommand("wine cmd /c $WIN_WORK_DIR\\compile.bat", true, env, unset) }
        var ended: String? = null
        var shownSecond = -1L
        val finished = mutableSetOf<String>()
        var currentSince = started
        var lastHeartbeat = started
        var stalledKey: String? = null
        fun logOf(key: String) =
            tail(listOf("out", "err").joinToString("\n") { File(logs, "$key.$it.txt").takeIf { f -> f.isFile }?.readText().orEmpty() })
        while (run.isActive) {
            mode.stopRequested()?.let { ended = "stopped: $it" }
            if (ended == null && SystemClock.elapsedRealtime() - started > COMPILE_TIMEOUT_MS) ended = "hit the ${COMPILE_TIMEOUT_MS / 60_000}-minute limit"
            if (ended != null) break
            val now = SystemClock.elapsedRealtime()
            // The bat runs the images in order, so the first without an exit file is the one compiling.
            for ((key, entry) in images) {
                if (key in finished) continue
                val exit = File(logs, "$key.exit.txt").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() } ?: break
                finished += key
                Timber.tag(TAG).i(
                    "Compiled %s (%d of %d, %d blocks) in %.1f s, exit %s"
                        .format(Locale.ROOT, entry.optString("name"), finished.size, images.size, entry.optInt("blocks"), (now - currentSince) / 1000.0, exit),
                )
                currentSince = now
                lastHeartbeat = now
            }
            val current = images.firstOrNull { it.first !in finished }
            if (current != null) {
                val limit = STALL_BASE_MS + current.second.optInt("blocks") * STALL_MS_PER_BLOCK
                if (now - currentSince > limit) {
                    stalledKey = current.first
                    ended = "stalled: ${current.second.optString("name")} made no progress in ${limit / 1000} s"
                    break
                }
            }
            if (current != null && now - lastHeartbeat >= HEARTBEAT_MS) {
                lastHeartbeat = now
                Timber.tag(TAG).i(
                    "Still compiling ${current.second.optString("name")} after ${(now - currentSince) / 1000} s; its output so far:\n${logOf(current.first)}",
                )
            }
            if (mode.beforeLaunch && current != null) {
                val second = (now - currentSince) / 1000
                if (second != shownSecond) {
                    shownSecond = second
                    mode.onProgress(finished.size, images.size, current.second.optString("name"), second.toInt())
                }
            }
            withTimeoutOrNull(POLL_MS) { run.join() }
        }
        ended?.let { reason ->
            val current = images.firstOrNull { it.first !in finished }
            Timber.tag(TAG).w(
                "Compile for ${container.id} $reason; killing its Wine processes" +
                    (current?.let { "; it was compiling ${it.second.optString("name")} for ${(SystemClock.elapsedRealtime() - currentSince) / 1000} s:\n${logOf(it.first)}" } ?: ""),
            )
        }
        // Before a launch the compile's wineserver must not linger: the guest would attach to it.
        if (ended != null || mode.beforeLaunch) {
            runCatching { launcher.execShellCommand("wineserver -k", true, env, unset) }
                .onFailure { Timber.tag(TAG).w(it, "wineserver -k after the compile failed") }
            withTimeoutOrNull(STOP_WAIT_MS) { run.join() }
        }
        var wineOutput = ""
        if (run.isCompleted && !run.isCancelled) {
            val output = runCatching { run.await() }.getOrDefault("")
            wineOutput = output
            if (output.isNotBlank()) Timber.tag(TAG).i("Wine output:\n${tail(output)}")
        }

        val cacheDir = cacheDir(container).apply { mkdirs() }
        val failures = StringBuilder()
        fun reportFailure(key: String, entry: JSONObject, result: String) {
            failures.append("\n--- ${entry.optString("name")} ($key, ${entry.optInt("blocks")} blocks, ${entry.optInt("bits")}-bit): $result\n")
            for (kind in listOf("out", "err")) {
                val text = File(logs, "$key.$kind.txt").takeIf { it.isFile }?.readText()?.trim().orEmpty()
                failures.append("[$kind] ").append(text.lines().takeLast(REPORT_LINES_PER_IMAGE).joinToString("\n").ifEmpty { "(empty)" }).append('\n')
            }
        }
        var produced = 0
        var producedBytes = 0L
        var failed = 0
        for ((key, entry) in images) {
            val name = entry.optString("name")
            val blocks = entry.optInt("blocks")
            val output = staging.listFiles { f -> f.isFile && f.name.endsWith("-$key$CACHE_SUFFIX") }?.firstOrNull()
            val exit = File(logs, "$key.exit.txt").takeIf { it.isFile }?.readText()?.trim()
            if (output != null && output.length() > 0 && (exit == null || exit == "0")) {
                // The staging directory is the temp name: the compiler wrote and renamed the file there, and
                // this rename puts the finished file where FEX looks in one step.
                val target = File(cacheDir, output.name)
                if (output.renameTo(target)) {
                    entry.put("builtBlocks", blocks).put("cacheName", target.name).put("cacheSize", target.length())
                    entry.remove("failedBlocks")
                    entry.remove("evictedAtBlocks")
                    produced++
                    producedBytes += target.length()
                    Timber.tag(TAG).i("Cache ${target.name}: ${target.length()} B from $blocks blocks")
                } else {
                    Timber.tag(TAG).w("Could not move ${output.name} into ${cacheDir.path}")
                }
            } else if (key == stalledKey) {
                // Marked like a failure, so it waits until its map grows instead of stalling every run.
                failed++
                entry.put("failedBlocks", blocks)
                reportFailure(key, entry, "stalled and was stopped")
                Timber.tag(TAG).w("Compile of $name ($key) stalled and was stopped; skipped until its map grows")
            } else if (exit != null) {
                failed++
                entry.put("failedBlocks", blocks)
                reportFailure(key, entry, "exit $exit")
                Timber.tag(TAG).w(
                    "Compile of $name ($key) failed (exit $exit):\n" +
                        tail(listOf("out", "err").joinToString("\n") { File(logs, "$key.$it.txt").takeIf { f -> f.isFile }?.readText().orEmpty() }),
                )
            } else {
                Timber.tag(TAG).i("Not compiled: $name ($key); the run ended before it")
            }
        }
        if (failures.isNotEmpty()) {
            runCatching {
                failureReport(context).writeText(
                    "${java.util.Date()}: ${container.id}, FEX ${container.fexCoreVersion}, Wine ${container.wineVersion}, config $config\n" +
                        "$failed failed, $produced built${ended?.let { ", $it" }.orEmpty()}\n$failures\n" +
                        "--- Wine output\n${wineOutput.trim().lines().takeLast(REPORT_LINES_PER_IMAGE * 2).joinToString("\n")}\n",
                )
            }.onFailure { Timber.tag(TAG).w(it, "Could not save the compile failure report") }
        }
        staging.listFiles().orEmpty().forEach { it.delete() }
        val total = enforceCap(container, state)
        writeState(container, state)
        Timber.tag(TAG).i(
            "Compile finished for ${container.id} in %.1f s%s: %d caches written (%s), %d failed; container caches now %s"
                .format(Locale.ROOT, (SystemClock.elapsedRealtime() - started) / 1000.0, ended?.let { " ($it)" }.orEmpty(), produced, mb(producedBytes), failed, mb(total)),
        )
        return Outcome(images.size, produced, ended)
    }

    private suspend fun waitForWineToExit(container: Container, stopRequested: () -> String?): Boolean {
        val deadline = SystemClock.elapsedRealtime() + WINE_EXIT_WAIT_MS
        while (true) {
            val running = ProcessHelper.listRunningWineProcesses()
            if (running.isEmpty()) return true
            if (stopRequested() != null || SystemClock.elapsedRealtime() > deadline) {
                skip(container, "Wine processes still running: ${running.joinToString()}")
                return false
            }
            delay(500)
        }
    }

    /** [images] whose bitness has an offline compiler in the prefix. */
    private fun withCompiler(container: Container, images: List<Pair<String, JSONObject>>, log: Boolean): List<Pair<String, JSONObject>> {
        val system32 = File(container.rootDir, ".wine/drive_c/windows/system32")
        return images.filter { (key, entry) ->
            val bits = entry.optInt("bits")
            val ok = File(system32, "FEXOfflineCompiler$bits.exe").isFile
            if (!ok && log) Timber.tag(TAG).i("Skip ${entry.optString("name")} ($key): no FEXOfflineCompiler$bits.exe in system32")
            ok
        }
    }

    /**
     * Whether this container's images failed often enough under the current FEX build, with none
     * built, that the compiler itself must be broken. The marks are per build: a change clears them.
     */
    private fun compilerUnusable(state: JSONObject): Boolean {
        val entries = imagesOf(state)
        var failed = 0
        for (key in entries.keys()) {
            val entry = entries.getJSONObject(key)
            if (entry.has("builtBlocks") || entry.optString("cacheName").isNotEmpty()) return false
            if (entry.has("failedBlocks")) failed++
        }
        return failed >= UNUSABLE_COMPILER_FAILURES
    }

    private fun unusableReason(container: Container) =
        "the code cache compiler of FEX ${container.fexCoreVersion} failed on $UNUSABLE_COMPILER_FAILURES or more images " +
            "here and never built a cache; it is not run again until the FEX build changes"

    /** Images to build, most blocks first, and the recorded blocks that wait below the rebuild threshold. */
    private class Selection(val images: List<Pair<String, JSONObject>>, val waitingBlocks: Int)

    /**
     * Images with no cache, or whose cumulative map grew by [REBUILD_GROWTH_PERCENT] of the blocks their
     * cache was built from. A compile rebuilds the whole cache, so a few misses wait for the next rebuild.
     */
    private fun selectImages(container: Container, state: JSONObject, log: Boolean = true): Selection {
        val entries = imagesOf(state)
        val selected = mutableListOf<Pair<String, JSONObject>>()
        var upToDate = 0
        var waiting = 0
        for (key in entries.keys()) {
            val entry = entries.getJSONObject(key)
            val name = entry.optString("name")
            val blocks = entry.optInt("blocks")
            val cacheName = entry.optString("cacheName")
            if (blocks == 0 || !File(mapsDir(container), "$key.bin").isFile) continue
            if (entry.has(PROTON_KEY) && blocks < BUILTIN_MIN_BLOCKS) continue
            val built = entry.optInt("builtBlocks", -1)
            if (built > 0 && cacheName.isNotEmpty() && File(cacheDir(container), cacheName).isFile) {
                val added = (blocks - built).coerceAtLeast(0)
                if (added * 100L < built * REBUILD_GROWTH_PERCENT.toLong()) {
                    upToDate++
                    waiting += added
                    continue
                }
            }
            if (entry.optInt("failedBlocks", -1) == blocks) {
                if (log) Timber.tag(TAG).i("Skip $name ($key): its compile failed at $blocks blocks and the map has not grown")
                continue
            }
            val evictedAt = entry.optInt("evictedAtBlocks")
            if (evictedAt > 0 && blocks < evictedAt * 2) {
                if (log) Timber.tag(TAG).i("Skip $name ($key): evicted for the storage cap at $evictedAt blocks; waiting for ${evictedAt * 2}")
                continue
            }
            selected += key to entry
        }
        if (upToDate > 0 && log) Timber.tag(TAG).i("$upToDate images have a current cache; $waiting new blocks below the rebuild threshold")
        return Selection(selected.sortedByDescending { it.second.optInt("blocks") }, waiting)
    }

    /** The container's cache cap: [BASE_CAP_BYTES], raised with the device's free storage up to [MAX_CAP_BYTES]. */
    private fun storageCap(dir: File, total: Long): Long {
        val free = runCatching { StatFs(dir.path).availableBytes }
            .onFailure { Timber.tag(TAG).w(it, "Could not read free storage for ${dir.path}") }
            .getOrDefault(0L)
        return ((total + free) / 4).coerceIn(BASE_CAP_BYTES, MAX_CAP_BYTES)
    }

    /** Deletes caches until the container's total is under its [storageCap]; returns the total left. */
    private fun enforceCap(container: Container, state: JSONObject): Long {
        val dir = cacheDir(container)
        val files = dir.listFiles { f -> f.isFile }.orEmpty()
        var total = files.sumOf { it.length() }
        val cap = storageCap(dir, total)
        if (total > BASE_CAP_BYTES) Timber.tag(TAG).i("Caches ${mb(total)}; cap ${mb(cap)} from free storage")
        if (total <= cap) return total
        val entries = imagesOf(state)
        val byCache = entries.keys().asSequence().map { entries.getJSONObject(it) }.associateBy { it.optString("cacheName") }
        // Least valuable first: files this does not track, then images not loaded for longest, then fewest blocks.
        val order = files.sortedWith(
            compareBy<File>(
                { if (byCache.containsKey(it.name)) 1 else 0 },
                { byCache[it.name]?.optLong("lastSeen") ?: 0L },
                { byCache[it.name]?.optInt("builtBlocks") ?: 0 },
            ),
        )
        for (file in order) {
            if (total <= cap) break
            val size = file.length()
            if (!file.delete()) continue
            total -= size
            byCache[file.name]?.let { entry ->
                entry.put("evictedAtBlocks", entry.optInt("builtBlocks"))
                entry.remove("builtBlocks")
                entry.remove("cacheName")
                entry.remove("cacheSize")
            }
            Timber.tag(TAG).i("Evicted ${file.name} ($size B): caches over the ${mb(cap)} cap")
        }
        return total
    }

    private fun buildOf(context: Context, container: Container, launcher: BionicProgramLauncherComponent): Pair<String, Map<String, String>> {
        val config = sortedMapOf<String, String>()
        val env = FEXCorePresetManager.getEnvVars(context, launcher.getFexCorePreset(), container)
        launcher.envVars?.let { env.putAll(it) }
        for (name in env) CODEGEN_OPTIONS[name.uppercase(Locale.ROOT)]?.let { config[it] = env.get(name) }
        if (FexCodeMaps.indirectBranchesEnabled()) config["CodeMapIndirectBranches"] = "1"
        val digest = MessageDigest.getInstance("SHA-256").digest(config.entries.joinToString(";").toByteArray())
        return "${container.fexCoreVersion}/${digest.take(8).joinToString("") { "%02x".format(it) }}" to config
    }

    private fun buildId(context: Context, container: Container, launcher: BionicProgramLauncherComponent) =
        buildOf(context, container, launcher).first

    /**
     * Deletes every cache in the prefix when [build] differs from the one the caches were compiled
     * for, including caches from before this state existed. The maps stay: they do not depend on the
     * FEX build. Returns whether [state] changed.
     */
    private fun invalidateIfBuildChanged(container: Container, state: JSONObject, build: String): Boolean {
        val old = state.optString("build")
        if (old == build) return false
        val caches = cacheDir(container).listFiles { f -> f.isFile }.orEmpty()
        val bytes = caches.sumOf { it.length() }
        val deleted = caches.count { it.delete() }
        val entries = imagesOf(state)
        entries.keys().forEach { key ->
            entries.getJSONObject(key).apply {
                remove("builtBlocks")
                remove("cacheName")
                remove("cacheSize")
                remove("failedBlocks")
                remove("evictedAtBlocks")
            }
        }
        state.put("build", build)
        Timber.tag(TAG).i("FEX build or settings changed (${old.ifEmpty { "none" }} -> $build): deleted $deleted caches (${mb(bytes)})")
        return true
    }

    /**
     * While code caches are off, deletes every cache in the prefix and the marks of what was built:
     * the FEX switch that records the maps also loads caches. The maps stay.
     * Returns whether [state] changed.
     */
    private fun deleteCachesWhileOff(container: Container, state: JSONObject): Boolean {
        val caches = cacheDir(container).listFiles { f -> f.isFile }.orEmpty()
        val entries = state.optJSONObject("images")
        val marked = entries?.keys()?.asSequence()?.map { entries.getJSONObject(it) }
            ?.filter { it.has("builtBlocks") || it.has("cacheName") || it.has("cacheSize") }?.toList().orEmpty()
        if (caches.isEmpty() && marked.isEmpty()) return false
        val bytes = caches.sumOf { it.length() }
        val deleted = caches.count { it.delete() }
        marked.forEach { entry ->
            entry.remove("builtBlocks")
            entry.remove("cacheName")
            entry.remove("cacheSize")
        }
        Timber.tag(TAG).i("Code caches are off: deleted $deleted caches (${mb(bytes)}) for ${container.id}")
        return marked.isNotEmpty()
    }

    private fun imagesOf(state: JSONObject): JSONObject =
        state.optJSONObject("images") ?: JSONObject().also { state.put("images", it) }

    private fun readState(container: Container): JSONObject {
        val state = runCatching { JSONObject(File(container.rootDir, STATE_FILE).readText()) }.getOrElse { JSONObject() }
        // Compile failures recorded before this retry generation are cleared once, so every image is
        // compiled again and the compiler's output is logged (failures from earlier app versions were
        // only in logs that are gone). The state is written back by the next compile step.
        if (state.optInt(FAIL_GEN_KEY) < FAIL_GEN) {
            val entries = imagesOf(state)
            entries.keys().forEach { entries.getJSONObject(it).remove("failedBlocks") }
            state.put(FAIL_GEN_KEY, FAIL_GEN)
        }
        return state
    }

    private fun writeState(container: Container, state: JSONObject) {
        runCatching {
            val file = File(container.rootDir, STATE_FILE)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(state.toString())
            if (!tmp.renameTo(file)) tmp.delete()
        }.onFailure { Timber.tag(TAG).w(it, "Could not save the code cache state") }
    }

    private fun tail(text: String): String = text.trim().lines().takeLast(LOG_TAIL_LINES).joinToString("\n")

    private fun mb(bytes: Long): String = "%.1f MB".format(Locale.ROOT, bytes / (1024.0 * 1024.0))
}
