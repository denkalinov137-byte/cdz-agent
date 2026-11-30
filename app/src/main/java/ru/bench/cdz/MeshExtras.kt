// language: Kotlin, file: MeshExtras.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Date

data class RankItem(
    val guid: String,
    val place: Int,
    val avg: Double,
    val status: String,
    val name: String,
    val isMe: Boolean
)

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

    /** Список предметов (id + название) из subject_marks/short. */
    fun subjectPairs(): List<Pair<Long, String>> {
        val url = "$mobile/subject_marks/short?student_id=${cfg.meshStudentId}"
        val r = Http.call("GET", url, null, headers(), log, "MESH_SUBJECTS")
        if (r.code !in 200..299) return emptyList()
        val out = mutableListOf<Pair<Long, String>>()
        val arr = payload(r.body)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = first(o, "subject_id", "id").toLongOrNull() ?: continue
            out.add(id to first(o, "subject_name", "subject"))
        }
        return out
    }

    /** Рассекреченный рейтинг класса: общий или по конкретному предмету. */
    fun classRank(subjectId: Long? = null) = classRank(subjectId, null)

    /** Сопоставляем анонимные personId (guid) с именами. */
    private fun resolveNames(guids: List<String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        // 1) Ученики класса: gamificationId → имя
        val gamifToName = mutableMapOf<String, String>()
        if (cfg.classUid.isNotBlank()) {
            val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/persons/search"
            val body = JSONObject().put("filters", JSONObject().put("classUid", cfg.classUid)).toString()
            val r = Http.call("POST", url, body, headers(mapOf("Content-Type" to "application/json")), log, "MESH_PERSONS_SEARCH")
            if (r.code in 200..299) {
                val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = "${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}".trim()
                    val gid = first(o, "gamificationId", "gamification_id")
                    if (name.isNotBlank() && gid.isNotBlank()) gamifToName[gid.lowercase()] = name
                }
            }
        }
        // 2) Для каждого guid профиль геймификации даёт имя и gamificationId
        guids.forEach { guid ->
            runCatching {
                val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/profiles?personId=" +
                    URLEncoder.encode(guid, "UTF-8")
                val r = Http.call("GET", url, null, headers(), log, "MESH_GAMIF_BY_GUID")
                if (r.code in 200..299 && r.body.trimStart().startsWith("{")) {
                    val o = JSONObject(r.body)
                    val name = "${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}".trim()
                    val gid = first(o, "gamificationId", "gamification_id")
                    if (name.isNotBlank()) out[guid.lowercase()] = name
                    else if (gid.isNotBlank() && gamifToName[gid.lowercase()] != null) {
                        out[guid.lowercase()] = gamifToName[gid.lowercase()]!!
                    }
                }
            }
            if (!out.containsKey(guid.lowercase())) {
                runCatching {
                    val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/persondata/v1/persons/" +
                        URLEncoder.encode(guid, "UTF-8")
                    val r = Http.call("GET", url, null, headers(), log, "MESH_PERSONDATA")
                    if (r.code in 200..299 && r.body.trimStart().startsWith("{")) {
                        val o = JSONObject(r.body)
                        val p = o.optJSONObject("person") ?: o.optJSONObject("data") ?: o
                        val name = "${first(p, "firstName", "first_name")} ${first(p, "lastName", "last_name")}".trim()
                        if (name.isNotBlank()) out[guid.lowercase()] = name
                    }
                }
            }
        }
        log.meta("DEANON", "guid=${guids.size} имен=${out.size}")
        return out
    }

    /** Одноклассники: guid → имя (через persons/search). */
    fun classmates(): List<Pair<String, String>> {
        if (cfg.classUid.isBlank()) return emptyList()
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/persons/search"
        val body = JSONObject().put("filters", JSONObject().put("classUid", cfg.classUid)).toString()
        val r = Http.call("POST", url, body, headers(mapOf("Content-Type" to "application/json")), log, "MESH_CLASSMATES")
        if (r.code !in 200..299) return emptyList()
        val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val guid = first(o, "gamificationId", "id", "personId")
            val name = "${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}".trim()
            if (guid.isNotBlank() && name.isNotBlank()) out.add(guid to name)
        }
        log.meta("CLASSMATES", "найдено ${out.size}")
        return out
    }

    /** Фото по userUuid (personId часто совпадает). */
    fun avatar(guid: String): String? {
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/avatarmanagement/v1/" +
            URLEncoder.encode(guid, "UTF-8")
        val r = Http.call("GET", url, null, headers(), log, "MESH_AVATAR")
        if (r.code !in 200..299) return null
        val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
        val o = (0 until arr.length()).map { arr.optJSONObject(it) }
            .firstOrNull { it?.optBoolean("default") == true } ?: arr.optJSONObject(0)
        return o?.let { first(it, "url", "file_url", "link") }.takeIf { !it.isNullOrBlank() }
    }

    /** Рейтинг по звёздам с именами. */
    fun starsRating(): List<String> {
        if (cfg.classUid.isBlank()) return emptyList()
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/persons/rating"
        val body = JSONObject()
            .put("filters", JSONObject().put("classUid", cfg.classUid))
            .put("pagination", JSONObject().put("pageNumber", 1).put("pageSize", 50))
            .toString()
        val r = Http.call("POST", url, body, headers(mapOf("Content-Type" to "application/json")), log, "MESH_STARS_RATING")
        if (r.code !in 200..299) return emptyList()
        val o = JSONObject(r.body)
        val arr = o.optJSONArray("content") ?: o.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val name = "${first(it, "firstName", "first_name")} ${first(it, "lastName", "last_name")}".trim()
            out.add("${first(it, "rating", "position")}. ${name.ifBlank { first(it, "gamificationId") }} — ${first(it, "spentPoints", "spent_points")} звёзд")
        }
        return out
    }

    /** Рейтинг на конкретную дату (по уроку). */
    fun classRankWithDate(date: String): List<RankItem> = classRank(null, date)

    fun classRank(subjectId: Long?, date: String? = null): List<RankItem> {
        var url = cfg.schoolBaseUrl.trimEnd('/') + "/api/ej/rating/v1/rank/class" +
            "?personId=" + URLEncoder.encode(cfg.contingentGuid, "UTF-8") +
            "&classUnitId=" + cfg.classUnitId +
            "&date=" + (date ?: java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
        if (subjectId != null) url += "&subjectId=$subjectId"
        val r = Http.call("GET", url, null, headers(), log, "MESH_RANK_CLASS")
        if (r.code !in 200..299) {
            log.meta("RANK_ERR", "http=${r.code}", r.body.take(500))
            return emptyList()
        }
        val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
        val names = resolveNames((0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> first(o, "personId", "person_id") } })
        val out = mutableListOf<RankItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val guid = first(o, "personId", "person_id")
            val rk = o.optJSONObject("rank") ?: o
            val me = guid.equals(cfg.contingentGuid, true)
            out.add(
                RankItem(
                    guid = guid,
                    place = first(rk, "rankPlace", "rank_place").toIntOrNull() ?: 0,
                    avg = first(rk, "averageMarkFive", "average_mark_five", "averageMark").toDoubleOrNull() ?: 0.0,
                    status = first(rk, "rankStatus", "rank_status"),
                    name = if (me) "Вы" else names[guid.lowercase()].orEmpty(),
                    isMe = me
                )
            )
        }
        log.meta("RANK_CLASS", "subject=$subjectId date=$date участников=${out.size}")
        return out.sortedBy { if (it.place > 0) it.place else 9999 }
    }

    /** Именинники класса. */
    fun birthdays(): List<String> {
        if (cfg.classUid.isBlank()) return emptyList()
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/gamification/v1/persons/search"
        val body = JSONObject().put("filters", JSONObject().put("classUid", cfg.classUid)).toString()
        val r = Http.call("POST", url, body, headers(mapOf("Content-Type" to "application/json")), log, "MESH_BIRTHDAYS")
        if (r.code !in 200..299) return emptyList()
        val arr = if (r.body.trimStart().startsWith("[")) JSONArray(r.body) else JSONArray()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("isBirthdayToday")) {
                out.add("${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}".trim())
            }
        }
        return out
    }

    /** Распределение оценок по классу: идём по своим оценкам и читаем class_results. */
    fun classDistribution(): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        val to = Date()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -30)
        val url = "$mobile/marks?student_id=${cfg.meshStudentId}&from=${fmt.format(cal.time)}&to=${fmt.format(to)}"
        val r = Http.call("GET", url, null, headers(), log, "MESH_MARKS_FOR_DIST")
        if (r.code !in 200..299) return "Не удалось получить оценки"
        val arr = payload(r.body)
        val sb = StringBuilder("Как класс справился с заданиями:\n\n")
        var found = 0
        for (i in 0 until arr.length()) {
            val mark = arr.optJSONObject(i) ?: continue
            val id = first(mark, "id")
            if (id.isBlank() || found >= 5) continue
            val d = Http.call("GET", "$mobile/marks/$id?person_id=${cfg.contingentGuid}", null, headers(), log, "MESH_MARK_DETAIL")
            if (d.code !in 200..299) continue
            val o = JSONObject(d.body)
            val cr = o.optJSONObject("class_results") ?: continue
            val dist = cr.optJSONArray("marks_distributions") ?: continue
            sb.append("${first(mark, "subject_name", "subject")} ${first(mark, "date")}:\n")
            for (j in 0 until dist.length()) {
                val x = dist.optJSONObject(j) ?: continue
                val markValue = x.optJSONObject("mark_value")
                val value = markValue?.keys()?.next().orEmpty()
                sb.append("  оценка $value — ${first(x, "percentage_of_students")}% класса\n")
            }
            sb.appendLine()
            found++
        }
        return if (found == 0) "МЭШ не отдаёт распределение по этим оценкам" else sb.toString()
    }

    /** Турникеты: посещения одноклассников. */
    fun visits(): List<String> {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        val to = Date()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -7)
        val from = fmt.format(cal.time)
        val until = fmt.format(to)
        val out = mutableListOf<String>()
        for ((guid, name) in classmates().take(10)) {
            val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/pass/entrances/v1/visit_durations" +
                "?personId=" + URLEncoder.encode(guid, "UTF-8") + "&from=$from&to=$until"
            val r = Http.call("GET", url, null, headers(), log, "MESH_VISITS")
            if (r.code !in 200..299) continue
            val o = JSONObject(r.body)
            val arr = o.optJSONArray("payload") ?: JSONArray()
            var last = ""
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                last = "${first(d, "date")} ${first(d, "visits")}"
            }
            if (last.isNotBlank()) out.add("$name: $last")
        }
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
