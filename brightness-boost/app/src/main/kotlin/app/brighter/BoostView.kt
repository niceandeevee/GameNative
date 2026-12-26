package app.brighter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View

/** Draws the captured app with its linear light multiplied by [gain]; values above 1 are HDR. */
class BoostView(context: Context) : View(context) {
    private val shader = RuntimeShader(
        """
        uniform shader frame;
        uniform float gain;
        half4 main(float2 p) {
            half3 light = toLinearSrgb(frame.eval(p).rgb) * gain;
            return half4(fromLinearSrgb(light), 1);
        }
        """,
    )
    private val paint = Paint()
    private var frame: Bitmap? = null

    var gain = 1f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    fun show(bitmap: Bitmap) {
        frame = bitmap
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = frame ?: return
        val input = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        if (bitmap.width != width || bitmap.height != height) {
            input.setLocalMatrix(
                Matrix().apply {
                    setScale(width / bitmap.width.toFloat(), height / bitmap.height.toFloat())
                },
            )
        }
        shader.setInputShader("frame", input)
        shader.setFloatUniform("gain", gain)
        paint.shader = shader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}
