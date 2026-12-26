package com.kavir.assistant.admin

import android.content.Context
import android.util.Log
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.ai.Knowledge
import com.kavir.assistant.ai.Mode

/** Login state of the admin panel, and the optional automatic publishing. */
object AdminHooks {
    class State(context: Context, private val assistant: Assistant) {
        private val sp = context.applicationContext.getSharedPreferences("kavir_admin", Context.MODE_PRIVATE)

        /** Stored encrypted with the same Keystore-protected key as the memory. Empty = logged out. */
        var token: String
            get() = sp.getString("token", null)?.let { assistant.open(it) } ?: ""
            set(v) {
                if (v.isEmpty()) sp.edit().remove("token").putBoolean("auto", false).apply()
                else sp.edit().putString("token", assistant.seal(v)).apply()
            }

        var auto: Boolean
            get() = sp.getBoolean("auto", false)
            set(v) {
                // Only answers from now on: older conversations are never published by themselves.
                sp.edit().putBoolean("auto", v).putLong("after", assistant.store.lastId()).apply()
            }

        var after: Long
            get() = sp.getLong("after", Long.MAX_VALUE)
            set(v) { sp.edit().putLong("after", v).apply() }

        var last: String
            get() = sp.getString("last", "") ?: ""
            set(v) { sp.edit().putString("last", v).apply() }
    }

    private var restUntil = 0L

    /** Entries safe enough to publish without being looked at. This is a filter, not a guarantee. */
    fun automatic(entries: List<Knowledge.Entry>, facts: List<String>) = entries.filter {
        // Very short questions are usually follow-ups that only make sense inside a private chat.
        it.question.split(Regex("\\s+")).size >= 4 && !Knowledge.looksPersonal(it, facts)
    }

    /** Runs on the assistant's background thread. */
    fun tick(context: Context, assistant: Assistant) {
        try {
            val state = State(context, assistant)
            if (!state.auto || assistant.settings.mode == Mode.OFFLINE || System.currentTimeMillis() < restUntil) return
            val token = state.token
            if (token.isEmpty()) return
            val newest = assistant.store.lastId()
            val fresh = assistant.store.answered(50, after = state.after)
            if (fresh.isEmpty()) return
            val safe = automatic(fresh.asReversed(), assistant.store.facts(200))
            if (safe.isNotEmpty()) {
                GitHubPublisher(token).publish(safe)
                state.last = "Published ${safe.size}"
            }
            state.after = newest
        } catch (e: Exception) {
            Log.w("KavirAdmin", "Automatic publishing failed", e)
            restUntil = System.currentTimeMillis() + 300_000
            try { State(context, assistant).last = e.message ?: e.javaClass.simpleName } catch (_: Exception) {}
        }
    }
}
