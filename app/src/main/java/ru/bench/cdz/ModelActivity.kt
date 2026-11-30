// language: Kotlin, file: ModelActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.os.Bundle
import android.widget.*

class ModelActivity : Activity() {

    private val cfg get() = (application as App).cfg
    private val log get() = (application as App).log

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 30)
        }
        root.addView(TextView(this).apply {
            text = "Настройка нейросети"; textSize = 18f; setPadding(0, 0, 0, 16)
        })

        val modes = arrayOf("OpenAI-шлюз (API ключ / Console)", "OpenCode сервер (бесплатные модели)")
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@ModelActivity, android.R.layout.simple_spinner_item, modes)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(if (cfg.mode == "opencode") 1 else 0)
        }
        root.addView(modeSpinner)

        root.addView(TextView(this).apply { text = "Base URL"; textSize = 12f; setPadding(0, 12, 0, 4) })
        val baseUrl = EditText(this).apply { setText(cfg.baseUrl); textSize = 13f }
        root.addView(baseUrl)

        root.addView(TextView(this).apply { text = "API ключ (для OpenAI-шлюза)"; textSize = 12f; setPadding(0, 12, 0, 4) })
        val apiKey = EditText(this).apply { setText(cfg.apiKey); textSize = 13f }
        root.addView(apiKey)

        root.addView(TextView(this).apply { text = "Provider (для OpenCode)"; textSize = 12f; setPadding(0, 12, 0, 4) })
        val provider = EditText(this).apply { setText(cfg.provider); textSize = 13f }
        root.addView(provider)

        root.addView(TextView(this).apply { text = "Модель"; textSize = 12f; setPadding(0, 12, 0, 4) })
        val model = EditText(this).apply { setText(cfg.model); textSize = 13f }
        root.addView(model)

        val status = TextView(this).apply { textSize = 12f; setPadding(0, 12, 0, 4) }
        root.addView(status)

        val save = {
            cfg.mode = if (modeSpinner.selectedItemPosition == 1) "opencode" else "openai"
            cfg.baseUrl = baseUrl.text.toString().trim()
            cfg.apiKey = apiKey.text.toString().trim()
            cfg.provider = provider.text.toString().trim()
            cfg.model = model.text.toString().trim()
        }

        root.addView(Button(this).apply {
            text = "Сохранить"; textSize = 14f
            setOnClickListener { save(); finish() }
        })

        root.addView(Button(this).apply {
            text = "Проверить模型和 ключ"; textSize = 14f
            setOnClickListener {
                save()
                status.text = "проверяю…"
                Thread {
                    try {
                        val brain: Brain = if (cfg.mode == "opencode") OpenCodeBrain(cfg) else OpenAIBrain(cfg)
                        val reply = brain.ask("Ты тест. Ответь словом ok.", "привет", null)
                        log.meta("MODEL_TEST", "ok (${reply.ms} мс)", reply.text.take(500))
                        runOnUiThread { status.text = "ok: ${reply.text.take(120)} (${reply.ms} мс)" }
                    } catch (e: Exception) {
                        log.meta("MODEL_TEST_ERR", e.message ?: "?")
                        runOnUiThread { status.text = "ошибка: ${e.message?.take(180)}" }
                    }
                }.start()
            }
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
