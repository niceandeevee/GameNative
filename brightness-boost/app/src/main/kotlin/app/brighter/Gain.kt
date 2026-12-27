package app.brighter

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.sqrt

/** Brightness multipliers, in linear light, relative to normal (SDR) white. */
object Gain {
    const val MIN = 1f
    const val MAX = 4f
    const val DEFAULT = 2f
    const val STEP = 0.25f
    private const val KEY = "gain"
    private const val KEY_WHOLE_SCREEN = "wholePhone"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("brighter", Context.MODE_PRIVATE)

    fun load(context: Context): Float = prefs(context).getFloat(KEY, DEFAULT).coerceIn(MIN, MAX)

    fun save(context: Context, gain: Float) =
        prefs(context).edit().putFloat(KEY, gain.coerceIn(MIN, MAX)).apply()

    /** Whether to boost the whole phone rather than one app. Off by default: some phones turn HDR off for it. */
    fun wholeScreen(context: Context) =
        CaptureExclusion.isSupported && prefs(context).getBoolean(KEY_WHOLE_SCREEN, false)

    fun setWholeScreen(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_WHOLE_SCREEN, on).apply()

    /**
     * The most opaque each of two stacked layers can be while Android still lets touches through
     * both. The window and the picture inside it each count, and their opacities combine.
     */
    fun touchSafeOpacity(limit: Float): Float =
        (1f - sqrt(1f - limit.coerceIn(0f, 1f)) - 0.01f).coerceAtLeast(0.1f)

    /**
     * Gain for an overlay blended at [opacity] over the original picture so the result is [wanted]
     * times as bright. Never above [headroom], the most the display can show right now: anything
     * higher would clip highlights to flat white.
     */
    fun forOverlay(wanted: Float, opacity: Float, headroom: Float): Float =
        ((wanted - (1f - opacity)) / opacity).coerceIn(1f, maxOf(1f, headroom))
}
