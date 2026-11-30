// language: Kotlin, file: ExamApi.kt, target: Android 11+
package ru.bench.cdz

import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * API плеера ЦДЗ (uchebnik.mos.ru/webtests/exam/rest/secure).
 * Контракт снят из /exam/js/main.module_*.js — реальная сдача ответов.
 */
class ExamApi(private val cfg: Config, private val log: LogStore) {

    private val base: String get() = cfg.examBaseUrl.trimEnd('/')

    private fun headers(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val cookie = buildString {
            append("aupd_token=").append(cfg.bearer()).append("; ")
            append("aupd_current_role=").append(cfg.rolePair())
            if (cfg.contingentGuid.isNotBlank()) {
                append("; student_person_id=").append(cfg.contingentGuid)
            }
        }
        val m = mutableMapOf(
            "Cookie" to cookie,
            "Authorization" to "Bearer ${cfg.bearer()}",
            "X-Mes-Subsystem" to cfg.examSubsystem,
            "Accept-Language" to "ru",
            "Accept" to "application/json"
        )
        m.putAll(extra)
        return m
    }

    /** Извлекаем challenge id из ссылки на плеер или из ручного ввода. */
    fun challengeId(input: String): String {
        val v = input.trim()
        if (v.isDigitsOnly()) return v
        val patterns = listOf(
            Regex("""challenge[_-]?id[=/](\d+)""", RegexOption.IGNORE_CASE),
            Regex("""/challenge/(\d+)""", RegexOption.IGNORE_CASE),
            Regex("""challengeId[=:](\d+)""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(v)
            if (m != null) return m.groupValues[1]
        }
        return ""
    }

    private fun String.isDigitsOnly() = isNotEmpty() && all { it.isDigit() }

    /** POST /challenge/{id}/start-attempt → challenge_attempt_id */
    fun startAttempt(challengeId: String): String {
        val url = "$base/challenge/$challengeId/start-attempt"
        val body = JSONObject().put("challenge_id", challengeId).toString()
        val r = Http.call(
            "POST", url, body,
            headers(mapOf("Content-Type" to "application/json")),
            log, "EXAM_START"
        )
        if (r.code !in 200..299) throw RuntimeException("start-attempt HTTP ${r.code}: ${r.body.take(500)}")
        val o = JSONObject(r.body)
        val id = listOf("challenge_attempt_id", "attempt_id", "id")
            .firstNotNullOfOrNull { k -> o.opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "0" } }
            ?: throw RuntimeException("нет attempt id в ответе: ${r.body.take(500)}")
        log.meta("ATTEMPT", "challenge=$challengeId attempt=$id")
        return id
    }

    /** GET /challenge/{id}/assignments/my?attemptId=... */
    fun assignments(challengeId: String, attemptId: String): String {
        val url = "$base/challenge/$challengeId/assignments/my?attemptId=$attemptId"
        val r = Http.call("GET", url, null, headers(), log, "EXAM_ASSIGNMENTS")
        if (r.code !in 200..299) throw RuntimeException("assignments HTTP ${r.code}: ${r.body.take(500)}")
        return r.body
    }

    /** POST /challenge/task/answer — multipart/form-data с полем request (JSON). */
    fun submitAnswer(
        challengeTaskId: String,
        attemptId: String,
        answerType: String,
        userAnswer: JSONObject
    ): String {
        val url = "$base/challenge/task/answer"
        val keys = mutableListOf<String>()
        val ki = userAnswer.keys()
        while (ki.hasNext()) keys.add(ki.next())
        val answerObj = JSONObject().put("@answer_type", answerType)
        keys.forEach { k -> answerObj.put(k, userAnswer.opt(k)) }
        val payload = JSONObject()
            .put("challenge_task_id", challengeTaskId)
            .put("challenge_attempt_id", attemptId)
            .put("answer", answerObj)

        val boundary = "----CDZBoundary" + System.currentTimeMillis()
        val body = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Disposition: form-data; name=\"request\"\r\n")
            append("Content-Type: application/json\r\n\r\n")
            append(payload.toString()).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        val h = headers(
            mapOf("Content-Type" to "multipart/form-data; boundary=$boundary")
        )
        val r = Http.call("POST", url, body, h, log, "EXAM_ANSWER")
        log.meta(
            "ANSWER_SENT",
            "task=$challengeTaskId type=$answerType http=${r.code}",
            payload.toString()
        )
        if (r.code !in 200..299) throw RuntimeException("answer HTTP ${r.code}: ${r.body.take(500)}")
        return r.body
    }

    /** POST /challenge/{id}/complete_attempt */
    fun complete(challengeId: String): String {
        val url = "$base/challenge/$challengeId/complete_attempt"
        val body = JSONObject().put("challenge_id", challengeId).toString()
        val r = Http.call(
            "POST", url, body,
            headers(mapOf("Content-Type" to "application/json")),
            log, "EXAM_COMPLETE"
        )
        if (r.code !in 200..299) throw RuntimeException("complete HTTP ${r.code}: ${r.body.take(500)}")
        return r.body
    }

    /** GET /challenge/{id}/attempt/{attempt}/result */
    fun result(challengeId: String, attemptId: String): String {
        val url = "$base/challenge/$challengeId/attempt/$attemptId/result"
        val r = Http.call("GET", url, null, headers(), log, "EXAM_RESULT")
        return r.body
    }

    /** GET /challenge/task/answers?challenge_id=...&challenge_attempt_id=... */
    fun savedAnswers(challengeId: String, attemptId: String): String {
        val url = "$base/challenge/task/answers?challenge_id=$challengeId&challenge_attempt_id=$attemptId"
        val r = Http.call("GET", url, null, headers(), log, "EXAM_SAVED_ANSWERS")
        return r.body
    }
}
