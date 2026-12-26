package app.brighter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.abs

/**
 * A tiny pattern shown for a moment when boosting starts. If it turns up in the captured picture,
 * the whole screen is being captured, and the overlay would feed back on itself until it was white.
 */
class MarkerView(context: Context) : View(context) {
    private val paint = Paint()

    override fun onDraw(canvas: Canvas) = forEachCell { x, y, color ->
        paint.color = color
        canvas.drawRect(
            (x * CELL).toFloat(), (y * CELL).toFloat(),
            ((x + 1) * CELL).toFloat(), ((y + 1) * CELL).toFloat(), paint,
        )
    }

    fun isVisibleIn(capture: Bitmap): Boolean {
        val at = IntArray(2).also(::getLocationOnScreen)
        if (at[0] < 0 || at[1] < 0 || at[0] + SIZE > capture.width || at[1] + SIZE > capture.height) return false
        var matches = true
        forEachCell { x, y, color ->
            val seen = capture.getPixel(at[0] + x * CELL + CELL / 2, at[1] + y * CELL + CELL / 2)
            if (!close(seen, color)) matches = false
        }
        return matches
    }

    private fun close(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) < 60 &&
            abs(Color.green(a) - Color.green(b)) < 60 &&
            abs(Color.blue(a) - Color.blue(b)) < 60

    private inline fun forEachCell(block: (x: Int, y: Int, color: Int) -> Unit) {
        for (y in 0 until GRID) for (x in 0 until GRID) block(x, y, COLORS[(x + 2 * y) % COLORS.size])
    }

    companion object {
        private const val CELL = 12
        private const val GRID = 4
        const val SIZE = CELL * GRID
        private val COLORS = intArrayOf(Color.MAGENTA, Color.GREEN, Color.BLUE)
    }
}
