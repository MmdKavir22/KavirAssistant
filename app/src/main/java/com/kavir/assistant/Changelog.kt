package com.kavir.assistant

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The release history. The build puts a copy inside the APK and attaches the newest one to each
 * release; the downloaded copy is kept, so everything can be read without internet.
 */
object Changelog {
    val SECTIONS = listOf("new", "improved", "fixed", "ui", "removed")

    data class Entry(
        val tag: String,
        val code: Long,
        val version: String,
        val date: String,
        val url: String,
        val summary: Map<String, String>,
        val sections: Map<String, Map<String, List<String>>>,
    ) {
        fun summaryFor(lang: String) = summary[lang].orEmpty()
        fun items(section: String, lang: String) = sections[section]?.get(lang).orEmpty()
    }

    private const val ASSET = "changelog.json"

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, ASSET)

    fun parse(text: String): List<Entry> {
        val releases = JSONObject(text).getJSONArray("releases")
        return (0 until releases.length()).map { i ->
            val r = releases.getJSONObject(i)
            val summary = r.getJSONObject("summary")
            val sections = r.getJSONObject("sections")
            Entry(
                tag = r.getString("tag"),
                code = r.getLong("code"),
                version = r.getString("version"),
                date = r.getString("date"),
                url = r.optString("url"),
                summary = listOf("fa", "en").associateWith { summary.optString(it) },
                sections = SECTIONS.associateWith { name ->
                    listOf("fa", "en").associateWith { lang ->
                        val list = sections.optJSONObject(name)?.optJSONArray(lang)
                        if (list == null) emptyList() else (0 until list.length()).map { list.getString(it) }
                    }
                },
            )
        }
    }

    /** Newest first. The downloaded copy wins because it has the real publication dates. */
    fun load(ctx: Context): List<Entry> {
        val bundled = try {
            parse(ctx.assets.open(ASSET).bufferedReader().use { it.readText() })
        } catch (_: Exception) {
            emptyList()
        }
        val cached = try {
            parse(cacheFile(ctx).readText())
        } catch (_: Exception) {
            emptyList()
        }
        return (cached + bundled).distinctBy { it.tag }.sortedByDescending { it.code }
    }

    /** Blocking. Keeps the old copy when the new one cannot be downloaded or read. */
    fun download(ctx: Context, url: String) {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "KavirAssistant")
            if (conn.responseCode != 200) return
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (parse(text).isEmpty()) return
            val temp = File(ctx.filesDir, "$ASSET.tmp")
            temp.writeText(text)
            temp.renameTo(cacheFile(ctx))
        } catch (_: Exception) {
        }
    }
}
