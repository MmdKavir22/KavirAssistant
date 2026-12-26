package com.kavir.assistant.ai

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encrypts stored text (AES-GCM) and makes keyed word hashes for the search index (HMAC). */
class Vault(aesKey: ByteArray, macKey: ByteArray) {
    private val aes = SecretKeySpec(aesKey, "AES")
    private val hmac = SecretKeySpec(macKey, "HmacSHA256")
    private val random = SecureRandom()

    fun seal(text: String): String {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, aes, GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + c.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    /** Empty string when the value cannot be read (damaged, or written with another key). */
    fun open(sealed: String): String = try {
        val raw = Base64.getDecoder().decode(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, aes, GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    } catch (_: Exception) {
        ""
    }

    fun tag(term: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(hmac)
        return m.doFinal(term.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
    }
}
