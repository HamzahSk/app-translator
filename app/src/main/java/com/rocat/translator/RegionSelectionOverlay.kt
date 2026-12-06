package com.rocat.translator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton

/** Temporary touchable window. It is removed before any frame is acquired. */
internal class RegionSelectionOverlay(
    private val context: Context,
    private val frameWidth: Int,
    private val frameHeight: Int,
    private val onConfirm: (CaptureRegion) -> Unit,
    private val onCancel: () -> Unit,
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val i18n = I18nManager(context)
    private val density = context.resources.displayMetrics.density
    private val root = FrameLayout(context)
    private var region: CaptureRegion? = null
    private var attached = false
    private val confirm = button("translate_selection", R.drawable.ic_check) { region?.let(onConfirm) }
    private val drawing = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val selectionBounds = RectF()
        private var startX = 0f
        private var startY = 0f
        private var endX = 0f
        private var endY = 0f
        private var dragging = false
        override fun onDraw(canvas: Canvas) {
            val r = selectionBounds
            r.set(minOf(startX, endX), minOf(startY, endY), maxOf(startX, endX), maxOf(startY, endY))
            paint.color = 0x88000000.toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), r.top, paint)
            canvas.drawRect(0f, r.bottom, width.toFloat(), height.toFloat(), paint)
            canvas.drawRect(0f, r.top, r.left, r.bottom, paint)
            canvas.drawRect(r.right, r.top, width.toFloat(), r.bottom, paint)
            paint.color = overlayAccent(context)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * density
            canvas.drawRect(r, paint)
            paint.style = Paint.Style.FILL
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    endX = startX
                    endY = startY
                    dragging = true
                    region = null
                    confirm.isEnabled = false
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    endX = event.x
                    endY = event.y
                }
                MotionEvent.ACTION_UP -> if (dragging) {
                    endX = event.x
                    endY = event.y
                    dragging = false
                    val origin = IntArray(2)
                    getLocationOnScreen(origin)
                    region = normalizeCaptureRegion(startX + origin[0], startY + origin[1], endX + origin[0], endY + origin[1], frameWidth, frameHeight, (24 * density).toInt())
                    confirm.isEnabled = region != null
                    performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    region = null
                    confirm.isEnabled = false
                }
            }
            invalidate()
            return true
        }
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
        fun reset() {
            startX = 0f
            startY = 0f
            endX = 0f
            endY = 0f
            region = null
            confirm.isEnabled = false
            invalidate()
        }
    }

    init {
        root.addView(drawing, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
                setBackgroundColor(Color.parseColor(if (overlayDark(context)) "#162233" else "#F4F8F4"))
                addView(
                    TextView(context).apply {
                        text = i18n.get("selection_hint")
                        setTextColor(Color.parseColor(if (overlayDark(context)) "#E6EEF8" else "#1B2B20"))
                        setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        addView(button("cancel", R.drawable.ic_close, onCancel))
                        addView(button("retry_selection", R.drawable.ic_retry) { drawing.reset() })
                        addView(confirm)
                    },
                )
            },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = (32 * density).toInt() },
        )
        confirm.isEnabled = false
        root.isFocusableInTouchMode = true
        root.setOnKeyListener { _, key, event ->
            if (key == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                onCancel()
                true
            } else {
                false
            }
        }
    }

    private fun button(key: String, icon: Int, action: () -> Unit): AppCompatImageButton = AppCompatImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams((56 * density).toInt(), (56 * density).toInt())
        setImageResource(icon)
        setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
        contentDescription = i18n.get(key)
        imageTintList = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(overlayAccent(context), androidx.core.graphics.ColorUtils.setAlphaComponent(overlayAccent(context), 90)),
        )
        val attr = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, attr, true)
        setBackgroundResource(attr.resourceId)
        setOnClickListener { action() }
    }

    fun show() {
        wm.addView(
            root,
            WindowManager.LayoutParams(-1, -1, overlayWindowType(), WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.START
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            },
        )
        attached = true
        root.requestFocus()
    }

    fun close() {
        if (attached) {
            wm.removeViewImmediate(root)
            attached = false
        }
    }
}
