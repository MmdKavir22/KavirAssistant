package com.kavir.assistant.commands

import com.kavir.assistant.Text

/**
 * Turns the many ways people phrase a request into the one canonical form the router understands
 * ("wake me up at seven" -> "set an alarm for seven"). It also repairs a misheard first word and
 * Persian polite forms ("میشه زنگ بزنی به علی" -> "زنگ بزن به علی").
 */
object IntentNormalizer {
    private val verbs = listOf(
        "navigate", "directions", "remind", "message", "launch", "delete", "record",
        "volume", "bluetooth", "flashlight", "airplane", "screenshot"
    )

    private val faEndings = mapOf(
        "بزنی" to "بزن", "بگیری" to "بگیر", "کنی" to "کن", "بکنی" to "کن", "بدی" to "بده",
        "بفرستی" to "بفرست", "بنویسی" to "بنویس", "بذاری" to "بذار", "بزاری" to "بذار",
        "بخونی" to "بخون", "بخوانی" to "بخوان", "بگی" to "بگو", "بیاری" to "بیار"
    )

    private val enCleanup = Regex(
        "^(?:(?:please|kavir)\\s+)*(?:(?:can|could|would|will) you(?: please)?|i (?:want|need|would like|d like|ll like) (?:you )?to|i wanna|let s|go ahead and|just)\\s+"
    )
    private val faCleanup = Regex("^(?:(?:لطفا|ببخشید|خب|حالا|راستی)\\s+)*(?:(?:میشه|می شه|میتونی|می تونی|میتوانی|می توانی)\\s+)?")

    private val rules: List<Pair<Regex, String>> = listOf(
        // alarms, time, date
        Regex("^wake me up (?:at|for|by|around) (.+)$") to "set an alarm for \$1",
        Regex("^(?:what s|what is|whats|tell me) (?:the )?(?:current )?time(?: now| right now| please)?$") to "what time is it",
        Regex("^(?:do you (?:know|have) )?the time(?: please)?$") to "what time is it",
        Regex("^(?:what s|what is|whats|tell me) (?:the |today s )?(?:date|day)(?: today)?$") to "what is the date",
        Regex("^what day is it(?: today)?$") to "what is the date",
        Regex("^(?:count down|countdown)(?: from)? (.+)$") to "set a timer for \$1",
        // switches
        Regex("^switch (on|off) (.+)$") to "turn \$1 \$2",
        Regex("^(?:switch|turn) (.+) (on|off)$") to "turn \$2 \$1",
        Regex("^(?:enable|activate) (.+)$") to "turn on \$1",
        Regex("^(?:disable|deactivate|shut off) (.+)$") to "turn off \$1",
        // calls, messages, maps
        Regex("^(?:give|make) (?:a |me a )?(?:phone )?call (?:to )?(.+)$") to "call \$1",
        Regex("^(?:get|reach) (.+) on the phone$") to "call \$1",
        Regex("^(?:send|write|shoot) (?:a )?(?:text|sms|message) to (.+)$") to "send message to \$1",
        Regex("^how (?:do i|can i|to) get to (.+)$") to "navigate to \$1",
        Regex("^where is (.+)$") to "navigate to \$1",
        // music and volume
        Regex("^(?:put on|start|turn on|play) (?:some |the |my )?(?:music|songs?|tunes)$") to "play music",
        Regex("^(?:skip|next)(?: this| the)?(?: song| track)?$") to "next song",
        Regex("^(?:go back|previous)(?: song| track)?$") to "previous song",
        Regex("^(?:stop|pause) (?:the )?(?:music|song|track|playing)$") to "pause music",
        Regex("^resume(?: the)?(?: music| song)?$") to "play music",
        Regex("^(?:turn it up|louder|make it louder|raise the volume|increase the volume|volume higher)$") to "volume up",
        Regex("^(?:turn it down|quieter|make it quieter|lower the volume|decrease the volume|volume lower)$") to "volume down",
        // notes, screen
        Regex("^(?:remember|don t forget) (?:that |to )?(.+)$") to "take a note \$1",
        Regex("^(?:snap|take|capture) (?:a )?(?:screen ?shot|picture of (?:the )?screen)$") to "take a screenshot",
        // Persian
        Regex("^بیدارم کن (.+)$") to "آلارم \$1",
        Regex("^(?:یه|یک) (?:آلارم|زنگ ساعت) (?:بذار|بزار|بگذار|بذارید) (?:برای |واسه )?(.+)$") to "آلارم \$1",
        Regex("^(?:یه|یک) تایمر (?:بذار|بزار|بگذار) (?:برای |واسه )?(.+)$") to "تایمر \$1",
        Regex("^ساعت (?:رو|را) بگو$") to "ساعت چنده",
        Regex("^(?:یه |یک )?(?:آهنگ|موزیک|موسیقی) (?:بذار|بزار|بگذار|بزن)$") to "آهنگ پخش کن",
        Regex("^(?:ببر|ببرید) (?:من |منو |مرا )?(?:به|تا) (.+)$") to "مسیریابی به \$1",
        Regex("^(.+) (?:رو |را )?وصل کن$") to "\$1 روشن کن",
        Regex("^(.+) (?:رو |را )?قطع کن$") to "\$1 خاموش کن"
    )

    fun normalize(t: String): String {
        var s = enCleanup.replace(t, "")
        s = faCleanup.replace(s, "")
        s = s.split(" ").joinToString(" ") { faEndings[it] ?: it }
        s = fixFirstWord(s)
        for ((re, rep) in rules) {
            if (re.containsMatchIn(s)) {
                s = re.replace(s, rep)
                break
            }
        }
        return s.trim().ifEmpty { t }
    }

    /** "navigat to cafe" -> "navigate to cafe": fix a close misspelling of a command word. */
    private fun fixFirstWord(s: String): String {
        val parts = s.split(" ")
        val first = parts[0]
        if (first.length < 5 || first in verbs) return s
        val best = verbs.maxByOrNull { Text.similarity(first, it) } ?: return s
        if (Text.similarity(first, best) < 0.78) return s
        return (listOf(best) + parts.drop(1)).joinToString(" ")
    }
}
