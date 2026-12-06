package com.rocat.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureModeTest {
    @Test fun `unknown and legacy capture modes default to automatic`() {
        assertEquals(CaptureMode.AUTOMATIC, CaptureMode.fromId(null))
        assertEquals(CaptureMode.AUTOMATIC, CaptureMode.fromId("online"))
        assertEquals(CaptureMode.MANUAL, CaptureMode.fromId("manual"))
        CaptureMode.entries.forEach { assertEquals(it, CaptureMode.fromId(it.id)) }
    }

    @Test fun `automatic triggers are blocked by manual pause or selection`() {
        for (mode in CaptureMode.entries) for (paused in listOf(false, true)) for (selecting in listOf(false, true)) {
            assertEquals(mode == CaptureMode.AUTOMATIC && !paused && !selecting, shouldCaptureAutomatically(mode, paused, selecting))
        }
    }

    @Test fun `online provider dependent settings follow actual capabilities`() {
        for (mode in CaptureMode.entries) for (online in listOf(false, true)) for (provider in listOf("default", "openai", "gemini")) {
            val policy = SettingsVisibility(mode, online, provider, customStyle = true)
            assertEquals(online && provider != "default", policy.api)
            assertEquals(online, policy.prompt)
            assertEquals(mode == CaptureMode.AUTOMATIC, policy.automatic)
            assertEquals(mode == CaptureMode.MANUAL, policy.manual)
        }
        assertFalse(SettingsVisibility(CaptureMode.AUTOMATIC, online = true).prompt)
    }

    @Test fun `overlay settings disappear for automatic values and transparent background`() {
        val defaults = SettingsVisibility(CaptureMode.AUTOMATIC)
        assertTrue(defaults.textColor)
        assertTrue(defaults.textSize)
        assertTrue(defaults.background)
        assertFalse(defaults.outline)
        val automatic = defaults.copy(autoColor = true, autoFit = true, transparent = true)
        assertFalse(automatic.textColor)
        assertFalse(automatic.textSize)
        assertFalse(automatic.background)
        assertTrue(automatic.outline)
        assertEquals(defaults, automatic.copy(autoColor = false, autoFit = false, transparent = false))
    }

    @Test fun `drag direction does not change exclusive pixel selection`() {
        val expected = CaptureRegion(10, 20, 101, 201)
        assertEquals(expected, normalizeCaptureRegion(10.2f, 20.8f, 100.1f, 200.9f, 1080, 1920))
        assertEquals(expected, normalizeCaptureRegion(100.1f, 200.9f, 10.2f, 20.8f, 1080, 1920))
        assertEquals(expected, normalizeCaptureRegion(100.1f, 20.8f, 10.2f, 200.9f, 1080, 1920))
    }

    @Test fun `selection clamps to physical frame without including stride padding`() {
        assertEquals(CaptureRegion(0, 0, 1080, 1920), normalizeCaptureRegion(-20f, -100f, 1100f, 2000f, 1080, 1920))
        assertNull(normalizeCaptureRegion(1200f, 10f, 1400f, 40f, 1080, 1920))
        assertNull(normalizeCaptureRegion(0f, 2000f, 200f, 2200f, 1080, 1920))
    }

    @Test fun `crop OCR maps back to the selected screen area with status bar inset`() {
        assertEquals(CaptureRegion(110, 196, 200, 276), CaptureRegion(10, 20, 100, 100).inOverlay(100, 200, 24))
        assertEquals(CaptureRegion(10, 0, 100, 76), CaptureRegion(10, 20, 100, 100).inOverlay(0, 0, 24))
        assertNull(CaptureRegion(0, 0, 20, 20).inOverlay(0, 0, 24))
        assertNull(CaptureRegion(10, 10, 10, 30).inOverlay(100, 100, 24))
    }

    @Test fun `selection rejects taps tiny boxes invalid frame and non finite coordinates`() {
        assertNull(normalizeCaptureRegion(10f, 10f, 10f, 10f, 100, 100))
        assertNull(normalizeCaptureRegion(10f, 10f, 20f, 20f, 100, 100, 24))
        assertNull(normalizeCaptureRegion(0f, 0f, 30f, 30f, 0, 100))
        assertNull(normalizeCaptureRegion(0f, 0f, 30f, 30f, 100, -1))
        assertNull(normalizeCaptureRegion(0f, 0f, 30f, 30f, 100, 100, 0))
        assertNull(normalizeCaptureRegion(Float.NaN, 0f, 30f, 30f, 100, 100))
        assertNull(normalizeCaptureRegion(0f, 0f, Float.POSITIVE_INFINITY, 30f, 100, 100))
        assertEquals(CaptureRegion(0, 0, 24, 24), normalizeCaptureRegion(0f, 0f, 24f, 24f, 100, 100, 24))
    }
}
