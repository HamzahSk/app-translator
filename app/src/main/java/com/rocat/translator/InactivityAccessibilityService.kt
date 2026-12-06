package com.rocat.translator

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Detects the end of screen interaction and requests a capture after the configured delay.
 * Interaction events also clear stale overlays immediately.
 */
class InactivityAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    // Use nullable instead of lateinit to prevent crash when onAccessibilityEvent
    // fires before onServiceConnected
    private var config: ConfigManager? = null
    private var serviceReady = false

    private val triggerTranslationRunnable = Runnable {
        if (!shouldCaptureAutomatically(config?.captureMode ?: CaptureMode.AUTOMATIC, TranslationControlState.paused, TranslationControlState.selecting)) return@Runnable
        try {
            // Explicit broadcast with package name so it reaches RECEIVER_NOT_EXPORTED
            val intent = Intent("com.rocat.translator.TRIGGER_CAPTURE")
            intent.setPackage("com.rocat.translator")
            sendBroadcast(intent)
        } catch (e: Exception) {
            Log.e("Translator", "Failed to send broadcast", e)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            config = ConfigManager(this)
            serviceReady = true
            resetTimer()
        } catch (e: Exception) {
            Log.e("Translator", "Error in onServiceConnected", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (TranslationControlState.paused) return
        // Guard: do nothing if service is not fully initialized yet
        if (!serviceReady || config == null || event == null) return

        // Ignore events from our own app so we don't clear overlays when we add them
        if (event.packageName == "com.rocat.translator") return

        // TAMBAHKAN TYPE_WINDOW_CONTENT_CHANGED DI BAWAH INI
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            if (TranslationControlState.selecting && event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) return
            // Clear current overlays immediately upon movement or app switch
            val clearIntent = Intent("com.rocat.translator.CLEAR_OVERLAY")
            clearIntent.setPackage("com.rocat.translator")
            sendBroadcast(clearIntent)

            resetTimer()
        }
    }

    private fun resetTimer() {
        handler.removeCallbacks(triggerTranslationRunnable)
        if (!shouldCaptureAutomatically(config?.captureMode ?: CaptureMode.AUTOMATIC, TranslationControlState.paused, TranslationControlState.selecting)) return
        val delay = config?.inactivityDelayMs ?: 3000L
        handler.postDelayed(triggerTranslationRunnable, delay)
    }

    override fun onInterrupt() {
        handler.removeCallbacks(triggerTranslationRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(triggerTranslationRunnable)
        serviceReady = false
    }
}
