package com.rocat.translator

import com.rocat.translator.online.parseBatchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRegressionTest {
    @Test fun `language tags normalize for translation model codes`() {
        assertEquals("zh", resolveTranslationLanguage("zh-Hant-TW"))
        assertEquals("id", resolveTranslationLanguage("in_ID"))
        assertEquals("he", resolveTranslationLanguage("iw"))
        assertEquals("tl", resolveTranslationLanguage("fil-PH"))
        assertEquals("ja", resolveTranslationLanguage("JA"))
        for (tag in listOf(null, "", "und", "auto")) assertNull(resolveTranslationLanguage(tag))
    }

    @Test
    fun `OCR scripts resolve independently of translation model availability`() {
        assertEquals("zh", ocrScriptForLanguage("zh-Hant"))
        assertEquals("hi", ocrScriptForLanguage("mr"))
        assertEquals("hi", ocrScriptForLanguage("ne"))
        assertEquals("en", ocrScriptForLanguage("id"))
        assertEquals("ko", ocrScriptForLanguage("ko-KR"))
    }

    @Test
    fun `auto OCR prefers dialogue coverage over a short Latin label`() {
        assertTrue(ocrCandidateScore("ko", "안녕하세요 오늘은 좋은 날입니다") > ocrCandidateScore("ja", "NEXT"))
        assertTrue(ocrCandidateScore("ja", "こんにちは") > ocrCandidateScore("en", "NEXT"))
        assertEquals(0, ocrCandidateScore("en", "  …!?"))
    }

    @Test fun `batch restores OCR order using unique ids`() {
        assertEquals(listOf("first", "second"), parseBatchResponse("""[{"id":1,"text":"second"},{"id":0,"text":"first"}]""", 2))
    }

    @Test fun `batch rejects incomplete duplicate empty and wrong typed results`() {
        for (response in listOf(
            "[]",
            """[{"id":0,"text":"a"},{"id":0,"text":"b"}]""",
            """[{"id":0,"text":"a"},{"id":1,"text":""}]""",
            """[{"id":0,"text":"a"},{"id":1,"text":null}]""",
            """[{"id":0,"text":"a"},{"id":1,"text":42}]""",
            """[{"id":0,"text":"a"},{"id":2,"text":"b"}]""",
            """[{"id":0,"text":"a"},{"id":1.5,"text":"b"}]""",
            "not JSON",
        )) assertNull(response, parseBatchResponse(response, 2))
    }
}
