package com.kavir.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Blocking text-to-speech wrapper (call speakAndWait from a worker thread, never the main thread).
 * It tries the engine chosen in Settings for [lang], then the phone's default, then Google's engine.
 */
class SpeechOutput(context: Context, private val prefs: Prefs, private val lang: String = prefs.speakLang()) {
    private val appCtx = context.applicationContext
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var tts: TextToSpeech? = null

    private val engines: List<String?> = buildList<String?> {
        val chosen = prefs.ttsEngineFor(lang)
        if (chosen.isNotBlank()) add(chosen)
        add(null)
        add("com.google.android.tts")
    }.distinct()

    /** True when Persian is spoken through the English voice because no Persian voice is installed. */
    @Volatile var translit = false
        private set

    /** True when a speech engine started; false means the assistant cannot make any sound. */
    val isOk: Boolean get() = ok

    init {
        create(0)
    }

    private fun create(index: Int) {
        tts = TextToSpeech(appCtx, { status ->
            if (status == TextToSpeech.SUCCESS) {
                ok = true
                ready.countDown()
            } else {
                try { tts?.shutdown() } catch (_: Exception) {}
                if (index + 1 < engines.size) create(index + 1) else ready.countDown()
            }
        }, engines[index])
    }

    private fun locale(): Locale = if (lang == "fa") Locale("fa", "IR") else Locale.US

    fun awaitReady(): Boolean {
        ready.await(10, TimeUnit.SECONDS)
        val t = tts
        if (ok && t != null) {
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { latch?.countDown() }
                override fun onError(utteranceId: String?) { latch?.countDown() }
                override fun onError(utteranceId: String?, errorCode: Int) { latch?.countDown() }
            })
        }
        translit = ok && lang == "fa" && !languageSupported()
        return ok
    }

    /** Does the engine in use have a voice for this language? */
    fun languageSupported(): Boolean {
        val t = tts ?: return false
        return try {
            t.isLanguageAvailable(locale()) >= TextToSpeech.LANG_AVAILABLE
        } catch (_: Exception) {
            false
        }
    }

    private fun applyLanguage(t: TextToSpeech) {
        val r = t.setLanguage(if (translit) Locale.US else locale())
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            // No voice for this language: speak with the engine's default so there is at least sound.
            t.setLanguage(Locale.getDefault())
        }
    }

    /** Plays Persian from the online voice cache (fetching once if needed). False means use the local voice. */
    private fun speakOnline(text: String): Boolean {
        val files = OnlineVoice.prepare(appCtx, "fa", text) ?: return false
        if (files.isEmpty()) return false
        try { Thread.sleep(250) } catch (e: InterruptedException) { throw e }
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()
        try {
            am.requestAudioFocus(focus)
            for (f in files) if (!OnlineVoice.play(f, prefs.ttsVolume / 100f)) return false
        } finally {
            am.abandonAudioFocusRequest(focus)
        }
        try { Thread.sleep(200) } catch (e: InterruptedException) { throw e }
        return true
    }

    fun speakAndWait(text: String, allowOnline: Boolean = true) {
        if (text.isBlank()) return
        // Long answers are spoken sentence by sentence: one utterance is only waited for 20 seconds.
        if (text.length > 200) {
            for (part in OnlineVoice.chunks(text)) {
                if (Thread.currentThread().isInterrupted) return
                speakAndWait(part, allowOnline)
            }
            return
        }
        if (lang == "fa" && allowOnline && prefs.onlineVoice && speakOnline(text)) return
        val t = tts ?: return
        if (!ok) return
        val voice = if (prefs.voiceName.isNotEmpty() && !translit) {
            t.voices?.firstOrNull { it.name == prefs.voiceName && it.locale.language == lang }
        } else null
        if (voice != null) t.voice = voice else applyLanguage(t)
        t.setSpeechRate(prefs.ttsRate / 100f * (if (translit) 0.9f else 1f))
        val done = CountDownLatch(1)
        latch = done
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.ttsVolume / 100f)
        }
        // Give the audio path a moment after the microphone stops, otherwise the first words can be cut off.
        try { Thread.sleep(350) } catch (e: InterruptedException) { throw e }
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()
        try {
            am.requestAudioFocus(focus)
            val spoken = if (translit) PersianTranslit.convert(text) else text
            val res = t.speak(spoken, TextToSpeech.QUEUE_FLUSH, params, "kavir-${System.nanoTime()}")
            if (res == TextToSpeech.ERROR) return
            done.await(20, TimeUnit.SECONDS)
        } finally {
            am.abandonAudioFocusRequest(focus)
        }
        try { Thread.sleep(200) } catch (e: InterruptedException) { throw e }
    }

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }
}
