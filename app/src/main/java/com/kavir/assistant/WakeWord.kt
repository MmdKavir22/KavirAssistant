package com.kavir.assistant

import org.json.JSONArray

object WakeWord {
    private val enGreetings = listOf("hey", "hello", "hi")
    private val faGreetings = listOf("سلام", "هی")

    // Everyday words/phrases added to the grammar so normal speech lands on them (or [unk])
    // instead of being forced onto the wake word.
    private val enDecoys = listOf(
        "the", "a", "i", "you", "it", "is", "to", "and", "of", "that", "in", "what", "this", "yes", "no",
        "okay", "hello", "hey", "hi", "call", "open", "please", "can", "do", "not", "so", "but", "we",
        "he", "she", "they", "my", "me", "on", "for", "with", "are", "was", "have", "how", "now", "just",
        "like", "good", "well", "right", "oh", "um", "uh", "thank you", "good morning", "how are you",
        "what time is it", "turn on", "turn off", "play music", "stop", "go", "come here", "wait"
    )
    private val faDecoys = listOf(
        "سلام", "بله", "نه", "من", "تو", "این", "آن", "که", "در", "به", "از", "را", "و", "با", "چی", "چه",
        "خوب", "باشه", "ممنون", "لطفا", "ساعت", "امروز", "فردا", "الان", "خیلی", "هم", "یک", "دو", "سه",
        "حالت چطوره", "صبر کن", "بیا اینجا"
    )

    fun variants(csv: String): List<String> =
        csv.split(",", "،").map { Text.normalize(it) }.filter { it.isNotEmpty() }

    /** True when every word is ordinary speech, so it must never become a wake phrase. */
    fun isEveryday(phrase: String, lang: String): Boolean {
        val common = (if (lang == "fa") faDecoys else enDecoys).flatMap { it.split(" ") }.toSet()
        return phrase.split(" ").all { it in common }
    }

    /** Restricted grammar keeps the wake-word recogniser cheap. Unknown words map to [unk]. */
    fun grammarJson(variants: List<String>, lang: String, learned: List<String> = emptyList()): String {
        val greetings = if (lang == "fa") faGreetings else enGreetings
        val phrases = LinkedHashSet<String>()
        for (v in variants) {
            phrases.add(v)
            for (g in greetings) phrases.add("$g $v")
        }
        phrases.addAll(learned)
        phrases.addAll(if (lang == "fa") faDecoys else enDecoys)
        phrases.add("[unk]")
        return JSONArray(phrases.toList()).toString()
    }

    /**
     * True only when the WHOLE utterance is the wake phrase ("kavir" or "hey kavir") or one of the
     * phrases learned in wake-word training, so a sentence that merely contains a similar word never
     * wakes the assistant.
     */
    fun matches(
        text: String, variants: List<String>, lang: String, needGreeting: Boolean,
        learned: List<String> = emptyList()
    ): Boolean {
        val t = Text.normalize(text)
        if (t.isEmpty()) return false
        if (learned.any { it == t }) return true
        val greetings = if (lang == "fa") faGreetings else enGreetings
        for (v in variants) {
            if (!needGreeting && t == v) return true
            if (greetings.any { t == "$it $v" }) return true
        }
        return false
    }
}
