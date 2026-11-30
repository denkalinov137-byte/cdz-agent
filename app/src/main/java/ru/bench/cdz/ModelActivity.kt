// language: Kotlin, file: ModelActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.*

class ModelActivity : Activity() {

    private val cfg get() = (application as App).cfg
    private val log get() = (application as App).log

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 40)
        }
        root.addView(TextView(this).apply {
            text = "Выбери нейросеть"
            textSize = 22f
            setTextColor(Color.rgb(27, 77, 173))
            setPadding(0, 0, 0, 12)
        })
        root.addView(TextView(this).apply {
            text = "Выбери роутер по имени — всё остальное подставится само."
            textSize = 14f
            setPadding(0, 0, 0, 12)
        })

        val names = Presets.list.map { it.name }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@ModelActivity, android.R.layout.simple_spinner_item, names)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(Presets.indexFor(cfg))
        }
        root.addView(spinner)

        val hintText = TextView(this).apply { textSize = 13f; setTextColor(Color.rgb(110, 110, 110)) }
        root.addView(hintText)

        val baseUrl = EditText(this).apply {
            setText(cfg.baseUrl); hint = "Base URL"
            textSize = 15f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val apiKey = EditText(this).apply {
            setText(cfg.apiKey); hint = "API ключ"
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val provider = EditText(this).apply {
            setText(cfg.provider); hint = "Provider (для OpenCode)"
            textSize = 15f
        }
        val model = EditText(this).apply {
            setText(cfg.model); hint = "Модель"
            textSize = 15f
        }
        root.addView(label("Base URL")); root.addView(baseUrl)
        root.addView(label("API ключ")); root.addView(apiKey)
        root.addView(label("Provider")); root.addView(provider)
        root.addView(label("Модель")); root.addView(model)

        fun applyPreset(pos: Int) {
            val p = Presets.list[pos]
            Presets.apply(cfg, p)
            baseUrl.setText(p.baseUrl)
            model.setText(p.model)
            provider.setText(p.provider)
            hintText.text = p.hint
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) = applyPreset(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        applyPreset(Presets.indexFor(cfg))

        val status = TextView(this).apply { textSize = 15f; setPadding(0, 16, 0, 8) }
        root.addView(status)

        root.addView(bigButton("💾 Сохранить и назад") {
            cfg.mode = Presets.list[spinner.selectedItemPosition].mode
            cfg.baseUrl = baseUrl.text.toString().trim()
            cfg.apiKey = apiKey.text.toString().trim()
            cfg.provider = provider.text.toString().trim()
            cfg.model = model.text.toString().trim()
            finish()
        })

        root.addView(bigButton("🔍 Проверить нейросеть") {
            cfg.mode = Presets.list[spinner.selectedItemPosition].mode
            cfg.baseUrl = baseUrl.text.toString().trim()
            cfg.apiKey = apiKey.text.toString().trim()
            cfg.provider = provider.text.toString().trim()
            cfg.model = model.text.toString().trim()
            status.text = "Проверяю… (это может занять 10 секунд)"
            Thread {
                try {
                    val brain: Brain = if (cfg.mode == "opencode") OpenCodeBrain(cfg) else OpenAIBrain(cfg)
                    val reply = brain.ask("Ответь одним словом: ok", "привет", null)
                    log.meta("MODEL_TEST", "ok (${reply.ms} мс)", reply.text.take(300))
                    runOnUiThread { status.text = "Работает ✅\n${reply.text.take(100)}" }
                } catch (e: Exception) {
                    log.meta("MODEL_TEST_ERR", e.message ?: "?")
                    runOnUiThread { status.text = "Не работает ❌\n${e.message?.take(160)}" }
                }
            }.start()
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 13f; setPadding(0, 12, 0, 4)
    }

    private fun bigButton(text: String, click: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 16f; isAllCaps = false
        setPadding(16, 18, 16, 18)
        setOnClickListener { click() }
    }
}
