package app.brighter

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.HardwareBuffer
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Toast
import java.util.function.Consumer
import kotlin.math.abs

/**
 * Captures one app and redraws it, brightened, in an HDR window on top of itself. Everything runs on
 * the main thread. Frames stay on the GPU and are never stored or sent anywhere.
 */
class BoostService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var display: Display
    private lateinit var windows: WindowManager
    private lateinit var power: PowerManager

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val held = ArrayDeque<Image>()
    private var latest: Bitmap? = null

    private var overlay: BoostView? = null
    private var marker: MarkerView? = null
    private var opacity = 0.8f
    private var captureWidth = 0
    private var captureHeight = 0
    private var contentVisible = true
    private var checkedForFeedback = false
    private var tooHot = false

    private val onHeadroom = Consumer<Display> { updateGain() }
    private val onThermal = PowerManager.OnThermalStatusChangedListener { status ->
        tooHot = status >= PowerManager.THERMAL_STATUS_SEVERE
        updateVisibility()
    }
    private val onPrefs = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        updateGain()
        if (projection != null) notifications().notify(NOTIFICATION, notification())
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (projection == null) start(intent)
            ACTION_STEP -> Gain.save(this, Gain.load(this) + intent.getFloatExtra(EXTRA_STEP, 0f))
            ACTION_STOP -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        notifications().createNotificationChannel(
            NotificationChannel(CHANNEL, "Brightness boost", NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val consent = intent.getParcelableExtra(EXTRA_CONSENT, Intent::class.java)
        val granted = consent?.let {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, it)
        } ?: return stopSelf()
        projection = granted

        display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = createWindowContext(display, LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        windows = windowContext.getSystemService(WindowManager::class.java)
        power = getSystemService(PowerManager::class.java)
        // Android drops touches passing through an overlay that is more opaque than this.
        opacity = getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch.coerceIn(0.1f, 1f)

        granted.registerCallback(projectionCallback, main)
        val bounds = windows.maximumWindowMetrics.bounds
        captureWidth = bounds.width()
        captureHeight = bounds.height()
        reader = newReader()
        virtualDisplay = granted.createVirtualDisplay(
            "Brighter", captureWidth, captureHeight, resources.configuration.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, null,
        )
        if (virtualDisplay == null) { // The chosen app closed before capture could begin.
            Toast.makeText(this, "Could not capture that app. Open it first, then try again.", Toast.LENGTH_LONG).show()
            return stopSelf()
        }

        overlay = BoostView(windowContext).apply { visibility = View.GONE }
        windows.addView(overlay, overlayParams())
        if (display.isHdrSdrRatioAvailable) display.registerHdrSdrRatioChangedListener(mainExecutor, onHeadroom)
        power.addThermalStatusListener(mainExecutor, onThermal)
        Gain.prefs(this).registerOnSharedPreferenceChangeListener(onPrefs)
        running = true
        updateGain()
        showMarker(windowContext)
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0 || (width == captureWidth && height == captureHeight)) return
            captureWidth = width
            captureHeight = height
            latest = null
            val old = reader
            reader = newReader()
            virtualDisplay?.resize(width, height, resources.configuration.densityDpi)
            virtualDisplay?.surface = reader?.surface
            old?.close()
            updateVisibility()
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            contentVisible = isVisible
            updateVisibility()
        }
    }

    private fun newReader(): ImageReader {
        held.clear() // Closing the old reader releases these.
        return ImageReader.newInstance(
            captureWidth, captureHeight, PixelFormat.RGBA_8888, MAX_IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
        ).apply { setOnImageAvailableListener(::onFrame, main) }
    }

    private fun onFrame(source: ImageReader) {
        if (source !== reader) return
        // Recent frames may still be in use by the render thread, so they are released late.
        while (held.size > HELD_IMAGES) held.removeFirst().close()
        val image = source.acquireLatestImage() ?: return
        held.addLast(image)
        val buffer = image.hardwareBuffer ?: return
        val bitmap = buffer.use { Bitmap.wrapHardwareBuffer(it, ColorSpace.get(ColorSpace.Named.SRGB)) } ?: return
        latest = bitmap
        overlay?.show(bitmap)
        updateVisibility()
    }

    // --- Feedback check -------------------------------------------------------------------------

    private fun showMarker(context: Context) {
        val view = MarkerView(context)
        marker = view
        windows.addView(view, params(MarkerView.SIZE, MarkerView.SIZE).apply { gravity = Gravity.CENTER })
        view.viewTreeObserver.registerFrameCommitCallback { main.postDelayed(::checkMarker, MARKER_WAIT_MS) }
        view.invalidate()
    }

    private fun checkMarker() {
        val view = marker ?: return
        val capture = latest
        if (capture == null || !contentVisible) {
            main.postDelayed(::checkMarker, MARKER_WAIT_MS)
            return
        }
        val feedback = view.isVisibleIn(capture.copy(Bitmap.Config.ARGB_8888, false))
        windows.removeView(view)
        marker = null
        if (feedback) {
            Toast.makeText(this, "Choose \"A single app\" instead of the entire screen", Toast.LENGTH_LONG).show()
            stopSelf()
        } else {
            checkedForFeedback = true
            updateVisibility()
        }
    }

    // --- Overlay --------------------------------------------------------------------------------

    private fun updateVisibility() {
        val view = overlay ?: return
        val bounds = windows.maximumWindowMetrics.bounds
        // The capture lines up with the screen only while the app is full screen.
        val fullScreen = abs(bounds.width() - captureWidth) <= 2 && abs(bounds.height() - captureHeight) <= 2
        val show = checkedForFeedback && contentVisible && fullScreen && !tooHot && latest != null
        val visibility = if (show) View.VISIBLE else View.GONE
        if (view.visibility != visibility) {
            Log.i(TAG, "overlay shown=$show visible=$contentVisible fullScreen=$fullScreen hot=$tooHot")
            view.visibility = visibility
        }
    }

    private fun updateGain() {
        val headroom = if (display.isHdrSdrRatioAvailable) display.hdrSdrRatio else 1f
        overlay?.gain = Gain.forOverlay(Gain.load(this), opacity, headroom)
    }

    private fun overlayParams() = params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        alpha = opacity
        colorMode = ActivityInfo.COLOR_MODE_HDR
        if (Build.VERSION.SDK_INT >= 35) desiredHdrHeadroom = Gain.forOverlay(Gain.MAX, opacity, Float.MAX_VALUE)
    }

    private fun params(width: Int, height: Int) = LayoutParams(
        width, height, LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        title = "Brighter"
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateVisibility()
    }

    // --- Notification ---------------------------------------------------------------------------

    private fun notifications() = getSystemService(NotificationManager::class.java)

    private fun notification(): Notification {
        val icon = Icon.createWithResource(this, R.drawable.ic_sun)
        fun action(label: String, requestCode: Int, intent: Intent) = Notification.Action.Builder(
            icon, label, PendingIntent.getService(this, requestCode, intent, PendingIntent.FLAG_IMMUTABLE),
        ).build()
        fun step(by: Float) = Intent(this, BoostService::class.java).setAction(ACTION_STEP).putExtra(EXTRA_STEP, by)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle("Boosting brightness")
            .setContentText("Target: %.2f× normal".format(Gain.load(this)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(action("Dimmer", 1, step(-Gain.STEP)))
            .addAction(action("Brighter", 2, step(Gain.STEP)))
            .addAction(action("Stop", 3, stopIntent(this)))
            .build()
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        Gain.prefs(this).unregisterOnSharedPreferenceChangeListener(onPrefs)
        if (overlay != null) {
            if (display.isHdrSdrRatioAvailable) display.unregisterHdrSdrRatioChangedListener(onHeadroom)
            power.removeThermalStatusListener(onThermal)
        }
        marker?.let(windows::removeView)
        overlay?.let(windows::removeView)
        virtualDisplay?.release()
        projection?.unregisterCallback(projectionCallback)
        projection?.stop()
        reader?.close()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Brighter"
        private const val CHANNEL = "boost"
        private const val NOTIFICATION = 1
        private const val ACTION_START = "start"
        private const val ACTION_STEP = "step"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_CONSENT = "consent"
        private const val EXTRA_STEP = "step"
        private const val HELD_IMAGES = 2
        private const val MAX_IMAGES = 6
        private const val MARKER_WAIT_MS = 500L

        var running = false
            private set

        fun startIntent(context: Context, consent: Intent): Intent =
            Intent(context, BoostService::class.java).setAction(ACTION_START).putExtra(EXTRA_CONSENT, consent)

        fun stopIntent(context: Context): Intent =
            Intent(context, BoostService::class.java).setAction(ACTION_STOP)
    }
}
