package com.rocat.translator

import org.junit.Assert.assertEquals
import org.junit.Test

class CompatibilityTest {
    @Test
    fun `Android 7 uses a supported legacy overlay type`() {
        assertEquals(2002, overlayWindowType(24))
        assertEquals(2002, overlayWindowType(25))
    }

    @Test
    fun `Android 8 and later use application overlays`() {
        assertEquals(2038, overlayWindowType(26))
        assertEquals(2038, overlayWindowType(34))
    }

    @Test
    fun `modern and legacy Indonesian locales resolve to the Indonesian catalog`() {
        for (locale in listOf("id", "in", "id-ID", "id_ID", "ID-id", "in_ID")) {
            assertEquals("in", catalogLanguage(locale))
        }
    }

    @Test
    fun `other locales retain their base language for fallback loading`() {
        assertEquals("en", catalogLanguage("en-US"))
        assertEquals("ja", catalogLanguage("ja_JP"))
        assertEquals("fr", catalogLanguage("fr-FR"))
    }
}
