package app.brighter

import android.os.Build
import android.util.Log
import android.view.Display

/** What the display did at each step of starting up, for working out why a phone will not boost. */
object SelfTest {
    var report = ""
        private set
    var isRunning = false
        private set

    /** Brighter's own screen shows HDR squares, which must be off while judging the overlay alone. */
    var wantsHdrActivity = true

    fun begin(display: Display, wholeScreen: Boolean) {
        isRunning = true
        wantsHdrActivity = wholeScreen
        report = "Brighter ${BuildConfig.VERSION_NAME}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}\n"
        add(if (wholeScreen) "Mode: whole phone" else "Mode: one app")
        if (Build.VERSION.SDK_INT >= 36) add("Highest possible: %.2f×".format(display.highestHdrSdrRatio))
        record("Before capture", display, null)
    }

    /** Notes the current headroom and returns it. */
    fun record(step: String, display: Display, pipe: FramePipe?): Float {
        val headroom = if (display.isHdrSdrRatioAvailable) display.hdrSdrRatio else 1f
        val frames = pipe?.let { ", frames ${it.shown.get()}/${it.returned.get()}" } ?: ""
        add("%s: %.2f×, %.0f Hz%s".format(step, headroom, display.refreshRate, frames))
        return headroom
    }

    fun finish(result: String) {
        add(result)
        isRunning = false
    }

    fun stop() {
        isRunning = false
        wantsHdrActivity = true
    }

    private fun add(line: String) {
        Log.i("Brighter", line)
        report += line + "\n"
    }
}
