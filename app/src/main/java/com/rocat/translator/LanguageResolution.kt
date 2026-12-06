package com.rocat.translator

import java.util.Locale

internal const val DEFAULT_SOURCE_LANGUAGE = "auto"

/** Language Identification returns BCP-47 tags; Translation expects supported base codes. */
internal fun resolveTranslationLanguage(tag: String?): String? {
    val base = tag?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-')?.substringBefore('-')
    return when (base) {
        null, "", "und", "auto" -> null
        "in" -> "id"
        "iw" -> "he"
        "fil" -> "tl"
        "jv" -> "jv"
        else -> base
    }
}

/** Prefer coverage of real letters and the recognizer's script over a stray Latin label. */
internal fun ocrCandidateScore(code: String, text: String): Int {
    val letters = text.count { it.isLetterOrDigit() }
    val scriptLetters = text.count { char ->
        when (code) {
            "ko" -> char in '\uAC00'..'\uD7AF' || char in '\u1100'..'\u11FF'
            "ja" -> char in '\u3040'..'\u30FF'
            "zh" -> char in '\u4E00'..'\u9FFF'
            "hi" -> char in '\u0900'..'\u097F'
            else -> false
        }
    }
    return letters + scriptLetters * 2
}

internal fun ocrScriptForLanguage(tag: String): String = when (val code = resolveTranslationLanguage(tag)) {
    "ja", "ko", "zh" -> code
    "hi", "mr", "ne" -> "hi"
    else -> "en"
}
