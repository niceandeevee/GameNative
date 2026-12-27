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
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.HardwareBuffer
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Toast
import java.util.function.Consumer

/**
 * Captures the screen, or one app, and shows it, brightened, in an HDR layer on top of itself. Frames stay in graphics
 * memory and are never saved or sent anywhere.
 */
class BoostService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var display: Display
    private lateinit var windows: WindowManager
    private lateinit var power: PowerManager

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var pipe: FramePipe? = null
    private var wholeScreen = false
    private var format = HardwareBuffer.RGBA_8888

    private var overlay: SurfaceView? = null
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
        wholeScreen = intent.getBooleanExtra(EXTRA_WHOLE_SCREEN, false)

        display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = createWindowContext(display, LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        windows = windowContext.getSystemService(WindowManager::class.java)
        power = getSystemService(PowerManager::class.java)
        // Android drops touches that pass through anything more opaque than its limit.
        opacity = Gain.touchSafeOpacity(getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch)
        SelfTest.begin(display, wholeScreen)

        granted.registerCallback(projectionCallback, main)
        val bounds = windows.maximumWindowMetrics.bounds
        captureWidth = bounds.width()
        captureHeight = bounds.height()
        val frames = FramePipe(captureWidth, captureHeight, fastestRefreshRate()) { capturesItself ->
            main.post { onChecked(capturesItself) }
        }
        pipe = frames
        virtualDisplay = granted.createVirtualDisplay(
            "Brighter", captureWidth, captureHeight, resources.configuration.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, frames.surface, null, null,
        )
        if (virtualDisplay == null) { // The chosen app closed before capture could begin.
            Toast.makeText(this, "Could not capture that app. Open it first, then try again.", Toast.LENGTH_LONG).show()
            return stopSelf()
        }

        overlay = SurfaceView(windowContext).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) = frames.attachTo(surfaceControl)
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: SurfaceHolder) = frames.detach()
            })
        }
        windows.addView(overlay, overlayParams())
        if (display.isHdrSdrRatioAvailable) display.registerHdrSdrRatioChangedListener(mainExecutor, onHeadroom)
        power.addThermalStatusListener(mainExecutor, onThermal)
        Gain.prefs(this).registerOnSharedPreferenceChangeListener(onPrefs)
        running = true
        updateGain()
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()

        override fun onCapturedContentResize(width: Int, height: Int) = resizeCapture(width, height)

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            contentVisible = isVisible
            updateVisibility()
        }
    }

    private fun resizeCapture(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || (width == captureWidth && height == captureHeight)) return
        captureWidth = width
        captureHeight = height
        virtualDisplay?.resize(width, height, resources.configuration.densityDpi)
        pipe?.reconfigure(width, height, format) { virtualDisplay?.surface = it }
        updateVisibility()
    }

    private fun onChecked(capturesItself: Boolean) {
        Log.i(TAG, "wholeScreen=$wholeScreen capturesItself=$capturesItself")
        if (capturesItself) {
            if (wholeScreen) Gain.setWholeScreen(this, false)
            Toast.makeText(this, R.string.pick_single_app, Toast.LENGTH_LONG).show()
            return stopSelf()
        }
        if (wholeScreen) {
            main.postDelayed(::testCaptureAlone, SETTLE_MS)
        } else {
            showAndTest()
        }
    }

    private fun showAndTest() {
        checkedForFeedback = true
        updateVisibility()
        main.postDelayed({ testFormat("8-bit", HardwareBuffer.RGBA_1010102) }, SETTLE_MS)
    }

    // --- Self-test: find out what this phone does to HDR while the screen is captured ------------

    private fun testCaptureAlone() {
        SelfTest.record("Capturing, Brighter's own HDR on", display, pipe)
        SelfTest.wantsHdrActivity = false
        main.postDelayed({
            SelfTest.record("Capturing, no HDR", display, pipe)
            showAndTest()
        }, SETTLE_MS)
    }

    /** Judges the format in use; if the display gave it no headroom, tries [next]. */
    private fun testFormat(name: String, next: Int?) {
        if (!contentVisible) { // The chosen app is not on screen, so there is nothing to judge yet.
            main.postDelayed({ testFormat(name, next) }, SETTLE_MS)
            return
        }
        val works = SelfTest.record("Boosting, $name", display, pipe) > WORKING_HEADROOM
        if (works || next == null) {
            SelfTest.finish(if (works) "Boost is working ($name)." else "The boost got no extra brightness.")
            if (!works) {
                Toast.makeText(this, R.string.no_headroom, Toast.LENGTH_LONG).show()
                stopSelf()
            }
            return
        }
        format = next
        pipe?.reconfigure(captureWidth, captureHeight, next) { virtualDisplay?.surface = it }
        main.postDelayed({ testFormat("10-bit", null) }, SETTLE_MS)
    }

    // --- Overlay --------------------------------------------------------------------------------

    private fun updateVisibility() {
        val bounds = windows.maximumWindowMetrics.bounds
        // The capture lines up with the screen only while the app is full screen, so the pipe also
        // checks each frame against this size.
        val show = checkedForFeedback && contentVisible && !tooHot
        Log.i(TAG, "show=$show visible=$contentVisible hot=$tooHot capture=${captureWidth}x$captureHeight screen=$bounds")
        pipe?.showOn(if (show) Size(bounds.width(), bounds.height()) else null)
    }

    private fun updateGain() {
        val headroom = if (display.isHdrSdrRatioAvailable) display.hdrSdrRatio else 1f
        val target = Gain.load(this)
        pipe?.setGain(
            gain = Gain.forOverlay(target, opacity, headroom),
            wanted = Gain.forOverlay(target, opacity, Float.MAX_VALUE),
        )
    }

    private fun overlayParams() = params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        alpha = opacity
    }

    /** A faster display shortens the delay before each boosted frame, even for slower games. */
    private fun fastestRefreshRate(): Float = display.supportedModes
        .filter { it.physicalWidth == display.mode.physicalWidth && it.physicalHeight == display.mode.physicalHeight }
        .maxOf { it.refreshRate }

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
        if (overlay == null) return
        if (wholeScreen) windows.maximumWindowMetrics.bounds.let { resizeCapture(it.width(), it.height()) }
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
        SelfTest.stop()
        main.removeCallbacksAndMessages(null)
        Gain.prefs(this).unregisterOnSharedPreferenceChangeListener(onPrefs)
        if (overlay != null) {
            if (display.isHdrSdrRatioAvailable) display.unregisterHdrSdrRatioChangedListener(onHeadroom)
            power.removeThermalStatusListener(onThermal)
        }
        overlay?.let(windows::removeView)
        virtualDisplay?.release()
        projection?.unregisterCallback(projectionCallback)
        projection?.stop()
        pipe?.close()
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
        private const val EXTRA_WHOLE_SCREEN = "wholeScreen"
        private const val SETTLE_MS = 3000L
        private const val WORKING_HEADROOM = 1.1f

        var running = false
            private set

        fun startIntent(context: Context, consent: Intent, wholeScreen: Boolean): Intent =
            Intent(context, BoostService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_CONSENT, consent).putExtra(EXTRA_WHOLE_SCREEN, wholeScreen)

        fun stopIntent(context: Context): Intent =
            Intent(context, BoostService::class.java).setAction(ACTION_STOP)
    }
}
