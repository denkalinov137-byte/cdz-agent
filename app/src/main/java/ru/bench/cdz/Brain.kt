// language: Kotlin, file: Brain.kt, target: Android 11+
package ru.bench.cdz

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * One request per screen state. Two implementations: OpenAI-compatible gateways
 * and an opencode serve instance (needed for free models).
 */
interface Brain {
    fun ask(system: String, user: String, image: android.graphics.Bitmap?): Reply

    data class Reply(val text: String, val ms: Long, val raw: String)
}

/**
 * OpenAI-compatible chat client. One request per screen state.
 * Works with any gateway: OpenCode Console, DeepSeek, a proxy, a local bridge.
 */
class OpenAIBrain(private val cfg: Config) : Brain {

    override fun ask(system: String, user: String, image: Bitmap?): Brain.Reply {
        val t0 = System.currentTimeMillis()

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))

        val content: Any = if (image != null) {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", user))
                .put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + jpeg(image)))
                )
        } else {
            user
        }
        messages.put(JSONObject().put("role", "user").put("content", content))

        val body = JSONObject()
            .put("model", cfg.model)
            .put("messages", messages)
            .put("temperature", 0.1)
            .put("max_tokens", 6000)

        val conn = (URL(cfg.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection)
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        if (cfg.apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")

        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        val ms = System.currentTimeMillis() - t0

        if (code !in 200..299) throw RuntimeException("HTTP $code: ${raw.take(400)}")

        val json = JSONObject(raw)
        val choice = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        var text = choice.optString("content")
        if (text.isBlank()) {
            // some gateways park the answer here
            text = json.optString("output_text", choice.optString("reasoning_content"))
        }
        return Brain.Reply(text, ms, raw)
    }

    private fun jpeg(bmp: Bitmap): String {
        val scaled = if (bmp.width > 1080) {
            val h = (bmp.height * 1080f / bmp.width).toInt()
            Bitmap.createScaledBitmap(bmp, 1080, h, true)
        } else bmp
        val bos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, bos)
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }
}
