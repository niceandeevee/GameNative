package app.brighter

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * A tiny pattern shown for a moment when boosting starts. If it turns up in the captured picture,
 * the overlay is being captured too, and would feed back on itself until the screen was white.
 */
object Marker {
    private const val CELL = 12
    private const val GRID = 4
    const val SIZE = CELL * GRID
    private val COLORS = intArrayOf(Color.MAGENTA, Color.GREEN, Color.BLUE)

    // The overlay is slightly see-through, so what is behind it tints the pattern.
    private const val TOLERANCE = 100

    fun bitmap(): Bitmap {
        val pixels = IntArray(SIZE * SIZE) { colorAt(it % SIZE / CELL, it / SIZE / CELL) }
        return Bitmap.createBitmap(pixels, SIZE, SIZE, Bitmap.Config.ARGB_8888)
    }

    fun isVisibleIn(capture: Bitmap, left: Int, top: Int): Boolean {
        if (left < 0 || top < 0 || left + SIZE > capture.width || top + SIZE > capture.height) return false
        for (y in 0 until GRID) for (x in 0 until GRID) {
            val seen = capture.getPixel(left + x * CELL + CELL / 2, top + y * CELL + CELL / 2)
            if (!close(seen, colorAt(x, y))) return false
        }
        return true
    }

    private fun colorAt(x: Int, y: Int) = COLORS[(x + 2 * y) % COLORS.size]

    private fun close(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) < TOLERANCE &&
            abs(Color.green(a) - Color.green(b)) < TOLERANCE &&
            abs(Color.blue(a) - Color.blue(b)) < TOLERANCE
}
