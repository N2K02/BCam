package com.bcam.app

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import dev.n2k02.theme.N2K02PlatformPalette

/**
 * VREC-style floating controls. Close only hides controls; Stop saves the video.
 * Android's overlay special access must be granted separately from the default-on setting.
 */
class OverlayControlService : Service() {
    companion object {
        const val ACTION_SHOW = "com.bcam.app.overlay.SHOW"
        const val ACTION_DISMISS = "com.bcam.app.overlay.DISMISS"
        const val ACTION_STATUS_CHANGED = "com.bcam.app.overlay.STATUS_CHANGED"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val positions by lazy { getSharedPreferences("bcam_overlay_position", MODE_PRIVATE) }
    private lateinit var windows: WindowManager
    private var root: LinearLayout? = null
    private var statusDot: RecordingStatusDot? = null
    private var pauseButton: ImageButton? = null
    private var stopButton: ImageButton? = null
    private var closeButton: ImageButton? = null
    private var dragHandle: OverlayDragHandle? = null
    private var chrome: OverlayChromeColors? = null
    private var status = OverlayChromeColors.Status.RECORDING
    private var layout: WindowManager.LayoutParams? = null
    private var blinking = false
    private var dim = false
    private var screenInteractive = true
    private var blinkCallbacks = 0L

    /** Two steps a second only while the dot is visible. No timer or Binder call when dark. */
    private fun canBlink(): Boolean = OverlayBlinkPolicy.shouldBlink(
        screenInteractive, RecordService.isRecordingActive && !RecordService.isPaused &&
            !RecordService.isPausePending && !stopping, root != null,
    )

    private val blink = object : Runnable {
        override fun run() {
            if (!blinking || !canBlink()) { stopBlinking(); return }
            blinkCallbacks++
            dim = !dim
            statusDot?.alpha = if (dim) 0.3f else 1f
            handler.postDelayed(this, OverlayBlinkPolicy.INTERVAL_MS)
        }
    }
    private var stopping = false

    // Notification state transitions wake the overlay immediately; the slow watchdog
    // covers missed broadcasts without waking the phone every 300 ms.
    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (screenInteractive) {
                        screenInteractive = false
                        stopBlinking()
                        AppLog.add("OVERLAY", "DISPLAY_OFF blink_count=$blinkCallbacks")
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (!screenInteractive) {
                        screenInteractive = true
                        AppLog.add("OVERLAY", "DISPLAY_ON blink_count=$blinkCallbacks")
                        handler.removeCallbacks(refresh)
                        handler.post(refresh)
                    }
                }
                Intent.ACTION_WALLPAPER_CHANGED -> applyChrome()
                ACTION_STATUS_CHANGED -> {
                    handler.removeCallbacks(refresh)
                    handler.post(refresh)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        screenInteractive = getSystemService(PowerManager::class.java).isInteractive
        ContextCompat.registerReceiver(
            this, statusReceiver, IntentFilter(ACTION_STATUS_CHANGED).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_WALLPAPER_CHANGED)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (!RecordService.isRunning || !VideoSettings.load(this@OverlayControlService).overlayEnabled) {
                removeOverlay()
                stopSelf()
                return
            }
            when {
                stopping -> renderSaving()
                RecordService.isPausePending -> renderPauseQueued()
                // Stays paused when the camera was lost during a pause.
                RecordService.isPaused -> renderPaused()
                !RecordService.isRecordingActive -> renderPreparing()
                else -> renderRecording()
            }
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_SHOW || !VideoSettings.load(this).overlayEnabled ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this))) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (root == null) createOverlay()
        if (root == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(refresh)
        handler.post(refresh)
        return START_NOT_STICKY
    }

    private fun createOverlay() {
        windows = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            elevation = dp(8).toFloat()
        }

        val dot = RecordingStatusDot(this).apply {
            contentDescription = "Recording status. Drag to move controls"
        }
        val pause = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            contentDescription = "Pause recording"
            background = ColorDrawable(Color.TRANSPARENT)
            setOnClickListener {
                if (stopping || !RecordService.isRunning) return@setOnClickListener
                isEnabled = false
                val action = if (RecordingPausePolicy.showsResume(
                        RecordService.isPaused, RecordService.isPausePending))
                    RecordService.ACTION_RESUME else RecordService.ACTION_PAUSE
                startService(Intent(this@OverlayControlService, RecordService::class.java).setAction(action))
            }
        }
        val stop = ImageButton(this).apply {
            setImageResource(R.drawable.ic_stop)
            contentDescription = "Stop and save recording"
            background = ColorDrawable(Color.TRANSPARENT)
            setOnClickListener {
                if (stopping || !RecordService.isRunning) return@setOnClickListener
                stopping = true
                renderSaving()
                startService(Intent(this@OverlayControlService, RecordService::class.java)
                    .setAction(RecordService.ACTION_STOP))
            }
        }
        val close = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            contentDescription = "Close recording overlay, keep recording"
            background = ColorDrawable(Color.TRANSPARENT)
            setOnClickListener {
                // This does NOT stop the recorder; the ongoing notification remains.
                removeOverlay()
                stopSelf()
            }
        }
        val grip = OverlayDragHandle(this).apply {
            contentDescription = "Move floating recording controls"
        }
        panel.addView(dot, LinearLayout.LayoutParams(dp(44), dp(44)))
        panel.addView(pause, LinearLayout.LayoutParams(dp(44), dp(44)))
        panel.addView(stop, LinearLayout.LayoutParams(dp(44), dp(44)))
        panel.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        panel.addView(grip, LinearLayout.LayoutParams(dp(44), dp(44)))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = positions.getInt("x", dp(12))
            y = positions.getInt("y", dp(160))
        }
        val dragListener = object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var originalX = 0
            private var originalY = 0

            override fun onTouch(view: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        originalX = params.x
                        originalY = params.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val (width, height) = screenSize()
                        val position = OverlayDragPosition.clamp(
                            originalX + (event.rawX - downX).toInt(),
                            originalY + (event.rawY - downY).toInt(),
                            width, height, panel.width, panel.height)
                        params.x = position.x
                        params.y = position.y
                        runCatching { windows.updateViewLayout(panel, params) }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        positions.edit().putInt("x", params.x).putInt("y", params.y).apply()
                        if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                        return true
                    }
                }
                return false
            }
        }
        dot.setOnTouchListener(dragListener)
        grip.setOnTouchListener(dragListener)

        val (screenWidth, screenHeight) = screenSize()
        OverlayDragPosition.clamp(params.x, params.y, screenWidth, screenHeight,
            dp(44) * 5 + dp(10), dp(44) + dp(8)).let {
            params.x = it.x
            params.y = it.y
        }

        root = panel
        layout = params
        statusDot = dot
        pauseButton = pause
        stopButton = stop
        closeButton = close
        dragHandle = grip
        applyChrome()
        runCatching { windows.addView(panel, params) }.onFailure {
            root = null
            layout = null
            statusDot = null
            pauseButton = null
            stopButton = null
            closeButton = null
            dragHandle = null
            chrome = null
            stopSelf()
        }
    }

    /** Turning the phone changes the screen size: keep the controls reachable. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val panel = root ?: return
        applyChrome()
        val params = layout ?: return
        val (width, height) = screenSize()
        val position = OverlayDragPosition.clamp(
            positions.getInt("x", params.x), positions.getInt("y", params.y),
            width, height, panel.width, panel.height)
        params.x = position.x
        params.y = position.y
        runCatching { windows.updateViewLayout(panel, params) }
    }

    /** Re-resolve on attach or real system configuration/wallpaper change only.
     * Never run theme resolution inside the blink or watchdog rendering loop. */
    private fun applyChrome() {
        val panel = root ?: return
        val palette = N2K02PlatformPalette.resolve(this)
        val next = OverlayChromeColors.fromRoles(palette.surfaceContainer, palette.outlineVariant,
            palette.primary, palette.onSurface, palette.onSurfaceVariant, palette.darkTheme)
        if (next == chrome) return
        chrome = next
        panel.background = GradientDrawable().apply {
            setColor(next.panel)
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), next.outline)
        }
        pauseButton?.setColorFilter(next.action)
        stopButton?.setColorFilter(next.action)
        closeButton?.setColorFilter(next.neutralIcon)
        dragHandle?.setHandleColor(next.neutralIcon)
        statusDot?.setStatusColor(next.status(status))
    }

    private fun updateStatus(kind: OverlayChromeColors.Status) {
        status = kind
        chrome?.let { statusDot?.setStatusColor(it.status(kind)) }
    }

    private fun renderRecording() {
        updateStatus(OverlayChromeColors.Status.RECORDING)
        statusDot?.apply {
            contentDescription = "Recording. Drag controls"
        }
        if (canBlink()) {
            if (!blinking) {
                blinking = true
                handler.postDelayed(blink, OverlayBlinkPolicy.INTERVAL_MS)
            }
        } else stopBlinking()
        pauseButton?.apply {
            setImageResource(android.R.drawable.ic_media_pause)
            contentDescription = "Pause recording"
            isEnabled = true
            alpha = 1f
        }
        stopButton?.apply { isEnabled = true; alpha = 1f }
    }

    private fun renderPaused() {
        stopBlinking()
        updateStatus(OverlayChromeColors.Status.PAUSED)
        statusDot?.apply {
            contentDescription = "Recording paused. Drag controls"
        }
        pauseButton?.apply {
            setImageResource(android.R.drawable.ic_media_play)
            contentDescription = "Resume recording"
            isEnabled = true
            alpha = 1f
        }
        stopButton?.apply { isEnabled = true; alpha = 1f }
    }

    private fun renderPreparing() {
        stopBlinking()
        updateStatus(OverlayChromeColors.Status.PREPARING)
        statusDot?.apply {
            contentDescription = "Preparing recording. Drag controls"
        }
        pauseButton?.apply {
            setImageResource(android.R.drawable.ic_media_pause)
            contentDescription = "Pause recording when camera is ready"
            isEnabled = true
            alpha = 1f
        }
        // A stalled camera may still need to be stopped before capture starts.
        stopButton?.apply { isEnabled = true; alpha = 1f }
    }

    private fun renderPauseQueued() {
        stopBlinking()
        updateStatus(OverlayChromeColors.Status.PAUSED)
        statusDot?.apply {
            contentDescription = "Pause queued until camera starts"
        }
        pauseButton?.apply {
            setImageResource(android.R.drawable.ic_media_play)
            contentDescription = "Cancel pending pause"
            isEnabled = true
            alpha = 1f
        }
        stopButton?.apply { isEnabled = true; alpha = 1f }
    }

    private fun renderSaving() {
        stopBlinking()
        updateStatus(OverlayChromeColors.Status.SAVING)
        statusDot?.apply {
            contentDescription = "Saving recording. Drag controls"
        }
        pauseButton?.apply { isEnabled = false; alpha = 0.45f }
        stopButton?.apply { isEnabled = false; alpha = 0.45f }
    }

    private fun stopBlinking() {
        blinking = false
        dim = false
        handler.removeCallbacks(blink)
        statusDot?.let { if (it.alpha != 1f) it.alpha = 1f }
    }

    private fun screenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windows.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            @Suppress("DEPRECATION")
            resources.displayMetrics.run { widthPixels to heightPixels }
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun removeOverlay() {
        handler.removeCallbacks(refresh)
        stopBlinking()
        root?.let { runCatching { windows.removeView(it) } }
        root = null
        layout = null
        statusDot = null
        pauseButton = null
        stopButton = null
        closeButton = null
        dragHandle = null
        chrome = null
        status = OverlayChromeColors.Status.RECORDING
        stopping = false
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(statusReceiver) }
        removeOverlay()
        super.onDestroy()
    }
}

/** Draw circles rather than font glyphs to keep the status and grip centered. */
private class RecordingStatusDot(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radius = 7f * resources.displayMetrics.density
    init { isClickable = true }
    fun setStatusColor(color: Int) {
        if (paint.color != color) { paint.color = color; invalidate() }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawCircle(width / 2f, height / 2f, radius, paint)
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

private class OverlayDragHandle(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radius = 2.2f * resources.displayMetrics.density
    private val spacing = 7f * resources.displayMetrics.density
    init { isClickable = true }
    fun setHandleColor(color: Int) {
        if (paint.color != color) { paint.color = color; invalidate() }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (index in -1..1) {
            canvas.drawCircle(width / 2f, height / 2f + index * spacing, radius, paint)
        }
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}
