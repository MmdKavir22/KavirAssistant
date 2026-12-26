package com.kavir.assistant

import android.content.Context
import java.io.File

/** The last 30 chat messages seen in notifications. Stored only on the phone, never sent anywhere. */
object MessageStore {
    private const val MAX = 30

    data class Msg(val time: Long, val app: String, val sender: String, val text: String, val read: Boolean)

    private fun file(ctx: Context) = File(ctx.filesDir, "messages.txt")

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

    @Synchronized
    fun add(ctx: Context, app: String, sender: String, text: String) {
        val list = all(ctx)
        val now = System.currentTimeMillis()
        // Chat apps re-post the same notification when it updates: ignore repeats within 10 seconds.
        if (list.any { it.sender == clean(sender) && it.text == clean(text) && now - it.time < 10_000 }) return
        val next = (list + Msg(now, app, clean(sender), clean(text), false)).takeLast(MAX)
        write(ctx, next)
    }

    @Synchronized
    fun all(ctx: Context): List<Msg> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { l ->
            val p = l.split("\t")
            if (p.size < 5) null else Msg(p[0].toLongOrNull() ?: 0, p[1], p[2], p[3], p[4] == "1")
        }
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    @Synchronized
    fun markAllRead(ctx: Context) {
        write(ctx, all(ctx).map { it.copy(read = true) })
    }

    private fun write(ctx: Context, list: List<Msg>) {
        file(ctx).writeText(list.joinToString("\n") { "${it.time}\t${it.app}\t${it.sender}\t${it.text}\t${if (it.read) 1 else 0}" } + "\n")
    }
}
