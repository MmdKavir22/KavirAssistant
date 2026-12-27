package com.kavir.assistant.ai

import com.kavir.assistant.Text
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.ln

/**
 * A public file of questions and answers: one person exports it and uploads it to GitHub, others
 * download it and get those answers from their own phone. Its text is only ever shown or read, never obeyed.
 */
object Knowledge {
    class Entry(val question: String, val answer: String)

    const val MAX_BYTES = 2_000_000
    private const val MAX_ENTRIES = 3000

    /** HTTPS only (plain HTTP is accepted for this computer, for testing). Null when unusable. */
    fun cleanUrl(raw: String): String? {
        val u = raw.trim().trimEnd('/')
        val local = u.startsWith("http://127.0.0.1") || u.startsWith("http://localhost")
        if (!u.startsWith("https://") && !local) return null
        return try {
            if (URL(u).host.isNullOrBlank()) null else u
        } catch (_: Exception) {
            null
        }
    }

    /** Throws when the text is not a knowledge file. */
    fun parse(json: String): List<Entry> {
        val root = JSONObject(json)
        require(root.optString("format") == "kavir-knowledge") { "Not a knowledge file" }
        val arr = root.optJSONArray("entries") ?: return emptyList()
        return (0 until minOf(arr.length(), MAX_ENTRIES)).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val q = o.optString("q").trim().take(500)
            val a = o.optString("a").trim().take(4000)
            if (q.isEmpty() || a.isEmpty()) null else Entry(q, a)
        }
    }

    fun write(entries: List<Entry>): String {
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject().put("q", e.question).put("a", e.answer))
        return JSONObject().put("format", "kavir-knowledge").put("version", 1).put("entries", arr).toString(2)
    }

    /** One entry per question; a [newer] answer replaces an older one. */
    fun merge(older: List<Entry>, newer: List<Entry>): List<Entry> {
        val byQuestion = LinkedHashMap<String, Entry>()
        for (e in older + newer) byQuestion[Text.normalize(e.question)] = e
        return byQuestion.values.toList().takeLast(MAX_ENTRIES)
    }

    private val contact = Regex("[\\w.+-]+@[\\w-]+\\.\\w+|(?:\\+|\\b)[0-9۰-۹][0-9۰-۹ \\-]{6,}[0-9۰-۹]")
    private val aboutMe = listOf(" my ", " i ", " me ", " من ", " اسمم ", " برام ", " برایم ")

    /** A warning sign only; the user still has to read every entry before sharing it. */
    fun looksPersonal(e: Entry, facts: List<String>): Boolean {
        val q = " ${Text.normalize(e.question)} "
        if (aboutMe.any { q.contains(it) }) return true
        if (contact.containsMatchIn(e.question) || contact.containsMatchIn(e.answer)) return true
        // Words from things the user said about themselves (their name, town...).
        val private = facts.flatMap { Terms.of(it) }.toSet() - setOf("name", "live", "like", "work", "love", "اسم", "دوست", "دارم", "زندگی")
        return Terms.of(e.question + " " + e.answer).any { it in private }
    }

    /** The downloaded file on this phone. */
    class Base(private val file: File) {
        private var loaded: List<Pair<Entry, Set<String>>>? = null

        private fun items(): List<Pair<Entry, Set<String>>> = loaded ?: (try {
            if (file.exists()) parse(file.readText()).map { it to Terms.of(it.question) } else emptyList()
        } catch (_: Exception) {
            emptyList()
        }).also { loaded = it }

        @Synchronized fun entries(): List<Entry> = items().map { it.first }

        @Synchronized fun remove() {
            file.delete()
            loaded = null
        }

        /** Replaces the file only when [json] is a valid knowledge file. Returns the number of entries. */
        @Synchronized fun install(json: String): Int {
            val n = parse(json).size
            require(n > 0) { "The file has no entries" }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.writeText(json)
                tmp.delete()
            }
            loaded = null
            return n
        }

        @Synchronized fun find(query: String): Entry? {
            val terms = Terms.of(query)
            if (terms.isEmpty()) return null
            val all = items()
            val weight = terms.associateWith { t -> ln(1.0 + all.size.toDouble() / maxOf(all.count { t in it.second }, 1)) }
            val total = weight.values.sum()
            if (total <= 0) return null
            return all.map { (e, q) ->
                val shared = terms.filter { it in q }.sumOf { weight.getValue(it) } / total
                e to 0.6 * shared + 0.4 * Terms.similarity(terms, q)
            }.filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first
        }
    }

    /** Blocking. Returns the file's text; throws with a short reason. */
    fun download(address: String): String {
        val url = cleanUrl(address) ?: throw IllegalArgumentException("The address must start with https://")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "KavirAssistant")
            val status = conn.responseCode
            check(status == 200) { if (status == 404) "No file at this address yet" else "HTTP $status" }
            val bytes = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    bytes.write(buffer, 0, n)
                    check(bytes.size() <= MAX_BYTES) { "The file is too large" }
                }
            }
            return bytes.toString("UTF-8").removePrefix("\uFEFF")
        } finally {
            conn.disconnect()
        }
    }
}
