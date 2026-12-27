package com.kavir.assistant.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.kavir.assistant.HistoryStore
import com.kavir.assistant.MessageStore
import com.kavir.assistant.Notifications
import com.kavir.assistant.Prefs
import com.kavir.assistant.admin.AdminHooks
import com.kavir.assistant.commands.CommandRouter
import com.kavir.assistant.commands.Pending
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The one shared instance behind the voice service and the chat screen. */
class Assistant private constructor(private val app: Context) {
    val settings = AiSettings(app)
    private val vault = settings.openVault()
    private val db = AndroidDb(app)
    val store = ChatStore(db, vault)
    val knowledge = Knowledge.Base(File(app.filesDir, "knowledge.json"))

    val connection = Connection(
        { settings.mode },
        { GeminiClient.cleanUrl(settings.workerUrl) != null && settings.token(vault).isNotBlank() },
        { hasNetwork() }
    )
    private val client = GeminiClient({ settings.workerUrl }, { settings.token(vault) }, { settings.model })
    private val engine = ChatEngine(store, client, connection, { options(false) }, knowledge::find)
    private val voiceEngine = ChatEngine(store, client, connection, { options(true) }, knowledge::find)

    private val voice = CloudVoice(
        GeminiClient({ settings.workerUrl }, { settings.token(vault) }, { "" }, 5_000, 15_000),
        { File(app.filesDir, "voicecache").also { it.mkdirs() } }
    )

    /** Blocking. Null = keep what the phone recognised itself. */
    fun hear(pcm: ByteArray, lang: String): String? =
        if (settings.cloudEars && connection.shouldTry()) voice.hear(pcm, lang) else null

    /** Blocking. Null = use the phone's voice. */
    fun speechFile(text: String): File? =
        if (settings.cloudVoice && connection.shouldTry()) voice.speech(text) else null

    private fun options(spoken: Boolean) =
        Options(Prefs(app).let { if (spoken) it.speakLang() else it.language }, spoken, settings.shareMemory, settings.queueOffline)

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile var syncing = false
        private set

    fun seal(text: String) = vault.seal(text)
    fun open(sealed: String) = vault.open(sealed)

    var token: String
        get() = settings.token(vault)
        set(v) = settings.setToken(vault, v)

    init {
        importOldHistory()
        try {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        connection.reset()
                        changed()
                        sync()
                    }

                    override fun onLost(network: Network) = changed()
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "No network callback", e)
        }
        worker.scheduleWithFixedDelay({ flushNow() }, 5, 30, TimeUnit.SECONDS)
    }

    /**
     * Not NET_CAPABILITY_VALIDATED: Android validates against a Google address, which fails on
     * networks that block Google even though the Worker is reachable.
     */
    private fun hasNetwork(): Boolean = try {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) {
        true // let the request itself find out
    }

    /** Blocking: call from a background thread. */
    fun converse(input: String, pending: Pending?, router: CommandRouter, spoken: Boolean): Answer {
        var fromDevice: Answer? = null
        return try {
            val answer = (if (spoken) voiceEngine else engine).converse(input, pending != null) { text ->
                router.handle(text, pending).also { fromDevice = Answer(it.speech, Source.DEVICE, it.pending) }
            }
            if (answer.source != Source.DEVICE) router.remember(answer.text)
            answer
        } catch (e: Exception) {
            Log.e(TAG, "Memory or chat failed", e)
            // The phone command may already have run; never run it twice.
            fromDevice ?: router.handle(input, pending).let { Answer(it.speech, Source.DEVICE, it.pending) }
        } finally {
            changed()
            sync()
        }
    }

    // ---------- synchronisation ----------

    fun sync() {
        worker.execute { flushNow() }
    }

    private fun flushNow() {
        AdminHooks.tick(app, this) // does nothing in the normal app
        try {
            if (store.waiting() == 0 || !connection.shouldTry()) return
            syncing = true
            changed()
            // voiceEngine and engine share the store; only this thread flushes.
            val delivered = engine.flush()
            if (delivered > 0) Notifications.answersArrived(app, delivered)
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
        } finally {
            if (syncing) {
                syncing = false
                changed()
            }
        }
    }

    /** Checks the Worker, the token, the key and the model. [done] gets null on success. */
    fun test(done: (String?) -> Unit) {
        worker.execute {
            connection.forget()
            val problem = when (val r = client.health(true)) {
                is GatewayResult.Ok -> {
                    connection.success()
                    null
                }
                is GatewayResult.Fail -> {
                    connection.failure(r)
                    r.message
                }
            }
            changed()
            main.post { done(problem) }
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

    fun settingsChanged() {
        connection.forget()
        changed()
        sync()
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
                val user = store.add("user", Source.USER, p[1], private = true, time = time)
                store.add("assistant", Source.DEVICE, p[2], private = true, replyTo = user.uid, time = time)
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
