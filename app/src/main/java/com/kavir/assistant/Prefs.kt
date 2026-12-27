package com.kavir.assistant

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("kavir", Context.MODE_PRIVATE)

    var language: String
        get() = sp.getString("language", "en") ?: "en"
        set(v) { sp.edit().putString("language", v).apply() }

    var wakeEnabled: Boolean
        get() = sp.getBoolean("wakeEnabled", true)
        set(v) { sp.edit().putBoolean("wakeEnabled", v).apply() }

    /** Require "Hey/Hello" before the name; far fewer false wake-ups. */
    var wakeNeedsGreeting: Boolean
        get() = sp.getBoolean("wakeNeedsGreeting", true)
        set(v) { sp.edit().putBoolean("wakeNeedsGreeting", v).apply() }

    /** Minimum recogniser confidence for the wake phrase, percent (30..95). */
    var wakeStrictness: Int
        get() = sp.getInt("wakeStrictness", 70)
        set(v) { sp.edit().putInt("wakeStrictness", v).apply() }

    /** Say "Yes?" out loud after the wake word (otherwise only a beep). */
    var wakeReply: Boolean
        get() = sp.getBoolean("wakeReply", true)
        set(v) { sp.edit().putBoolean("wakeReply", v).apply() }

    var serviceEnabled: Boolean
        get() = sp.getBoolean("serviceEnabled", false)
        set(v) { sp.edit().putBoolean("serviceEnabled", v).apply() }

    /** Seconds to wait for the user to start speaking after the wake word. */
    var listenTimeoutSec: Int
        get() = sp.getInt("listenTimeoutSec", 8)
        set(v) { sp.edit().putInt("listenTimeoutSec", v).apply() }

    /** Percent, 50..200. */
    var ttsRate: Int
        get() = sp.getInt("ttsRate", 100)
        set(v) { sp.edit().putInt("ttsRate", v).apply() }

    /** Percent, 0..100. */
    var ttsVolume: Int
        get() = sp.getInt("ttsVolume", 100)
        set(v) { sp.edit().putInt("ttsVolume", v).apply() }

    var voiceName: String
        get() = sp.getString("voiceName", "") ?: ""
        set(v) { sp.edit().putString("voiceName", v).apply() }

    /** One alias per line: "phrase = command". */
    var aliases: String
        get() = sp.getString("aliases", "") ?: ""
        set(v) { sp.edit().putString("aliases", v).apply() }

    fun wakeWordsFor(lang: String): String =
        sp.getString("wakeWords_$lang", defaultWakeWords(lang)) ?: defaultWakeWords(lang)

    fun setWakeWordsFor(lang: String, v: String) {
        sp.edit().putString("wakeWords_$lang", v).apply()
    }

    fun sleepPhrasesFor(lang: String): String =
        sp.getString("sleep_$lang", if (lang == "fa") "برو بخواب, بخواب" else "go to sleep, sleep now, sleep") ?: ""

    fun setSleepPhrasesFor(lang: String, v: String) { sp.edit().putString("sleep_$lang", v).apply() }

    /** Saying this at the end of a command finishes listening immediately. */
    fun endPhraseFor(lang: String): String =
        sp.getString("endPhrase_$lang", if (lang == "fa") "تمام" else "over") ?: ""

    fun setEndPhraseFor(lang: String, v: String) { sp.edit().putString("endPhrase_$lang", v).apply() }

    /** Contact shortcuts: spoken word -> chosen contact. Stored as lines "spoken<TAB>name<TAB>number". */
    fun shortcuts(): List<Triple<String, String, String>> =
        (sp.getString("shortcuts", "") ?: "").lines().mapNotNull { l ->
            val p = l.split("\t")
            if (p.size == 3) Triple(p[0], p[1], p[2]) else null
        }

    fun saveShortcuts(list: List<Triple<String, String, String>>) {
        sp.edit().putString("shortcuts", list.joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" }).apply()
    }

    /** App shortcuts: spoken word -> installed app. Lines "spoken<TAB>label<TAB>package". */
    fun appShortcuts(): List<Triple<String, String, String>> =
        (sp.getString("appShortcuts", "") ?: "").lines().mapNotNull { l ->
            val p = l.split("\t")
            if (p.size == 3) Triple(p[0], p[1], p[2]) else null
        }

    fun saveAppShortcuts(list: List<Triple<String, String, String>>) {
        sp.edit().putString("appShortcuts", list.joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" }).apply()
    }

    /** Phrases heard during wake-word training; each one is a complete wake utterance. Per language. */
    fun learnedWakeFor(lang: String): List<String> =
        (sp.getString("wakeLearned_$lang", "") ?: "").split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    fun setLearnedWakeFor(lang: String, list: List<String>) {
        sp.edit().putString("wakeLearned_$lang", list.joinToString("\n")).apply()
    }

    /** Update check bookkeeping (see Updater). */
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0)
        set(v) { sp.edit().putLong("lastUpdateCheck", v).apply() }

    var updateCode: Long
        get() = sp.getLong("updateCode", 0)
        set(v) { sp.edit().putLong("updateCode", v).apply() }

    var announcedUpdateCode: Long
        get() = sp.getLong("announcedUpdateCode", 0)
        set(v) { sp.edit().putLong("announcedUpdateCode", v).apply() }

    var seenNotesCode: Long
        get() = sp.getLong("seenNotesCode", 0)
        set(v) { sp.edit().putLong("seenNotesCode", v).apply() }

    var updateName: String
        get() = sp.getString("updateName", "") ?: ""
        set(v) { sp.edit().putString("updateName", v).apply() }

    var notifiedUpdateCode: Long
        get() = sp.getLong("notifiedUpdateCode", 0)
        set(v) { sp.edit().putLong("notifiedUpdateCode", v).apply() }

    /** Use the larger, more accurate English speech model when it is installed. */
    var betterModel: Boolean
        get() = sp.getBoolean("betterModel", true)
        set(v) { sp.edit().putBoolean("betterModel", v).apply() }

    /** App chosen for a job: "maps", "messages", "music" or "camera". Empty = let the phone decide. */
    fun roleApp(role: String): String = sp.getString("roleApp_$role", "") ?: ""

    fun setRoleApp(role: String, pkg: String) {
        sp.edit().putString("roleApp_$role", pkg).apply()
    }

    /** Ask for a spoken yes before sending a message. */
    var smsConfirm: Boolean
        get() = sp.getBoolean("smsConfirm", true)
        set(v) { sp.edit().putBoolean("smsConfirm", v).apply() }

    /** Speech engine (package name) chosen for a language; empty = automatic. */
    fun ttsEngineFor(lang: String): String = sp.getString("ttsEngine_$lang", "") ?: ""

    fun setTtsEngineFor(lang: String, pkg: String) {
        sp.edit().putString("ttsEngine_$lang", pkg).apply()
    }

    /** Read new chat messages aloud as they arrive. */
    /** Say who sent each new message. */
    var announceMessages: Boolean
        get() = sp.getBoolean("announceMessages", true)
        set(v) { sp.edit().putBoolean("announceMessages", v).apply() }

    var announceSnoozeUntil: Long
        get() = sp.getLong("announceSnoozeUntil", 0)
        set(v) { sp.edit().putLong("announceSnoozeUntil", v).apply() }

    /** People whose message text may be read, see MessagePolicy. */
    var approvedReaders: String
        get() = sp.getString("approvedReaders", "") ?: ""
        set(v) { sp.edit().putString("approvedReaders", v).apply() }

    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) { sp.edit().putBoolean("setupDone", v).apply() }

    /** How long a follow-up is waited for before going back to the wake word. */
    var conversationTimeoutSec: Int
        get() = sp.getInt("conversationTimeoutSec", 6)
        set(v) { sp.edit().putInt("conversationTimeoutSec", v).apply() }

    /** Keep listening for a moment after an answer, without the wake word. */
    var followUp: Boolean
        get() = sp.getBoolean("followUp", true)
        set(v) { sp.edit().putBoolean("followUp", v).apply() }

    /** Read the text of messages from approved people. */
    var readAloud: Boolean
        get() = sp.getBoolean("readApproved", true)
        set(v) { sp.edit().putBoolean("readApproved", v).apply() }

    /** Your own phrases for quick settings buttons. Lines: key<TAB>on phrases<TAB>off phrases. */
    fun switchRule(key: String): Pair<String, String> {
        for (l in (sp.getString("switchRules", "") ?: "").lines()) {
            val p = l.split("\t")
            if (p.size == 3 && p[0] == key) return p[1] to p[2]
        }
        return "" to ""
    }

    fun setSwitchRule(key: String, on: String, off: String) {
        val clean = { s: String -> s.replace('\t', ' ').replace('\n', ' ').trim() }
        val rest = (sp.getString("switchRules", "") ?: "").lines().filter { it.isNotBlank() && !it.startsWith("$key\t") }
        sp.edit().putString("switchRules", (rest + "$key\t${clean(on)}\t${clean(off)}").joinToString("\n")).apply()
    }

    /** Buttons you added yourself, by the name the swipe-down panel shows. */
    fun customSwitches(): List<String> =
        (sp.getString("customSwitches", "") ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun setCustomSwitches(list: List<String>) {
        sp.edit().putString("customSwitches", list.joinToString("\n")).apply()
    }

    /**
     * Set by the service: true when the phone has no voice for the chosen language (typically Persian),
     * so answers are spoken in English instead of staying silent.
     */
    var replyEnglish: Boolean
        get() = sp.getBoolean("replyEnglish", false)
        set(v) { sp.edit().putBoolean("replyEnglish", v).apply() }

    /** Talk Persian, hear (and read) answers in English. */
    var englishReplies: Boolean
        get() = sp.getBoolean("englishReplies", false)
        set(v) { sp.edit().putBoolean("englishReplies", v).apply() }

    /** The language answers are written and spoken in. */
    fun speakLang(): String = if (replyEnglish) "en" else language

    /** Phrasing the assistant learned from your confirmations. Lines: heard<TAB>command (newest last). */
    fun learnedCommand(heard: String): String? {
        for (l in (sp.getString("learned", "") ?: "").lines()) {
            val p = l.split("\t")
            if (p.size == 2 && p[0] == heard) return p[1]
        }
        return null
    }

    fun saveLearned(heard: String, command: String) {
        val rest = (sp.getString("learned", "") ?: "").lines().filter { it.isNotBlank() && !it.startsWith("$heard\t") }
        sp.edit().putString("learned", (rest + "$heard\t$command").takeLast(200).joinToString("\n")).apply()
    }

    fun clearLearned() {
        sp.edit().remove("learned").apply()
    }

    /** Which downloaded speech model to use for a language (a ModelManager id); empty = automatic. */
    fun activeModel(lang: String): String = sp.getString("activeModel_$lang", "") ?: ""

    fun setActiveModel(lang: String, id: String) {
        sp.edit().putString("activeModel_$lang", id).apply()
    }

    /** Listen through a connected Bluetooth headset's microphone. */
    var useBluetooth: Boolean
        get() = sp.getBoolean("useBluetooth", true)
        set(v) { sp.edit().putBoolean("useBluetooth", v).apply() }

    /** Chat reading filters (see MessageFilter). */
    var msgSkipLinks: Boolean
        get() = sp.getBoolean("msgSkipLinks", true)
        set(v) { sp.edit().putBoolean("msgSkipLinks", v).apply() }

    var msgBlockSenders: String
        get() = sp.getString("msgBlockSenders", "") ?: ""
        set(v) { sp.edit().putString("msgBlockSenders", v).apply() }

    var msgBlockWords: String
        get() = sp.getString("msgBlockWords", "") ?: ""
        set(v) { sp.edit().putString("msgBlockWords", v).apply() }

    var msgBlockApps: String
        get() = sp.getString("msgBlockApps", "") ?: ""
        set(v) { sp.edit().putString("msgBlockApps", v).apply() }

    /** The Persian voice: an AvaVoice name (PARISA or MANA). */
    var avaVoice: String
        get() = sp.getString("avaVoice", "PARISA") ?: "PARISA"
        set(v) { sp.edit().putString("avaVoice", v).apply() }

    /** Removes what the removed online voice stored. */
    fun dropOldVoiceSettings() {
        if (sp.contains("onlineVoice") || sp.contains("onlineVoiceChats")) {
            sp.edit().remove("onlineVoice").remove("onlineVoiceChats").apply()
        }
    }

    companion object {
        // "kavir" is not an English dictionary word, so the English model is given
        // phonetically similar in-vocabulary spellings it can actually output.
        fun defaultWakeWords(lang: String) =
            if (lang == "fa") "کویر, گویر" else "kavir, kaveer, caviar, carver, cavier"
    }
}
