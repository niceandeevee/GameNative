package app.gamenative.display

import android.view.Display

/**
 * The rate the panel scans out at, in Hz, or null when the display reports none.
 *
 * [Display.getRefreshRate] can return the app's frame-rate override (a rendering rate the system picked for
 * this app) instead of the panel's rate, so the active mode's rate is read first and the old reading is the
 * fallback.
 */
fun Display.physicalRefreshRate(): Float? {
    val modeRate = runCatching { mode?.refreshRate }.getOrNull()
    if (modeRate != null && modeRate.isFinite() && modeRate > 0f) return modeRate
    return runCatching { refreshRate }.getOrNull()?.takeIf { it.isFinite() && it > 0f }
}
