package com.rocat.translator

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that owns MediaProjection capture and delegates each frame to
 * [TranslationEngine]. It also tracks connectivity so online mode can fall back to ML Kit.
 */
class ScreenCaptureService : Service() {
    private val i18n by lazy { I18nManager(this) }

    private lateinit var mediaProjectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private lateinit var translationEngine: TranslationEngine
    private lateinit var connectivityManager: ConnectivityManager
    private val config by lazy { ConfigManager(this) }
    private var selector: RegionSelectionOverlay? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var destroyed = false
    private var captureOrientation = 0
    private var captureGeneration = 0L
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile private var networkAvailable = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshConnectivity()

        override fun onLost(network: Network) = refreshConnectivity()

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refreshConnectivity()
    }

    // ISSUE-011 FIX: Screen capture + bitmap conversion run on a background thread.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var captureJob: kotlinx.coroutines.Job? = null

    private val captureReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.rocat.translator.CLEAR_OVERLAY" -> {
                    closeSelection()
                    captureJob?.cancel()
                    translationEngine.clearOverlays()
                }
                ACTION_CLEAR_PROCESSES -> clearAllProcesses()
                ACTION_MODE_CHANGED -> {
                    closeSelection()
                    captureJob?.cancel()
                    translationEngine.clearOverlays()
                    updateControls()
                }
                ACTION_SELECT_REGION -> openSelection()
                else -> if (shouldCaptureAutomatically(config.captureMode, TranslationControlState.paused, TranslationControlState.selecting)) captureScreen()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        TranslationControlState.paused = false
        TranslationControlState.selecting = false
        createNotificationChannel()
        translationEngine = TranslationEngine(this)
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        networkAvailable = hasInternetConnection()
        translationEngine.onConnectivityChanged(networkAvailable)
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
        showControlBall()

        // Register broadcast receiver for the Accessibility Service trigger
        val filter = IntentFilter().apply {
            addAction("com.rocat.translator.TRIGGER_CAPTURE")
            addAction("com.rocat.translator.CLEAR_OVERLAY")
            addAction(ACTION_CLEAR_PROCESSES)
            addAction(ACTION_MODE_CHANGED)
            addAction(ACTION_SELECT_REGION)
        }
        ContextCompat.registerReceiver(
            this,
            captureReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            togglePause()
            return START_NOT_STICKY
        }
        if (intent?.action == "ACTION_STOP") {
            TranslationControlState.paused = true
            closeSelection()
            captureJob?.cancel()
            translationEngine.hardPause()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()

            // Notify MainActivity to update FAB UI
            val stopBroadcast = Intent("com.rocat.translator.SERVICE_STOPPED")
            stopBroadcast.setPackage(packageName)
            sendBroadcast(stopBroadcast)

            return START_NOT_STICKY
        }

        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = "ACTION_STOP"
        }
        val stopPendingIntent = android.app.PendingIntent.getService(
            this,
            0,
            stopIntent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(this, "ScreenTranslatorChannel")
            .setSmallIcon(R.drawable.ic_select)
            .setContentTitle(i18n.get("service_notification_title"))
            .setContentText(i18n.get("service_notification_text"))
            .setOngoing(true)
            .addAction(R.drawable.ic_stop, i18n.get("stop_service"), stopPendingIntent)
            .addAction(
                R.drawable.ic_pause,
                i18n.get("pause_resume"),
                android.app.PendingIntent.getService(
                    this,
                    1,
                    Intent(this, ScreenCaptureService::class.java).setAction(ACTION_PAUSE),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification)
        }

        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("data", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("data")
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, data)

            // FIX: Android 14+ requires registering a callback before createVirtualDisplay
            mediaProjection?.registerCallback(
                object : android.media.projection.MediaProjection.Callback() {
                    override fun onStop() {
                        super.onStop()
                        TranslationControlState.paused = true
                        closeSelection()
                        captureJob?.cancel()
                        translationEngine.hardPause()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        val stopBroadcast = Intent("com.rocat.translator.SERVICE_STOPPED")
                        stopBroadcast.setPackage(packageName)
                        sendBroadcast(stopBroadcast)
                    }
                },
                android.os.Handler(android.os.Looper.getMainLooper()),
            )

            setupVirtualDisplay()
        }

        return START_NOT_STICKY
    }

    private fun setupVirtualDisplay() {
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()

        val width: Int
        val height: Int
        val density: Int

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowMetrics = windowManager.currentWindowMetrics
            width = windowMetrics.bounds.width()
            height = windowMetrics.bounds.height()
            density = resources.configuration.densityDpi
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels
            height = metrics.heightPixels
            density = metrics.densityDpi
        }

        frameWidth = width
        frameHeight = height
        captureOrientation = resources.configuration.orientation
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenTranslatorCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null,
        )
        updateControls()
    }

    private fun captureScreen(region: CaptureRegion? = null) {
        if (TranslationControlState.paused) return
        translationEngine.clearOverlays()
        captureJob?.cancel()
        val expectedGeneration = ++captureGeneration
        val processId = "capture-${System.nanoTime()}"
        ProcessMonitor.start(processId, "Capture", "Waiting for latest screen frame")
        captureJob = serviceScope.launch(Dispatchers.IO) {
            var image: android.media.Image? = null
            var bitmap: Bitmap? = null
            var handedOff = false
            try {
                // Acquisition can fail while the service is releasing its ImageReader.
                if (region != null) {
                    // Discard the last frame containing our selector/control strip, then wait
                    // for the compositor to deliver a fresh frame after those windows close.
                    imageReader?.acquireLatestImage()?.close()
                    kotlinx.coroutines.delay(160)
                }
                for (attempt in 0 until 10) {
                    ensureActive()
                    image = imageReader?.acquireLatestImage()
                    if (image != null) break
                    kotlinx.coroutines.delay(40)
                }
                if (image == null) {
                    ProcessMonitor.finish(processId, "No new screen frame available", "SKIPPED")
                    if (region != null) {
                        withContext(Dispatchers.Main) {
                            ensureActive()
                            Toast.makeText(this@ScreenCaptureService, i18n.get("capture_retry"), Toast.LENGTH_LONG).show()
                        }
                    }
                    return@launch
                }
                ProcessMonitor.update(processId, "Capture", "Converting screen frame to bitmap", "RUNNING")
                val planes = image.planes
                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * image.width

                val frame = Bitmap.createBitmap(
                    image.width + rowPadding / pixelStride,
                    image.height,
                    Bitmap.Config.ARGB_8888,
                )
                bitmap = frame
                frame.copyPixelsFromBuffer(buffer)
                // Row-stride padding is not screen content and must never enter OCR.
                val screenFrame = if (frame.width == image.width) {
                    frame
                } else {
                    Bitmap.createBitmap(frame, 0, 0, image.width, image.height).also {
                        bitmap = it
                        frame.recycle()
                    }
                }
                val selectedFrame = if (region == null) {
                    screenFrame
                } else {
                    require(region.left >= 0 && region.top >= 0 && region.right <= screenFrame.width && region.bottom <= screenFrame.height)
                    Bitmap.createBitmap(screenFrame, region.left, region.top, region.width, region.height).also {
                        bitmap = it
                        if (it !== screenFrame) screenFrame.recycle()
                    }
                }
                image.close()
                image = null
                ensureActive()

                // Serialize the handoff with scroll/pause broadcasts on the main thread.
                // A cancelled capture must never start a fresh translation pipeline.
                withContext(Dispatchers.Main) {
                    ensureActive()
                    if (!TranslationControlState.paused) {
                        check(resources.configuration.orientation == captureOrientation) { "Display orientation changed; restart capture" }
                        translationEngine.processImage(selectedFrame, region?.left ?: 0, region?.top ?: 0)
                        handedOff = true
                    }
                }
                ProcessMonitor.finish(processId, "Frame passed to TranslationEngine")
            } catch (e: kotlinx.coroutines.CancellationException) {
                ProcessMonitor.finish(processId, "Capture cancelled", "CANCELLED")
                throw e
            } catch (e: Exception) {
                ProcessMonitor.finish(processId, e.message ?: "Capture failed", "FAILED")
                ensureActive()
                withContext(Dispatchers.Main) {
                    ensureActive()
                    translationEngine.clearOverlays()
                    if (region != null) Toast.makeText(this@ScreenCaptureService, i18n.get("capture_retry"), Toast.LENGTH_LONG).show()
                }
                Log.e("Translator", "Capture failed", e)
            } finally {
                image?.close()
                if (!handedOff) bitmap?.recycle()
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    if (!destroyed && selector == null && captureGeneration == expectedGeneration) controlBall?.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun clearAllProcesses() {
        closeSelection()
        captureJob?.cancel()
        captureJob = null
        translationEngine.cancelAllProcesses()
        ProcessMonitor.cancelActive("Cancelled from Debug screen")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            "ScreenTranslatorChannel",
            i18n.get("service_notification_channel"),
            NotificationManager.IMPORTANCE_LOW,
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun refreshConnectivity() {
        mainHandler.post {
            val available = hasInternetConnection()
            val disconnected = networkAvailable && !available
            networkAvailable = available
            translationEngine.onConnectivityChanged(available)
            if (disconnected && ConfigManager(this).translationMode != "offline") {
                Toast.makeText(
                    this,
                    i18n.get("offline_fallback_toast"),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun hasInternetConnection(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun onDestroy() {
        destroyed = true
        TranslationControlState.paused = true
        closeSelection()
        super.onDestroy()
        unregisterReceiver(captureReceiver)
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        captureJob?.cancel()
        translationEngine.close()
        virtualDisplay?.release()
        mediaProjection?.stop()
        imageReader?.close()
        removeControlBall()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == captureOrientation) return
        // Projection dimensions belong to the consent session. Never apply old coordinates
        // after rotation; require a fresh system-approved session with the new dimensions.
        closeSelection()
        captureJob?.cancel()
        translationEngine.hardPause()
        TranslationControlState.paused = true
        updateControls()
        Toast.makeText(this, i18n.get("restart_after_rotation"), Toast.LENGTH_LONG).show()
    }

    private fun openSelection() {
        if (destroyed || config.captureMode != CaptureMode.MANUAL || TranslationControlState.paused || mediaProjection == null || selector != null) return
        if (resources.configuration.orientation != captureOrientation) {
            Toast.makeText(this, i18n.get("restart_after_rotation"), Toast.LENGTH_LONG).show()
            return
        }
        captureJob?.cancel()
        translationEngine.clearOverlays()
        controlBall?.visibility = View.GONE
        TranslationControlState.selecting = true
        val overlay = RegionSelectionOverlay(this, frameWidth, frameHeight, { region ->
            closeSelection(restoreControls = false)
            captureScreen(region)
        }, { closeSelection() })
        selector = overlay
        try {
            overlay.show()
        } catch (_: Exception) {
            closeSelection()
            Toast.makeText(this, i18n.get("selection_failed"), Toast.LENGTH_LONG).show()
        }
    }

    private fun closeSelection(restoreControls: Boolean = true) {
        selector?.close()
        selector = null
        TranslationControlState.selecting = false
        if (restoreControls) controlBall?.visibility = View.VISIBLE
    }

    private fun togglePause() {
        closeSelection()
        captureJob?.cancel()
        TranslationControlState.paused = !TranslationControlState.paused
        translationEngine.hardPause()
        updateControls()
    }

    private var controlBall: View? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var modeButton: androidx.appcompat.widget.AppCompatImageButton? = null
    private var selectButton: androidx.appcompat.widget.AppCompatImageButton? = null
    private var pauseButton: androidx.appcompat.widget.AppCompatImageButton? = null

    private fun updateControls() {
        val manual = config.captureMode == CaptureMode.MANUAL
        modeButton?.setImageResource(if (manual) R.drawable.ic_select else R.drawable.ic_auto)
        modeButton?.contentDescription = i18n.get(if (manual) "switch_automatic" else "switch_manual")
        selectButton?.visibility = if (manual) View.VISIBLE else View.GONE
        selectButton?.isEnabled = !TranslationControlState.paused && virtualDisplay != null
        pauseButton?.setImageResource(if (TranslationControlState.paused) R.drawable.ic_play else R.drawable.ic_pause)
        pauseButton?.contentDescription = i18n.get(if (TranslationControlState.paused) "resume" else "pause")
    }

    private fun showControlBall() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val size = minOf((config.floatingBallSizeDp * density).toInt(), (resources.displayMetrics.widthPixels - (24 * density).toInt()) / 5)
            .coerceAtLeast((48 * density).toInt())
        val strip = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(Color.parseColor(if (overlayDark(this@ScreenCaptureService)) "#162233" else "#F4F8F4"))
                setStroke((1 * density).toInt(), overlayAccent(this@ScreenCaptureService))
            }
            elevation = 4 * density
        }
        fun button(key: String, icon: Int, action: () -> Unit): androidx.appcompat.widget.AppCompatImageButton = androidx.appcompat.widget.AppCompatImageButton(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
            setImageResource(icon)
            val inset = (size - 24 * density).toInt() / 2
            setPadding(inset, inset, inset, inset)
            val accent = overlayAccent(this@ScreenCaptureService)
            imageTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(accent, androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 90)),
            )
            val attr = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, attr, true)
            setBackgroundResource(attr.resourceId)
            contentDescription = i18n.get(key)
            setOnClickListener { action() }
            strip.addView(this)
        }
        val drag = button("move_controls", R.drawable.ic_drag) { }
        modeButton = button("switch_manual", R.drawable.ic_auto) {
            closeSelection()
            captureJob?.cancel()
            translationEngine.clearOverlays()
            config.captureMode = if (config.captureMode == CaptureMode.MANUAL) CaptureMode.AUTOMATIC else CaptureMode.MANUAL
            updateControls()
            sendBroadcast(Intent(ACTION_MODE_CHANGED).setPackage(packageName))
            Toast.makeText(this, i18n.get(if (config.captureMode == CaptureMode.MANUAL) "manual_hint" else "automatic_hint"), Toast.LENGTH_SHORT).show()
        }
        selectButton = button("select_region", R.drawable.ic_select) { openSelection() }
        pauseButton = button("pause", R.drawable.ic_pause) { togglePause() }
        button("stop_service", R.drawable.ic_stop) { startService(Intent(this, ScreenCaptureService::class.java).setAction("ACTION_STOP")) }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        drag.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = controlParams?.x ?: 0
                    startY = controlParams?.y ?: 0
                    captureJob?.cancel()
                    translationEngine.clearOverlays()
                }
                MotionEvent.ACTION_MOVE -> controlParams?.let {
                    it.x = (startX + event.rawX - downX).toInt().coerceIn(0, (resources.displayMetrics.widthPixels - strip.width).coerceAtLeast(0))
                    it.y = (startY + event.rawY - downY).toInt().coerceIn(0, (resources.displayMetrics.heightPixels - size).coerceAtLeast(0))
                    wm.updateViewLayout(strip, it)
                }
                MotionEvent.ACTION_UP -> drag.performClick()
            }
            true
        }
        val params = WindowManager.LayoutParams(-2, -2, overlayWindowType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = (12 * density).toInt()
            y = (120 * density).toInt()
        }
        try {
            wm.addView(strip, params)
            controlBall = strip
            controlParams = params
            updateControls()
        } catch (_: Exception) {
            Toast.makeText(this, i18n.get("selection_failed"), Toast.LENGTH_LONG).show()
        }
    }

    private fun removeControlBall() {
        controlBall?.let { runCatching { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(it) } }
        controlBall = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_MODE_CHANGED = "com.rocat.translator.MODE_CHANGED"
        const val ACTION_SELECT_REGION = "com.rocat.translator.SELECT_REGION"
        private const val ACTION_PAUSE = "com.rocat.translator.PAUSE"
        const val ACTION_CLEAR_PROCESSES = "com.rocat.translator.CLEAR_PROCESSES"
    }
}
