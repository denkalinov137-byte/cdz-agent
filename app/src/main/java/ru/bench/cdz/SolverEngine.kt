// language: Kotlin, file: SolverEngine.kt, target: Android 11+
package ru.bench.cdz

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject

/**
 * Фоновый решатель ЦДЗ: МЭШ → launch → challenge → вопросы → ИИ → сдача ответов.
 * Каждый шаг пишется в LogStore.
 */
class SolverEngine(
    private val ctx: Context,
    private val cfg: Config,
    private val log: LogStore
) {
    @Volatile
    var running = false
        private set

    @Volatile
    var status = "idle"
        private set

    fun start(hw: HwItem) {
        if (running) return
        running = true
        status = "решаю ${hw.title}"
        log.meta("SOLVE_START", "hw=${hw.id} ${hw.subject} — ${hw.title}", hw.raw.take(2000))
        Thread({ loop(hw) }, "cdz-solver").start()
    }

    fun stop() {
        running = false
        status = "остановлено"
        log.meta("SOLVE_STOP", "по команде")
    }

    /** Бета-кнопка: показать сырой JSON заданий и готовый промпт. */
    fun fetchDebug(hw: HwItem, cb: (String, String) -> Unit) {
        Thread {
            try {
                val mesh = MeshApi(cfg, log)
                val exam = ExamApi(cfg, log)
                if (cfg.meshStudentId.isBlank()) mesh.fetchProfile()
                val launch = if (hw.materialUuid.isNotBlank())
                    mesh.launch(hw.materialUuid, hw.entryId)
                else hw.url.ifBlank { null }
                val cid = cfg.challengeId.ifBlank { exam.challengeId(launch.orEmpty()) }
                if (cid.isBlank()) throw RuntimeException("не найден challenge id (launch=${launch.orEmpty()})")
                val attempt = exam.startAttempt(cid)
                val raw = exam.assignments(cid, attempt)
                val tasks = CdzParser.parse(raw)
                val prompt = CdzParser.prompt(tasks)
                log.meta("DEBUG_TASKS", "challenge=$cid задач=${tasks.size}", raw.take(10000))
                log.meta("DEBUG_PROMPT", "промпт для нейросети", prompt.take(8000))
                Handler(Looper.getMainLooper()).post { cb(raw, prompt) }
            } catch (e: Exception) {
                log.meta("DEBUG_ERR", e.message ?: "?", e.stackTraceToString().take(2000))
                Handler(Looper.getMainLooper()).post { cb("ОШИБКА: ${e.message}", "") }
            }
        }.start()
    }

    private fun loop(hw: HwItem) {
        val mesh = MeshApi(cfg, log)
        val exam = ExamApi(cfg, log)
        val deadline = SystemClock.elapsedRealtime() + cfg.timeoutMin * 60_000L
        try {
            // 1. Профиль (если id не заданы вручную)
            if (cfg.meshProfileId.isBlank() || cfg.meshStudentId.isBlank()) {
                status = "читаю профиль"
                log.meta("SOLVE", "загружаю профиль МЭШ")
                mesh.fetchProfile()
            }

            // 2. Ссылка на плеер и challenge id
            status = "получаю задание"
            val launch = if (hw.materialUuid.isNotBlank()) {
                mesh.launch(hw.materialUuid, hw.entryId)
            } else hw.url.ifBlank { null }

            val challengeId = cfg.challengeId.ifBlank { exam.challengeId(launch.orEmpty()) }
            if (challengeId.isBlank()) {
                status = "нет challenge id"
                log.meta("SOLVE_ERR", "не удалось получить challenge id из launch=${launch.orEmpty()}")
                return
            }
            log.meta("CHALLENGE", "id=$challengeId url=${launch.orEmpty()}")

            // 3. Попытка
            status = "создаю попытку"
            val attemptId = exam.startAttempt(challengeId)

            // 4. Вопросы
            status = "загружаю вопросы"
            val rawAssignments = exam.assignments(challengeId, attemptId)
            val tasks = CdzParser.parse(rawAssignments)
            log.meta("TASKS", "вопросов=${tasks.size}", rawAssignments.take(4000))
            if (tasks.isEmpty()) {
                status = "вопросы не найдены"
                log.meta("SOLVE_ERR", "парсер не нашёл задания в ответе assignments")
                return
            }

            // 5. Один запрос к модели на весь тест
            status = "спрашиваю ИИ"
            val prompt = CdzParser.prompt(tasks)
            val brain: Brain = if (cfg.mode == "opencode") OpenCodeBrain(cfg) else OpenAIBrain(cfg)
            val reply = brain.ask(SYSTEM, prompt, null)
            log.step(1, challengeId.hashCode(), prompt, reply.text, reply.ms)
            log.meta("BRAIN_RAW", reply.text.take(4000), reply.raw.take(2000))

            val answers = CdzParser.answers(reply.text)
            log.meta("ANSWERS_PARSED", "разобрано ${answers.size}/${tasks.size}", answers.toString())

            // 6. Сдача каждого ответа
            var sent = 0
            for (t in tasks) {
                if (!running) break
                if (SystemClock.elapsedRealtime() >= deadline) {
                    status = "лимит времени"
                    log.meta("SOLVE", "лимит времени на задании ${t.id}")
                    break
                }
                val rawAnswer = answers[t.id]
                    ?: answers[t.number]
                    ?: ""
                if (rawAnswer.isBlank()) {
                    log.meta("ANSWER_SKIP", "task=${t.id} — ответ не найден")
                    continue
                }
                val userAnswer = CdzParser.userAnswer(t, rawAnswer)
                log.meta("ANSWER_BUILD", "task=${t.id} type=${t.answerType}", userAnswer.toString())
                try {
                    exam.submitAnswer(t.id, attemptId, t.answerType, userAnswer)
                    sent++
                } catch (e: Exception) {
                    log.meta("ANSWER_ERR", "task=${t.id}: ${e.message}")
                }
                SystemClock.sleep(350)
            }

            // 7. Завершаем попытку и читаем результат
            if (sent > 0 && running) {
                status = "завершаю попытку"
                val complete = exam.complete(challengeId)
                log.meta("COMPLETE", complete.take(2000))
                val result = exam.result(challengeId, attemptId)
                log.meta("RESULT", result.take(8000))
                status = "сдано $sent/${tasks.size}"
                log.meta("SOLVE_DONE", "challenge=$challengeId sent=$sent/${tasks.size}")
            } else {
                status = "нет сданных ответов"
                log.meta("SOLVE_EMPTY", "sent=$sent tasks=${tasks.size}")
            }
        } catch (e: Exception) {
            status = "ошибка: ${e.message}"
            log.meta("SOLVE_ERR", e.message ?: "?", e.stackTraceToString().take(4000))
        } finally {
            running = false
        }
    }

    companion object {
        val SYSTEM = """
Ты решаешь тест ЦДЗ МЭШ. Верни ТОЛЬКО JSON вида {"answers":[{"id":"...","answer":"..."}]}.
Никаких пояснений, markdown и лишнего текста.
Для answer/single и answer/multiple используй id вариантов, а не их текст.
Для answer/match и answer/groups используй JSON-объект.
""".trimIndent()
    }
}
