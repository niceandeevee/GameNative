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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Hands captured frames straight to the display compositor, which brightens them itself. Nothing is
 * redrawn or copied, and frames never wait for the main thread, so the boosted picture stays as
 * close behind the original as Android allows.
 *
 * A layer whose data space is RANGE_EXTENDED is shown at its declared HDR/SDR ratio times normal
 * brightness, so declaring a ratio of 2 on an ordinary frame makes it twice as bright.
 */
class FramePipe(
    width: Int,
    height: Int,
    private val refreshRate: Float,
    /** Told once, on the frame thread, whether the capture includes this overlay. */
    private val onChecked: (capturesItself: Boolean) -> Unit,
) {
    private val thread = HandlerThread("frames", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val releaser = Executors.newSingleThreadExecutor()
    private val transaction = SurfaceControl.Transaction()
    private val root = SurfaceControl.Builder().setName("Brighter").build()
    private val layer = SurfaceControl.Builder().setName("Brighter frames").setParent(root)
        .setFormat(PixelFormat.RGBA_8888).build()

    // Used only on the frame thread, except while constructing.
    private var reader = newReader(width, height, HardwareBuffer.RGBA_8888)
    private var frameSize: Size? = null
    private var target: Size? = null
    private var latest: HardwareBuffer? = null
    private var dataSpace: Int? = null
    private var visible: Boolean? = null
    private var attached = false
    private var checkStarted = false
    private var closed = false

    val surface: Surface = reader.surface

    /** Frames shown so far, and how many of those the display has given back. */
    val shown = AtomicInteger()
    val returned = AtomicInteger()

    /** Moves the layer into a window whose surface has just been created. */
    fun attachTo(parent: SurfaceControl) = post {
        CaptureExclusion.apply(transaction, root)
        transaction.reparent(root, parent)
            .setLayer(root, 1)
            .setVisibility(root, true)
            .setOpaque(layer, true)
            .setFrameRate(layer, refreshRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            .apply()
        attached = true
        checkIfReady()
    }

    /** Detaches before the window's surface goes away. */
    fun detach() = post { transaction.reparent(root, null).apply() }

    /** Shows frames that exactly fill a screen of [size]; null hides them. */
    fun showOn(size: Size?) = post {
        if (target != size) {
            target = size
            updateVisibility()
            transaction.apply()
        }
    }

    /** [gain] is how bright frames are now; [wanted] asks the display to make room for more. */
    fun setGain(gain: Float, wanted: Float) = post {
        transaction.setExtendedRangeBrightness(layer, gain, maxOf(gain, wanted)).apply()
    }

    /** Switches to a new capture size or pixel format; [onReady] gets the surface to capture into. */
    fun reconfigure(width: Int, height: Int, format: Int, onReady: (Surface) -> Unit) = post {
        val old = reader
        reader = newReader(width, height, format)
        onReady(reader.surface)
        old.close()
    }

    /** Briefly shows [Marker] and looks for it in the capture. */
    private fun checkIfReady() {
        val size = frameSize ?: return
        if (!attached || checkStarted) return
        checkStarted = true
        val left = (size.width - Marker.SIZE) / 2
        val top = (size.height - Marker.SIZE) / 2
        val marker = SurfaceControl.Builder().setName("Brighter marker").setParent(root).build()
        val pattern = Marker.bitmap().copy(Bitmap.Config.HARDWARE, false).hardwareBuffer
        transaction.setBuffer(marker, pattern)
            .setPosition(marker, left.toFloat(), top.toFloat())
            .setLayer(marker, 2)
            .setVisibility(marker, true)
            .addTransactionCommittedListener(handler::post) {
                handler.postDelayed({
                    if (!closed) {
                        val seen = snapshot()?.let { Marker.isVisibleIn(it, left, top) } ?: true
                        onChecked(seen)
                        transaction.reparent(marker, null).apply()
                    }
                    marker.release()
                    pattern.close()
                }, CHECK_WAIT_MS)
            }
            .apply()
    }

    private fun snapshot(): Bitmap? =
        latest?.let { Bitmap.wrapHardwareBuffer(it, ColorSpace.get(ColorSpace.Named.SRGB)) }
            ?.copy(Bitmap.Config.ARGB_8888, false)

    fun close() {
        post {
            closed = true
            transaction.reparent(root, null).apply()
            layer.release()
            root.release()
            reader.close()
            latest?.close()
            releaser.shutdown()
        }
        thread.quitSafely()
    }

    private fun post(block: () -> Unit) {
        handler.post { if (!closed) block() }
    }

    /** [format] is a [HardwareBuffer] format; only the builder accepts the 10-bit one. */
    private fun newReader(width: Int, height: Int, format: Int) = ImageReader.Builder(width, height)
        .setDefaultHardwareBufferFormat(format)
        .setMaxImages(MAX_IMAGES)
        .setUsage(HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY)
        .build()
        .apply { setOnImageAvailableListener(::onFrame, handler) }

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
        frameSize = Size(image.width, image.height)
        transaction.setBuffer(layer, buffer, ready) { released -> recycle(image, released) }
        val space = extended(image.dataSpace)
        if (space != dataSpace) {
            dataSpace = space
            transaction.setDataSpace(layer, space)
        }
        updateVisibility()
        transaction.apply()
        shown.incrementAndGet()
        ready.close() // The transaction keeps its own reference.
        latest?.close()
        latest = buffer
        checkIfReady()
    }

    /** Returns a buffer for reuse once the display has finished reading it. */
    private fun recycle(image: Image, released: SyncFence) {
        try {
            releaser.execute {
                released.awaitForever()
                released.close()
                image.close()
                returned.incrementAndGet()
            }
        } catch (_: RejectedExecutionException) {
            image.close() // Already shut down.
        }
    }

    /**
     * Sends only real changes. Repeating a property with every frame makes the compositor refresh
     * everything, including the capture, which would then produce frames forever on a still screen.
     */
    private fun updateVisibility() {
        val show = shouldShow()
        if (show != visible) {
            visible = show
            transaction.setVisibility(layer, show)
        }
    }

    private fun shouldShow(): Boolean {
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
        const val CHECK_WAIT_MS = 500L
    }
}
