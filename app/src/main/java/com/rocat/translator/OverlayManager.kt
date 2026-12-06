package com.rocat.translator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class OverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val config = ConfigManager(context)
    private val handler = Handler(Looper.getMainLooper())

    // ISSUE-005 FIX: Thread-safe list to prevent ConcurrentModificationException
    private val activeViews = CopyOnWriteArrayList<View>()
    private val loadingViews = ConcurrentHashMap<String, View>()

    private var shimmerProgress = 0f
    private var shimmerAnimator: android.animation.ValueAnimator? = null

    private inner class ShimmerView : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = android.graphics.Matrix()
        private val base = Color.parseColor(if (overlayDark(context)) "#1D2C42" else "#E6EFE8")
        private val highlight = Color.parseColor(if (overlayDark(context)) "#3A5875" else "#C8DEC9")
        private var gradient: android.graphics.LinearGradient? = null
        private val radius = dpToPx(config.bubbleCornerRadius).toFloat()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            gradient = android.graphics.LinearGradient(
                0f,
                0f,
                w.coerceAtLeast(1).toFloat(),
                0f,
                intArrayOf(base, highlight, base),
                floatArrayOf(0f, .5f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            matrix.setTranslate((shimmerProgress * 2f - 1f) * width, 0f)
            gradient?.setLocalMatrix(matrix)
            paint.shader = gradient
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        }
    }

    private fun updateShimmer() {
        if (loadingViews.isEmpty()) {
            shimmerAnimator?.cancel()
            shimmerAnimator?.removeAllUpdateListeners()
            shimmerAnimator = null
            return
        }
        val enabled = if (android.os.Build.VERSION.SDK_INT >= 26) {
            android.animation.ValueAnimator.areAnimatorsEnabled()
        } else {
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }
        if (!enabled || shimmerAnimator != null) return
        shimmerAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                shimmerProgress = it.animatedValue as Float
                loadingViews.values.forEach { view -> view.invalidate() }
            }
            start()
        }
    }

    private val generation = java.util.concurrent.atomic.AtomicLong()

    @Volatile private var batchId = 0L
    private var batchView: View? = null
    private var autoClearRunnable: Runnable? = null
    private val customTypeface: Typeface? by lazy {
        runCatching { Typeface.createFromAsset(context.assets, "fonts/comic_font.ttf") }.getOrNull()
    }

    data class Bubble(
        val text: String,
        val bounds: Rect,
        val rotation: Float = 0f,
        val sampledColor: Int = Color.WHITE,
        val detectedTextColor: Int = Color.BLACK,
    )

    // FASE 6 FIX: Adjustable line-spacing so translated lines don't collide.
    private companion object {
        const val LINE_SPACING_ADD = 0f
        const val LINE_SPACING_MULTIPLIER = 1.2f
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).toInt()
    }

    fun drawTranslationBubble(translatedText: String, boundingBox: Rect) {
        drawTranslationBatch(listOf(Bubble(translatedText, boundingBox)))
    }

    fun drawTranslationBatch(bubbles: List<Bubble>) {
        val expected = generation.get()
        handler.post {
            if (expected != generation.get() || TranslationControlState.paused) return@post
            val valid = bubbles.filter { !it.bounds.isEmpty }
            if (valid.isEmpty()) return@post
            clearOverlaysInternal()
            val id = ++batchId
            val view = object : View(context) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    val bg = Color.parseColor(config.bubbleBgColor)
                    paint.typeface = customTypeface
                    valid.forEach { bubble ->
                        val original = Rect(bubble.bounds)
                        val r = Rect(original)
                        // Placement controls text alignment inside the original box;
                        // the canvas/bubble anchor remains tied to the OCR bounds.
                        val resolvedTextColor = if (config.autoDetectTextColor) bubble.detectedTextColor else Color.parseColor(config.bubbleTextColor)
                        paint.color = resolvedTextColor
                        val padding = minOf(dpToPx(6), original.width() / 8, original.height() / 8)
                        // Gunakan ukuran kotak OCR seutuhnya agar teks tidak kekecilan
                        val maxWidth = (original.width() - padding * 2).coerceAtLeast(1)
                        val maxHeight = (original.height() - padding * 2).coerceAtLeast(1)
                        val density = resources.displayMetrics.scaledDensity
                        val fittingSize = findFittingTextSize(bubble.text, maxWidth, maxHeight, density)
                        val textSize = if (config.autoTextFitEnabled) fittingSize else minOf(fittingSize, config.overlayTextSize.toFloat() * density)
                        paint.textSize = textSize
                        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = paint.color
                            this.textSize = paint.textSize
                            typeface = paint.typeface
                        }
                        val layout = StaticLayout.Builder.obtain(bubble.text, 0, bubble.text.length, textPaint, maxWidth)
                            .setAlignment(
                                when (config.placementMode) {
                                    "left" -> Layout.Alignment.ALIGN_NORMAL
                                    "right" -> Layout.Alignment.ALIGN_OPPOSITE
                                    else -> Layout.Alignment.ALIGN_CENTER
                                },
                            )
                            .setIncludePad(false)
                            .setLineSpacing(LINE_SPACING_ADD, LINE_SPACING_MULTIPLIER)
                            .build()
                        // Preserve the OCR anchor and available width. Shrinking/rebuilding
                        // a fitted layout can wrap it again and exceed its measured height.
                        r.set(original)

                        // Tentukan radius: pill shape (height/2) untuk auto, atau dari setting untuk manual
                        val cornerRadius = dpToPx(config.bubbleCornerRadius).toFloat()

                        canvas.save()
                        canvas.rotate(bubble.rotation, original.centerX().toFloat(), original.centerY().toFloat())
                        if (config.isEraserModeEnabled && config.isTransparentModeEnabled) {
                            paint.style = Paint.Style.FILL
                            paint.color = bubble.sampledColor
                            canvas.drawRect(original, paint)
                        }
                        paint.color = Color.argb(config.overlayOpacity, Color.red(bg), Color.green(bg), Color.blue(bg))
                        if (!config.isTransparentModeEnabled) {
                            canvas.drawRoundRect(
                                r.left.toFloat(),
                                r.top.toFloat(),
                                r.right.toFloat(),
                                r.bottom.toFloat(),
                                cornerRadius,
                                cornerRadius,
                                paint,
                            )
                        }
                        if (!config.isTransparentModeEnabled && config.bubbleBorderEnabled) {
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = dpToPx(1).toFloat().coerceAtLeast(1f)
                            paint.color = Color.argb(
                                220,
                                Color.red(resolvedTextColor),
                                Color.green(resolvedTextColor),
                                Color.blue(resolvedTextColor),
                            )
                            canvas.drawRoundRect(
                                r.left.toFloat(),
                                r.top.toFloat(),
                                r.right.toFloat(),
                                r.bottom.toFloat(),
                                cornerRadius,
                                cornerRadius,
                                paint,
                            )
                            paint.style = Paint.Style.FILL
                        }
                        canvas.clipRect(r.left + padding, r.top + padding, r.right - padding, r.bottom - padding)
                        canvas.translate((r.left + padding).toFloat(), (r.top + padding + ((maxHeight - layout.height) / 2).coerceAtLeast(0)).toFloat())
                        if (config.isTransparentModeEnabled) {
                            textPaint.style = Paint.Style.STROKE
                            textPaint.strokeWidth = dpToPx(config.outlineThickness.toInt()).toFloat()
                            textPaint.strokeJoin = Paint.Join.ROUND
                            val textColor = resolvedTextColor
                            textPaint.color = Color.parseColor(config.outlineColor)
                            layout.draw(canvas)
                            textPaint.style = Paint.Style.FILL
                            textPaint.color = textColor
                        }
                        layout.draw(canvas)
                        canvas.restore()
                    }
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            if (id != batchId) return@post
            runCatching {
                windowManager.addView(view, params)
                batchView = view
                activeViews.add(view)
            }
            val observer = View(context).apply {
                setOnTouchListener { _, event ->
                    if (event.action == android.view.MotionEvent.ACTION_OUTSIDE) {
                        clearOverlaysInternal()
                        true
                    } else {
                        false
                    }
                }
            }
            val observerParams = WindowManager.LayoutParams(
                1,
                1,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
            runCatching {
                windowManager.addView(observer, observerParams)
                activeViews.add(observer)
            }

            val autoClear = config.autoClearSeconds
            if (autoClear > 0) {
                val clear = Runnable { if (batchId == id) clearOverlaysInternal() }
                autoClearRunnable = clear
                handler.postDelayed(clear, autoClear * 1000L)
            }
        }
    }

    private fun findFittingTextSize(text: String, maxWidth: Int, maxHeight: Int, density: Float): Float {
        var low = 1f
        var high = 48f * density
        repeat(12) {
            val mid = (low + high) / 2f
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = mid
                typeface = customTypeface
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth).setIncludePad(false).setLineSpacing(LINE_SPACING_ADD, LINE_SPACING_MULTIPLIER).build()
            if (layout.height <= maxHeight) low = mid else high = mid
        }
        return low
    }

    fun drawLoadingBubble(boundingBox: Rect, key: String) {
        val expected = generation.get()
        handler.post {
            if (expected != generation.get() || TranslationControlState.paused) return@post
            if (boundingBox.isEmpty) return@post
            loadingViews.remove(key)?.let { previous ->
                runCatching { windowManager.removeView(previous) }
                activeViews.remove(previous)
            }
            val view = ShimmerView()
            val params = WindowManager.LayoutParams(
                boundingBox.width().coerceAtLeast(1),
                boundingBox.height().coerceAtLeast(1),
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = boundingBox.left.coerceAtLeast(0)
                y = boundingBox.top.coerceAtLeast(0)
            }
            runCatching {
                windowManager.addView(view, params)
                activeViews.add(view)
                loadingViews[key] = view
                updateShimmer()
            }
        }
    }

    fun replaceLoading(key: String, translatedText: String, boundingBox: Rect) {
        handler.post {
            loadingViews.remove(key)?.let { view ->
                runCatching { windowManager.removeView(view) }
                activeViews.remove(view)
            }
            updateShimmer()
            drawTranslationBubble(translatedText, boundingBox)
        }
    }

    fun removeLoading(key: String) {
        handler.post {
            loadingViews.remove(key)?.let { view ->
                runCatching { windowManager.removeView(view) }
                activeViews.remove(view)
            }
            updateShimmer()
        }
    }

    fun clearOverlays() {
        generation.incrementAndGet()
        handler.post {
            clearOverlaysInternal()
        }
    }

    private fun clearOverlaysInternal() {
        autoClearRunnable?.let { handler.removeCallbacks(it) }
        autoClearRunnable = null
        batchId++
        for (view in activeViews) {
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {}
        }
        activeViews.clear()
        loadingViews.clear()
        updateShimmer()
        batchView = null
    }
}
