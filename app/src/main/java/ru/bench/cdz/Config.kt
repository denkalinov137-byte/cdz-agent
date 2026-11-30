// language: Kotlin, file: Config.kt, target: Android 11+
package ru.bench.cdz

import android.content.Context
import android.util.Base64
import org.json.JSONObject

class Config(ctx: Context) {
    private val p = ctx.getSharedPreferences("cdz", Context.MODE_PRIVATE)

    // ---------- МЭШ / mos.ru ----------
    var mesBaseUrl: String
        get() = p.getString("mesBaseUrl", "https://school.mos.ru/api/family/mobile/v1") ?: "https://school.mos.ru/api/family/mobile/v1"
        set(v) { p.edit().putString("mesBaseUrl", v).apply() }

    var schoolBaseUrl: String
        get() = p.getString("schoolBaseUrl", "https://school.mos.ru") ?: "https://school.mos.ru"
        set(v) { p.edit().putString("schoolBaseUrl", v).apply() }

    var ejPrefix: String
        get() = p.getString("ejPrefix", "api/ej") ?: "api/ej"
        set(v) { p.edit().putString("ejPrefix", v).apply() }

    var mesToken: String
        get() = p.getString("mesToken", "") ?: ""
        set(v) { p.edit().putString("mesToken", v).apply() }

    var meshProfileId: String
        get() = p.getString("meshProfileId", "") ?: ""
        set(v) { p.edit().putString("meshProfileId", v).apply() }

    var meshStudentId: String
        get() = p.getString("meshStudentId", "") ?: ""
        set(v) { p.edit().putString("meshStudentId", v).apply() }

    var contingentGuid: String
        get() = p.getString("contingentGuid", "") ?: ""
        set(v) { p.edit().putString("contingentGuid", v).apply() }

    var classUnitId: String
        get() = p.getString("classUnitId", "") ?: ""
        set(v) { p.edit().putString("classUnitId", v).apply() }

    var classUid: String
        get() = p.getString("classUid", "") ?: ""
        set(v) { p.edit().putString("classUid", v).apply() }

    var mesRoleId: String
        get() = p.getString("mesRoleId", "2:1") ?: "2:1"
        set(v) { p.edit().putString("mesRoleId", v).apply() }

    // Ручной challenge id — для отладки, если автозапуск не нашёл id из ДЗ
    var challengeId: String
        get() = p.getString("challengeId", "") ?: ""
        set(v) { p.edit().putString("challengeId", v).apply() }

    // ---------- Экзаменационный API (плеер ЦДЗ) ----------
    var examBaseUrl: String
        get() = p.getString("examBaseUrl", "https://uchebnik.mos.ru/webtests/exam/rest/secure") ?: "https://uchebnik.mos.ru/webtests/exam/rest/secure"
        set(v) { p.edit().putString("examBaseUrl", v).apply() }

    var examSubsystem: String
        get() = p.getString("examSubsystem", "testw") ?: "testw"
        set(v) { p.edit().putString("examSubsystem", v).apply() }

    // ---------- Провайдер модели ----------
    var mode: String
        get() = p.getString("mode", "openai") ?: "openai"
        set(v) { p.edit().putString("mode", v).apply() }

    var provider: String
        get() = p.getString("provider", "opencode") ?: "opencode"
        set(v) { p.edit().putString("provider", v).apply() }

    var baseUrl: String
        get() = p.getString("baseUrl", "https://opencode.ai/inference/openai/v1") ?: "https://opencode.ai/inference/openai/v1"
        set(v) { p.edit().putString("baseUrl", v).apply() }

    var apiKey: String
        get() = p.getString("apiKey", "") ?: ""
        set(v) { p.edit().putString("apiKey", v).apply() }

    var model: String
        get() = p.getString("model", "deepseek-v4.1-flash-free") ?: "deepseek-v4.1-flash-free"
        set(v) { p.edit().putString("model", v).apply() }

    var timeoutMin: Int
        get() = p.getInt("timeoutMin", 10)
        set(v) { p.edit().putInt("timeoutMin", v).apply() }

    /** Значение для заголовка X-Mes-RoleId / cookie aupd_current_role. */
    fun rolePair(): String = mesRoleId.ifBlank { "2:1" }

    fun bearer(): String = mesToken.trim().removePrefix("Bearer ").trim()

    /** sub из JWT МЭШ — часто используется как Profile-Id при запуске задания. */
    fun jwtSub(): String {
        val t = bearer()
        val parts = t.split('.')
        if (parts.size < 2) return ""
        return try {
            val bytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            JSONObject(String(bytes, Charsets.UTF_8)).optString("sub")
        } catch (_: Exception) {
            ""
        }
    }
}
