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

/** Settings for the online mode. The Gemini key is NOT one of them: it lives only in the Worker. */
class AiSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("kavir_ai", Context.MODE_PRIVATE)

    var mode: Mode
        get() = Mode.values().firstOrNull { it.name == sp.getString("mode", null) } ?: Mode.AUTO
        set(v) { sp.edit().putString("mode", v.name).apply() }

    var workerUrl: String
        get() = sp.getString("workerUrl", "") ?: ""
        set(v) { sp.edit().putString("workerUrl", v.trim()).apply() }

    /** Empty = the Worker's default model. */
    var model: String
        get() = sp.getString("model", "") ?: ""
        set(v) { sp.edit().putString("model", v.trim()).apply() }

    var shareMemory: Boolean
        get() = sp.getBoolean("shareMemory", true)
        set(v) { sp.edit().putBoolean("shareMemory", v).apply() }

    var queueOffline: Boolean
        get() = sp.getBoolean("queueOffline", true)
        set(v) { sp.edit().putBoolean("queueOffline", v).apply() }

    /** Off by default: with this on, the recording of every spoken command goes to Google. */
    var cloudEars: Boolean
        get() = sp.getBoolean("cloudEars", false)
        set(v) { sp.edit().putBoolean("cloudEars", v).apply() }

    var cloudVoice: Boolean
        get() = sp.getBoolean("cloudVoice", false)
        set(v) { sp.edit().putBoolean("cloudVoice", v).apply() }

    /** Empty = the knowledge file in the app's own repository. */
    var knowledgeUrl: String
        get() = sp.getString("knowledgeUrl", "") ?: ""
        set(v) { sp.edit().putString("knowledgeUrl", v.trim()).apply() }

    fun token(vault: Vault): String = sp.getString("token", null)?.let { vault.open(it) } ?: ""

    fun setToken(vault: Vault, value: String) {
        sp.edit().putString("token", vault.seal(value.trim())).apply()
    }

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
