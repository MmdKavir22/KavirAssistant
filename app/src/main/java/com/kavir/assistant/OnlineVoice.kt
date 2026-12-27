package com.kavir.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Online voice with a permanent on-phone cache. Each sentence is fetched once, saved as an audio file
 * and played from the phone from then on. Uses Google Translate's free speech endpoint: it needs no
 * key, but it is unofficial and may change or stop working.
 */
object OnlineVoice {
    private const val MAX_CACHE = 100L * 1024 * 1024

    private fun dir(ctx: Context): File = File(ctx.filesDir, "voicecache").also { it.mkdirs() }

    private fun key(lang: String, chunk: String): String =
        MessageDigest.getInstance("SHA-1").digest("$lang|$chunk".toByteArray()).joinToString("") { "%02x".format(it) }

    fun cacheSize(ctx: Context): Long = dir(ctx).listFiles()?.sumOf { it.length() } ?: 0L

    fun clear(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
    }

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Pieces of at most ~180 characters, split at sentence ends, because the service limits one request. */
    fun chunks(text: String): List<String> {
        val parts = ArrayList<String>()
        for (sentence in text.split(Regex("(?<=[.!?؟؛\\n])\\s*"))) {
            var s = sentence.trim()
            while (s.length > 180) {
                val space = s.lastIndexOf(' ', 180)
                val cut = if (space < 40) 180 else space
                parts.add(s.substring(0, cut).trim())
                s = s.substring(cut).trim()
            }
            if (s.any { it.isLetterOrDigit() }) parts.add(s)
        }
        return parts
    }

    /** True when every piece of [text] is already saved on the phone. */
    fun isCached(ctx: Context, lang: String, text: String): Boolean =
        chunks(text).all { File(dir(ctx), key(lang, it) + ".mp3").exists() }

    /** The audio files for [text], fetching what is missing. Null when something is missing and cannot be fetched. */
    fun prepare(ctx: Context, lang: String, text: String): List<File>? {
        val files = ArrayList<File>()
        for (chunk in chunks(text)) {
            val f = File(dir(ctx), key(lang, chunk) + ".mp3")
            if (!f.exists()) {
                if (!online(ctx) || !fetch(f, lang, chunk)) return null
                trim(ctx)
            }
            f.setLastModified(System.currentTimeMillis())
            files.add(f)
        }
        return files
    }

    private fun fetch(target: File, lang: String, chunk: String): Boolean {
        return try {
            val url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=$lang&q=" + URLEncoder.encode(chunk, "UTF-8")
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            conn.setRequestProperty("Referer", "https://translate.google.com/")
            if (conn.responseCode != 200) return false
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size < 500) return false
            val tmp = File(target.parentFile, target.name + ".part")
            tmp.writeBytes(bytes)
            tmp.renameTo(target)
        } catch (_: Exception) {
            false
        }
    }

    /** Keep the cache under the limit by deleting the least recently used sentences. */
    fun trim(ctx: Context) {
        val files = dir(ctx).listFiles()?.filter { it.name.endsWith(".mp3") || it.name.endsWith(".wav") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_CACHE) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_CACHE * 8 / 10) break
            total -= f.length()
            f.delete()
        }
    }

    /** Blocking playback of one saved sentence. */
    fun play(file: File, volume: Float): Boolean {
        val done = CountDownLatch(1)
        val ok = AtomicBoolean(true)
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setVolume(volume, volume)
            mp.setOnCompletionListener { done.countDown() }
            mp.setOnErrorListener { _, _, _ ->
                ok.set(false)
                done.countDown()
                true
            }
            mp.prepare()
            mp.start()
            done.await(60, TimeUnit.SECONDS)
            ok.get()
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            try { mp.release() } catch (_: Exception) {}
        }
    }
}
