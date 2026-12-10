package com.kavir.assistant.commands

import java.util.Calendar

data class Num(val value: Int, val start: Int, val end: Int)

/** Spoken-number parsing for English and Persian (0..59 plus digits). */
object Numbers {
    private val ones = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19,
        "صفر" to 0, "یک" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "پنج" to 5, "شش" to 6, "شیش" to 6,
        "هفت" to 7, "هشت" to 8, "نه" to 9, "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13,
        "چهارده" to 14, "پانزده" to 15, "شانزده" to 16, "هفده" to 17, "هجده" to 18, "نوزده" to 19
    )
    private val tens = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60,
        "بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50, "شصت" to 60
    )

    private fun digit(s: String): Int? = ones[s]?.takeIf { it in 1..9 }

    fun find(tokens: List<String>): List<Num> {
        val out = ArrayList<Num>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val asInt = t.toIntOrNull()
            if (asInt != null) {
                out.add(Num(asInt, i, i))
                i++
            } else if (t == "oh" && i + 1 < tokens.size && digit(tokens[i + 1]) != null) {
                out.add(Num(digit(tokens[i + 1])!!, i, i + 1))
                i += 2
            } else if (tens.containsKey(t)) {
                var v = tens[t]!!
                var end = i
                var j = i + 1
                if (j < tokens.size && tokens[j] == "و") j++
                if (j < tokens.size && digit(tokens[j]) != null) {
                    v += digit(tokens[j])!!
                    end = j
                }
                out.add(Num(v, i, end))
                i = end + 1
            } else if (ones.containsKey(t)) {
                out.add(Num(ones[t]!!, i, i))
                i++
            } else {
                i++
            }
        }
        return out
    }
}

object TimeParser {
    data class Hm(val hour: Int, val minute: Int)

    /** Parses clock times such as "seven thirty pm", "7:30", "half past six", "six oh five". */
    fun parseClock(text: String): Hm? {
        val s = text.replace(Regex("\\b([ap])\\s?m\\b"), "\$1m")
        val pm = Regex("\\bpm\\b").containsMatchIn(s)
        val am = Regex("\\bam\\b").containsMatchIn(s)
        var h: Int
        var m: Int
        val colon = Regex("(\\d{1,2}):(\\d{2})").find(s)
        if (colon != null) {
            h = colon.groupValues[1].toInt()
            m = colon.groupValues[2].toInt()
        } else {
            val tokens = s.split(" ")
            val nums = Numbers.find(tokens)
            if (nums.isEmpty()) return null
            h = nums[0].value
            m = if (nums.size > 1 && nums[1].start == nums[0].end + 1) nums[1].value else 0
            if (tokens.contains("half") && tokens.contains("past") || tokens.contains("نیم")) {
                m = 30
            } else if (tokens.contains("quarter") && tokens.contains("past") || tokens.contains("ربع")) {
                m = 15
            } else if (tokens.contains("quarter") && tokens.contains("to")) {
                h = if (h == 1) 12 else h - 1
                m = 45
            }
        }
        if (h !in 0..24 || m !in 0..59) return null
        if (h == 24) h = 0
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        if (!pm && !am && h in 1..12) {
            // No am/pm said: pick whichever of the two readings comes next.
            val cal = Calendar.getInstance()
            val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val a = (h % 12) * 60 + m
            val b = a + 720
            fun delta(x: Int) = ((x - now) % 1440 + 1440) % 1440
            val chosen = if (delta(a) <= delta(b)) a else b
            h = chosen / 60
            m = chosen % 60
        }
        return Hm(h, m)
    }

    private val unitSeconds = mapOf(
        "hour" to 3600, "hours" to 3600, "hr" to 3600, "hrs" to 3600, "ساعت" to 3600,
        "minute" to 60, "minutes" to 60, "min" to 60, "mins" to 60, "دقیقه" to 60,
        "second" to 1, "seconds" to 1, "sec" to 1, "secs" to 1, "ثانیه" to 1
    )

    /** Timer wording: "4:30", "4 and a half", "4 نیم", "نیم ساعت", "ربع", or just "5" (minutes). */
    fun parseTimerSeconds(text: String): Int? {
        val tokens = text.split(" ").filter { it.isNotEmpty() }
        for (tk in tokens) {
            val m = Regex("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$").find(tk) ?: continue
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val c = m.groupValues[3]
            val total = if (c.isEmpty()) a * 60 + b else a * 3600 + b * 60 + c.toInt()
            return if (total > 0) total.coerceAtMost(86400) else null
        }
        val nums = Numbers.find(tokens)
        val unit = tokens.firstNotNullOfOrNull { unitSeconds[it] } ?: 60
        val hasUnit = tokens.any { unitSeconds.containsKey(it) }
        if (tokens.contains("ربع")) {
            val q = nums.firstOrNull()?.value
            val total = when {
                // "ربع ساعت" = 15 minutes, "یک ساعت و ربع" = 1 h 15 min, "ربع دقیقه" = 15 seconds
                hasUnit -> (((q ?: 0) + 0.25) * unit).toInt()
                // "4 ربع" = 4 minutes 15 seconds
                q != null && q >= 2 -> q * 60 + 15
                // "یک ربع" or just "ربع" = 15 minutes
                else -> 900
            }
            return total.coerceAtMost(86400)
        }
        if (tokens.contains("نیم") || tokens.contains("half")) {
            val base = nums.firstOrNull()?.value ?: 0
            return ((base + 0.5) * unit).toInt().coerceAtMost(86400)
        }
        parseDurationSeconds(text)?.let { return it }
        if (!hasUnit) nums.firstOrNull()?.let { return (it.value * 60).coerceIn(1, 86400) }
        return null
    }

    /** Parses "five minutes", "one hour thirty minutes", "an hour", "half an hour". */
    fun parseDurationSeconds(text: String): Int? {
        val tokens = text.split(" ")
        var total = 0
        var found = false
        for (n in Numbers.find(tokens)) {
            val unit = tokens.getOrNull(n.end + 1)?.let { unitSeconds[it] } ?: continue
            total += n.value * unit
            found = true
        }
        for (i in 0 until tokens.size - 1) {
            if (tokens[i] == "a" || tokens[i] == "an") {
                val unit = unitSeconds[tokens[i + 1]] ?: continue
                total += unit
                found = true
            }
        }
        if (!found && tokens.contains("half") && tokens.any { it == "hour" }) return 1800
        return if (found && total > 0) total.coerceAtMost(86400) else null
    }
}
