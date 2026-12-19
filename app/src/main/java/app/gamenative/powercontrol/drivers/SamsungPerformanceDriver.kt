package app.gamenative.powercontrol.drivers

import android.content.Context
import app.gamenative.PrefManager
import app.gamenative.powercontrol.PowerProfile
import app.gamenative.powercontrol.autotuning.DeviceGate
import app.gamenative.powercontrol.profiles.CpuGovernor
import app.gamenative.powercontrol.profiles.PerformancePreset
import com.samsung.sdk.sperf.CustomParams
import com.samsung.sdk.sperf.PerformanceManager
import com.samsung.sdk.sperf.SPerf
import timber.log.Timber

class SamsungPerformanceDriver(private val context: Context) : PerformanceDriver() {

    companion object {
        private const val TAG = "SamsungPerformanceDriver"

        // The SDK's "until stop()" timeout: it sends it to the boost service as -1 (BoostResource.TIMEOUT_INF).
        // 0 is passed through as 0 ms, so a boost requested with 0 ended at once.
        private const val TIMEOUT_INF = 99999999

        private const val CPU_LEVEL_MIN = 0
        private const val CPU_LEVEL_MAX = 4
        private const val GPU_LEVEL_MIN = 0
        private const val GPU_LEVEL_MAX = 4

        private const val BUS_LEVEL_MIN = 0
        private const val BUS_LEVEL_MAX = 4

        /**
         * Check if device is a Samsung device
         * This is a quick check before attempting SDK initialization
         */
        /** One line on whether the Samsung boost works, for crash and debug reports; null until the driver starts. */
        @Volatile
        var boostStatus: String? = null
            private set

        @Volatile
        private var rejectionLogged = false

        fun isSamsungDevice(): Boolean {
            return android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        }
    }

    private val performanceManager: PerformanceManager?
    private var isSamsungSdkAvailable: Boolean = false

    private var currentCpuMinLevel: Int = CPU_LEVEL_MIN
    private var currentCpuMaxLevel: Int = CPU_LEVEL_MAX
    private var currentGpuMinLevel: Int = GPU_LEVEL_MIN
    private var currentGpuMaxLevel: Int = GPU_LEVEL_MAX
    private var currentBusMinLevel: Int = BUS_LEVEL_MIN
    private var currentBusMaxLevel: Int = BUS_LEVEL_MAX

    /** Timeout each boost is requested with: unlimited, or the service's maximum when it sets one. */
    private var boostTimeoutMs: Int = TIMEOUT_INF

    /** Last request per boost type, re-sent before a limited timeout runs out. */
    private val activeBoosts = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    private var refreshTimer: java.util.Timer? = null

    /**
     * Per boost type, the SDK level index for each of our levels 0 (lowest performance) .. 4 (highest), found by
     * sorting the service's level table by value; the SDK doesn't define which end of its 0..4 is the fast one.
     */
    private val levelOrder = HashMap<Int, IntArray>()

    init {
        // SPerf.initialize() returns false when the boost library (/system/lib64/libperfsdk.performance.samsung.so)
        // can't be loaded, and getInstance() then returns null. Both used to be ignored, so the driver reported
        // itself ready while every CPU/GPU/bus request was dropped. The library is a vendor public library: since
        // targetSdk 31 the app can only open it when the manifest lists it (<uses-native-library>).
        performanceManager = try {
            SPerf.setDebugModeEnabled(false)
            if (!SPerf.initialize(context)) {
                Timber.tag(TAG).w("Samsung Performance SDK not available: boost library did not load")
                boostStatus = "unavailable (boost library did not load)"
                null
            } else {
                PerformanceManager.getInstance().also { pm ->
                    if (pm == null) {
                        Timber.tag(TAG).w("Samsung Performance SDK not available: no PerformanceManager")
                        boostStatus = "unavailable (no PerformanceManager)"
                    } else {
                        isSamsungSdkAvailable = true
                        boostTimeoutMs = readMaxTimeout()
                        boostStatus = "SDK ${SPerf.getVersionName()} ready"
                        Timber.tag(TAG).i(
                            "Samsung Performance SDK ${SPerf.getVersionName()} initialized; boost timeout " +
                                (if (boostTimeoutMs == TIMEOUT_INF) "unlimited" else "${boostTimeoutMs}ms (refreshed)"),
                        )
                    }
                }
            }
        } catch (e: Throwable) {
            Timber.tag(TAG).w("Samsung Performance SDK not available: ${e.message}")
            boostStatus = "unavailable (${e.javaClass.simpleName}: ${e.message})"
            null
        }
    }

    /**
     * Reads the service's per-resource tables through the SDK's internal BoostResource (package-private, so by
     * reflection): logs what each level 0..4 maps to, and returns the smallest max timeout ([TIMEOUT_INF] when none
     * is limited). A request whose timeout is over the maximum is rejected by the SDK, not clamped.
     */
    private fun readMaxTimeout(): Int {
        return try {
            val control = Class.forName("com.samsung.sdk.sperf.BoostLevelControl")
            val get = control.getDeclaredMethod("getBoostResource", Int::class.javaPrimitiveType).apply { isAccessible = true }
            val resClass = Class.forName("com.samsung.sdk.sperf.BoostResource")
            val table = resClass.getDeclaredField("levelTable").apply { isAccessible = true }
            val max = resClass.getDeclaredField("maxTimeout").apply { isAccessible = true }
            val names = mapOf(0 to "CPU_MIN", 1 to "CPU_MAX", 2 to "GPU_MIN", 3 to "GPU_MAX", 4 to "BUS_MIN", 5 to "BUS_MAX")
            var smallest = TIMEOUT_INF
            for ((type, name) in names) {
                val res = get.invoke(null, type)
                if (res == null) {
                    Timber.tag(TAG).i("Boost $name: not offered")
                    continue
                }
                val values = table.get(res) as? IntArray
                val levels = values?.joinToString() ?: "?"
                if (values != null && values.size == CPU_LEVEL_MAX + 1 && values.distinct().size > 1) {
                    levelOrder[type] = values.indices.sortedBy { values[it] }.toIntArray()
                }
                val maxTimeout = max.getInt(res)
                Timber.tag(TAG).i("Boost $name levels 0..4 = [$levels] (used as ${levelOrder[type]?.joinToString() ?: "0, 1, 2, 3, 4"}), max timeout ${if (maxTimeout == TIMEOUT_INF) "unlimited" else "${maxTimeout}ms"}")
                if (maxTimeout in 1 until smallest) smallest = maxTimeout
            }
            smallest
        } catch (e: Throwable) {
            Timber.tag(TAG).w("Could not read Samsung boost tables: ${e.message}")
            TIMEOUT_INF
        }
    }

    /** Sends a boost request; the SDK reports failure as a negative return code rather than an exception. */
    private fun requestBoost(params: CustomParams) {
        val result = performanceManager?.start(params) ?: error("Performance Manager unavailable")
        if (result < 0) {
            boostStatus = "boost requests rejected (code $result)"
            if (!rejectionLogged) {
                rejectionLogged = true
                Timber.tag(TAG).w("Samsung boost rejected by the system (code %d); CPU/GPU boosts are off", result)
            }
        }
        check(result >= 0) { "boost request rejected (code $result)" }
    }

    /** Requests one boost type at [level] and remembers it so a limited timeout can be refreshed. */
    private fun boost(type: Int, level: Int) {
        val sdkLevel = levelOrder[type]?.getOrNull(level) ?: level
        val params = CustomParams()
        val added = params.add(type, sdkLevel, boostTimeoutMs)
        check(added >= 0) { "boost type $type level $sdkLevel not accepted by the SDK (code $added)" }
        requestBoost(params)
        activeBoosts[type] = sdkLevel
        if (boostTimeoutMs != TIMEOUT_INF) scheduleRefresh()
    }

    @Synchronized
    private fun scheduleRefresh() {
        if (refreshTimer != null) return
        val period = (boostTimeoutMs - 500L).coerceAtLeast(500L)
        refreshTimer = java.util.Timer("SamsungBoostRefresh", true).apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    for ((type, level) in activeBoosts) {
                        try {
                            val params = CustomParams()
                            if (params.add(type, level, boostTimeoutMs) >= 0) performanceManager?.start(params)
                        } catch (e: Exception) {
                            Timber.tag(TAG).w("Boost refresh failed for type $type: ${e.message}")
                        }
                    }
                }
            }, period, period)
        }
    }

    @Synchronized
    private fun cancelRefresh() {
        refreshTimer?.cancel()
        refreshTimer = null
        activeBoosts.clear()
    }

    override fun isDriverSupported(): Boolean {
        return isSamsungSdkAvailable
    }

    override fun isGpuSupported(): Boolean {
        return isSamsungSdkAvailable
    }

    override fun isBusSupported(): Boolean {
        return isSamsungSdkAvailable
    }

    override fun getDisplayUnit(): DisplayUnit {
        return DisplayUnit.INTEGER
    }

    override fun start() {
        // No-op for Samsung driver
        // Performance controls are started individually by setMinCpuValue, setMaxCpuValue, etc.
        // Each setter calls performanceManager.start(params) with specific CustomParams
        if (!isDriverSupported()) return
        Timber.tag(TAG).d("Samsung Performance Driver ready (controls started by individual setters)")
    }

    override fun stop() {
        if (!isDriverSupported()) return

        try {
            cancelRefresh()
            performanceManager?.stop()
            Timber.tag(TAG).d("Stopped Samsung Performance Manager")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to stop Samsung Performance Manager")
        }
    }

    override fun getCurrentMinCpuValue(): Long {
        return currentCpuMinLevel.toLong()
    }

    override fun getCurrentMaxCpuValue(): Long {
        return currentCpuMaxLevel.toLong()
    }

    override fun getAvailableCpuFrequencies(): List<Long> {
        return (CPU_LEVEL_MIN..CPU_LEVEL_MAX).map { it.toLong() }
    }

    override fun setMinCpuValue(value: Long): Boolean {
        if (!isDriverSupported()) return false

        return try {
            val level = value.toInt().coerceIn(CPU_LEVEL_MIN, CPU_LEVEL_MAX)

            boost(CustomParams.TYPE_CPU_MIN, level)
            currentCpuMinLevel = level

            Timber.tag(TAG).d("Set CPU min level to $level")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set CPU min level")
            false
        }
    }

    override fun setMaxCpuValue(value: Long): Boolean {
        if (!isDriverSupported()) return false

        return try {
            val level = value.toInt().coerceIn(CPU_LEVEL_MIN, CPU_LEVEL_MAX)

            boost(CustomParams.TYPE_CPU_MAX, level)
            currentCpuMaxLevel = level

            Timber.tag(TAG).d("Set CPU max level to $level")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set CPU max level")
            false
        }
    }

    override fun getCurrentGpuValue(): Long {
        return currentGpuMinLevel.toLong()
    }

    override fun getAvailableGpuFrequencies() = emptyList<Long>()

    override fun getCurrentMinGpuPowerLevel(): Int {
        return currentGpuMinLevel
    }

    override fun getCurrentMaxGpuPowerLevel(): Int {
        return currentGpuMaxLevel
    }

    override fun getNumGpuPowerLevels(): Int {
        return GPU_LEVEL_MAX - GPU_LEVEL_MIN + 1
    }

    override fun setMinGpuPowerLevel(level: Int): Boolean {
        if (!isDriverSupported()) return false

        return try {
            val gpuLevel = level.coerceIn(GPU_LEVEL_MIN, GPU_LEVEL_MAX)

            boost(CustomParams.TYPE_GPU_MIN, gpuLevel)
            currentGpuMinLevel = gpuLevel

            Timber.tag(TAG).d("Set GPU min level to $gpuLevel")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set GPU min level")
            false
        }
    }

    override fun setMaxGpuPowerLevel(level: Int): Boolean {
        if (!isDriverSupported()) return false

        return try {
            val gpuLevel = level.coerceIn(GPU_LEVEL_MIN, GPU_LEVEL_MAX)

            boost(CustomParams.TYPE_GPU_MAX, gpuLevel)
            currentGpuMaxLevel = gpuLevel

            Timber.tag(TAG).d("Set GPU max level to $gpuLevel")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set GPU max level")
            false
        }
    }

    override fun getCurrentMinBusLevel(): Int {
        return currentBusMinLevel
    }

    override fun getCurrentMaxBusLevel(): Int {
        return currentBusMaxLevel
    }

    override fun getNumBusLevels(): Int {
        return BUS_LEVEL_MAX - BUS_LEVEL_MIN + 1
    }

    override fun setMinBusLevel(level: Int): Boolean {
        if (!isBusSupported()) return false

        return try {
            val busLevel = level.coerceIn(BUS_LEVEL_MIN, BUS_LEVEL_MAX)

            boost(CustomParams.TYPE_BUS_MIN, busLevel)
            currentBusMinLevel = busLevel

            Timber.tag(TAG).d("Set RAM bus min level to $busLevel")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set RAM bus min level")
            false
        }
    }

    override fun setMaxBusLevel(level: Int): Boolean {
        if (!isBusSupported()) return false

        return try {
            val busLevel = level.coerceIn(BUS_LEVEL_MIN, BUS_LEVEL_MAX)

            boost(CustomParams.TYPE_BUS_MAX, busLevel)
            currentBusMaxLevel = busLevel

            Timber.tag(TAG).d("Set RAM bus max level to $busLevel")
            true
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set RAM bus max level")
            false
        }
    }

    override fun getDefaultProfile(): PowerProfile {
        // Samsung driver uses integer levels (0-4)
        // Default: Balanced profile (full range)

        return PowerProfile(
            enablePowerControl = PrefManager.powerControlDefaultEnabled,
            adaptiveFpsCapEnabled = DeviceGate.isDeviceSupported(),
            enableAutoTuning = false,
            enablePerClusterTuning = false,
            enableGamePinning = false,
            name = PerformancePreset.BALANCED.displayName,
            governor = CpuGovernor.SCHEDUTIL, // Samsung doesn't use governors, but we need a value
            minCpuFreq = 0, // CPU level 0
            maxCpuFreq = 4, // CPU level 4
            minGpuPowerLevel = 0, // GPU level 0
            maxGpuPowerLevel = 4,  // GPU level 4
            minBusLevel = 0,
            maxBusLevel = 4
        )
    }
}
