package com.kavir.assistant.voice

/** Cuts an answer into pieces small enough to be generated quickly and safely, one after another. */
object SpeechText {
    private const val MAX = 140

    private val url = Regex("(?:https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
    private val thousands = Regex("(?<=[0-9۰-۹])[,٬](?=[0-9۰-۹]{3}(?![0-9۰-۹]))")

    fun pieces(text: String): List<String> {
        // Web addresses cannot be read aloud sensibly; "1,250" must stay one number.
        val clean = text.replace(url, " لینک ").replace(thousands, "")
        val out = ArrayList<String>()
        for (line in clean.split('\n')) {
            for (sentence in PersianTextNormalizer.splitSentences(line)) out.addAll(wrap(sentence))
        }
        return out.filter { p -> p.any { it.isLetterOrDigit() } }
    }

    /** Breaks at a comma if there is one, otherwise between words. */
    private fun wrap(sentence: String): List<String> {
        val out = ArrayList<String>()
        var rest = sentence.trim()
        while (rest.length > MAX) {
            var cut = rest.lastIndexOfAny(charArrayOf('،', ',', '؛', ';', ':'), MAX - 1) + 1
            if (cut < MAX / 3) cut = rest.lastIndexOf(' ', MAX)
            if (cut < MAX / 3) cut = MAX
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
