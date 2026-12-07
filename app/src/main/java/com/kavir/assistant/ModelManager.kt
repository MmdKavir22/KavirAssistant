package com.kavir.assistant

import android.content.Context
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Locates, downloads and imports Vosk models. Models live in app-private storage. */
object ModelManager {
    private val urls = mapOf(
        "en" to "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
        "fa" to "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip",
        "en-large" to "https://alphacephei.com/vosk/models/vosk-model-en-us-0.22-lgraph.zip"
    )

    fun dir(ctx: Context, lang: String): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "models/$lang")

    private fun hasModel(ctx: Context, key: String): Boolean =
        File(dir(ctx, key), "conf/model.conf").exists()

    fun isInstalled(ctx: Context, lang: String): Boolean =
        hasModel(ctx, lang) || (lang == "en" && hasModel(ctx, "en-large"))

    fun hasLargeEnglish(ctx: Context): Boolean = hasModel(ctx, "en-large")

    /** Loads the accurate English model when chosen and installed, otherwise the normal one. */
    fun load(ctx: Context, lang: String): Model? {
        val key = when {
            lang == "en" && Prefs(ctx).betterModel && hasModel(ctx, "en-large") -> "en-large"
            hasModel(ctx, lang) -> lang
            lang == "en" && hasModel(ctx, "en-large") -> "en-large"
            else -> return null
        }
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        return Model(dir(ctx, key).absolutePath)
    }

    /** Blocking. Returns null on success, otherwise an error message. Call from a background thread. */
    fun download(ctx: Context, lang: String, onProgress: (Int) -> Unit): String? {
        val url = urls[lang] ?: return "No model URL for $lang"
        val tmp = File(ctx.cacheDir, "model-$lang.zip")
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.connect()
            if (conn.responseCode != 200) return "HTTP ${conn.responseCode}"
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val b = ByteArray(32 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        out.write(b, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) { last = p; onProgress(p) }
                        }
                    }
                }
            }
            tmp.inputStream().use { extract(ctx, lang, it) }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            tmp.delete()
        }
    }

    /** Extracts a Vosk model ZIP (with or without a top-level folder). Returns null on success. */
    fun extract(ctx: Context, lang: String, input: InputStream): String? {
        val target = dir(ctx, lang)
        val tmp = File(target.parentFile, "$lang.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        return try {
            val canonical = tmp.canonicalPath
            ZipInputStream(input.buffered()).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(canonical + File.separator)) {
                        throw SecurityException("Bad zip entry")
                    }
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { zin.copyTo(it) }
                    }
                    e = zin.nextEntry
                }
            }
            val conf = tmp.walkTopDown().firstOrNull { it.name == "model.conf" && it.parentFile?.name == "conf" }
                ?: return "ZIP does not contain a Vosk model (conf/model.conf not found)"
            val root = conf.parentFile!!.parentFile!!
            target.deleteRecursively()
            target.parentFile?.mkdirs()
            if (!root.renameTo(target)) return "Could not move model into place"
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            tmp.deleteRecursively()
        }
    }
}
