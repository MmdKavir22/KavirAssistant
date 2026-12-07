package com.kavir.assistant

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps the last 40 things the assistant heard and answered, to see what the recogniser really understood. */
object HistoryStore {
    private const val MAX = 40
    private fun file(ctx: Context) = File(ctx.filesDir, "history.txt")

    @Synchronized
    fun add(ctx: Context, heard: String, answer: String) {
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
        val line = "$stamp\t${heard.replace('\t', ' ').replace('\n', ' ')}\t${answer.replace('\t', ' ').replace('\n', ' ')}"
        val all = (all(ctx) + line).takeLast(MAX)
        file(ctx).writeText(all.joinToString("\n") + "\n")
    }

    @Synchronized
    fun all(ctx: Context): List<String> {
        val f = file(ctx)
        return if (f.exists()) f.readLines().filter { it.isNotBlank() } else emptyList()
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
