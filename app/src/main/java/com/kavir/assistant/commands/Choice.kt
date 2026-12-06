package com.kavir.assistant.commands

import com.kavir.assistant.Text

/** Helpers for yes/no/cancel and "which one?" answers (English and Persian). */
object Choice {
    private val yes = setOf("yes", "yeah", "yep", "yup", "sure", "correct", "ok", "okay", "right", "بله", "آره", "اره", "بلی", "درسته", "باشه", "اوکی", "send", "confirm", "بفرست", "ارسال", "تایید")
    private val no = setOf("no", "nope", "نه", "نخیر")
    private val cancel = setOf("cancel", "stop", "nevermind", "never mind", "forget it", "لغو", "بیخیال", "ولش کن")
    private val ordinals = listOf(
        setOf("first", "one", "1", "اول", "یک", "یکم"),
        setOf("second", "two", "2", "دوم", "دو"),
        setOf("third", "three", "3", "سوم", "سه"),
        setOf("fourth", "four", "4", "چهارم", "چهار")
    )

    fun isYes(t: String): Boolean = t.split(" ").any { it in yes }
    fun isNo(t: String): Boolean = t.split(" ").any { it in no }
    fun isCancel(t: String): Boolean = cancel.any { " $t ".contains(" $it ") }

    /** Index of the option the user meant, or null when unclear or ambiguous. */
    fun pick(text: String, options: List<String>): Int? {
        val tokens = text.split(" ")
        for ((i, set) in ordinals.withIndex()) {
            if (i < options.size && tokens.any { it in set }) return i
        }
        val scores = options.map { o ->
            val on = Text.normalize(o)
            val onTokens = on.split(" ")
            if (tokens.any { it.length >= 2 && it in onTokens }) 0.95 else Text.similarity(on, text)
        }
        val best = scores.maxOrNull() ?: return null
        if (best < 0.7) return null
        if (scores.count { it >= best - 0.001 } > 1) return null
        return scores.indexOf(best)
    }
}
