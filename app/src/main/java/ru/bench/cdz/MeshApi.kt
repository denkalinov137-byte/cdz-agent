// language: Kotlin, file: MeshApi.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class HttpResult(
    val code: Int,
    val body: String,
    val headers: Map<String, List<String>>,
    val ms: Long
) {
    fun location(): String? = headers.entries.firstOrNull { it.key.equals("Location", true) }
        ?.value?.firstOrNull()
}

/** Общий HTTP-клиент с полным логированием. */
internal object Http {
    fun call(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        log: LogStore,
        kind: String,
        followRedirects: Boolean = true
    ): HttpResult {
        val t0 = System.currentTimeMillis()
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = followRedirects
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        }
        val code = try {
            conn.responseCode
        } catch (e: Exception) {
            log.http(kind + "_err", method, url, headers, body, -1, e.toString(), System.currentTimeMillis() - t0)
            throw e
        }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val ms = System.currentTimeMillis() - t0
        log.http(kind, method, url, headers, body, code, raw, ms)
        return HttpResult(code, raw, conn.headerFields, ms)
    }
}

/**
 * Реальный API дневника МЭШ (заглушки из первой версии заменены).
 * Документация по путям/заголовкам: mesh_expressive (ametistik1337).
 */
class MeshApi(private val cfg: Config, private val log: LogStore) {

    private fun headers(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val m = mutableMapOf(
            "Authorization" to "Bearer ${cfg.bearer()}",
            "x-mes-subsystem" to "familymp",
            "Profile-Id" to cfg.meshProfileId.ifBlank { "0" },
            "client-type" to "diary-mobile",
            "Accept-Language" to "ru",
            "Accept" to "application/json"
        )
        m.putAll(extra)
        return m
    }

    /** Профиль: достаём profile id / student id / contingent guid и сохраняем в конфиг. */
    fun fetchProfile(): String {
        val url = cfg.mesBaseUrl.trimEnd('/') + "/profile"
        val r = Http.call("GET", url, null, headers(), log, "MESH_PROFILE")
        if (r.code !in 200..299) throw RuntimeException("MESH profile HTTP ${r.code}: ${r.body.take(500)}")
        try {
            val root = JSONObject(r.body)
            val profile = root.optJSONObject("profile") ?: root
            val child = (profile.optJSONArray("children")?.optJSONObject(0)
                ?: root.optJSONArray("children")?.optJSONObject(0))
                ?: profile

            val pid = firstOf(child, "id", "profile_id", "student_id")
            val sid = firstOf(child, "id", "student_id", "personId", "person_id")
            val guid = firstOf(child, "contingent_guid", "contingentGuid", "guid")
            val cuid = firstOf(child, "class_unit_id", "classUnitId")
            val cuuid = firstOf(child, "class_uid", "classUid")
            if (cfg.meshProfileId.isBlank() && pid.isNotBlank()) cfg.meshProfileId = pid
            if (cfg.meshStudentId.isBlank() && sid.isNotBlank()) cfg.meshStudentId = sid
            if (cfg.contingentGuid.isBlank() && guid.isNotBlank()) cfg.contingentGuid = guid
            if (cfg.classUnitId.isBlank() && cuid.isNotBlank()) cfg.classUnitId = cuid
            if (cfg.classUid.isBlank() && cuuid.isNotBlank()) cfg.classUid = cuuid
            log.meta("PROFILE", "profileId=${cfg.meshProfileId} studentId=${cfg.meshStudentId} guid=${cfg.contingentGuid} classUnit=$cuid classUid=$cuuid")
        } catch (e: Exception) {
            log.meta("PROFILE_PARSE_ERR", e.message ?: "?", r.body.take(1000))
        }
        return r.body
    }

    private fun firstOf(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val s = v.toString().trim()
                if (s.isNotBlank() && s != "0") return s
            }
        }
        return ""
    }

    /** Домашние задания за интервал дат. */
    fun getHomeworks(from: String, to: String): List<HwItem> {
        val url = cfg.mesBaseUrl.trimEnd('/') + "/homeworks/short" +
            "?student_id=" + cfg.meshStudentId.ifBlank { "0" } +
            "&from=$from&to=$to" +
            "&sort_column=date&sort_direction=asc"
        val r = Http.call("GET", url, null, headers(), log, "MESH_HOMEWORKS")
        if (r.code !in 200..299) throw RuntimeException("MESH homeworks HTTP ${r.code}: ${r.body.take(500)}")

        val arr = when {
            r.body.trimStart().startsWith("[") -> JSONArray(r.body)
            else -> {
                val o = JSONObject(r.body)
                o.optJSONArray("payload")
                    ?: o.optJSONArray("homeworks")
                    ?: o.optJSONArray("items")
                    ?: o.optJSONArray("content")
                    ?: o.optJSONObject("data")?.optJSONArray("items")
                    ?: JSONArray()
            }
        }
        val out = mutableListOf<HwItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val raw = o.toString()
            val mat = o.opt("materials_amount")
            val (uuid, urlHint) = extractMaterial(mat)
            val subject = firstOf(o, "subject_name", "subject", "discipline", "title")
            val title = firstOf(o, "description", "homework", "text", "title", "name")
            val date = firstOf(o, "date", "due_date", "start_date")
            val entryId = firstOf(o, "homework_entry_student_id", "entry_id", "id")
            val id = firstOf(o, "id", "homework_id", "homework_entry_student_id")
            val status = firstOf(o, "state", "status", "execution_status")
            val done = o.optBoolean("is_done") ||
                status.equals("done", true) || status.equals("completed", true)
            out.add(
                HwItem(
                    id = id,
                    title = title.ifBlank { "ЦДЗ" },
                    subject = subject,
                    date = date,
                    status = status,
                    isDone = done,
                    materialUuid = uuid,
                    entryId = entryId,
                    url = urlHint,
                    raw = raw
                )
            )
        }
        log.meta("HOMEWORKS", "загружено ${out.size}, с ЦДЗ ${out.count { it.hasDigitalTest }}")
        return out
    }

    private fun extractMaterial(mat: Any?): Pair<String, String> {
        if (mat == null) return "" to ""
        val text = mat.toString()
        try {
            if (text.trimStart().startsWith("[")) {
                val arr = JSONArray(text)
                // ЦДЗ = любой материал с uuid. Режим execute предпочитаем,
                // но homework_creation тоже может быть тестом в расписании.
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val mode = o.optString("selected_mode")
                    val uuids = o.optJSONArray("uuids")
                    if (uuids != null && uuids.length() > 0) {
                        val u = uuids.optString(0)
                        if (u.isNotBlank()) return u to ""
                    }
                    val direct = firstOf(o, "url", "link", "launch_url")
                    if (direct.isNotBlank()) return "" to direct
                }
            } else {
                val o = JSONObject(text)
                val u = firstOf(o, "uuid", "material_id", "materialId")
                if (u.isNotBlank()) return u to ""
            }
        } catch (e: Exception) {
            log.meta("MATERIAL_PARSE_ERR", e.message ?: "?", text.take(500))
        }
        return "" to ""
    }

    /** Получаем ссылку на плеер ЦДЗ через partners/v1/homeworks/launch. */
    fun launch(materialUuid: String, entryId: String): String? {
        if (materialUuid.isBlank()) return null
        val enc = URLEncoder.encode(materialUuid, "UTF-8")
        val endpoint = cfg.schoolBaseUrl.trimEnd('/') + "/" + cfg.ejPrefix.trim('/') +
            "/partners/v1/homeworks/launch"
        val token = cfg.bearer()
        val pids = listOfNotNull(
            cfg.meshProfileId.takeIf { it.isNotBlank() },
            cfg.meshStudentId.takeIf { it.isNotBlank() },
            cfg.jwtSub().takeIf { it.isNotBlank() }
        ).distinct().ifEmpty { listOf("0") }

        // Сервер иногда требует параметр content — перебираем вероятные значения.
        val queries = mutableListOf("material_id=$enc&homework_entry_id=$entryId")
        for (v in listOf("test", "material", "homework", "homework_creation", "execute", "task", "spec", "work", "true", "1")) {
            queries.add("material_id=$enc&homework_entry_id=$entryId&content=$v")
        }
        queries.add("material_id=$enc&work_id=$entryId")

        var lastCode = 0
        var lastBody = ""
        for (q in queries) {
            for (pid in pids) {
                val h = headers(
                    mapOf("x-mes-role" to "student", "Auth-Token" to token, "Profile-Id" to pid)
                )
                val r = Http.call("GET", "$endpoint?$q", null, h, log, "MESH_LAUNCH", followRedirects = false)
                lastCode = r.code
                lastBody = r.body
                val candidates = listOfNotNull(r.location()) + findUrls(r.body)
                val resolved = candidates.mapNotNull { normalizeLaunch(it) }.firstOrNull()
                if (!resolved.isNullOrBlank()) {
                    log.meta("LAUNCH", "material=$materialUuid entry=$entryId pid=$pid q=$q OK")
                    return resolved
                }
            }
        }
        // Обычные (не геймификационные) задания запускаются через универсальный launcher.
        val activity = "https://uchebnik.mos.ru/cms/materials/$materialUuid/launch"
        val launcherUrl = cfg.schoolBaseUrl.trimEnd('/') + "/api/launcher/v1/launch?activity_url=" +
            URLEncoder.encode(activity, "UTF-8")
        val h = headers(mapOf("x-mes-role" to "student", "Auth-Token" to token))
        val lr = Http.call("GET", launcherUrl, null, h, log, "MESH_LAUNCHER", followRedirects = false)
        val alt = (listOfNotNull(lr.location()) + findUrls(lr.body))
            .mapNotNull { normalizeLaunch(it) }.firstOrNull()
        if (!alt.isNullOrBlank()) {
            log.meta("LAUNCH", "через launcher: $alt")
            return followUchebnik(alt, token)
        }
        log.meta(
            "LAUNCH_ERR",
            "material=$materialUuid entry=$entryId http=$lastCode pid=${pids.joinToString("/")} launcher=${lr.code}",
            lastBody.take(1000)
        )
        return null
    }

    private fun unwrapActivityUrl(link: String): String {
        val i = link.indexOf("activity_url=")
        if (i < 0) return ""
        val raw = link.substring(i + "activity_url=".length).substringBefore("&")
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    /** Настоящие ссылки на материалы ЦДЗ из /api/family/materials/v1/additional_materials. */
    fun materialUrls(uuids: List<String>, entryId: String): List<String> {
        if (uuids.isEmpty()) return emptyList()
        val arr = JSONArray()
        uuids.forEach { u ->
            arr.put(
                JSONObject()
                    .put("uuid", u)
                    .put("selected_mode", "execute")
                    .put("purpose", "for_lesson")
                    .put("homework_entry_student_id", entryId)
            )
        }
        val body = JSONObject().put("materials", arr).toString()
        val url = cfg.schoolBaseUrl.trimEnd('/') + "/api/family/materials/v1/additional_materials"
        val h = headers(
            mapOf(
                "Content-Type" to "application/json",
                "x-mes-globalroleid" to "2"
            )
        )
        val r = Http.call("POST", url, body, h, log, "MESH_MATERIALS")
        if (r.code !in 200..299) {
            log.meta("MATERIALS_ERR", "http=${r.code}", r.body.take(800))
            return emptyList()
        }
        val out = mutableListOf<String>()
        try {
            val root = JSONObject(r.body)
            val groups = root.optJSONArray("additional_materials") ?: JSONArray()
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                val mg = g.optJSONArray("material_groups") ?: continue
                for (j in 0 until mg.length()) {
                    val mgroup = mg.optJSONObject(j) ?: continue
                    val mats = mgroup.optJSONArray("materials") ?: continue
                    for (k in 0 until mats.length()) {
                        val m = mats.optJSONObject(k) ?: continue
                        val urls = m.optJSONArray("urls") ?: continue
                        for (u in 0 until urls.length()) {
                            val uo = urls.optJSONObject(u) ?: continue
                            val link = firstOf(uo, "url", "link", "href")
                            if (link.isNotBlank()) {
                                val inner = unwrapActivityUrl(link)
                                if (inner.isNotBlank() && inner != link) out.add(inner)
                                out.add(link)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log.meta("MATERIALS_PARSE_ERR", e.message ?: "?", r.body.take(800))
        }
        log.meta("MATERIALS", "uuids=${uuids.size} urls=${out.size}", out.take(5).joinToString("\n"))
        return out
    }

    /** Идём по редиректам uchebnik с теми же cookie, пока не дойдём до challenge. */
    private fun followUchebnik(start: String, token: String): String {
        var cur = start
        val visited = mutableSetOf<String>()
        repeat(6) {
            if (!visited.add(cur)) return@repeat
            val cookie = buildString {
                append("aupd_token=").append(token).append("; ")
                append("aupd_current_role=").append(cfg.rolePair())
                if (cfg.contingentGuid.isNotBlank()) append("; student_person_id=").append(cfg.contingentGuid)
            }
            val h = mapOf(
                "Cookie" to cookie,
                "Authorization" to "Bearer $token",
                "Accept" to "text/html,application/json",
                "Accept-Language" to "ru"
            )
            val r = Http.call("GET", cur, null, h, log, "UCHEBNIK_FOLLOW", followRedirects = false)
            val urls = listOfNotNull(r.location()) + findUrls(r.body)
            val challenge = urls.firstOrNull { it.contains("challenge", true) }
            if (!challenge.isNullOrBlank()) {
                log.meta("UCHEBNIK", "дошли до challenge: $challenge")
                return challenge
            }
            val next = urls.firstOrNull { it.startsWith("https://uchebnik.mos.ru") || it.startsWith("https://school.mos.ru") }
                ?: return@repeat
            log.meta("UCHEBNIK_FOLLOW", "redirect ${r.code}: $next")
            cur = next
        }
        return cur
    }

    private fun findUrls(text: String): List<String> {
        val re = Regex("""https?://[^\s"'<>\\]+""")
        return re.findAll(text).map { it.value.trimEnd(',', ')', ']', '}') }.toList()
    }

    private fun normalizeLaunch(c: String): String? {
        val v = c.trim().removeSurrounding("\"")
        return when {
            v.startsWith("http://") || v.startsWith("https://") -> v
            v.startsWith("//") -> "https:$v"
            v.startsWith("/") -> cfg.schoolBaseUrl.trimEnd('/') + v
            else -> null
        }
    }
}
