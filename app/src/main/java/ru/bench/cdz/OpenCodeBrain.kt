// language: Kotlin, file: OpenCodeBrain.kt, target: Android 11+
package ru.bench.cdz

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Talks to `opencode serve` over HTTP. Required for free models, which the Console
 * gateway refuses to serve to external clients.
 *
 * Start the server on the PC/phone that owns the opencode config:
 *   opencode serve --port 4096 --hostname 0.0.0.0
 * then point baseUrl here at http://<host>:4096
 */
class OpenCodeBrain(private val cfg: Config) : Brain {

    private var sessionId: String? = null
    private var baseline = 0

    override fun ask(system: String, user: String, image: Bitmap?): Brain.Reply {
        val t0 = System.currentTimeMillis()
        val base = cfg.baseUrl.trimEnd('/')
        val sid = ensureSession(base)
        baseline = countAssistant(base, sid)

        val prompt = system + "\n\n" + user
        post("$base/api/session/$sid/prompt",
            JSONObject().put("parts", JSONArray().put(
                JSONObject().put("type", "text").put("text", prompt)
            )).toString())

        val reply = poll(base, sid, t0)
        return Brain.Reply(reply, System.currentTimeMillis() - t0, messages(base, sid).toString())
    }

    private fun ensureSession(base: String): String {
        sessionId?.let { return it }
        val raw = post("$base/api/session", "{}")
        val id = runCatching {
            val o = JSONObject(raw)
            o.optString("id").ifBlank { o.optString("sessionID") }.ifBlank { o.optString("sessionId") }
        }.getOrDefault("")
        if (id.isBlank()) throw RuntimeException("opencode: нет id сессии: ${raw.take(300)}")
        // pin the model to this session
        runCatching {
            post("$base/api/session/$id/model",
                JSONObject().put("providerID", cfg.provider).put("modelID", cfg.model).toString())
        }
        sessionId = id
        return id
    }

    private fun poll(base: String, sid: String, t0: Long): String {
        val deadline = System.currentTimeMillis() + 120_000
        var last = ""
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(1500)
            val msgs = messages(base, sid)
            val assistants = msgs.filter { it.first == "assistant" }.map { it.second }
            if (assistants.size > baseline && assistants.last().isNotBlank()) {
                val candidate = assistants.last()
                Thread.sleep(1500)
                val msgs2 = messages(base, sid)
                val last2 = msgs2.filter { it.first == "assistant" }.map { it.second }.lastOrNull().orEmpty()
                if (last2 == candidate) return candidate
            }
            if (assistants.isNotEmpty()) last = assistants.last()
        }
        if (last.isNotBlank()) return last
        throw RuntimeException("opencode: таймаут ожидания ответа")
    }

    private fun countAssistant(base: String, sid: String): Int =
        messages(base, sid).count { it.first == "assistant" }

    private fun messages(base: String, sid: String): List<Pair<String, String>> {
        val raw = get("$base/api/session/$sid/message")
        val arr = when {
            raw.trim().startsWith("[") -> org.json.JSONArray(raw)
            else -> {
                val o = org.json.JSONObject(raw)
                o.optJSONArray("messages") ?: o.optJSONArray("items") ?: o.optJSONArray("data") ?: org.json.JSONArray()
            }
        }
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val role = m.optString("role").ifBlank { m.optString("author") }
            val parts = m.optJSONArray("parts")
            val text = if (parts != null) buildString {
                for (j in 0 until parts.length()) {
                    val p = parts.optJSONObject(j)
                    if (p?.optString("type") == "text") append(p.optString("text"))
                }
            } else m.optString("content").ifBlank { m.optString("text") }
            out.add(role to text)
        }
        return out
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private fun post(url: String, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw RuntimeException("opencode HTTP $code: ${raw.take(400)}")
        return raw
    }
}
