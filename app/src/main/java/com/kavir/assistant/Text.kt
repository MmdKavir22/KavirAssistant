package com.kavir.assistant

/** Tiny localisation helper for spoken responses. */
class Loc(val lang: String) {
    val isFa: Boolean get() = lang == "fa"
    fun t(en: String, fa: String): String = if (isFa) fa else en
}

object Text {
    private val punct = Regex("[^\\p{L}\\p{N}\\s:]")
    private val spaces = Regex("\\s+")

    /** Lower-case, unify Persian/Arabic letters and digits, strip punctuation. */
    fun normalize(s: String): String {
        val t = s.lowercase().replace('\u200c', ' ').replace('ي', 'ی').replace('ك', 'ک')
        val sb = StringBuilder()
        for (c in t) {
            sb.append(
                when (c) {
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    else -> c
                }
            )
        }
        return spaces.replace(punct.replace(sb.toString(), " "), " ").trim()
    }

    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val m = maxOf(a.length, b.length)
        return 1.0 - levenshtein(a, b).toDouble() / m
    }

    fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
