package com.kavir.assistant.ai

import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * Better hearing and a more natural voice through the Worker. Every failure returns null, so the
 * on-phone recogniser and voice take over. A failure rests this for a while without touching chat.
 */
class CloudVoice(
    private val client: GeminiClient,
    private val folder: () -> File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    @Volatile private var restUntil = 0L

    private fun <T> attempt(job: () -> T?): T? {
        if (clock() < restUntil) return null
        val result = try { job() } catch (_: Exception) { null }
        if (result == null) restUntil = clock() + 60_000
        return result
    }

    /** [pcm]: 16 kHz, mono, 16-bit, as the microphone delivers it. */
    fun hear(pcm: ByteArray, lang: String): String? {
        if (pcm.size < 8_000 || pcm.size > 800_000) return null // under a quarter second or over 25 s
        return attempt { client.transcribe(Base64.getEncoder().encodeToString(wav(pcm, 16_000)), lang)
            ?.trim()?.trimEnd('.', '!', '?', '؟', '،', '。')?.take(500)?.ifEmpty { null }  }
    }

    /** A sound file that says [text], kept so the same sentence is fetched only once. */
    fun speech(text: String): File? {
        if (text.isBlank() || text.length > 2000) return null
        val name = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder(), "g-$name.wav")
        if (file.exists()) return file
        return attempt {
            client.speech(text)?.let { (data, mime) ->
                var bytes = Base64.getDecoder().decode(data)
                // Raw samples get a header; a finished WAV file is kept as it is.
                if (String(bytes, 0, minOf(4, bytes.size), Charsets.ISO_8859_1) != "RIFF") {
                    val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toInt() ?: 24_000
                    bytes = wav(bytes, rate)
                }
                val part = File(file.path + ".part")
                part.writeBytes(bytes)
                if (part.renameTo(file)) file else null
            }
        }
    }

    companion object {
        fun wav(pcm: ByteArray, rate: Int): ByteArray {
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
            h.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            h.put("data".toByteArray()).putInt(pcm.size)
            return h.array() + pcm
        }
    }
}
