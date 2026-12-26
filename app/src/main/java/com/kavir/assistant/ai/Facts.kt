package com.kavir.assistant.ai

import com.kavir.assistant.Text

/** Picks out lasting things the user says about themselves. A new value replaces the old one. */
object Facts {
    class Fact(val key: String, val sentence: String)

    private val rules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("^(?:my name is|i am called|call me) .+") to { _ -> "name" },
        Regex("^my ((?:favou?rite )?\\p{L}+) is .+") to { m -> "my ${m.groupValues[1]}" },
        Regex("^i (?:really )?(?:like|love|prefer|hate|dislike|enjoy) (.+)") to { m -> "like ${m.groupValues[1]}" },
        Regex("^i (?:live|am living) in .+") to { _ -> "home" },
        Regex("^i work (?:as|at|for|in) .+") to { _ -> "work" },
        Regex("^(?:remember|don t forget|keep in mind) (?:that )?(.+)") to { m -> "remember ${m.groupValues[1]}" },
        Regex("^(?:from now on|always|never) .+") to { m -> "rule ${m.value}" },
        Regex("^(?:اسم من|اسمم) .+") to { _ -> "name" },
        Regex("^من (?:در|تو) .+ زندگی می ?کنم$") to { _ -> "home" },
        Regex("^من (.+) دوست (?:دارم|ندارم)$") to { m -> "like ${m.groupValues[1]}" },
        Regex("^(?:یادت باشه|یادت باشد|به خاطر بسپار) (?:که )?(.+)") to { m -> "remember ${m.groupValues[1]}" },
        Regex("^از این به بعد .+") to { m -> "rule ${m.value}" }
    )

    fun extract(raw: String): Fact? {
        if (raw.trim().endsWith("?") || raw.trim().endsWith("؟")) return null
        val t = Text.normalize(raw)
        if (t.length > 200) return null
        for ((re, key) in rules) {
            val m = re.find(t) ?: continue
            return Fact(key(m), raw.trim())
        }
        return null
    }
}
