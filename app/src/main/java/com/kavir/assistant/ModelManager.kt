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

/** Locates, downloads, imports and deletes Vosk speech models. Models live in app-private storage. */
object ModelManager {
    /** [id] is also the folder name. Sizes are approximate download sizes. */
    data class ModelInfo(
        val id: String,
        val lang: String,
        val title: String,
        val sizeMb: Int,
        val url: String,
        val large: Boolean = false
    )

    private const val BASE = "https://alphacephei.com/vosk/models/"

    val catalog = listOf(
        ModelInfo("en", "en", "English small (US), fast", 40, BASE + "vosk-model-small-en-us-0.15.zip"),
        ModelInfo("en-large", "en", "English medium (US), more accurate", 128, BASE + "vosk-model-en-us-0.22-lgraph.zip"),
        ModelInfo("en-in-small", "en", "English small (Indian accent)", 36, BASE + "vosk-model-small-en-in-0.4.zip"),
        ModelInfo("en-full", "en", "English full (US), most accurate", 1800, BASE + "vosk-model-en-us-0.22.zip", true),
        ModelInfo("fa", "fa", "Persian small, fast", 53, BASE + "vosk-model-small-fa-0.42.zip"),
        ModelInfo("fa-large", "fa", "Persian large", 1000, BASE + "vosk-model-fa-0.5.zip", true)
    )

    fun dir(ctx: Context, id: String): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "models/$id")

    fun isDownloaded(ctx: Context, id: String): Boolean =
        File(dir(ctx, id), "conf/model.conf").exists()

    /** The model that will be used for [lang]: your choice, else the best one installed. */
    fun activeId(ctx: Context, lang: String): String? {
        val prefs = Prefs(ctx)
        val chosen = prefs.activeModel(lang)
        if (chosen.isNotEmpty() && isDownloaded(ctx, chosen)) return chosen
        if (lang == "en" && prefs.betterModel && isDownloaded(ctx, "en-large")) return "en-large"
        return catalog.firstOrNull { it.lang == lang && isDownloaded(ctx, it.id) }?.id
    }

    fun isInstalled(ctx: Context, lang: String): Boolean = activeId(ctx, lang) != null

    fun hasLargeEnglish(ctx: Context): Boolean = isDownloaded(ctx, "en-large")

    fun load(ctx: Context, lang: String): Model? {
        val id = activeId(ctx, lang) ?: return null
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        return Model(dir(ctx, id).absolutePath)
    }

    fun delete(ctx: Context, id: String) {
        dir(ctx, id).deleteRecursively()
        val info = catalog.firstOrNull { it.id == id } ?: return
        val prefs = Prefs(ctx)
        if (prefs.activeModel(info.lang) == id) prefs.setActiveModel(info.lang, "")
    }

    /** Blocking. Returns null on success, otherwise an error message. Call from a background thread. */
    fun download(ctx: Context, id: String, onProgress: (Int) -> Unit): String? {
        val info = catalog.firstOrNull { it.id == id } ?: return "Unknown model"
        if (ctx.filesDir.usableSpace < (info.sizeMb * 2.2 * 1024 * 1024).toLong()) return "Not enough free storage"
        val tmp = File(ctx.cacheDir, "model-$id.zip")
        return try {
            val conn = URL(info.url).openConnection() as HttpURLConnection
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
            tmp.inputStream().use { extract(ctx, id, it) }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            tmp.delete()
        }
    }

    /** Extracts a Vosk model ZIP (with or without a top-level folder) into models/[id]. Returns null on success. */
    fun extract(ctx: Context, id: String, input: InputStream): String? {
        val target = dir(ctx, id)
        val tmp = File(target.parentFile, "$id.tmp")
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
