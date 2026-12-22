package app.gamenative.display

import android.app.Activity
import android.os.Build
import android.view.Display
import android.view.InputDevice
import android.view.View
import android.view.ViewGroup
import timber.log.Timber

/**
 * Window and view hints for a running game session.
 *
 * - Touch boost: by default the system raises the panel to its top rate for a while after every touch. A game
 *   played on the touch controls is touched all the time, so the panel never drops to the capped rate the
 *   session asked for. The boost is turned off while the session runs and put back when it ends.
 * - Overlays (FPS counter, performance HUD) redraw often but need no high rate; they ask for a low one so their
 *   redraws do not hold the panel up.
 * - On an external display (DeX, HDMI) the window asks the display for its low-latency (game) mode.
 * - Input views get pointer and joystick events as they arrive instead of batched to the next frame.
 */
object SessionWindowHints {
    private const val TAG = "SessionWindowHints"

    private var savedTouchBoost: Boolean? = null
    private var minimalPostProcessingOn = false

    fun apply(activity: Activity?) {
        val window = activity?.window ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && savedTouchBoost == null) {
            runCatching {
                val previous = window.frameRateBoostOnTouchEnabled
                window.frameRateBoostOnTouchEnabled = false
                savedTouchBoost = previous
            }.onFailure { Timber.tag(TAG).w(it, "touch boost unchanged") }
        }
        updateExternalDisplay(activity)
    }

    /** Asks an external display for its game mode while the session's window is on one; drops the request otherwise. */
    fun updateExternalDisplay(activity: Activity?) {
        val window = activity?.window ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val external = runCatching { (activity.display?.displayId ?: Display.DEFAULT_DISPLAY) != Display.DEFAULT_DISPLAY }
            .getOrDefault(false)
        if (external == minimalPostProcessingOn) return
        runCatching {
            window.setPreferMinimalPostProcessing(external)
            minimalPostProcessingOn = external
            Timber.tag(TAG).i("minimal post-processing %s", if (external) "requested" else "released")
        }.onFailure { Timber.tag(TAG).w(it, "minimal post-processing unchanged") }
    }

    fun restore(activity: Activity?) {
        val window = activity?.window ?: return
        savedTouchBoost?.let { previous ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                runCatching { window.frameRateBoostOnTouchEnabled = previous }
                    .onFailure { Timber.tag(TAG).w(it, "touch boost not restored") }
            }
            savedTouchBoost = null
        }
        if (minimalPostProcessingOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val _ = runCatching { window.setPreferMinimalPostProcessing(false) }
            minimalPostProcessingOn = false
        }
    }

    /** Asks for a low frame rate for [view] and every view under it (overlays that need no high rate). */
    @JvmStatic
    fun requestLowFrameRate(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val _ = runCatching { view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_LOW) }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) requestLowFrameRate(view.getChildAt(i))
        }
    }

    /** Pointer and joystick events reach [view] as they arrive instead of once per frame. */
    @JvmStatic
    fun requestUnbufferedInput(view: View?) {
        if (view == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            view.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER or InputDevice.SOURCE_CLASS_JOYSTICK)
        }.onFailure { Timber.tag(TAG).w(it, "unbuffered dispatch unavailable") }
    }
}
