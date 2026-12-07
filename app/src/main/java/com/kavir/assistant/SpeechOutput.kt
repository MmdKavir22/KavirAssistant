package com.kavir.assistant

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Blocking text-to-speech wrapper (call speakAndWait from a worker thread, never the main thread).
 * If the phone's default speech engine cannot start, it retries with Google's engine.
 */
class SpeechOutput(context: Context, private val prefs: Prefs) {
    private val appCtx = context.applicationContext
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var tts: TextToSpeech? = null

    /** True when a speech engine started; false means the assistant cannot make any sound. */
    val isOk: Boolean get() = ok

    init {
        create(null)
    }

    private fun create(engine: String?) {
        tts = TextToSpeech(appCtx, { status ->
            if (status == TextToSpeech.SUCCESS) {
                ok = true
                ready.countDown()
            } else if (engine == null) {
                try { tts?.shutdown() } catch (_: Exception) {}
                create("com.google.android.tts")
            } else {
                ready.countDown()
            }
        }, engine)
    }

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
        return ok
    }

    private fun applyLanguage(t: TextToSpeech) {
        val wanted = if (prefs.language == "fa") Locale("fa", "IR") else Locale.US
        val r = t.setLanguage(wanted)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            // No voice for this language: speak with the engine's default so there is at least sound.
            t.setLanguage(Locale.getDefault())
        }
    }

    fun speakAndWait(text: String) {
        val t = tts ?: return
        if (!ok || text.isBlank()) return
        val voice = if (prefs.voiceName.isNotEmpty()) t.voices?.firstOrNull { it.name == prefs.voiceName } else null
        if (voice != null) t.voice = voice else applyLanguage(t)
        t.setSpeechRate(prefs.ttsRate / 100f)
        val done = CountDownLatch(1)
        latch = done
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.ttsVolume / 100f)
        }
        val res = t.speak(text, TextToSpeech.QUEUE_FLUSH, params, "kavir-${System.nanoTime()}")
        if (res == TextToSpeech.ERROR) return
        done.await(20, TimeUnit.SECONDS)
    }

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }
}
