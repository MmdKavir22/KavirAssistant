package com.kavir.assistant

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Blocking text-to-speech wrapper (call speakAndWait from a worker thread, never the main thread). */
class SpeechOutput(context: Context, private val prefs: Prefs) {
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    @Volatile private var latch: CountDownLatch? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ok = status == TextToSpeech.SUCCESS
        ready.countDown()
    }

    fun awaitReady(): Boolean {
        ready.await(8, TimeUnit.SECONDS)
        if (ok) {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { latch?.countDown() }
                override fun onError(utteranceId: String?) { latch?.countDown() }
                override fun onError(utteranceId: String?, errorCode: Int) { latch?.countDown() }
            })
        }
        return ok
    }

    fun speakAndWait(text: String) {
        if (!ok || text.isBlank()) return
        val voice = if (prefs.voiceName.isNotEmpty()) tts.voices?.firstOrNull { it.name == prefs.voiceName } else null
        if (voice != null) tts.voice = voice else tts.setLanguage(Locale.forLanguageTag(prefs.language))
        tts.setSpeechRate(prefs.ttsRate / 100f)
        val done = CountDownLatch(1)
        latch = done
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.ttsVolume / 100f)
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "kavir-${System.nanoTime()}")
        done.await(20, TimeUnit.SECONDS)
    }

    fun shutdown() {
        try { tts.stop(); tts.shutdown() } catch (_: Exception) {}
    }
}
