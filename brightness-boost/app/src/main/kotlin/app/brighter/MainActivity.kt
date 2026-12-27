package app.brighter

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.util.function.Consumer
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var headroomText: TextView
    private lateinit var gainText: TextView
    private lateinit var patches: PatchView
    private lateinit var gainBar: SeekBar
    private lateinit var button: Button
    private lateinit var wholeSwitch: Switch
    private lateinit var modeText: TextView
    private lateinit var reportText: TextView
    private lateinit var copyButton: Button
    private val tick = Runnable { tick() }
    private val onHeadroom = Consumer<Display> { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(size: Float, value: String = "") = TextView(this).apply {
            textSize = size
            text = value
            setPadding(0, dp(8), 0, dp(8))
            column.addView(this)
        }

        text(28f, "Brighter")
        text(16f, "Set your normal brightness slider to maximum first. If the right square looks brighter than the left one, boosting works on this phone.")
        patches = PatchView(this)
        column.addView(patches, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(140)))
        headroomText = text(16f)
        gainText = text(16f)
        gainBar = SeekBar(this).apply {
            max = ((Gain.MAX - Gain.MIN) / Gain.STEP).roundToInt()
            setPadding(pad, dp(12), pad, dp(12))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) Gain.save(context, Gain.MIN + progress * Gain.STEP)
                    refresh()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            column.addView(this)
        }
        wholeSwitch = Switch(this).apply {
            text = getString(R.string.whole_phone)
            textSize = 16f
            setPadding(0, dp(12), 0, dp(12))
            visibility = if (CaptureExclusion.isSupported) View.VISIBLE else View.GONE
            setOnCheckedChangeListener { _, on ->
                Gain.setWholeScreen(context, on)
                refresh()
            }
            column.addView(this)
        }
        modeText = text(14f)
        button = Button(this).apply {
            setOnClickListener { onButton() }
            column.addView(this)
        }
        reportText = text(14f)
        copyButton = Button(this).apply {
            text = "Copy test result"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Brighter", SelfTest.report))
            }
            column.addView(this)
        }
        text(14f, "Protected screens such as Netflix and banking apps go dark while boosting: pull down the notifications and tap Stop. Boosting uses more battery and heat, and long sessions raise the risk of screen burn-in.")

        setContentView(ScrollView(this).apply {
            addView(column)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        })
    }

    override fun onStart() {
        super.onStart()
        if (display.isHdrSdrRatioAvailable) display.registerHdrSdrRatioChangedListener(mainExecutor, onHeadroom)
    }

    override fun onStop() {
        if (display.isHdrSdrRatioAvailable) display.unregisterHdrSdrRatioChangedListener(onHeadroom)
        super.onStop()
    }

    private fun tick() {
        refresh()
        button.postDelayed(tick, 500)
    }

    override fun onPause() {
        button.removeCallbacks(tick)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        wholeSwitch.isChecked = Gain.wholeScreen(this)
        gainBar.progress = ((Gain.load(this) - Gain.MIN) / Gain.STEP).roundToInt()
        tick()
    }

    private fun refresh() {
        val available = display.isHdrSdrRatioAvailable
        val headroom = if (available) display.hdrSdrRatio else 1f
        val gain = Gain.load(this)
        headroomText.text = if (available) {
            "Your screen can go %.1f× brighter than normal white right now.".format(headroom)
        } else {
            "This phone does not report any extra brightness, so boosting will have no effect."
        }
        gainText.text = "Boost target: %.2f×".format(gain)
        patches.gain = gain.coerceAtMost(maxOf(1f, headroom))
        modeText.setText(if (Gain.wholeScreen(this)) R.string.mode_whole_screen else R.string.mode_single_app)
        val colorMode = if (SelfTest.wantsHdrActivity) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        if (window.colorMode != colorMode) window.colorMode = colorMode
        reportText.text = SelfTest.report
        copyButton.visibility = if (SelfTest.report.isEmpty() || SelfTest.isRunning) View.GONE else View.VISIBLE
        wholeSwitch.isEnabled = !BoostService.running
        button.text = when {
            SelfTest.isRunning && Gain.wholeScreen(this) -> "Testing, stay on this screen…"
            BoostService.running -> "Stop boosting"
            !Settings.canDrawOverlays(this) -> "Allow display over other apps"
            else -> "Start boosting"
        }
    }

    private fun onButton() {
        when {
            BoostService.running -> {
                stopService(Intent(this, BoostService::class.java))
                button.postDelayed(::refresh, 300)
            }
            !Settings.canDrawOverlays(this) -> startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !askedForNotifications -> {
                askedForNotifications = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            }
            else -> requestCapture()
        }
    }

    private var askedForNotifications = false

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        // Boosting works without the notification; it only loses its quick controls.
        if (requestCode == REQUEST_NOTIFICATIONS) requestCapture()
    }

    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val config = if (Gain.wholeScreen(this)) {
            MediaProjectionConfig.createConfigForDefaultDisplay()
        } else {
            MediaProjectionConfig.createConfigForUserChoice()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(config), REQUEST_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_CAPTURE && resultCode == RESULT_OK && data != null) {
            startForegroundService(BoostService.startIntent(this, data, Gain.wholeScreen(this)))
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    /** Normal white on the left, boosted white on the right. */
    private class PatchView(context: Context) : View(context) {
        private val paint = Paint()
        var gain = 1f
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val gap = height / 10f
            val half = (width - gap) / 2f
            paint.color = Color.WHITE
            canvas.drawRect(0f, 0f, half, height.toFloat(), paint)
            val space = ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB) as ColorSpace.Rgb
            val boosted = space.fromLinear(gain, gain, gain)
            paint.setColor(Color.pack(boosted[0], boosted[1], boosted[2], 1f, space))
            canvas.drawRect(half + gap, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }

    private companion object {
        const val REQUEST_CAPTURE = 1
        const val REQUEST_NOTIFICATIONS = 2
    }
}
