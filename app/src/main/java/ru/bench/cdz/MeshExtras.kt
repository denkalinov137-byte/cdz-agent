// language: Kotlin, file: MeshExtras.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Дополнительные возможности МЭШ API, разобраные из mesh_expressive. */
class MeshExtras(private val cfg: Config, private val log: LogStore) {

    private val mobile get() = cfg.mesBaseUrl.trimEnd('/')

    private fun headers(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val m = mutableMapOf(
            "Authorization" to "Bearer ${cfg.bearer()}",
            "Auth-Token" to cfg.bearer(),
            "x-mes-subsystem" to "familymp",
            "Profile-Id" to cfg.meshProfileId.ifBlank { "0" },
            "client-type" to "diary-mobile",
            "Accept-Language" to "ru",
            "Accept" to "application/json"
        )
        m.putAll(extra)
        return m
    }

    private fun payload(raw: String): JSONArray {
        val t = raw.trim()
        if (t.startsWith("[")) return JSONArray(raw)
        val o = JSONObject(raw)
        return o.optJSONArray("payload")
            ?: o.optJSONArray("items")
            ?: o.optJSONArray("content")
            ?: JSONArray()
    }

    /** Оценки за интервал. */
    fun marks(from: String, to: String): List<String> {
        val url = "$mobile/marks?student_id=${cfg.meshStudentId}&from=$from&to=$to"
        val r = Http.call("GET", url, null, headers(), log, "MESH_MARKS")
        if (r.code !in 200..299) throw RuntimeException("marks HTTP ${r.code}: ${r.body.take(300)}")
        val out = mutableListOf<String>()
        val arr = payload(r.body)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val v = first(o, "value", "mark")
            if (v.isNotBlank()) out.add("${first(o, "date", "created_at")}: ${v} (${first(o, "subject_name", "subject")})")
        }
        log.meta("MARKS", "получено ${out.size}")
        return out
    }

    /** Средние баллы по предметам. */
    fun subjectMarks(): List<Pair<String, String>> {
        val url = "$mobile/subject_marks/short?student_id=${cfg.meshStudentId}"
        val r = Http.call("GET", url, null, headers(), log, "MESH_SUBJECT_MARKS")
        if (r.code !in 200..299) throw RuntimeException("subject_marks HTTP ${r.code}")
        val out = mutableListOf<Pair<String, String>>()
        val arr = payload(r.body)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(first(o, "subject_name", "subject") to first(o, "average", "avg", "fixed_value"))
        }
        log.meta("SUBJECT_MARKS", "предметов ${out.size}")
        return out
    }

    /** Краткий рейтинг в классе/параллели. */
    fun rating(): String {
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/ej/rating/v1/rank/rankShort?personId=${cfg.contingentGuid}" +
            "&beginDate=" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) +
            "&endDate=" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val r = Http.call("GET", url, null, headers(), log, "MESH_RATING")
        return r.body.take(2000)
    }

    /** Профиль геймификации → id для поиска заданий за звёзды. */
    fun gamificationId(): String {
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/profiles?personId=" +
            URLEncoder.encode(cfg.contingentGuid, "UTF-8")
        val r = Http.call("GET", url, null, headers(), log, "MESH_GAMIF_PROFILE")
        if (r.code !in 200..299) return ""
        val o = JSONObject(r.body)
        return first(o, "id", "gamificationId", "gamification_id")
    }

    /** Задания за звёзды — у них есть materialId и они запускаются через launch. */
    fun works(): List<Triple<String, String, String>> {
        val gid = gamificationId()
        if (gid.isBlank()) return emptyList()
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/profiles/$gid/works/search"
        val body = JSONObject()
            .put("pagination", JSONObject().put("pageNumber", 1).put("pageSize", 50))
            .put("filters", JSONObject().put("states", JSONArray().put("ACCESSIBLE")))
            .toString()
        val r = Http.call(
            "POST", url, body,
            headers(mapOf("Content-Type" to "application/json")), log, "MESH_WORKS"
        )
        if (r.code !in 200..299) return emptyList()
        val out = mutableListOf<Triple<String, String, String>>()
        val arr = payload(r.body)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = first(o, "id")
            val title = first(o, "name", "title")
            val material = o.optJSONArray("materials")?.optJSONObject(0)?.let { first(it, "externalId", "id") }.orEmpty()
            if (id.isNotBlank()) out.add(Triple(id, title, material))
        }
        log.meta("WORKS", "заданий ${out.size} (с материалом ${out.count { it.third.isNotBlank() }})")
        return out
    }

    /** Отметить домашнее задание выполненным. */
    fun markDone(entryId: String): Boolean {
        val url = "$mobile/homeworks/$entryId/done"
        val r = Http.call("POST", url, null, headers(), log, "MESH_MARK_DONE")
        log.meta("MARK_DONE", "entry=$entryId http=${r.code}")
        return r.code in 200..299
    }

    /** Расписание на дату. */
    fun schedule(date: String): List<String> {
        val url = "$mobile/lesson_schedule_items?student_id=${cfg.meshStudentId}" +
            "&person_id=${URLEncoder.encode(cfg.contingentGuid, "UTF-8")}&date=$date"
        val r = Http.call("GET", url, null, headers(), log, "MESH_SCHEDULE")
        if (r.code !in 200..299) return emptyList()
        val out = mutableListOf<String>()
        val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add("${first(o, "begin_time", "start_time")} — ${first(o, "subject_name", "subject")}")
        }
        return out
    }

    private fun first(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val s = v.toString().trim()
                if (s.isNotBlank() && s != "0") return s
            }
        }
        return ""
    }
}
