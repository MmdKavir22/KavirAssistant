package com.kavir.assistant.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Memory settings. The preferences file keeps its old name so the saved memory stays readable. */
class MemorySettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("kavir_ai", Context.MODE_PRIVATE)

    init {
        // Left over from the removed online mode, including the stored access token.
        val old = listOf("mode", "workerUrl", "model", "shareMemory", "queueOffline", "cloudEars", "cloudVoice", "token")
        if (old.any { sp.contains(it) }) sp.edit().apply { old.forEach { remove(it) } }.apply()
    }

    /** Empty = the knowledge file in the app's own repository. */
    var knowledgeUrl: String
        get() = sp.getString("knowledgeUrl", "") ?: ""
        set(v) { sp.edit().putString("knowledgeUrl", v.trim()).apply() }

    /**
     * The data keys are random and are themselves encrypted by a key that never leaves the Android
     * Keystore. If they cannot be opened this throws; new keys are never written over old ones.
     */
    fun openVault(): Vault {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "kavir_memory"
        val stored = sp.getString("dataKey", null)
        val master = keystore.getKey(alias, null) as SecretKey? ?: run {
            check(stored == null) { "The memory key is missing from the Android Keystore" }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
                generateKey()
            }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val keys: ByteArray
        if (stored == null) {
            keys = ByteArray(64).also { SecureRandom().nextBytes(it) }
            cipher.init(Cipher.ENCRYPT_MODE, master)
            val wrapped = cipher.iv + cipher.doFinal(keys)
            // commit(), not apply(): the key must be on disk before anything is encrypted with it.
            check(sp.edit().putString("dataKey", Base64.encodeToString(wrapped, Base64.NO_WRAP)).commit())
        } else {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, raw, 0, 12))
            keys = cipher.doFinal(raw, 12, raw.size - 12)
        }
        return Vault(keys.copyOfRange(0, 32), keys.copyOfRange(32, 64))
    }
}
