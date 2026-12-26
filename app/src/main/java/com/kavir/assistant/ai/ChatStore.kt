package com.kavir.assistant.ai

import java.util.UUID
import kotlin.math.ln

enum class Source { USER, GEMINI, MEMORY, LOCAL, DEVICE, SHARED }

data class Msg(
    val id: Long,
    val uid: String,
    val conv: Long,
    val time: Long,
    val role: String,
    val source: Source,
    val text: String,
    val replyTo: String?,
    val private: Boolean,
    val queued: Boolean
)

/** A saved question with the Gemini answer it received. */
class Recall(val question: Msg, val answer: Msg, val score: Double)

/**
 * Everything the assistant remembers. Messages are only ever added; they are removed only when the
 * user asks to clear the memory.
 */
class ChatStore(private val db: Db, private val vault: Vault, private val clock: () -> Long = System::currentTimeMillis) {

    private val columns =
        "m.id, m.uid, m.conv, m.ts, m.role, m.source, m.body, m.reply_to, m.private, EXISTS(SELECT 1 FROM queue q WHERE q.msg_id = m.id)"

    private fun row(r: List<Any?>) = Msg(
        r[0] as Long, r[1] as String, r[2] as Long, r[3] as Long, r[4] as String,
        Source.valueOf(r[5] as String), vault.open(r[6] as String), r[7] as String?,
        r[8] as Long != 0L, r[9] as Long != 0L
    )

    private fun select(tail: String, vararg args: Any?): List<Msg> =
        db.query("SELECT $columns FROM messages m $tail", *args).map { row(it) }

    fun meta(key: String): String? = db.query("SELECT v FROM meta WHERE k = ?", key).firstOrNull()?.get(0) as String?

    fun setMeta(key: String, value: String) = db.exec("INSERT OR REPLACE INTO meta(k, v) VALUES(?, ?)", key, value)

    var conversation: Long
        get() = meta("conv")?.toLongOrNull() ?: 1L
        set(v) = setMeta("conv", v.toString())

    fun newConversation() {
        val last = db.query("SELECT COALESCE(MAX(conv), 0) FROM messages")[0][0] as Long
        conversation = maxOf(last, conversation) + 1
    }

    /** Saves a message and indexes its words. */
    fun add(
        role: String, source: Source, text: String, private: Boolean, replyTo: String? = null,
        model: String? = null, conv: Long = conversation, time: Long = clock()
    ): Msg = db.tx {
        val uid = UUID.randomUUID().toString()
        val id = db.insert(
            "INSERT INTO messages(uid, conv, ts, role, source, body, reply_to, private, reusable, model) VALUES(?,?,?,?,?,?,?,?,?,?)",
            uid, conv, time, role, source.name, vault.seal(text), replyTo,
            if (private) 1L else 0L, if (source == Source.GEMINI) 1L else 0L, model
        )
        for (term in Terms.of(text).take(200)) db.exec("INSERT OR IGNORE INTO terms(tag, msg_id) VALUES(?, ?)", vault.tag(term), id)
        Msg(id, uid, conv, time, role, source, text, replyTo, private, false)
    }

    /** A message starts private; it is opened up only when it is really a question for Gemini. */
    fun setShareable(id: Long) = db.exec("UPDATE messages SET private = 0 WHERE id = ?", id)

    fun message(id: Long): Msg? = select("WHERE m.id = ?", id).firstOrNull()

    fun recent(limit: Int, conv: Long? = null): List<Msg> =
        (if (conv == null) select("ORDER BY m.id DESC LIMIT $limit")
        else select("WHERE m.conv = ? ORDER BY m.id DESC LIMIT $limit", conv)).reversed()

    /** Messages of one conversation that may be sent to Gemini, up to and including [upTo]. */
    fun shareable(conv: Long, upTo: Long, limit: Int): List<Msg> =
        select("WHERE m.conv = ? AND m.id <= ? AND m.private = 0 AND m.source IN ('USER','GEMINI') ORDER BY m.id DESC LIMIT $limit", conv, upTo).reversed()

    fun count(): Long = db.query("SELECT COUNT(*) FROM messages")[0][0] as Long

    fun lastId(): Long = db.query("SELECT COALESCE(MAX(id), 0) FROM messages")[0][0] as Long

    fun hasGeminiReply(uid: String): Boolean =
        db.query("SELECT 1 FROM messages WHERE reply_to = ? AND source = 'GEMINI' LIMIT 1", uid).isNotEmpty()

    // ---------- search ----------

    /** Newest first. All words of the query must occur; a query without keywords is matched as plain text. */
    fun search(query: String, limit: Int = 100): List<Msg> {
        val terms = Terms.of(query)
        if (terms.isEmpty()) {
            return recent(2000).asReversed().filter { it.text.contains(query.trim(), ignoreCase = true) }.take(limit)
        }
        val tags = terms.map { vault.tag(it) }
        val marks = tags.joinToString(",") { "?" }
        return select(
            "WHERE m.id IN (SELECT msg_id FROM terms WHERE tag IN ($marks) GROUP BY msg_id HAVING COUNT(*) = ${tags.size}) ORDER BY m.id DESC LIMIT $limit",
            *tags.toTypedArray()
        )
    }

    /**
     * Saved Gemini answers related to [query], best first. Words are weighted by rarity, so sharing only
     * common words with an old question is not enough.
     */
    fun recall(query: String, limit: Int = 3, exclude: Set<Long> = emptySet(), minScore: Double = 0.55): List<Recall> {
        val terms = Terms.of(query)
        if (terms.isEmpty()) return emptyList()
        val total = count().toDouble()
        val weight = HashMap<String, Double>()
        val candidates = LinkedHashSet<Long>()
        for (term in terms) {
            val tag = vault.tag(term)
            val df = db.query("SELECT COUNT(*) FROM terms WHERE tag = ?", tag)[0][0] as Long
            weight[term] = ln(1.0 + total / maxOf(df, 1L))
            db.query("SELECT msg_id FROM terms WHERE tag = ? ORDER BY msg_id DESC LIMIT 200", tag).forEach { candidates.add(it[0] as Long) }
        }
        val all = weight.values.sum()
        val found = HashMap<Long, Recall>()
        for (id in candidates) {
            for (pair in pairsFor(id)) {
                val (question, answer) = pair
                if (answer.id in exclude || question.id in exclude) continue
                val q = Terms.of(question.text)
                val both = q + Terms.of(answer.text)
                val inQuestion = terms.filter { it in q }.sumOf { weight.getValue(it) } / all
                val inEither = terms.filter { it in both }.sumOf { weight.getValue(it) } / all
                // A single shared word is only trusted when the two questions also look alike.
                val alike = Terms.similarity(terms, q)
                val score = maxOf(0.6 * inQuestion + 0.4 * alike, 0.6 * inEither + 0.4 * alike - 0.05)
                if (score >= minScore) found[answer.id] = Recall(question, answer, score)
            }
        }
        return found.values.sortedWith(compareByDescending<Recall> { it.score }.thenByDescending { it.answer.id }).take(limit)
    }

    /** The (question, Gemini answer) pairs a message belongs to, skipping answers removed from the cache. */
    private fun pairsFor(id: Long): List<Pair<Msg, Msg>> {
        val m = message(id) ?: return emptyList()
        return if (m.source == Source.GEMINI) {
            if (db.query("SELECT reusable FROM messages WHERE id = ?", id)[0][0] as Long == 0L) return emptyList()
            val q = m.replyTo?.let { select("WHERE m.uid = ?", it).firstOrNull() } ?: return emptyList()
            listOf(q to m)
        } else if (m.role == "user") {
            select("WHERE m.reply_to = ? AND m.source = 'GEMINI' AND m.reusable = 1", m.uid).map { m to it }
        } else emptyList()
    }

    /** Recent questions with their Gemini answers, newest first. Used to choose what to publish. */
    fun answered(limit: Int, after: Long = 0): List<Knowledge.Entry> =
        select("WHERE m.source = 'GEMINI' AND m.reusable = 1 AND m.id > ? ORDER BY m.id DESC LIMIT $limit", after).mapNotNull { a ->
            val q = a.replyTo?.let { select("WHERE m.uid = ?", it).firstOrNull() } ?: return@mapNotNull null
            if (q.text.isBlank() || a.text.isBlank()) null else Knowledge.Entry(q.text, a.text)
        }

    // ---------- queue of questions waiting for Gemini ----------

    fun enqueue(id: Long, notBefore: Long) =
        db.exec("INSERT OR IGNORE INTO queue(msg_id, attempts, next_at) VALUES(?, 0, ?)", id, notBefore)

    fun dequeue(id: Long) = db.exec("DELETE FROM queue WHERE msg_id = ?", id)

    fun postpone(id: Long, notBefore: Long, error: String) =
        db.exec("UPDATE queue SET attempts = attempts + 1, next_at = ?, last_error = ? WHERE msg_id = ?", notBefore, error, id)

    fun waiting(): Int = (db.query("SELECT COUNT(*) FROM queue")[0][0] as Long).toInt()

    /** Waiting message ids that are due, oldest first, with the number of tries so far. */
    fun due(now: Long, limit: Int): List<Pair<Long, Int>> =
        db.query("SELECT msg_id, attempts FROM queue WHERE next_at <= ? ORDER BY msg_id LIMIT $limit", now)
            .map { (it[0] as Long) to (it[1] as Long).toInt() }

    fun clearQueue() = db.exec("DELETE FROM queue")

    // ---------- facts ----------

    fun saveFact(fact: Facts.Fact) =
        db.exec("INSERT OR REPLACE INTO facts(tag, body, ts) VALUES(?, ?, ?)", vault.tag(fact.key), vault.seal(fact.sentence), clock())

    /** Newest first. */
    fun facts(limit: Int = 30): List<String> =
        db.query("SELECT body FROM facts ORDER BY ts DESC LIMIT $limit").map { vault.open(it[0] as String) }

    // ---------- clearing ----------

    /** Keeps the history but never offers old answers again. */
    fun clearAnswerCache() = db.exec("UPDATE messages SET reusable = 0")

    fun clearFacts() = db.exec("DELETE FROM facts")

    fun wipe() = db.tx {
        for (t in listOf("messages", "terms", "queue", "facts")) db.exec("DELETE FROM $t")
    }
}
