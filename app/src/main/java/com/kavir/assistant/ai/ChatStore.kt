package com.kavir.assistant.ai

import java.util.UUID
import kotlin.math.ln

/** SAVED marks answers kept from the former online mode; new answers are never given this source. */
enum class Source { USER, SAVED, MEMORY, LOCAL, DEVICE, SHARED }

data class Msg(
    val id: Long,
    val uid: String,
    val time: Long,
    val role: String,
    val source: Source,
    val text: String,
    val replyTo: String?
)

/** A saved question with the answer it received. */
class Recall(val question: Msg, val answer: Msg, val score: Double)

/**
 * Everything the assistant remembers. Messages are only ever added; they are removed only when the
 * user asks to clear the memory.
 */
class ChatStore(private val db: Db, private val vault: Vault, private val clock: () -> Long = System::currentTimeMillis) {

    private val columns = "m.id, m.uid, m.ts, m.role, m.source, m.body, m.reply_to"

    private fun row(r: List<Any?>) = Msg(
        r[0] as Long, r[1] as String, r[2] as Long, r[3] as String,
        Source.valueOf(r[4] as String), vault.open(r[5] as String), r[6] as String?
    )

    /** One time: brings a database written by an earlier version up to date. */
    fun migrate() = tx {
        db.exec("UPDATE messages SET source = 'SAVED' WHERE source = 'GEMINI'")
        db.exec("DROP TABLE IF EXISTS queue")
    }

    private fun <T> tx(block: () -> T): T = db.tx(block)

    private fun select(tail: String, vararg args: Any?): List<Msg> =
        db.query("SELECT $columns FROM messages m $tail", *args).map { row(it) }

    fun meta(key: String): String? = db.query("SELECT v FROM meta WHERE k = ?", key).firstOrNull()?.get(0) as String?

    fun setMeta(key: String, value: String) = db.exec("INSERT OR REPLACE INTO meta(k, v) VALUES(?, ?)", key, value)

    /** Saves a message and indexes its words. */
    fun add(role: String, source: Source, text: String, replyTo: String? = null, time: Long = clock()): Msg = db.tx {
        val uid = UUID.randomUUID().toString()
        val id = db.insert(
            "INSERT INTO messages(uid, conv, ts, role, source, body, reply_to, reusable) VALUES(?,?,?,?,?,?,?,?)",
            uid, 1L, time, role, source.name, vault.seal(text), replyTo, if (source == Source.SAVED) 1L else 0L
        )
        for (term in Terms.of(text).take(200)) db.exec("INSERT OR IGNORE INTO terms(tag, msg_id) VALUES(?, ?)", vault.tag(term), id)
        Msg(id, uid, time, role, source, text, replyTo)
    }

    fun message(id: Long): Msg? = select("WHERE m.id = ?", id).firstOrNull()

    fun recent(limit: Int): List<Msg> = select("ORDER BY m.id DESC LIMIT $limit").reversed()

    fun count(): Long = db.query("SELECT COUNT(*) FROM messages")[0][0] as Long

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
     * Saved answers related to [query], best first. Words are weighted by rarity, so sharing only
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

    /** The (question, saved answer) pairs a message belongs to, skipping answers removed from the cache. */
    private fun pairsFor(id: Long): List<Pair<Msg, Msg>> {
        val m = message(id) ?: return emptyList()
        return if (m.source == Source.SAVED) {
            if (db.query("SELECT reusable FROM messages WHERE id = ?", id)[0][0] as Long == 0L) return emptyList()
            val q = m.replyTo?.let { select("WHERE m.uid = ?", it).firstOrNull() } ?: return emptyList()
            listOf(q to m)
        } else if (m.role == "user") {
            select("WHERE m.reply_to = ? AND m.source = 'SAVED' AND m.reusable = 1", m.uid).map { m to it }
        } else emptyList()
    }

    /** Saved questions and answers, newest first. Used to choose what to publish. */
    fun answered(limit: Int): List<Knowledge.Entry> =
        select("WHERE m.source = 'SAVED' AND m.reusable = 1 ORDER BY m.id DESC LIMIT $limit").mapNotNull { a ->
            val q = a.replyTo?.let { select("WHERE m.uid = ?", it).firstOrNull() } ?: return@mapNotNull null
            if (q.text.isBlank() || a.text.isBlank()) null else Knowledge.Entry(q.text, a.text)
        }

    // ---------- facts ----------

    fun saveFact(fact: Facts.Fact) =
        db.exec("INSERT OR REPLACE INTO facts(tag, body, ts) VALUES(?, ?, ?)", vault.tag(fact.key), vault.seal(fact.sentence), clock())

    /** Newest first. */
    fun facts(limit: Int = 30): List<String> =
        db.query("SELECT body FROM facts ORDER BY ts DESC LIMIT $limit").map { vault.open(it[0] as String) }

    /** Newest first, with the key each one is stored under, so it can be edited or removed. */
    fun factRows(limit: Int = 100): List<Pair<String, String>> =
        db.query("SELECT tag, body FROM facts ORDER BY ts DESC LIMIT $limit").map { (it[0] as String) to vault.open(it[1] as String) }

    fun updateFact(tag: String, sentence: String) = db.exec("UPDATE facts SET body = ? WHERE tag = ?", vault.seal(sentence), tag)

    fun deleteFact(tag: String) = db.exec("DELETE FROM facts WHERE tag = ?", tag)

    // ---------- clearing ----------

    /** Keeps the history but never offers old answers again. */
    fun clearAnswerCache() = db.exec("UPDATE messages SET reusable = 0")

    fun clearFacts() = db.exec("DELETE FROM facts")

    fun wipe() = db.tx {
        for (t in listOf("messages", "terms", "facts")) db.exec("DELETE FROM $t")
    }
}
