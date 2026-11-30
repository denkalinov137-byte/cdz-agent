// language: Kotlin, file: FullDeanon.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Полный деанон: всё, что МЭШ отдаёт про профиль, класс, учителей, геймификацию и портфолио.
 */
class FullDeanon(private val cfg: Config, private val log: LogStore) {

    private val mobile get() = cfg.mesBaseUrl.trimEnd('/')
    private val school get() = cfg.schoolBaseUrl.trimEnd('/')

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

    private fun arr(raw: String): JSONArray {
        if (raw.trimStart().startsWith("[")) return JSONArray(raw)
        val o = JSONObject(raw)
        return o.optJSONArray("payload") ?: o.optJSONArray("content")
            ?: o.optJSONArray("response") ?: o.optJSONArray("items") ?: JSONArray()
    }

    private fun get(url: String, kind: String, extra: Map<String, String> = emptyMap()): String {
        val r = Http.call("GET", url, null, headers(extra), log, kind)
        if (r.code !in 200..299) log.meta(kind + "_ERR", "http=${r.code}", r.body.take(400))
        return r.body
    }

    private fun post(url: String, body: String, kind: String): String {
        val r = Http.call("POST", url, body, headers(mapOf("Content-Type" to "application/json")), log, kind)
        if (r.code !in 200..299) log.meta(kind + "_ERR", "http=${r.code}", r.body.take(400))
        return r.body
    }

    /** 1. Все дети профиля + ФИО, класс, школа, GUID. */
    fun family(): List<String> {
        val raw = get("$mobile/profile", "FD_FAMILY")
        val o = JSONObject(raw)
        val out = mutableListOf<String>()
        val children = o.optJSONArray("children") ?: JSONArray()
        for (i in 0 until children.length()) {
            val c = children.optJSONObject(i) ?: continue
            val name = "${first(c, "first_name")} ${first(c, "last_name")} ${first(c, "middle_name")}".trim()
            val school = c.optJSONObject("school")?.let { first(it, "name", "short_name") }.orEmpty()
            out.add("$name | класс ${first(c, "class_name")} | ${first(c, "contingent_guid")} | $school")
        }
        val me = o.optJSONObject("profile")
        if (me != null) out.add("Я: ${first(me, "first_name")} ${first(me, "last_name")} (id=${first(me, "id")})")
        return out
    }

    /** 2. Контакты одноклассника по personId (телефон/почта — если сервер отдаёт). */
    fun contacts(guid: String): String {
        val raw = get("$school/api/persondata/v1/persons/" + URLEncoder.encode(guid, "UTF-8"), "FD_CONTACTS")
        return runCatching {
            val o = JSONObject(raw)
            val p = o.optJSONObject("person") ?: o.optJSONObject("data") ?: o
            buildString {
                append("Имя: ${first(p, "firstName", "first_name")} ${first(p, "lastName", "last_name")}\n")
                append("Телефон: ${first(p, "phone", "mobile_phone", "phone_number")}\n")
                append("Почта: ${first(p, "email", "e_mail")}\n")
                append("Дата рождения: ${first(p, "birth_date", "birthday")}")
            }
        }.getOrDefault("Нет данных")
    }

    /** 3. Классный руководитель и школа. */
    fun schoolInfo(): String {
        val sid = first(JSONObject(get("$mobile/profile", "FD_PROFILE")), "school_id", "schoolId")
        if (sid.isBlank()) return "Школа не найдена в профиле"
        val raw = get("$mobile/school_info?student_id=${cfg.meshStudentId}&school_id=$sid", "FD_SCHOOL")
        return runCatching {
            val o = JSONObject(raw)
            buildString {
                append("Школа: ${first(o, "name", "short_name", "school_name")}\n")
                append("Классный руководитель: ${first(o, "head_teacher", "class_teacher", "form_master", "teacher_name")}")
            }
        }.getOrDefault("Нет данных")
    }

    /** 4. Учителя по предметам из расписания. */
    fun teachers(): List<String> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val out = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (d in 0..13) {
            val cal = java.util.Calendar.getInstance()
            cal.add(java.util.Calendar.DAY_OF_YEAR, d)
            val raw = get(
                "$mobile/lesson_schedule_items?student_id=${cfg.meshStudentId}" +
                    "&person_id=" + URLEncoder.encode(cfg.contingentGuid, "UTF-8") +
                    "&date=" + fmt.format(cal.time),
                "FD_SCHEDULE"
            )
            val list = arr(raw)
            for (i in 0 until list.length()) {
                val l = list.optJSONObject(i) ?: continue
                val subj = first(l, "subject_name", "subject")
                val t = l.optJSONObject("teacher")
                val name = if (t != null)
                    "${first(t, "first_name")} ${first(t, "last_name")} ${first(t, "middle_name")}".trim()
                else first(l, "teacher_name", "teacher")
                if (subj.isNotBlank() && name.isNotBlank() && seen.add(subj)) out.add("$subj — $name")
            }
        }
        return out
    }

    /** 5. Достижения и олимпиады одноклассника (портфолио). */
    fun portfolio(guid: String): String {
        val raw = get(
            school + "/api/portfolio/app/persons/" + URLEncoder.encode(guid, "UTF-8") + "/rewards/list",
            "FD_PORTFOLIO"
        )
        val list = arr(raw)
        if (list.length() == 0) return "Достижений нет или нет доступа"
        val out = mutableListOf<String>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            out.add("${first(o, "name", "title")} (${first(o, "date")})")
        }
        return out.joinToString("\n")
    }

    /** 6. Полный геймификационный профиль: звёзды, уровень, баланс. */
    fun gameProfile(guid: String): String {
        val raw = get(
            school + "/api/gamification/v1/profiles?personId=" + URLEncoder.encode(guid, "UTF-8"),
            "FD_GAMEPROFILE"
        )
        return runCatching {
            val o = JSONObject(raw)
            "${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}: " +
                "баланс ${first(o, "balance")}, потрачено ${first(o, "spentPoints")}, уровень ${first(o, "level")}"
        }.getOrDefault("Нет данных")
    }

    /** 7. Рейтинг звёзд 전체 класса с ФИО, уровнем и балансом. */
    fun fullStarsRating(): List<String> {
        if (cfg.classUid.isBlank()) return emptyList()
        val body = JSONObject()
            .put("filters", JSONObject().put("classUid", cfg.classUid))
            .put("pagination", JSONObject().put("pageNumber", 1).put("pageSize", 100))
            .toString()
        val raw = post(school + "/api/gamification/v1/persons/rating", body, "FD_STARS_ALL")
        val list = arr(raw)
        val out = mutableListOf<String>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val name = "${first(o, "firstName", "first_name")} ${first(o, "lastName", "last_name")}".trim()
            val prof = gameProfile(first(o, "gamificationId", "personId"))
            out.add("${first(o, "rating", "position")}. ${name.ifBlank { first(o, "gamificationId") }} — " +
                "${first(o, "spentPoints", "spent_points")} звёзд | $prof")
        }
        return out
    }

    /** 8. Профиль по id (роль, subsystem). */
    fun profileInfo(): String {
        val raw = get("$school/api/ej/acl/v1/mod-acl/users/profile_info", "FD_ROLE",
            mapOf("Partner-Source-Id" to "MOBILE"))
        return arr(raw).toString()
    }
}
