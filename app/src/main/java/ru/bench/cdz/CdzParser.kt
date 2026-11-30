// language: Kotlin, file: CdzParser.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONArray
import org.json.JSONObject

data class CdzOption(val id: String, val text: String, val image: String)

data class CdzTask(
    val id: String,
    val number: String,
    val text: String,
    val answerType: String,
    val options: List<CdzOption>,
    val matching: JSONObject?,
    val groupsData: JSONObject?,
    val gaps: JSONArray?,
    val tableData: JSONObject?,
    val raw: JSONObject
)

/**
 * Разбор JSON заданий плеера ЦДЗ. Логика переиспользована из JS-перехватчика
 * репозитория mesh_expressive (challenge_test_groups / challenge_tasks).
 */
object CdzParser {

    fun parse(body: String): List<CdzTask> {
        val trimmed = body.trim()
        val root = if (trimmed.startsWith("{")) JSONObject(body) else JSONObject().put("tasks", JSONArray(body))
        val groups = root.optJSONArray("challenge_test_groups")
            ?: root.optJSONArray("test_groups")
            ?: root.optJSONArray("groups")
        val out = mutableListOf<CdzTask>()

        if (groups != null) {
            for (g in 0 until groups.length()) {
                val go = groups.optJSONObject(g) ?: continue
                val tasks = go.optJSONArray("challenge_tasks")
                    ?: go.optJSONArray("tasks")
                    ?: JSONArray()
                for (i in 0 until tasks.length()) {
                    val t = tasks.optJSONObject(i) ?: continue
                    parseTask(t, out.size + 1)?.let { out.add(it) }
                }
            }
        }
        if (out.isEmpty()) {
            val flat = root.optJSONArray("challenge_tasks")
                ?: root.optJSONArray("tasks")
                ?: JSONArray()
            for (i in 0 until flat.length()) {
                val t = flat.optJSONObject(i) ?: continue
                parseTask(t, i + 1)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun parseTask(t: JSONObject, index: Int): CdzTask? {
        val id = first(t, "challenge_task_id", "task_id", "id")
        val ans = t.optJSONObject("answer")
        val type = first(t, "answerType", "answer_type")
            .ifBlank { ans?.optString("type").orEmpty() }
            .ifBlank { "answer/single" }
        val opts = mutableListOf<CdzOption>()
        val optArr = ans?.optJSONArray("options") ?: t.optJSONArray("options")
        if (optArr != null) {
            for (i in 0 until optArr.length()) {
                val o = optArr.optJSONObject(i) ?: continue
                opts.add(
                    CdzOption(
                        id = first(o, "id", "option_id"),
                        text = textOf(o),
                        image = first(o, "relative_url", "image_url", "preview_url", "file_url")
                    )
                )
            }
        }
        return CdzTask(
            id = id,
            number = first(t, "number", "task_number").ifBlank { index.toString() },
            text = textOf(t).ifBlank { ans?.optString("text").orEmpty() },
            answerType = type,
            options = opts,
            matching = ans?.optJSONObject("match") ?: t.optJSONObject("matching"),
            groupsData = ans?.optJSONObject("groups") ?: t.optJSONObject("groupsData"),
            gaps = ans?.optJSONArray("text_position") ?: t.optJSONArray("gaps"),
            tableData = ans?.optJSONObject("cells") ?: t.optJSONObject("tableData"),
            raw = t
        )
    }

    private fun first(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val s = v.toString().trim()
                if (s.isNotBlank()) return s
            }
        }
        return ""
    }

    private fun textOf(o: JSONObject): String {
        val direct = first(o, "text", "title", "question", "content", "name")
        if (direct.isNotBlank()) return direct
        val atomic = o.optJSONObject("atomic") ?: return ""
        return first(atomic, "text", "content", "title")
    }

    /** Один промпт на весь тест: модель возвращает JSON с ответами по id заданий. */
    fun prompt(tasks: List<CdzTask>): String = buildString {
        appendLine("Реши все задания теста ЦДЗ. Верни СТРОГО JSON без пояснений:")
        appendLine("{\"answers\":[{\"id\":\"<id задания>\",\"answer\":\"<ответ>\"}]}")
        appendLine("В поле answer:")
        appendLine("- answer/single: id правильного варианта из списка")
        appendLine("- answer/multiple: id вариантов через запятую")
        appendLine("- answer/number: число")
        appendLine("- answer/string: текст ответа")
        appendLine("- answer/order: id вариантов в правильном порядке через запятую")
        appendLine("- answer/match: JSON {\"id_левого\":[\"id_правого\"]}")
        appendLine("- answer/groups: JSON {\"id_группы\":[\"id_элемента\"]}")
        appendLine()
        tasks.forEach { t ->
            appendLine("--- ${t.number} [${t.answerType}] id=${t.id} ---")
            appendLine(t.text)
            t.options.forEachIndexed { i, o ->
                appendLine("  ${('a'.code + i).toChar()}) ${o.text} [id=${o.id}]")
            }
            if (t.matching != null) appendLine("  сопоставление: ${t.matching}")
            if (t.groupsData != null) appendLine("  группы: ${t.groupsData}")
            if (t.gaps != null) appendLine("  пропуски: ${t.gaps}")
            if (t.tableData != null) appendLine("  таблица: ${t.tableData}")
            appendLine()
        }
    }

    /** Ответ модели → map taskId → сырое значение ответа. */
    fun answers(reply: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val json = extractJson(reply) ?: return out
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return out
        val arr = root.optJSONArray("answers") ?: root.optJSONArray("tasks") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = first(o, "id", "task_id", "challenge_task_id", "number")
            if (id.isBlank()) continue
            val a = o.opt("answer") ?: o.opt("value") ?: continue
            out[id] = if (a is JSONObject || a is JSONArray) a.toString() else a.toString().trim()
        }
        return out
    }

    /** Сырой ответ → структура user_answer для /challenge/task/answer. */
    fun userAnswer(t: CdzTask, raw: String): JSONObject {
        val v = raw.trim().trim('"')
        return when {
            t.answerType.contains("single", true) ->
                JSONObject().put("id", resolveOption(t, v))

            t.answerType.contains("multiple", true) ->
                JSONObject().put("ids", JSONArray(split(v).map { resolveOption(t, it) }))

            t.answerType.contains("number", true) ->
                JSONObject().put("number", JSONArray().put(v))

            t.answerType.contains("string", true) ->
                JSONObject().put("string", JSONArray().put(v))

            t.answerType.contains("order", true) ->
                JSONObject().put("ids_order", JSONArray(split(v).map { resolveOption(t, it) }))

            t.answerType.contains("match", true) ->
                runCatching { JSONObject(v) }.getOrDefault(JSONObject())

            t.answerType.contains("groups", true) ->
                runCatching { JSONObject(v) }.getOrDefault(JSONObject())

            t.answerType.contains("grid", true) || t.answerType.contains("table", true) ->
                runCatching { JSONObject(v) }.getOrDefault(JSONObject())

            else -> runCatching { JSONObject(v) }.getOrDefault(JSONObject().put("string", JSONArray().put(v)))
        }
    }

    private fun extractJson(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until raw.length) {
            val c = raw[i]
            if (inStr) {
                when {
                    esc -> esc = false
                    c == '\\' -> esc = true
                    c == '"' -> inStr = false
                }
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return raw.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun split(v: String): List<String> =
        v.split(',', ';', '|').map { it.trim().trim('"', '[', ']') }.filter { it.isNotBlank() }

    private fun resolveOption(t: CdzTask, value: String): String {
        val v = value.trim()
        t.options.firstOrNull { it.id == v }?.let { return it.id }
        val letter = v.singleOrNull()?.lowercaseChar()
        if (letter != null && letter in 'a'..'z') {
            val idx = letter - 'a'
            if (idx in t.options.indices) return t.options[idx].id
        }
        val num = v.toIntOrNull()
        if (num != null) {
            if (num in t.options.indices) return t.options[num].id
            if (num in 1..t.options.size) return t.options[num - 1].id
        }
        t.options.firstOrNull { it.text.equals(v, true) }?.let { return it.id }
        return v
    }
}
