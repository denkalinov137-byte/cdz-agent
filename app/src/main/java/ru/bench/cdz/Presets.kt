// language: Kotlin, file: Presets.kt, target: Android 11+
package ru.bench.cdz

/**
 * Готовые настройки популярных «роутеров» (OpenAI-совместимых шлюзов).
 * Пользователь выбирает нужный по имени — остальное подставляется само.
 */
data class RouterPreset(
    val name: String,
    val mode: String,
    val baseUrl: String,
    val model: String,
    val provider: String = "opencode",
    val needKey: Boolean = true,
    val hint: String = ""
)

object Presets {
    val list = listOf(
        RouterPreset(
            name = "Orca Router (как у тебя)",
            mode = "openai",
            baseUrl = "https://api.orcarouter.ai/v1",
            model = "tencent/hy4-preview-free",
            needKey = true,
            hint = "Ключ начинается с sk-orca-…"
        ),
        RouterPreset(
            name = "OpenCode — бесплатные модели",
            mode = "opencode",
            baseUrl = "http://127.0.0.1:4096",
            model = "deepseek-v4.1-flash-free",
            provider = "opencode",
            needKey = false,
            hint = "Нужен запущенный opencode serve на телефоне/ПК"
        ),
        RouterPreset(
            name = "OpenAI / Console",
            mode = "openai",
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini",
            needKey = true,
            hint = "Ключ начинается с sk-…"
        ),
        RouterPreset(
            name = "DeepSeek",
            mode = "openai",
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
            needKey = true,
            hint = "Ключ с.deepseek"
        ),
        RouterPreset(
            name = "Другой роутер (всё вручную)",
            mode = "openai",
            baseUrl = "",
            model = "",
            needKey = true,
            hint = "Впиши Base URL и модель сам"
        )
    )

    fun indexFor(cfg: Config): Int {
        val i = list.indexOfFirst {
            it.mode == cfg.mode && it.baseUrl.equals(cfg.baseUrl, true) && it.model.equals(cfg.model, true)
        }
        return if (i >= 0) i else list.lastIndex
    }

    fun apply(cfg: Config, preset: RouterPreset) {
        cfg.mode = preset.mode
        cfg.baseUrl = preset.baseUrl
        cfg.model = preset.model
        cfg.provider = preset.provider
    }
}
