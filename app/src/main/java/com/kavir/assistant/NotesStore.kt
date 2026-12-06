package com.kavir.assistant

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Voice notes are stored as plain text lines: "yyyy-MM-dd HH:mm<TAB>text". */
object NotesStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "notes.txt")

    fun add(ctx: Context, text: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        file(ctx).appendText("$stamp\t${text.replace('\n', ' ')}\n")
    }

    fun all(ctx: Context): List<String> {
        val f = file(ctx)
        return if (f.exists()) f.readLines().filter { it.isNotBlank() } else emptyList()
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
