package com.kavir.assistant

import org.json.JSONArray

object WakeWord {
    fun variants(csv: String): List<String> =
        csv.split(",", "،").map { Text.normalize(it) }.filter { it.isNotEmpty() }

    /** Restricted grammar keeps the wake-word recogniser cheap. Unknown words map to [unk]. */
    fun grammarJson(variants: List<String>, lang: String): String {
        val greetings = if (lang == "fa") listOf("سلام", "هی") else listOf("hey", "hello", "hi")
        val phrases = LinkedHashSet<String>()
        for (v in variants) {
            phrases.add(v)
            for (g in greetings) phrases.add("$g $v")
        }
        phrases.add("[unk]")
        return JSONArray(phrases.toList()).toString()
    }

    fun matches(text: String, variants: List<String>): Boolean {
        if (text.isBlank()) return false
        val padded = " ${Text.normalize(text)} "
        return variants.any { padded.contains(" $it ") }
    }
}
