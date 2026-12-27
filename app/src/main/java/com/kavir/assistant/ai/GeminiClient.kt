package com.kavir.assistant.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class Turn(val role: String, val text: String)

sealed class GatewayResult {
    data class Ok(val text: String, val model: String) : GatewayResult()

    /** [retryable]: trying the same request later may work. */
    data class Fail(val code: String, val message: String, val retryable: Boolean) : GatewayResult()
}

interface Gateway {
    fun chat(system: String, turns: List<Turn>): GatewayResult
    fun health(deep: Boolean): GatewayResult
}

/** Talks to your Cloudflare Worker. The Gemini key is never here: only the Worker has it. */
class GeminiClient(
    private val url: () -> String,
    private val token: () -> String,
    private val model: () -> String,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 40_000,
    private val pause: (Long) -> Unit = { Thread.sleep(it) }
) : Gateway {

    companion object {
        /** HTTPS only (plain HTTP is accepted for this computer, for testing). Null when unusable. */
        fun cleanUrl(raw: String): String? {
            val u = raw.trim().trimEnd('/')
            val local = u.startsWith("http://127.0.0.1") || u.startsWith("http://localhost")
            if (!u.startsWith("https://") && !local) return null
            return try {
                if (URL(u).host.isNullOrBlank()) null else u
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun chat(system: String, turns: List<Turn>): GatewayResult {
        val arr = JSONArray()
        for (t in turns) arr.put(JSONObject().put("role", t.role).put("text", t.text))
        val body = JSONObject().put("system", system).put("messages", arr)
        if (model().isNotBlank()) body.put("model", model().trim())
        return send("/v1/chat", body.toString()) { GatewayResult.Ok(it.optString("reply"), it.optString("model")) }
    }

    override fun health(deep: Boolean): GatewayResult {
        val query = StringBuilder("/health?deep=").append(if (deep) 1 else 0)
        if (model().isNotBlank()) query.append("&model=").append(java.net.URLEncoder.encode(model().trim(), "UTF-8"))
        return send(query.toString(), null) {
            GatewayResult.Ok(if (it.optBoolean("ok")) "ok" else "", it.optString("model"))
        }
    }

    /** Speech to text. Null when it failed. */
    fun transcribe(wavBase64: String, lang: String): String? {
        val body = JSONObject().put("audio", wavBase64).put("lang", lang)
        return (send("/v1/transcribe", body.toString()) { GatewayResult.Ok(it.optString("text"), "") } as? GatewayResult.Ok)?.text
    }

    /** Text to speech: base64 audio and its type. Null when it failed. */
    fun speech(text: String): Pair<String, String>? {
        val body = JSONObject().put("text", text)
        val r = send("/v1/speak", body.toString()) { GatewayResult.Ok(it.optString("audio"), it.optString("mime")) }
        return (r as? GatewayResult.Ok)?.let { it.text to it.model }
    }

    /** One extra try for failures that are quick and likely to pass. */
    private fun send(path: String, body: String?, read: (JSONObject) -> GatewayResult.Ok): GatewayResult {
        val base = cleanUrl(url()) ?: return GatewayResult.Fail("bad_url", "The Worker URL must start with https://", false)
        var result = once(base + path, body, read)
        if (result is GatewayResult.Fail && (result.code == "network" || result.code == "upstream_unreachable")) {
            pause(1_000)
            result = once(base + path, body, read)
        }
        return result
    }

    private fun once(address: String, body: String?, read: (JSONObject) -> GatewayResult.Ok): GatewayResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(address).openConnection() as HttpURLConnection
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = false // never hand the token to another address
            conn.setRequestProperty("Authorization", "Bearer ${token().trim()}")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status < 400) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val json = try { JSONObject(text) } catch (_: Exception) { null }
                ?: return GatewayResult.Fail(
                    "not_worker",
                    "The answer (HTTP $status) did not come from the Worker. Check the URL, or the network may be blocking it.",
                    true
                )
            if (status == 200) {
                val ok = read(json)
                if (ok.text.isBlank()) GatewayResult.Fail("not_worker", "Unexpected answer from this address.", false) else ok
            } else {
                val e = json.optJSONObject("error")
                GatewayResult.Fail(
                    e?.optString("code") ?: "http_$status",
                    e?.optString("message") ?: "HTTP $status",
                    e?.optBoolean("retryable") ?: (status >= 500)
                )
            }
        } catch (e: SocketTimeoutException) {
            // Not repeated at once: Gemini may already be working on it.
            GatewayResult.Fail("timeout", "The connection timed out.", true)
        } catch (e: IOException) {
            GatewayResult.Fail("network", "Cannot reach the Worker: ${e.javaClass.simpleName}", true)
        } catch (e: Exception) {
            GatewayResult.Fail("client_error", e.javaClass.simpleName, false)
        } finally {
            conn?.disconnect()
        }
    }
}
