package com.rocat.translator.online

import com.google.gson.JsonParser

/** Reject partial, duplicate, non-string and reordered responses before drawing any overlay. */
internal fun parseBatchResponse(raw: String, expected: Int): List<String>? = runCatching {
    val clean = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val array = JsonParser().parse(clean).asJsonArray
    require(array.size() == expected)
    val results = arrayOfNulls<String>(expected)
    for (element in array) {
        val entry = element.asJsonObject
        val idValue = entry.get("id")
        require(idValue.isJsonPrimitive && idValue.asJsonPrimitive.isNumber)
        val id = idValue.asInt
        require(idValue.asString == id.toString() && id in 0 until expected && results[id] == null)
        val text = entry.get("text")
        require(text.isJsonPrimitive && text.asJsonPrimitive.isString && text.asString.isNotBlank())
        results[id] = text.asString.trim()
    }
    results.map { requireNotNull(it) }
}.getOrNull()
