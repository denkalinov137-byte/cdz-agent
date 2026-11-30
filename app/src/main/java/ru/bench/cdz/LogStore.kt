// language: Kotlin, file: LogStore.kt, target: Android 11+
package ru.bench.cdz

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Полный протокол: запросы/ответы МЭШ и плеера, промпты, ответы модели, действия.
 * Один JSONL-файл на запуск приложения, не усекается.
 */
class LogStore(ctx: Context) {

    private val dir = File(ctx.filesDir, "logs").apply { mkdirs() }
    val file: File

    init {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        file = File(dir, "run-$ts.jsonl")
    }

    @Synchronized
    fun append(o: JSONObject) {
        if (!o.has("t")) o.put("t", SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()))
        file.appendText(o.toString() + "\n")
    }

    fun step(n: Int, hash: Int, prompt: String, reply: String, ms: Long) {
        append(
            JSONObject()
                .put("k", "step").put("n", n).put("hash", hash).put("ms", ms)
                .put("prompt", prompt).put("reply", reply)
        )
    }

    fun meta(kind: String, text: String, extra: String? = null) {
        val o = JSONObject().put("k", kind).put("v", text)
        if (extra != null) o.put("x", extra)
        append(o)
    }

    /**
     * Полная запись HTTP-обмена. Секреты маскируются, но длина и начало видны.
     */
    fun http(
        kind: String,
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        code: Int,
        response: String?,
        ms: Long
    ) {
        val hs = JSONObject()
        headers.forEach { (k, v) -> hs.put(k, mask(k, v)) }
        val o = JSONObject()
            .put("k", kind)
            .put("method", method)
            .put("url", url)
            .put("headers", hs)
            .put("body", body ?: "")
            .put("code", code)
            .put("response", response ?: "")
            .put("ms", ms)
        append(o)
    }

    private fun mask(key: String, value: String): String {
        if (value.isBlank()) return value
        val secret = key.equals("Authorization", true) ||
            key.equals("Auth-Token", true) ||
            key.equals("Cookie", true) ||
            key.contains("token", true) ||
            key.contains("key", true)
        if (!secret) return value
        return if (value.length <= 16) "***" else value.take(12) + "…(" + value.length + ")"
    }

    /** human-readable dump for the log screen; never truncated */
    fun pretty(): String {
        if (!file.exists()) return "логов ещё нет"
        val sb = StringBuilder()
        file.forEachLine { line ->
            if (line.isBlank()) return@forEachLine
            val o = runCatching { JSONObject(line) }.getOrNull()
            if (o == null) { sb.append(line).append('\n'); return@forEachLine }
            sb.append(o.optString("t")).append("  ")
            when (o.optString("k")) {
                "step" -> {
                    sb.append("ШАГ ").append(o.optInt("n"))
                        .append("  ").append(o.optLong("ms")).append(" мс\n")
                        .append("  модель увидела:\n").append(indent(o.optString("prompt")))
                        .append("\n  модель ответила:\n").append(indent(o.optString("reply")))
                        .append("\n\n")
                }
                "http", "http_err" -> {
                    sb.append(o.optString("k").uppercase(Locale.US)).append(" ")
                        .append(o.optString("method")).append(" ")
                        .append(o.optString("url")).append("\n")
                        .append("  code=").append(o.optInt("code"))
                        .append("  ms=").append(o.optLong("ms")).append("\n")
                        .append("  headers:\n").append(indent(o.optJSONObject("headers")?.toString(2).orEmpty()))
                        .append("\n  body:\n").append(indent(o.optString("body")))
                        .append("\n  response:\n").append(indent(o.optString("response")))
                        .append("\n\n")
                }
                else -> {
                    sb.append(o.optString("k")).append("  ").append(o.optString("v"))
                    val x = o.optString("x")
                    if (x.isNotBlank()) sb.append('\n').append(indent(x))
                    sb.append('\n')
                }
            }
        }
        return sb.toString()
    }

    private fun indent(s: String): String =
        s.lines().joinToString("\n") { "    $it" }
}
