package com.kavir.assistant.ai

/**
 * The few database operations the memory needs. On the phone this is SQLite (see AndroidDb);
 * keeping it this small lets the whole memory layer be tested on a computer.
 */
interface Db {
    fun exec(sql: String, vararg args: Any?)

    /** Runs an INSERT and returns the new row id. */
    fun insert(sql: String, vararg args: Any?): Long

    /** Rows as column values: Long, String or null. */
    fun query(sql: String, vararg args: Any?): List<List<Any?>>

    fun <T> tx(block: () -> T): T
}

object Schema {
    const val VERSION = 1

    val create = listOf(
        """CREATE TABLE IF NOT EXISTS messages(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uid TEXT NOT NULL UNIQUE,
            conv INTEGER NOT NULL,
            ts INTEGER NOT NULL,
            role TEXT NOT NULL,
            source TEXT NOT NULL,
            body TEXT NOT NULL,
            reply_to TEXT,
            private INTEGER NOT NULL DEFAULT 1,
            reusable INTEGER NOT NULL DEFAULT 0,
            model TEXT
        )""",
        "CREATE INDEX IF NOT EXISTS messages_conv ON messages(conv, id)",
        "CREATE INDEX IF NOT EXISTS messages_reply ON messages(reply_to)",
        // Search index: keyed hashes of words, so the index does not reveal the text.
        "CREATE TABLE IF NOT EXISTS terms(tag TEXT NOT NULL, msg_id INTEGER NOT NULL, PRIMARY KEY(tag, msg_id)) WITHOUT ROWID",
        "CREATE TABLE IF NOT EXISTS queue(msg_id INTEGER PRIMARY KEY, attempts INTEGER NOT NULL DEFAULT 0, next_at INTEGER NOT NULL, last_error TEXT)",
        "CREATE TABLE IF NOT EXISTS facts(tag TEXT PRIMARY KEY, body TEXT NOT NULL, ts INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)"
    )
}
