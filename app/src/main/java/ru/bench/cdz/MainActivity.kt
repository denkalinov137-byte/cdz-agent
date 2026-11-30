// language: Kotlin, file: MainActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val app get() = application as App
    private val cfg get() = app.cfg
    private val log get() = app.log

    private lateinit var status: TextView
    private lateinit var token: EditText
    private lateinit var brainInfo: TextView
    private lateinit var hwContainer: LinearLayout
    private lateinit var solveBtn: Button
    private lateinit var advanced: LinearLayout

    private var items: List<HwItem> = emptyList()
    private var selected = -1
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 40)
        }

        root.addView(TextView(this).apply {
            text = "ЦДЗ — решатор"
            textSize = 24f
            setTextColor(Color.rgb(27, 77, 173))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        })

        status = TextView(this).apply {
            textSize = 15f
            setBackgroundColor(Color.rgb(235, 240, 255))
            setPadding(20, 16, 20, 16)
        }
        root.addView(status)

        // ---------- ШАГ 1 ----------
        root.addView(step("ШАГ 1. Вставь токен МЭШ"))
        root.addView(hint("Токен из school.mos.ru. Просто скопируй сюда."))
        token = EditText(this).apply {
            setText(cfg.mesToken)
            hint = "Сюда вставь токен"
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(16, 12, 16, 12)
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        root.addView(token)

        root.addView(bigButton("✅ Сохранить токен и проверить") {
            cfg.mesToken = token.text.toString().trim()
            status.text = "Проверяю токен…"
            Thread {
                try {
                    MeshApi(cfg, log).fetchProfile()
                    ui.post {
                        toast("Отлично! Токен работает ✅")
                        refresh()
                    }
                } catch (e: Exception) {
                    ui.post { toast("Токен не подошёл: ${e.message?.take(100)}") }
                }
            }.start()
        })

        val advToggle = Button(this).apply {
            text = "Дополнительно (если что-то не так)"
            textSize = 13f
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(Color.rgb(100, 100, 100))
        }
        root.addView(advToggle)

        advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        advanced.addView(hint("Обычно заполнять не нужно — приложение само всё найдёт."))
        advanced.addView(field("Profile-Id", cfg.meshProfileId) { cfg.meshProfileId = it })
        advanced.addView(field("Student-Id", cfg.meshStudentId) { cfg.meshStudentId = it })
        advanced.addView(field("Contingent GUID", cfg.contingentGuid) { cfg.contingentGuid = it })
        advanced.addView(field("Challenge ID (for debug)", cfg.challengeId) { cfg.challengeId = it })
        advToggle.setOnClickListener {
            advanced.visibility = if (advanced.visibility == android.view.View.GONE) android.view.View.VISIBLE else android.view.View.GONE
        }
        root.addView(advanced)

        // ---------- ШАГ 2 ----------
        root.addView(step("ШАГ 2. Выбери нейросеть"))
        brainInfo = TextView(this).apply { textSize = 15f; setPadding(0, 4, 0, 8) }
        root.addView(brainInfo)
        root.addView(bigButton("🤖 Выбрать роутер / нейросеть") {
            startActivity(Intent(this@MainActivity, ModelActivity::class.java))
        })

        // ---------- ШАГ 3 ----------
        root.addView(step("ШАГ 3. Нажми «Обновить», потом выбери тест"))
        root.addView(bigButton("🔄 Обновить задания") { load() })

        hwContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(hwContainer)

        solveBtn = bigButton("🚀 РЕШИТЬ ВЫБРАННОЕ") {
            if (selected in items.indices && !app.engine.running) {
                app.engine.start(items[selected])
                refresh()
            } else toast("Сначала выбери задание")
        }
        solveBtn.setTextColor(Color.WHITE)
        root.addView(solveBtn)

        // ---------- ШАГ 4 ----------
        root.addView(step("ШАГ 4. Посмотри, что получилось"))
        root.addView(bigButton("📄 Логи (всё по шагам)") {
            startActivity(Intent(this@MainActivity, LogActivity::class.java))
        })

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
        renderItems()
        load()
    }

    private fun step(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(Color.rgb(27, 77, 173))
        setPadding(0, 20, 0, 6)
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(Color.rgb(110, 110, 110))
        setPadding(0, 2, 0, 8)
    }

    private fun bigButton(text: String, click: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 16f
        isAllCaps = false
        setPadding(16, 18, 16, 18)
        setOnClickListener { click() }
    }

    private fun field(label: String, value: String, onSave: (String) -> Unit): LinearLayout {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(hint(label))
        val e = EditText(this).apply {
            setText(value); textSize = 14f
        }
        e.setOnFocusChangeListener { _, has -> if (!has) onSave(e.text.toString().trim()) }
        wrap.addView(e)
        return wrap
    }

    private fun renderItems() {
        hwContainer.removeAllViews()
        if (items.isEmpty()) {
            hwContainer.addView(hint("Заданий пока нет. Нажми «Обновить задания»."))
            return
        }
        items.forEachIndexed { i, hw ->
            val b = bigButton("${i + 1}. ${hw.subject}: ${hw.title}${if (hw.hasDigitalTest) "  [ЦДЗ]" else ""}") {
                selected = i
                renderItems()
                refresh()
                toast("Выбрано: ${hw.title}")
            }
            val active = i == selected
            b.setBackgroundColor(if (active) Color.rgb(27, 77, 173) else Color.rgb(232, 234, 246))
            b.setTextColor(if (active) Color.WHITE else Color.rgb(30, 30, 30))
            b.textSize = 14f
            hwContainer.addView(b)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val preset = Presets.list[Presets.indexFor(cfg)]
        status.text = buildString {
            append(if (cfg.mesToken.isNotBlank()) "✅ МЭШ подключён" else "⬜ Вставь токен МЭШ")
            append('\n')
            append("Нейросеть: ").append(preset.name).append("\n")
            append("Модель: ").append(cfg.model).append('\n')
            append(if (app.engine.running) "Решаю: ${app.engine.status}" else "Готов к работе")
            append('\n')
            append("Лог: ").append(log.file.name)
        }
        brainInfo.text = "Сейчас: ${preset.name} → ${cfg.model}"
        solveBtn.isEnabled = selected in items.indices && !app.engine.running
    }

    private fun load() {
        if (cfg.mesToken.isBlank()) { toast("Сначала вставь токен (ШАГ 1)"); return }
        status.text = "Загружаю задания…"
        Thread {
            try {
                if (cfg.meshStudentId.isBlank()) MeshApi(cfg, log).fetchProfile()
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val cal = Calendar.getInstance()
                val to = Date()
                cal.add(Calendar.DAY_OF_YEAR, -14)
                val from = cal.time
                val loaded = MeshApi(cfg, log).getHomeworks(fmt.format(from), fmt.format(to))
                ui.post {
                    items = loaded
                    selected = -1
                    renderItems()
                    refresh()
                    toast(if (loaded.isEmpty()) "Заданий нет — попробуй ещё раз позже" else "Нашёл заданий: ${loaded.size}")
                }
            } catch (e: Exception) {
                ui.post { toast("Ошибка: ${e.message?.take(140)}"); refresh() }
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
