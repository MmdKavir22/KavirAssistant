package com.kavir.assistant.admin

import com.kavir.assistant.ai.Knowledge
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

class GitHubError(val status: Int, message: String) : IOException(message)

/**
 * Reads and writes the shared knowledge file. GitHub itself enforces who may write: without a token
 * that has write access to [repo], every upload is refused, whatever the app does.
 */
class GitHubPublisher(
    private val token: String,
    private val owner: String = OWNER,
    private val repo: String = "$OWNER/KavirAssistant",
    private val api: String = "https://api.github.com"
) {
    companion object {
        const val OWNER = "MmdKavir22"
        const val PATH = "knowledge/kavir-knowledge.json"
    }

    private class Reply(val status: Int, val text: String)

    private fun call(method: String, path: String, body: String? = null, accept: String = "application/vnd.github+json"): Reply {
        val conn = URL(api + path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.requestMethod = method
            conn.instanceFollowRedirects = false // the token goes to GitHub only
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", accept)
            conn.setRequestProperty("User-Agent", "KavirAssistant")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status < 400) conn.inputStream else conn.errorStream
            return Reply(status, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    private fun fail(r: Reply): Nothing {
        val why = try { JSONObject(r.text).optString("message") } catch (_: Exception) { "" }
        val hint = when (r.status) {
            401 -> "The token is wrong or expired."
            403, 404 -> "The token cannot write to the repository (Contents: Read and write is needed)."
            else -> "GitHub answered ${r.status}."
        }
        throw GitHubError(r.status, "$hint $why".trim())
    }

    private fun json(r: Reply): JSONObject = if (r.status == 200 || r.status == 201) JSONObject(r.text) else fail(r)

    /** Lets in only the owner's account with write access. Throws otherwise. */
    fun login() {
        val user = json(call("GET", "/user")).optString("login")
        if (!user.equals(owner, ignoreCase = true)) throw GitHubError(403, "This panel is only for $owner.")
        val permissions = json(call("GET", "/repos/$repo")).optJSONObject("permissions")
        if (permissions?.optBoolean("push") != true) throw GitHubError(403, "This token cannot write to the repository.")
    }

    /** The published entries and the file's version id (null when there is no file yet). */
    private fun read(): Pair<List<Knowledge.Entry>, String?> {
        val meta = call("GET", "/repos/$repo/contents/$PATH")
        if (meta.status == 404) return emptyList<Knowledge.Entry>() to null
        val sha = json(meta).optString("sha")
        val raw = call("GET", "/repos/$repo/contents/$PATH", accept = "application/vnd.github.raw+json")
        if (raw.status != 200) fail(raw)
        // A damaged file must not be silently replaced by an almost empty one.
        return Knowledge.parse(raw.text.removePrefix("\uFEFF")) to sha
    }

    fun published(): List<Knowledge.Entry> = read().first

    /** Reads the current file, applies [change] and uploads it. Returns the number of entries. */
    fun update(message: String, change: (List<Knowledge.Entry>) -> List<Knowledge.Entry>): Int {
        var attempt = 0
        while (true) {
            val (old, sha) = read()
            val next = change(old)
            val content = Knowledge.write(next).toByteArray(Charsets.UTF_8)
            check(content.size <= Knowledge.MAX_BYTES) { "The knowledge file is full; remove some entries." }
            val body = JSONObject().put("message", message).put("content", Base64.getEncoder().encodeToString(content))
            if (sha != null) body.put("sha", sha)
            val r = call("PUT", "/repos/$repo/contents/$PATH", body.toString())
            if (r.status == 200 || r.status == 201) return next.size
            // Changed by someone else in between: read again once.
            if ((r.status == 409 || r.status == 422) && attempt++ == 0) continue
            fail(r)
        }
    }

    fun publish(entries: List<Knowledge.Entry>): Int =
        update("Add shared knowledge") { Knowledge.merge(it, entries) }

    fun delete(questions: Set<String>): Int =
        update("Remove shared knowledge") { list -> list.filterNot { it.question in questions } }
}
