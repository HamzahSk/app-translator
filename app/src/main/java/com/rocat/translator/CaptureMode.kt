package com.rocat.translator

import kotlin.math.ceil
import kotlin.math.floor

/** Capture workflow is independent of the offline/online translation engine. */
enum class CaptureMode(val id: String) {
    AUTOMATIC("automatic"),
    MANUAL("manual"),
    ;

    companion object {
        fun fromId(id: String?): CaptureMode = entries.firstOrNull { it.id == id } ?: AUTOMATIC
    }
}

internal fun shouldCaptureAutomatically(mode: CaptureMode, paused: Boolean, selecting: Boolean): Boolean = mode == CaptureMode.AUTOMATIC && !paused && !selecting

/** Pure policy shared by UI bindings and regression tests. Hidden values are never reset. */
internal data class SettingsVisibility(
    val mode: CaptureMode,
    val online: Boolean = false,
    val provider: String = "openai",
    val customStyle: Boolean = false,
    val autoColor: Boolean = false,
    val autoFit: Boolean = false,
    val transparent: Boolean = false,
) {
    val automatic get() = mode == CaptureMode.AUTOMATIC
    val manual get() = mode == CaptureMode.MANUAL
    val api get() = online && provider != "default"
    val prompt get() = online && customStyle
    val textColor get() = !autoColor
    val textSize get() = !autoFit
    val outline get() = transparent
    val background get() = !transparent
}

/** Exclusive right/bottom pixel bounds in the original MediaProjection frame. */
data class CaptureRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

internal fun normalizeCaptureRegion(x1: Float, y1: Float, x2: Float, y2: Float, width: Int, height: Int, minSize: Int = 2): CaptureRegion? {
    if (width <= 0 || height <= 0 || minSize <= 0 || listOf(x1, y1, x2, y2).any { !it.isFinite() }) return null
    val left = floor(minOf(x1, x2).toDouble()).toInt().coerceIn(0, width)
    val top = floor(minOf(y1, y2).toDouble()).toInt().coerceIn(0, height)
    val right = ceil(maxOf(x1, x2).toDouble()).toInt().coerceIn(0, width)
    val bottom = ceil(maxOf(y1, y2).toDouble()).toInt().coerceIn(0, height)
    return CaptureRegion(left, top, right, bottom).takeIf { it.width >= minSize && it.height >= minSize }
}

/** Maps crop-local OCR bounds into the existing overlay window below the status bar. */
internal fun CaptureRegion.inOverlay(originX: Int, originY: Int, topInset: Int): CaptureRegion? =
    CaptureRegion(left + originX, (top + originY - topInset).coerceAtLeast(0), right + originX, bottom + originY - topInset)
        .takeIf { it.width > 0 && it.height > 0 }
