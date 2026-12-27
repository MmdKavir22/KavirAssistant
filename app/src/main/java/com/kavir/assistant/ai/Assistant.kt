package com.kavir.assistant.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.kavir.assistant.HistoryStore
import com.kavir.assistant.MessageStore
import com.kavir.assistant.Prefs
import com.kavir.assistant.commands.CommandRouter
import com.kavir.assistant.commands.Pending
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/** The one shared instance behind the voice service and the chat screen. */
class Assistant private constructor(private val app: Context) {
    val settings = MemorySettings(app)
    private val db = AndroidDb(app)
    val store = ChatStore(db, settings.openVault())
    val knowledge = Knowledge.Base(File(app.filesDir, "knowledge.json"))

    private val engine = ChatEngine(store, { Prefs(app).speakLang() }, knowledge::find)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    init {
        store.migrate()
        importOldHistory()
    }

    /** Blocking: call from a background thread. */
    fun converse(input: String, pending: Pending?, router: CommandRouter): Answer {
        var fromDevice: Answer? = null
        return try {
            val answer = engine.converse(input, pending != null) { text ->
                router.handle(text, pending).also { fromDevice = Answer(it.speech, Source.DEVICE, it.pending) }
            }
            if (answer.source != Source.DEVICE) router.remember(answer.text)
            answer
        } catch (e: Exception) {
            Log.e(TAG, "Memory failed", e)
            // The phone command may already have run; never run it twice.
            fromDevice ?: router.handle(input, pending).let { Answer(it.speech, Source.DEVICE, it.pending) }
        } finally {
            changed()
        }
    }

    /** [done] gets the number of entries, or a reason when the download failed. */
    fun downloadKnowledge(done: (Int, String?) -> Unit) {
        worker.execute {
            var count = 0
            var problem: String? = null
            try {
                count = knowledge.install(Knowledge.download(settings.knowledgeUrl.ifBlank { DEFAULT_KNOWLEDGE }))
            } catch (e: Exception) {
                problem = e.message ?: e.javaClass.simpleName
            }
            main.post { done(count, problem) }
        }
    }

    // ---------- clearing ----------

    fun clearEverything() {
        store.wipe()
        HistoryStore.clear(app)
        MessageStore.clear(app)
        try { db.compact() } catch (e: Exception) { Log.w(TAG, "Compact failed", e) }
        changed()
    }

    // ---------- listeners (called on the main thread) ----------

    fun add(l: () -> Unit) { listeners.add(l) }
    fun remove(l: () -> Unit) { listeners.remove(l) }
    fun changed() {
        main.post { for (l in listeners) l() }
    }

    /** One time: copy the older command history into the memory. The old file is left as it was. */
    private fun importOldHistory() {
        if (store.meta("imported") != null) return
        db.tx {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            val year = Calendar.getInstance().get(Calendar.YEAR)
            for (line in HistoryStore.all(app)) {
                val p = line.split("\t")
                if (p.size < 3) continue
                var time = try { format.parse("$year-${p[0]}")?.time } catch (_: Exception) { null } ?: System.currentTimeMillis()
                if (time > System.currentTimeMillis()) {
                    time = Calendar.getInstance().apply { timeInMillis = time; add(Calendar.YEAR, -1) }.timeInMillis
                }
                val user = store.add("user", Source.USER, p[1], time = time)
                store.add("assistant", Source.DEVICE, p[2], replyTo = user.uid, time = time)
            }
            store.setMeta("imported", "1")
        }
    }

    companion object {
        private const val TAG = "KavirAssistant"
        private const val DEFAULT_KNOWLEDGE =
            "https://raw.githubusercontent.com/MmdKavir22/KavirAssistant/main/knowledge/kavir-knowledge.json"

        @Volatile private var instance: Assistant? = null

        /** Null if the memory cannot be opened; the offline commands keep working without it. */
        fun get(context: Context): Assistant? = instance ?: synchronized(this) {
            instance ?: try {
                Assistant(context.applicationContext).also { instance = it }
            } catch (e: Exception) {
                Log.e(TAG, "Cannot open the memory", e)
                null
            }
        }
    }
}
