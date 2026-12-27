package com.kavir.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kavir.assistant.voice.AvaSpeaker
import com.kavir.assistant.voice.AvaVoice
import com.kavir.assistant.voice.SpeechText
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Blocking text-to-speech (call from a worker thread, never the main thread).
 * Persian is spoken by the built-in Ava voices (Parisa or Mana). English uses the phone's
 * speech engine chosen in Settings, then the default one, then Google's.
 */
class SpeechOutput(context: Context, private val prefs: Prefs, private val lang: String = prefs.speakLang()) {
    private val appCtx = context.applicationContext
    private val persian = lang == "fa"
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var tts: TextToSpeech? = null

    private val engines: List<String?> = if (persian) emptyList() else buildList<String?> {
        val chosen = prefs.ttsEngineFor(lang)
        if (chosen.isNotBlank()) add(chosen)
        add(null)
        add("com.google.android.tts")
    }.distinct()

    /** True when a voice started; false means the assistant cannot make any sound. */
    val isOk: Boolean get() = ok

    init {
        if (!persian) create(0)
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

    fun awaitReady(): Boolean {
        if (persian) {
            ok = AvaSpeaker.warmUp(appCtx)
            return ok
        }
        ready.await(10, TimeUnit.SECONDS)
        val t = tts
        if (ok && t != null) {
            t.setAudioAttributes(speechAttributes())
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { latch?.countDown() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { latch?.countDown() }
                override fun onError(utteranceId: String?, errorCode: Int) { latch?.countDown() }
            })
        }
        return ok
    }

    /** Does the voice in use speak this language? */
    fun languageSupported(): Boolean {
        if (persian) return ok
        val t = tts ?: return false
        return try {
            t.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE
        } catch (_: Exception) {
            false
        }
    }

    /** Gets [text] ready before it is needed (Persian voice only). */
    fun prepare(text: String) {
        if (persian) AvaSpeaker.prepare(appCtx, text, AvaVoice.of(prefs.avaVoice), prefs.ttsRate / 100f)
    }

    /** Like [speakAndWait] without the pauses, for the "Yes?" after the wake word. */
    fun cueAndWait(text: String) {
        if (!persian) {
            speakAndWait(text)
            return
        }
        AvaSpeaker.cue(appCtx, text, AvaVoice.of(prefs.avaVoice), prefs.ttsRate / 100f, prefs.ttsVolume / 100f)
    }

    fun speakAndWait(text: String) {
        if (text.isBlank() || (!persian && !ok)) return
        // Give the audio path a moment after the microphone stops, otherwise the first words can be cut off.
        Thread.sleep(250)
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAttributes())
            .build()
        try {
            am.requestAudioFocus(focus)
            if (persian) {
                // Read on every call, so a new voice or speed applies to the very next sentence.
                ok = AvaSpeaker.speak(appCtx, text, AvaVoice.of(prefs.avaVoice), prefs.ttsRate / 100f, prefs.ttsVolume / 100f)
            } else {
                // One utterance is only waited for 20 seconds, so long answers go piece by piece.
                for (piece in if (text.length > 200) SpeechText.pieces(text) else listOf(text)) {
                    if (Thread.currentThread().isInterrupted) break
                    speakWithPhone(piece)
                }
            }
        } finally {
            am.abandonAudioFocusRequest(focus)
        }
        Thread.sleep(150)
    }

    private fun speakWithPhone(text: String) {
        val t = tts ?: return
        val voice = if (prefs.voiceName.isNotEmpty()) {
            t.voices?.firstOrNull { it.name == prefs.voiceName && it.locale.language == lang }
        } else null
        if (voice != null) {
            t.voice = voice
        } else {
            val r = t.setLanguage(Locale.US)
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.getDefault())
        }
        t.setSpeechRate(prefs.ttsRate / 100f)
        val done = CountDownLatch(1)
        latch = done
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.ttsVolume / 100f) }
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, params, "kavir-${System.nanoTime()}") == TextToSpeech.ERROR) return
        try {
            done.await(20, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            t.stop()
            throw e
        }
    }

    private fun speechAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }
}
