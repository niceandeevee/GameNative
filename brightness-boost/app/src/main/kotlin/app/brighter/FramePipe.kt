package app.brighter

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.hardware.DataSpace
import android.hardware.HardwareBuffer
import android.hardware.SyncFence
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.SurfaceControl
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.abs

/**
 * Hands captured frames straight to the display compositor, which brightens them itself. Nothing is
 * redrawn or copied, and frames never wait for the main thread, so the boosted picture stays as
 * close behind the original as Android allows.
 *
 * A layer whose data space is RANGE_EXTENDED is shown at its declared HDR/SDR ratio times normal
 * brightness, so declaring a ratio of 2 on an ordinary frame makes it twice as bright.
 */
class FramePipe(width: Int, height: Int, private val refreshRate: Float, private val onFirstFrame: () -> Unit) {
    private val thread = HandlerThread("frames", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val releaser = Executors.newSingleThreadExecutor()
    private val transaction = SurfaceControl.Transaction()
    private val layer = SurfaceControl.Builder().setName("Brighter frames").setFormat(PixelFormat.RGBA_8888).build()

    // Used only on the frame thread, except while constructing.
    private var reader = newReader(width, height)
    private var frameSize: Size? = null
    private var target: Size? = null
    private var latest: HardwareBuffer? = null
    private var closed = false

    val surface: Surface = reader.surface

    /** Moves the layer into a window whose surface has just been created. */
    fun attachTo(parent: SurfaceControl) = post {
        transaction.reparent(layer, parent)
            .setLayer(layer, 1)
            .setOpaque(layer, true)
            .setFrameRate(layer, refreshRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            .apply()
    }

    /** Detaches before the window's surface goes away. */
    fun detach() = post { transaction.reparent(layer, null).apply() }

    /** Shows frames that exactly fill a screen of [size]; null hides them. */
    fun showOn(size: Size?) = post {
        if (target != size) {
            target = size
            transaction.setVisibility(layer, isVisible()).apply()
        }
    }

    /** [gain] is how bright frames are now; [wanted] asks the display to make room for more. */
    fun setGain(gain: Float, wanted: Float) = post {
        transaction.setExtendedRangeBrightness(layer, gain, maxOf(gain, wanted)).apply()
    }

    /** Switches to a new capture size; [onReady] gets the surface to capture into. */
    fun resize(width: Int, height: Int, onReady: (Surface) -> Unit) = post {
        val old = reader
        reader = newReader(width, height)
        onReady(reader.surface)
        old.close()
    }

    /** Copies the most recent frame to memory, or gives null if there has not been one. */
    fun snapshot(onResult: (Bitmap?) -> Unit) = post {
        onResult(
            latest?.let { Bitmap.wrapHardwareBuffer(it, ColorSpace.get(ColorSpace.Named.SRGB)) }
                ?.copy(Bitmap.Config.ARGB_8888, false),
        )
    }

    fun close() {
        post {
            closed = true
            transaction.reparent(layer, null).apply()
            layer.release()
            reader.close()
            latest?.close()
            releaser.shutdown()
        }
        thread.quitSafely()
    }

    private fun post(block: () -> Unit) {
        handler.post { if (!closed) block() }
    }

    private fun newReader(width: Int, height: Int) = ImageReader.newInstance(
        width, height, PixelFormat.RGBA_8888, MAX_IMAGES,
        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY,
    ).apply { setOnImageAvailableListener(::onFrame, handler) }

    private fun onFrame(source: ImageReader) {
        if (closed || source !== reader) return
        val image = try {
            source.acquireLatestImage()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Compositor is still holding every buffer; skipping a frame", e)
            null
        } ?: return
        val buffer = image.hardwareBuffer ?: return image.close()

        val ready = image.fence
        val first = frameSize == null
        frameSize = Size(image.width, image.height)
        transaction
            .setBuffer(layer, buffer, ready) { released -> recycle(image, released) }
            .setDataSpace(layer, extended(image.dataSpace))
            .setVisibility(layer, isVisible())
            .apply()
        ready.close() // The transaction keeps its own reference.
        latest?.close()
        latest = buffer
        if (first) onFirstFrame()
    }

    /** Returns a buffer for reuse once the display has finished reading it. */
    private fun recycle(image: Image, released: SyncFence) {
        try {
            releaser.execute {
                released.awaitForever()
                released.close()
                image.close()
            }
        } catch (_: RejectedExecutionException) {
            image.close() // Already shut down.
        }
    }

    private fun isVisible(): Boolean {
        val screen = target ?: return false
        val frame = frameSize ?: return false
        return abs(screen.width - frame.width) <= 2 && abs(screen.height - frame.height) <= 2
    }

    private fun extended(dataSpace: Int): Int {
        val standard = DataSpace.getStandard(dataSpace)
        val transfer = DataSpace.getTransfer(dataSpace)
        return if (standard == DataSpace.STANDARD_UNSPECIFIED || transfer == DataSpace.TRANSFER_UNSPECIFIED) {
            DataSpace.pack(DataSpace.STANDARD_BT709, DataSpace.TRANSFER_SRGB, DataSpace.RANGE_EXTENDED)
        } else {
            DataSpace.pack(standard, transfer, DataSpace.RANGE_EXTENDED)
        }
    }

    private companion object {
        const val TAG = "Brighter"
        const val MAX_IMAGES = 6
    }
}
