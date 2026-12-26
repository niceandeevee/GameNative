package app.brighter

import android.content.Context
import android.content.SharedPreferences

/** Brightness multipliers, in linear light, relative to normal (SDR) white. */
object Gain {
    const val MIN = 1f
    const val MAX = 4f
    const val DEFAULT = 2f
    const val STEP = 0.25f
    private const val KEY = "gain"
    private const val KEY_WHOLE_SCREEN = "wholeScreen"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("brighter", Context.MODE_PRIVATE)

    fun load(context: Context): Float = prefs(context).getFloat(KEY, DEFAULT).coerceIn(MIN, MAX)

    fun save(context: Context, gain: Float) =
        prefs(context).edit().putFloat(KEY, gain.coerceIn(MIN, MAX)).apply()

    /** Whether to boost the whole phone; false once this phone has turned out not to allow it. */
    fun wholeScreen(context: Context) =
        CaptureExclusion.isSupported && prefs(context).getBoolean(KEY_WHOLE_SCREEN, true)

    fun useSingleApp(context: Context) = prefs(context).edit().putBoolean(KEY_WHOLE_SCREEN, false).apply()

    /**
     * Gain for an overlay blended at [opacity] over the original picture so the result is [wanted]
     * times as bright. Never above [headroom], the most the display can show right now: anything
     * higher would clip highlights to flat white.
     */
    fun forOverlay(wanted: Float, opacity: Float, headroom: Float): Float =
        ((wanted - (1f - opacity)) / opacity).coerceIn(1f, maxOf(1f, headroom))
}
