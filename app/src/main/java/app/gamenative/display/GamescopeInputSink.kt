package app.gamenative.display

import com.winlator.xserver.Pointer
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import timber.log.Timber

/** Gamescope-mode input retarget: Android-injected input is forwarded to gamescope's wayland seat via the gndrm injector (installed with XServer.setInputEventSink); X11 mode installs none. */
class GamescopeInputSink(private val screenInfo: ScreenInfo) : XServer.InputEventSink {
    /** The guest cursor, as this sink has moved it: it starts where the seat's does, and stops at the screen edges as the seat's does. */
    private var cursorX = 0
    private var cursorY = 0

    override fun pointerMove(x: Int, y: Int) {
        val targetX = x.coerceIn(0, screenInfo.width - 1)
        val targetY = y.coerceIn(0, screenInfo.height - 1)
        val dx = targetX - cursorX
        val dy = targetY - cursorY
        cursorX = targetX
        cursorY = targetY
        if (dx != 0 || dy != 0) GameNativeDrm.nativePointerMotion(dx, dy)
    }

    override fun pointerMoveDelta(dx: Int, dy: Int) {
        cursorX = (cursorX + dx).coerceIn(0, screenInfo.width - 1)
        cursorY = (cursorY + dy).coerceIn(0, screenInfo.height - 1)
        GameNativeDrm.nativePointerMotion(dx, dy)
        recordMotion(dx, dy)
    }

    // Relative-motion pacing, logged every 10 s while it flows: how often stick/touch motion reaches the seat and
    // the longest gap inside a movement, to tell input hitches apart from frame pacing in a user's log.
    private var motionEvents = 0
    private var motionPixels = 0L
    private var lastMotionNanos = 0L
    private var maxMotionGapNanos = 0L
    private var motionWindowStart = 0L

    private fun recordMotion(dx: Int, dy: Int) {
        val now = System.nanoTime()
        if (motionWindowStart == 0L) motionWindowStart = now
        val gap = now - lastMotionNanos
        // A pause longer than this is the stick at rest, not a hitch.
        if (lastMotionNanos != 0L && gap < MOTION_REST_NANOS && gap > maxMotionGapNanos) maxMotionGapNanos = gap
        lastMotionNanos = now
        motionEvents++
        motionPixels += kotlin.math.abs(dx) + kotlin.math.abs(dy)
        if (now - motionWindowStart >= MOTION_LOG_WINDOW_NANOS) {
            Timber.tag("GamescopeInput").i(
                "relative motion: %d events (%d px) in %d ms, longest gap %.1f ms",
                motionEvents, motionPixels, (now - motionWindowStart) / 1_000_000, maxMotionGapNanos / 1e6,
            )
            motionEvents = 0
            motionPixels = 0
            maxMotionGapNanos = 0
            motionWindowStart = now
        }
    }

    /** What the seat holds. Callers repeat presses (stick axes, key auto-repeat) and release once; the seat counts every press, so only state changes go through. */
    private val pressedKeys = HashSet<Int>()
    private val pressedButtons = HashSet<Int>()

    override fun pointerButton(button: Pointer.Button, pressed: Boolean) {
        when (button) {
            Pointer.Button.BUTTON_LEFT -> sendButton(BTN_LEFT, pressed)
            Pointer.Button.BUTTON_MIDDLE -> sendButton(BTN_MIDDLE, pressed)
            Pointer.Button.BUTTON_RIGHT -> sendButton(BTN_RIGHT, pressed)
            Pointer.Button.BUTTON_SCROLL_UP ->
                if (pressed) GameNativeDrm.nativePointerAxis(AXIS_VERTICAL, -1f)
            Pointer.Button.BUTTON_SCROLL_DOWN ->
                if (pressed) GameNativeDrm.nativePointerAxis(AXIS_VERTICAL, 1f)
            Pointer.Button.BUTTON_SCROLL_CLICK_LEFT ->
                if (pressed) GameNativeDrm.nativePointerAxis(AXIS_HORIZONTAL, -1f)
            Pointer.Button.BUTTON_SCROLL_CLICK_RIGHT ->
                if (pressed) GameNativeDrm.nativePointerAxis(AXIS_HORIZONTAL, 1f)
        }
    }

    override fun keyPress(xKeycode: XKeycode, keysym: Int) {
        sendKey(evdevCode(xKeycode), true)
    }

    override fun keyRelease(xKeycode: XKeycode) {
        sendKey(evdevCode(xKeycode), false)
    }

    /** Synchronized so a press and a release from different threads reach the seat in the order the state changed. */
    @Synchronized
    private fun sendKey(code: Int, pressed: Boolean) {
        if (if (pressed) pressedKeys.add(code) else pressedKeys.remove(code)) {
            GameNativeDrm.nativeKey(code, pressed)
        }
    }

    @Synchronized
    private fun sendButton(code: Int, pressed: Boolean) {
        if (if (pressed) pressedButtons.add(code) else pressedButtons.remove(code)) {
            GameNativeDrm.nativePointerButton(code, pressed)
        }
    }

    private companion object {
        // evdev button codes (<linux/input-event-codes.h>)
        const val BTN_LEFT = 0x110
        const val BTN_RIGHT = 0x111
        const val BTN_MIDDLE = 0x112

        const val AXIS_VERTICAL = 0
        const val AXIS_HORIZONTAL = 1

        const val MOTION_REST_NANOS = 100_000_000L
        const val MOTION_LOG_WINDOW_NANOS = 10_000_000_000L

        /** X11 keycode = evdev keycode + 8 (historical Xorg offset). */
        const val X11_KEYCODE_OFFSET = 8

        /** XKeycode.id is a Byte; mask before widening or codes >127 go negative. */
        private fun evdevCode(xKeycode: XKeycode): Int =
            (xKeycode.id.toInt() and 0xFF) - X11_KEYCODE_OFFSET
    }
}
