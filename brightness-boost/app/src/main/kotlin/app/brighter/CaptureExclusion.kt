package app.brighter

import android.util.Log
import android.view.SurfaceControl
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method

/**
 * Keeps a layer out of screen captures, so the whole screen can be captured without the overlay
 * capturing itself. Android uses this flag for its own rounded corners. It needs no permission, but
 * the method is not in the public SDK, so it can be missing: callers must cope with false.
 */
object CaptureExclusion {
    private val method: Method? by lazy {
        try {
            HiddenApiBypass.addHiddenApiExemptions("Landroid/view/SurfaceControl\$Transaction;->setSkipScreenshot")
            SurfaceControl.Transaction::class.java.getMethod(
                "setSkipScreenshot", SurfaceControl::class.java, Boolean::class.javaPrimitiveType,
            )
        } catch (e: Exception) {
            unavailable(e)
        } catch (e: LinkageError) {
            unavailable(e)
        }
    }

    val isSupported get() = method != null

    fun apply(transaction: SurfaceControl.Transaction, layer: SurfaceControl) {
        try {
            method?.invoke(transaction, layer, true)
        } catch (e: ReflectiveOperationException) {
            unavailable(e)
        }
    }

    private fun unavailable(cause: Throwable): Method? {
        Log.w("Brighter", "Cannot keep the overlay out of captures", cause)
        return null
    }
}
