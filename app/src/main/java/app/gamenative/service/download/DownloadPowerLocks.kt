package app.gamenative.service.download

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import timber.log.Timber

/**
 * Keeps the CPU and Wi-Fi at full speed while a game download runs. The foreground service only
 * keeps the process alive: with the screen off the CPU could still sleep between packets and
 * Wi-Fi drops into power save, which caps throughput well below the link. Both locks are
 * reference counted, so overlapping downloads nest, and they are always released in `finally`.
 */
object DownloadPowerLocks {
    private const val TAG = "GameNative:download"
    // Upper bound in case a release is ever missed; no single run should take this long.
    private const val WAKE_TIMEOUT_MS = 6 * 60 * 60 * 1000L

    @Volatile private var wake: PowerManager.WakeLock? = null
    @Volatile private var wifi: WifiManager.WifiLock? = null

    @Suppress("DEPRECATION")
    private fun wifiMode(): Int =
        // HIGH_PERF keeps power save off even with the screen off; from Android 14 the platform
        // only honours LOW_LATENCY (screen on, app in front), which still covers watching a download.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }

    @Synchronized
    private fun locks(context: Context): Pair<PowerManager.WakeLock?, WifiManager.WifiLock?> {
        val app = context.applicationContext
        if (wake == null) {
            wake = (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
        }
        if (wifi == null) {
            wifi = (app.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createWifiLock(wifiMode(), TAG)
        }
        return wake to wifi
    }

    suspend fun <T> held(context: Context, block: suspend () -> T): T {
        val (w, f) = runCatching { locks(context) }.getOrElse { Timber.w(it, "Download locks unavailable"); null to null }
        runCatching { w?.acquire(WAKE_TIMEOUT_MS) }.onFailure { Timber.w(it, "Download wake lock not acquired") }
        runCatching { f?.acquire() }.onFailure { Timber.w(it, "Download Wi-Fi lock not acquired") }
        try {
            return block()
        } finally {
            val _ = runCatching { if (f?.isHeld == true) f.release() }
            val _ = runCatching { if (w?.isHeld == true) w.release() }
        }
    }
}
