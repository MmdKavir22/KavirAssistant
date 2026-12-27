package com.kavir.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AutomaticGainControl
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kavir.assistant.ai.Assistant
import com.kavir.assistant.voice.AvaSpeaker
import com.kavir.assistant.commands.CommandRouter
import com.kavir.assistant.commands.Pending
import com.kavir.assistant.commands.Response
import com.kavir.assistant.ui.MainActivity
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Microphone foreground service. One worker thread owns the single AudioRecord session:
 * SLEEPING (wake word) -> LISTENING (command) -> PROCESSING -> SPEAKING -> SLEEPING.
 */
class KavirService : Service() {

    companion object {
        const val ACTION_START = "com.kavir.assistant.START"
        const val ACTION_STOP = "com.kavir.assistant.STOP"
        const val ACTION_ACTIVATE = "com.kavir.assistant.ACTIVATE"
        private const val NOTIF_ID = 1
        private const val TAG = "KavirService"
        private const val SAMPLE_RATE = 16000
        private const val VOICE_RMS = 250.0

        fun start(ctx: Context, action: String) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, KavirService::class.java).setAction(action))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, KavirService::class.java))
        }
    }

    private lateinit var prefs: Prefs
    private var wakeLock: PowerManager.WakeLock? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var activateNow = false
    @Volatile private var oneShot = false
    private var lastNotifState: AssistantState? = null
    private var agc: AutomaticGainControl? = null
    private var bt: BluetoothRoute? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        bt = BluetoothRoute(this)
        prefs.dropOldVoiceSettings()
        getSystemService(NotificationManager::class.java).cancel(7) // "not listening" reminder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.serviceEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ACTIVATE -> {
                if (worker == null && !prefs.serviceEnabled) oneShot = true
                activateNow = true
            }
            ACTION_START -> prefs.serviceEnabled = true
            else -> {}
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ServiceBus.post(AssistantState.ERROR, getString(R.string.perm_needed))
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker == null) {
            acquireWakeLock()
            running = true
            worker = Thread({ runLoop() }, "kavir-audio").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        bt?.stop()
        AvaSpeaker.release() // free the voice models; they load again when needed
        if (ServiceBus.state != AssistantState.ERROR) ServiceBus.post(AssistantState.STOPPED)
        // Stopped by the system (or a crash) while it should be listening: tell the user how to resume.
        if (prefs.serviceEnabled) Notifications.bootResume(this)
        super.onDestroy()
    }

    // ---------- foreground / notification ----------

    private fun enterForeground(): Boolean {
        return try {
            val n = buildNotification(getString(R.string.status_sleeping))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground refused", e)
            ServiceBus.post(AssistantState.ERROR, e.message ?: "startForeground refused")
            false
        }
    }

    private fun buildNotification(text: String): Notification {
        Notifications.ensureChannels(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KavirService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val listen = PendingIntent.getService(
            this, 2, Intent(this, KavirService::class.java).setAction(ACTION_ACTIVATE), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, Notifications.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.notif_listen), listen)
            .addAction(0, getString(R.string.notif_stop), stop)
            .build()
    }

    private fun post(state: AssistantState, detail: String = "") {
        ServiceBus.post(state, detail)
        if (state != lastNotifState) {
            lastNotifState = state
            val label = when (state) {
                AssistantState.SLEEPING -> R.string.status_sleeping
                AssistantState.LISTENING -> R.string.status_listening
                AssistantState.PROCESSING -> R.string.status_processing
                AssistantState.SPEAKING -> R.string.status_speaking
                AssistantState.ERROR -> R.string.status_error
                AssistantState.STOPPED -> R.string.status_stopped
            }
            try {
                getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(getString(label)))
            } catch (_: Exception) {}
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kavir:listening").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L)
        }
    }

    // ---------- worker ----------

    private fun runLoop() {
        val lang = prefs.language
        val loc = Loc(lang)
        var model: Model? = null
        var wakeRec: Recognizer? = null
        var cmdRec: Recognizer? = null
        var router: CommandRouter? = null
        var speech: SpeechOutput? = null
        try {
            model = ModelManager.load(this, lang)
            if (model == null) {
                post(AssistantState.ERROR, getString(R.string.err_model))
                return
            }
            val variants = WakeWord.variants(prefs.wakeWordsFor(lang))
            wakeRec = Recognizer(model, SAMPLE_RATE.toFloat(), WakeWord.grammarJson(variants, lang, prefs.learnedWakeFor(lang)))
            wakeRec.setWords(true)
            cmdRec = Recognizer(model, SAMPLE_RATE.toFloat())
            router = CommandRouter(this, prefs)
            prefs.replyEnglish = lang == "fa" && prefs.englishReplies
            val voice = SpeechOutput(this, prefs)
            voice.awaitReady()
            speech = voice
            voice.prepare(Loc(prefs.speakLang()).t("Yes?", "بله؟"))
            mainLoop(wakeRec, cmdRec, router, voice, variants, Loc(prefs.speakLang()))
        } catch (e: InterruptedException) {
            // service is stopping
        } catch (e: Throwable) {
            Log.e(TAG, "Worker crashed", e)
            post(AssistantState.ERROR, e.message ?: e.javaClass.simpleName)
        } finally {
            try { wakeRec?.close() } catch (_: Throwable) {}
            try { cmdRec?.close() } catch (_: Throwable) {}
            try { model?.close() } catch (_: Throwable) {}
            speech?.shutdown()
            bt?.stop()
            worker = null
            running = false
            stopSelf()
        }
    }

    private fun mainLoop(
        wakeRec: Recognizer, cmdRec: Recognizer, router: CommandRouter,
        speech: SpeechOutput, variants: List<String>, loc: Loc
    ) {
        val buf = ByteArray(4096)
        var pending: Pending? = null
        var failures = 0
        var lockRenewed = SystemClock.elapsedRealtime()
        var nextUpdateCheck = SystemClock.elapsedRealtime() + 60_000L
        var lastAnswer = ""
        var followUps = 0 // listening again without the wake word; limited so noise cannot loop
        var followUp = false

        while (running) {
            try {
                if (SystemClock.elapsedRealtime() >= nextUpdateCheck) {
                    nextUpdateCheck = SystemClock.elapsedRealtime() + 6 * 3600_000L
                    Thread { quietUpdateCheck() }.start()
                }
                if (SystemClock.elapsedRealtime() - lockRenewed > 50 * 60 * 1000L) {
                    wakeLock?.acquire(60 * 60 * 1000L)
                    lockRenewed = SystemClock.elapsedRealtime()
                }
                // Wake word disabled: keep the microphone CLOSED until the user taps "Listen now".
                if (pending == null && !followUp && !activateNow && !prefs.wakeEnabled) {
                    post(AssistantState.SLEEPING, getString(R.string.detail_tap_listen))
                    while (running && !activateNow) Thread.sleep(250)
                    continue
                }
                val rec = openRecord() ?: throw IllegalStateException(getString(R.string.err_mic))
                try {
                    rec.startRecording()
                    if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        throw IllegalStateException(getString(R.string.err_mic))
                    }
                    failures = 0
                    var woke = pending != null || followUp
                    if (!woke && activateNow) {
                        activateNow = false
                        woke = true
                    }
                    if (!woke) {
                        post(
                            AssistantState.SLEEPING,
                            when {
                                !speech.isOk -> getString(if (prefs.speakLang() == "fa") R.string.voice_ava_failed else R.string.voice_no_engine)
                                lastAnswer.isNotEmpty() -> lastAnswer
                                else -> ""
                            }
                        )
                        woke = listenForWake(rec, wakeRec, buf, variants)
                    }
                    if (!running) break
                    if (!woke) continue

                    post(AssistantState.LISTENING)
                    if (pending == null && !followUp) {
                        followUps = 0
                        rec.stop()
                        if (prefs.wakeReply) {
                            post(AssistantState.SPEAKING, loc.t("Yes?", "بله؟"))
                            speech.cueAndWait(loc.t("Yes?", "بله؟"))
                            post(AssistantState.LISTENING)
                        } else {
                            chime()
                        }
                        rec.startRecording()
                    }
                    val endPhrases = WakeWord.variants(prefs.endPhraseFor(prefs.language))
                    val isFollowUp = followUp && pending == null
                    val wait = if (isFollowUp) prefs.conversationTimeoutSec else prefs.listenTimeoutSec
                    val heard = listenForCommand(rec, cmdRec, buf, wait * 1000L, endPhrases)
                    rec.stop()
                    followUp = false
                    if (heard.isNullOrBlank()) {
                        if (pending != null) {
                            pending = null
                            speech.speakAndWait(loc.t("Okay, never mind.", "باشه، بی‌خیال."))
                        }
                        if (oneShot) running = false
                        continue
                    }
                    post(AssistantState.PROCESSING, heard)
                    val resp: Response = try {
                        val assistant = Assistant.get(applicationContext)
                        if (assistant == null) router.handle(heard, pending)
                        else assistant.converse(heard, pending, router).let { Response(it.text, it.pending, it.unmatched) }
                    } catch (e: Exception) {
                        Log.e(TAG, "Command failed", e)
                        Response(loc.t("Sorry, something went wrong.", "متأسفم، مشکلی پیش آمد."))
                    }
                    // Background talk during a follow-up: stay quiet and go back to the wake word.
                    if (isFollowUp && resp.unmatched) continue
                    pending = resp.pending
                    lastAnswer = resp.speech
                    try { HistoryStore.add(applicationContext, heard, resp.speech) } catch (_: Exception) {}
                    post(AssistantState.SPEAKING, resp.speech)
                    speech.speakAndWait(resp.speech)
                    val ending = listOf("خداحافظ", "بخواب", "bye", "goodbye", "sleep").any { " ${Text.normalize(heard)} ".contains(" $it ") }
                    followUp = prefs.followUp && !oneShot && pending == null && !ending && !resp.unmatched && followUps < 10
                    if (followUp) followUps++
                    if (oneShot && pending == null) running = false
                } finally {
                    try { rec.stop() } catch (_: Exception) {}
                    rec.release()
                    releaseEffects()
                }
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                failures++
                Log.w(TAG, "Audio loop error ($failures)", e)
                if (failures >= 5) {
                    post(AssistantState.ERROR, e.message ?: getString(R.string.err_mic))
                    running = false
                } else {
                    try { Thread.sleep(1500L * failures) } catch (_: InterruptedException) { break }
                }
            }
        }
    }

    /** Once every few hours: tell the user (once per version) when a newer release exists. */
    private fun quietUpdateCheck() {
        try {
            val r = Updater.check(applicationContext)
            if (r is Updater.Check.Available && prefs.notifiedUpdateCode != r.info.code) {
                prefs.notifiedUpdateCode = r.info.code
                Notifications.updateAvailable(applicationContext, r.info.name)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseEffects() {
        try { agc?.release() } catch (_: Exception) {}
        agc = null
    }

    private fun openRecord(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        // Headset connected: listen through its microphone, otherwise use the phone's.
        val route = bt
        var btDevice: android.media.AudioDeviceInfo? = null
        if (route != null) {
            if (prefs.useBluetooth) btDevice = route.start() else route.stop()
            if (btDevice == null) route.stop()
        }
        val source = if (btDevice != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val rec = AudioRecord(
            source, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        if (btDevice != null) rec.setPreferredDevice(btDevice)
        // Automatic gain control lifts quiet speech, which helps the recogniser with a distant voice.
        releaseEffects()
        try {
            if (AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(rec.audioSessionId)
        } catch (_: Exception) {
        }
        return rec
    }

    /** Returns true when a wake word was heard, false when the service is stopping. */
    private fun listenForWake(rec: AudioRecord, wakeRec: Recognizer, buf: ByteArray, variants: List<String>): Boolean {
        wakeRec.reset()
        val learned = prefs.learnedWakeFor(prefs.language)
        var lastVoice = SystemClock.elapsedRealtime()
        var gated = false
        var candidate = ""
        var candidateSince = 0L
        while (running) {
            if (activateNow) {
                activateNow = false
                return true
            }
            val n = rec.read(buf, 0, buf.size)
            if (n < 0) throw IllegalStateException("AudioRecord read error $n")
            if (n == 0) continue
            val now = SystemClock.elapsedRealtime()
            if (rms(buf, n) > VOICE_RMS) lastVoice = now
            // CPU saver: stop feeding the recogniser after 1.5 s of silence.
            if (now - lastVoice > 1500) {
                if (!gated) {
                    candidate = ""
                    wakeRec.reset()
                    gated = true
                }
                continue
            }
            gated = false
            // Only FINAL results count (partials flicker and caused false wake-ups).
            if (wakeRec.acceptWaveForm(buf, n)) {
                val json = wakeRec.result
                if (WakeWord.matches(field(json, "text"), variants, prefs.language, prefs.wakeNeedsGreeting, learned) && confident(json)) {
                    return true
                }
                candidate = ""
            } else {
                val partial = field(wakeRec.partialResult, "partial")
                if (partial != candidate) {
                    candidate = partial
                    candidateSince = now
                } else if (now - candidateSince >= 300 && now - lastVoice >= 250 &&
                    WakeWord.matches(partial, variants, prefs.language, prefs.wakeNeedsGreeting, learned)
                ) {
                    // The wake phrase is complete and the speaker paused: check it now, same test as above.
                    val json = wakeRec.finalResult
                    if (WakeWord.matches(field(json, "text"), variants, prefs.language, prefs.wakeNeedsGreeting, learned) && confident(json)) {
                        return true
                    }
                    wakeRec.reset()
                    candidate = ""
                }
            }
        }
        return false
    }

    /** Returns the recognised command, or null on timeout / stop. */
    private fun listenForCommand(rec: AudioRecord, cmdRec: Recognizer, buf: ByteArray, timeoutMs: Long, endPhrases: List<String>): String? {
        cmdRec.reset()
        val start = SystemClock.elapsedRealtime()
        var heard = false
        var last = ""
        var changed = start
        var lastVoice = start
        while (running) {
            val n = rec.read(buf, 0, buf.size)
            if (n < 0) throw IllegalStateException("AudioRecord read error $n")
            if (n == 0) continue
            val now = SystemClock.elapsedRealtime()
            if (rms(buf, n) > VOICE_RMS) lastVoice = now
            if (cmdRec.acceptWaveForm(buf, n)) {
                val raw = field(cmdRec.result, "text")
                val text = stripEnd(raw, endPhrases) ?: raw
                if (text.isNotBlank()) return text
            } else {
                val partial = field(cmdRec.partialResult, "partial")
                if (partial != last) {
                    last = partial
                    changed = now
                }
                if (partial.isNotBlank()) {
                    heard = true
                    // Finished speaking: unchanged words plus quiet, or unchanged for long in a noisy place.
                    val still = now - changed
                    if ((still >= 900 && now - lastVoice >= 700) || still >= 1800) {
                        val fin = field(cmdRec.finalResult, "text")
                        val text = stripEnd(fin, endPhrases) ?: fin
                        if (text.isNotBlank()) return text
                        cmdRec.reset()
                        last = ""
                    }
                    // End-of-speech phrase ("over"): finish right away without waiting for silence.
                    if (stripEnd(partial, endPhrases) != null) {
                        val fin = field(cmdRec.finalResult, "text")
                        val text = stripEnd(fin, endPhrases) ?: stripEnd(partial, endPhrases) ?: ""
                        if (text.isNotBlank()) return text
                        cmdRec.reset()
                    }
                }
            }
            if (!heard && now - start > timeoutMs) return null
            if (now - start > 20000) {
                val text = field(cmdRec.finalResult, "text")
                return if (text.isBlank()) null else text
            }
        }
        return null
    }

    /** Returns the text without the trailing end phrase, or null when it does not end with one. */
    private fun stripEnd(text: String, phrases: List<String>): String? {
        val t = Text.normalize(text)
        for (p in phrases) {
            if (t == p) return ""
            if (t.endsWith(" $p")) return t.removeSuffix(p).trim()
        }
        return null
    }

    private fun chime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 100)
            Thread.sleep(130)
            tg.release()
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Every recognised word must reach the configured confidence. */
    private fun confident(json: String): Boolean {
        return try {
            val arr = JSONObject(json).optJSONArray("result") ?: return true
            var min = 1.0
            for (i in 0 until arr.length()) min = minOf(min, arr.getJSONObject(i).optDouble("conf", 1.0))
            min >= prefs.wakeStrictness / 100.0
        } catch (_: Exception) {
            true
        }
    }

    private fun field(json: String, key: String): String =
        try { JSONObject(json).optString(key, "") } catch (_: Exception) { "" }

    private fun rms(b: ByteArray, n: Int): Double {
        val count = n / 2
        if (count == 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i + 1 < n) {
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s
            i += 2
        }
        return Math.sqrt(sum / count)
    }
}
