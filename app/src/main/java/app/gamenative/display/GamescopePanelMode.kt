package app.gamenative.display

import android.app.Activity
import android.os.Build
import android.view.Display
import timber.log.Timber
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Picks the panel mode a gamescope session runs on.
 *
 * In X11 mode the renderer asks SurfaceFlinger for the FPS cap's rate (SurfaceControl.setFrameRate in
 * VulkanRenderer), so a 60 fps cap gets a 60 Hz panel and every frame is shown for exactly one refresh. In gamescope
 * mode the gndrm daemon owns the layer and asks for nothing, so the panel stayed at 120 Hz while the game was capped
 * at 60. The daemon's vsync check then counted 10-20% of its publishes late (late=150-250 of ~1200 vsyncs per 10 s),
 * which leaves some frames on screen for one refresh and others for three: judder, most visible while turning.
 *
 * This asks the activity's window for the slowest mode, at the current resolution, that is a whole multiple of the
 * rate the session presents at (and at least 60 Hz). The panel listener in XServerScreen then sees the new rate and
 * reports it to the daemon and gamescope.
 */
object GamescopePanelMode {
    private const val TAG = "GamescopePanelMode"
    private const val MIN_PANEL_HZ = 60
    private const val HZ_TOLERANCE = 0.5f

    /** [presentFps] is the rate the session presents at (the cap, times the frame-generation multiplier); 0 = uncapped. */
    fun apply(activity: Activity?, presentFps: Int) {
        val window = activity?.window ?: return
        val display = displayOf(activity) ?: return
        val modeId = if (presentFps > 0) pickMode(display, presentFps)?.modeId ?: 0 else 0
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == modeId) return
        attrs.preferredDisplayModeId = modeId
        window.attributes = attrs
        val hz = display.supportedModes.firstOrNull { it.modeId == modeId }?.refreshRate
        Timber.tag(TAG).i("present rate %d fps -> panel mode %d (%s Hz)", presentFps, modeId, hz ?: "system default")
    }

    /** Hand the mode choice back to the system (session end). */
    fun clear(activity: Activity?) {
        val window = activity?.window ?: return
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == 0) return
        attrs.preferredDisplayModeId = 0
        window.attributes = attrs
    }

    /** The fastest rate the panel offers at its current resolution, whatever mode it is in now. */
    fun maxRefreshHz(activity: Activity?): Int? {
        val display = activity?.let { displayOf(it) } ?: return null
        return sameResolutionModes(display).maxOfOrNull { it.refreshRate }?.roundToInt()?.takeIf { it > 0 }
    }

    private fun pickMode(display: Display, presentFps: Int): Display.Mode? {
        val floor = maxOf(presentFps, MIN_PANEL_HZ)
        return sameResolutionModes(display)
            .filter { it.refreshRate + HZ_TOLERANCE >= floor && isMultipleOf(it.refreshRate, presentFps) }
            .minByOrNull { it.refreshRate }
    }

    private fun isMultipleOf(refreshHz: Float, fps: Int): Boolean {
        val ratio = refreshHz / fps
        return abs(ratio - ratio.roundToInt()) * fps < HZ_TOLERANCE
    }

    private fun sameResolutionModes(display: Display): List<Display.Mode> {
        val current = display.mode
        return display.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
    }

    @Suppress("DEPRECATION")
    private fun displayOf(activity: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display else activity.windowManager.defaultDisplay
}
