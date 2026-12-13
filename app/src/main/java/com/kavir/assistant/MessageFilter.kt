package com.kavir.assistant

/** Decides what part of a chat message may be read aloud. */
object MessageFilter {
    private val link = Regex("(?i)(https?://|www\\.)\\S+|\\b[\\w.-]+\\.(com|net|org|ir|io|me|co|app|link|info|biz)(/\\S*)?")
    private val spaces = Regex("\\s+")

    private fun entries(raw: String): List<String> =
        raw.lines().map { Text.normalize(it) }.filter { it.isNotEmpty() }

    /** The text to read, or null when the message must not be read at all. */
    fun clean(prefs: Prefs, app: String, sender: String, text: String): String? {
        if (prefs.msgBlockApps.lines().any { it.trim() == app }) return null
        val who = Text.normalize(sender)
        if (entries(prefs.msgBlockSenders).any { who.contains(it) }) return null
        val whole = Text.normalize(text)
        if (entries(prefs.msgBlockWords).any { whole.contains(it) }) return null
        var t = text
        if (prefs.msgSkipLinks) t = spaces.replace(link.replace(t, " "), " ").trim()
        return if (t.isBlank()) null else t
    }
}
