package com.rocat.translator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class OverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val config = ConfigManager(context)
    private val handler = Handler(Looper.getMainLooper())

    // ISSUE-005 FIX: Thread-safe list to prevent ConcurrentModificationException
    private val activeViews = CopyOnWriteArrayList<View>()
    private val loadingViews = ConcurrentHashMap<String, View>()

    private val generation = java.util.concurrent.atomic.AtomicLong()

    @Volatile private var batchId = 0L
    private var batchView: View? = null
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
        const val LINE_SPACING_ADD = 4f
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
                        val padding = dpToPx(10)
                        // Gunakan ukuran kotak OCR seutuhnya agar teks tidak kekecilan
                        val maxWidth = original.width().coerceAtLeast(1)
                        val maxHeight = original.height().coerceAtLeast(1)
                        val density = resources.displayMetrics.scaledDensity
                        val textSize = if (config.autoTextFitEnabled) findFittingTextSize(bubble.text, maxWidth, maxHeight, density) else config.overlayTextSize.toFloat() * density
                        paint.textSize = textSize
                        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = paint.color
                            this.textSize = paint.textSize
                            typeface = paint.typeface
                        }
                        var layout = StaticLayout.Builder.obtain(bubble.text, 0, bubble.text.length, textPaint, maxWidth)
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
                        val contentWidth = if (config.autoTextFitEnabled) {
                            (0 until layout.lineCount).maxOfOrNull { line ->
                                kotlin.math.ceil(layout.getLineWidth(line).toDouble()).toInt()
                            }?.coerceIn(1, maxWidth) ?: 1
                        } else {
                            layout.width
                        }
                        if (config.autoTextFitEnabled && contentWidth != layout.width) {
                            layout = StaticLayout.Builder.obtain(bubble.text, 0, bubble.text.length, textPaint, contentWidth)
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
                        }
                        val width = contentWidth + padding * 2
                        val height = layout.height + padding * 2
                        r.left = original.centerX() - width / 2
                        r.right = r.left + width
                        r.top = original.centerY() - height / 2
                        r.bottom = r.top + height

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
                        canvas.translate((r.left + padding).toFloat(), (r.top + padding).toFloat())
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
                handler.postDelayed({
                    try {
                        if (batchId == id) {
                            windowManager.removeView(view)
                            activeViews.remove(view)
                            batchView = null
                        }
                    } catch (_: IllegalArgumentException) {}
                }, autoClear * 1000L)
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
            val view = TextView(context).apply {
                text = "…"
                setTextColor(overlayInk(context))
                textSize = 18f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(overlaySurface(context))
                    setStroke(dpToPx(1), overlayAccent(context))
                    cornerRadius = dpToPx(config.bubbleCornerRadius).toFloat()
                }
            }
            val params = WindowManager.LayoutParams(
                boundingBox.width().coerceAtLeast(1),
                boundingBox.height().coerceAtLeast(1),
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
            }
        }
    }

    fun replaceLoading(key: String, translatedText: String, boundingBox: Rect) {
        handler.post {
            loadingViews.remove(key)?.let { view ->
                runCatching { windowManager.removeView(view) }
                activeViews.remove(view)
            }
            drawTranslationBubble(translatedText, boundingBox)
        }
    }

    fun removeLoading(key: String) {
        handler.post {
            loadingViews.remove(key)?.let { view ->
                runCatching { windowManager.removeView(view) }
                activeViews.remove(view)
            }
        }
    }

    fun clearOverlays() {
        generation.incrementAndGet()
        handler.post {
            clearOverlaysInternal()
        }
    }

    private fun clearOverlaysInternal() {
        batchId++
        for (view in activeViews) {
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {}
        }
        activeViews.clear()
        loadingViews.clear()
        batchView = null
    }
}
