package com.kavir.assistant.voice

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's one Ava voice: loads the models once, generates sentence by sentence on a second thread
 * and plays each as soon as it is ready. Never call [speak] or [warmUp] on the main thread.
 */
object AvaSpeaker {
    private const val TAG = "KavirAvaVoice"
    private const val VERSION = "188fd27" // bump with the models, so they are copied out again
    private val MODELS = mapOf(
        "g2p_encoder.onnx" to 3_459_754L,
        "g2p_decoder.onnx" to 5_305_604L,
        "tiny-ava-v2.onnx" to 36_034_045L,
    )

    private val engineLock = Any()
    private val playLock = Any() // two speakers (service, chat messages) must not talk over each other
    private var engine: AvaEngine? = null
    private var watching = false

    /** Short sentences said again and again ("بله؟") are kept, so they start at once. */
    private val cache = object : LinkedHashMap<String, ShortArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShortArray>?) = size > 24
    }

    /** Loads the models if needed. False if this phone cannot (no space, no memory). */
    fun warmUp(context: Context): Boolean = engine(context.applicationContext) != null

    private fun engine(app: Context): AvaEngine? = synchronized(engineLock) {
        engine ?: try {
            val dir = copyModels(app)
            val english = app.assets.open("models/en/lexicon_en.tsv").use { EnglishPhonemizer.load(it) }
            AvaEngine(dir, english).also {
                engine = it
                watchMemory(app)
            }
        } catch (e: Throwable) { // includes OutOfMemoryError and a missing native library
            Log.e(TAG, "Cannot load the voice", e)
            null
        }
    }

    /** ONNX Runtime needs real files; loading 36 MB through the Java heap would be wasteful. */
    private fun copyModels(app: Context): File {
        app.filesDir.listFiles()?.filter { it.name.startsWith("ava-") && it.name != "ava-$VERSION" }
            ?.forEach { it.deleteRecursively() }
        File(app.filesDir, "voicecache").deleteRecursively() // left by the removed online voices
        val dir = File(app.filesDir, "ava-$VERSION").apply { mkdirs() }
        for ((name, size) in MODELS) {
            val out = File(dir, name)
            if (out.length() == size) continue
            val part = File(dir, "$name.part")
            app.assets.open("models/$name").use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.length() == size && part.renameTo(out)) { "Could not copy $name" }
        }
        return dir
    }

    /** Gives the model memory back when Android runs short; the next sentence loads it again. */
    private fun watchMemory(app: Context) {
        if (watching) return
        watching = true
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) release()
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = release()
        })
    }

    fun release() {
        // Closing waits for a running synthesis, so keep it off the main thread.
        Thread {
            synchronized(engineLock) {
                engine?.close()
                engine = null
            }
        }.start()
    }

    private fun pcm(app: Context, text: String, voice: AvaVoice, speed: Float, cancelled: () -> Boolean): ShortArray? {
        val key = if (text.length <= 60) "$voice|$speed|$text" else null
        if (key != null) synchronized(cache) { cache[key] }?.let { return it }
        // Held while generating, so release() cannot close the engine in between.
        val wave = synchronized(engineLock) { engine(app)?.synthesize(text, voice, speed, cancelled) } ?: return null
        val samples = ShortArray(wave.size) { (wave[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        if (key != null && samples.isNotEmpty() && !cancelled()) synchronized(cache) { cache[key] = samples }
        return samples
    }

    /**
     * Speaks [text] and returns when it has been heard. [speed] 1.0 is normal, [volume] 0 to 1.
     * Interrupting the calling thread stops the sound. False means nothing could be said.
     */
    fun speak(context: Context, text: String, voice: AvaVoice, speed: Float, volume: Float): Boolean {
        val pieces = SpeechText.pieces(text)
        if (pieces.isEmpty()) return true
        val app = context.applicationContext
        synchronized(playLock) {
            val stop = AtomicBoolean(false)
            val queue = ArrayBlockingQueue<ShortArray>(2)
            val end = ShortArray(0)
            val producer = Thread {
                try {
                    for (piece in pieces) {
                        if (stop.get()) break
                        val samples = pcm(app, piece, voice, speed) { stop.get() } ?: break
                        if (samples.isNotEmpty()) queue.put(samples)
                    }
                    queue.put(end)
                } catch (e: InterruptedException) {
                    // playback was stopped
                } catch (e: Throwable) {
                    Log.e(TAG, "Speech generation failed", e)
                    queue.clear()
                    queue.offer(end)
                }
            }
            var track: AudioTrack? = null
            var written = 0
            try {
                producer.start()
                while (true) {
                    val samples = queue.poll(30, TimeUnit.SECONDS) ?: break
                    if (samples.isEmpty()) break
                    val t = track ?: newTrack(volume).also {
                        track = it
                        it.play()
                    }
                    written += write(t, samples)
                    written += write(t, ShortArray(AvaEngine.SAMPLE_RATE * 12 / 100)) // pause between sentences
                }
                track?.let { drain(it, written) }
                return written > 0
            } finally {
                stop.set(true)
                producer.interrupt()
                track?.let {
                    try { it.pause(); it.flush() } catch (_: IllegalStateException) {}
                    it.release()
                }
            }
        }
    }

    /** Generates a short sentence ahead of time, so [cue] can play it at once. */
    fun prepare(context: Context, text: String, voice: AvaVoice, speed: Float) {
        try { pcm(context.applicationContext, text, voice, speed) { false } } catch (e: Throwable) { Log.w(TAG, "Cannot prepare", e) }
    }

    /** A very short acknowledgment: no silence around it, so the microphone can open right after. */
    fun cue(context: Context, text: String, voice: AvaVoice, speed: Float, volume: Float): Boolean {
        synchronized(playLock) {
            val samples = pcm(context.applicationContext, text, voice, speed) { false } ?: return false
            val from = samples.indexOfFirst { kotlin.math.abs(it.toInt()) > 500 }
            if (from < 0) return false
            val to = samples.indexOfLast { kotlin.math.abs(it.toInt()) > 500 } + 1
            val sound = samples.copyOfRange(maxOf(from - 240, 0), minOf(to + 960, samples.size))
            val track = newTrack(volume)
            return try {
                track.play()
                // Android may not start a stream that never filled its buffer: pad with silence,
                // but wait only until the word itself has been heard.
                write(track, sound.copyOf(maxOf(sound.size, track.bufferSizeInFrames)))
                drain(track, sound.size)
                true
            } finally {
                track.release()
            }
        }
    }

    private fun newTrack(volume: Float): AudioTrack {
        val min = AudioTrack.getMinBufferSize(AvaEngine.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(AvaEngine.SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min * 2, 16_384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.setVolume(volume) }
    }

    /** Small writes, so an interrupt is noticed quickly. */
    private fun write(track: AudioTrack, samples: ShortArray): Int {
        var at = 0
        while (at < samples.size) {
            if (Thread.interrupted()) throw InterruptedException()
            val n = track.write(samples, at, minOf(2400, samples.size - at))
            if (n <= 0) break
            at += n
        }
        return at
    }

    /** write() returns when the data is buffered; wait until it has actually been played. */
    private fun drain(track: AudioTrack, frames: Int) {
        track.stop() // in stream mode this plays out what is buffered
        val deadline = SystemClock.elapsedRealtime() + 2_000
        while (track.playbackHeadPosition < frames && SystemClock.elapsedRealtime() < deadline) Thread.sleep(20)
    }
}
