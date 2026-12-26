package com.kavir.assistant.ai

import com.kavir.assistant.Text
import kotlin.math.sqrt

/** Keyword extraction and spelling similarity for English and Persian. */
object Terms {
    private val stop = (
        "a an the is are was were be am do does did of to in on at for and or but if with about from by as it its this that these those " +
        "what which who whom how why when where can could would should will shall may might me my i you your we our they he she his her them " +
        "tell please say said explain give know some any much many there here not no yes so than then also just s t please again " +
        "و در به از که این آن را با برای تا یا اما اگر هم نیز است هست بود شد می شود کن کنید بگو بده من تو ما شما او آنها چه چی چیه چیست " +
        "کی کجا چرا چطور چگونه آیا یک یه درباره لطفا رو ها های"
        ).split(" ").map { Text.normalize(it) }.toSet()

    private fun stem(w: String): String = when {
        w.length > 4 && w.endsWith("های") -> w.dropLast(3)
        w.length > 3 && w.endsWith("ها") -> w.dropLast(2)
        w.length > 3 && w[0] in 'a'..'z' && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    fun of(text: String): Set<String> =
        Text.normalize(text).replace(':', ' ').split(" ")
            .filter { (it.length > 1 || it.any(Char::isDigit)) && it !in stop }
            .map { stem(it) }
            .toSet()

    /** Cosine similarity of letter triples of the keywords: tolerant of endings and small spelling errors. */
    fun similarity(a: Set<String>, b: Set<String>): Double {
        fun grams(words: Set<String>): Map<String, Int> {
            val m = HashMap<String, Int>()
            for (w in words) {
                val p = " $w "
                for (i in 0..p.length - 3) m.merge(p.substring(i, i + 3), 1) { x, y -> x + y }
            }
            return m
        }
        val x = grams(a)
        val y = grams(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        var dot = 0.0
        for ((k, v) in x) dot += v * (y[k] ?: 0)
        return dot / (sqrt(x.values.sumOf { it * it }.toDouble()) * sqrt(y.values.sumOf { it * it }.toDouble()))
    }
}
