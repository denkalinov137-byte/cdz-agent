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
import android.view.View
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
    private lateinit var filterBtn: Button
    private lateinit var solveBtn: Button
    private lateinit var advanced: LinearLayout

    private var items: List<HwItem> = emptyList()
    private var selectedId = ""
    private var onlyTests = true
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 24)
        }

        content.addView(TextView(this).apply {
            text = "ЦДЗ — решатор"
            textSize = 24f
            setTextColor(BLUE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        })

        status = TextView(this).apply {
            textSize = 15f
            setBackgroundColor(Color.rgb(235, 240, 255))
            setPadding(20, 16, 20, 16)
        }
        content.addView(status)

        // ШАГ 1
        content.addView(step("ШАГ 1. Токен МЭШ"))
        content.addView(hint("Скопируй токен из school.mos.ru и вставь сюда."))
        token = EditText(this).apply {
            setText(cfg.mesToken)
            hint = "Вставь токен сюда"
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(16, 12, 16, 12)
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        content.addView(token)
        content.addView(bigButton("✅ Проверить токен") {
            cfg.mesToken = token.text.toString().trim()
            status.text = "Проверяю токен…"
            Thread {
                try {
                    MeshApi(cfg, log).fetchProfile()
                    ui.post { toast("Токен работает ✅"); refresh() }
                } catch (e: Exception) {
                    ui.post { toast("Не подошёл: ${e.message?.take(100)}") }
                }
            }.start()
        })

        val advToggle = Button(this).apply {
            text = "Дополнительно ▾"
            textSize = 13f
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(Color.rgb(110, 110, 110))
        }
        content.addView(advToggle)
        advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        advanced.addView(hint("Обычно не нужно. Заполняется само."))
        advanced.addView(field("Profile-Id", cfg.meshProfileId) { cfg.meshProfileId = it })
        advanced.addView(field("Student-Id", cfg.meshStudentId) { cfg.meshStudentId = it })
        advanced.addView(field("Contingent GUID", cfg.contingentGuid) { cfg.contingentGuid = it })
        advanced.addView(field("Challenge ID (для отладки)", cfg.challengeId) { cfg.challengeId = it })
        advToggle.setOnClickListener {
            advanced.visibility = if (advanced.visibility == View.GONE) View.VISIBLE else View.GONE
        }
        content.addView(advanced)

        // ШАГ 2
        content.addView(step("ШАГ 2. Нейросеть"))
        brainInfo = TextView(this).apply { textSize = 14f; setPadding(0, 2, 0, 8) }
        content.addView(brainInfo)
        content.addView(bigButton("🤖 Выбрать роутер / нейросеть") {
            startActivity(Intent(this@MainActivity, ModelActivity::class.java))
        })
        content.addView(bigButton("📊 Оценки, рейтинг, задания за звёзды") {
            startActivity(Intent(this@MainActivity, InfoActivity::class.java))
        })

        // ШАГ 3
        content.addView(step("ШАГ 3. Выбери тест"))
        content.addView(bigButton("🔄 Обновить задания") { load() })

        filterBtn = bigButton("Показывать: только ЦДЗ") { onlyTests = !onlyTests; renderItems() }
        filterBtn.setBackgroundColor(Color.rgb(232, 234, 246))
        filterBtn.textSize = 14f
        content.addView(filterBtn)

        hwContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(hwContainer)

        // Scroll + нижняя панель
        val scroll = ScrollView(this).apply { addView(content) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 28)
            setBackgroundColor(Color.WHITE)
        }
        solveBtn = Button(this).apply {
            text = "🚀 РЕШИТЬ"
            textSize = 16f
            isAllCaps = false
            setBackgroundColor(BLUE)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, -1, 2f)
            setOnClickListener {
                if (selectedId.isNotBlank() && !app.engine.running) {
                    items.firstOrNull { it.id == selectedId }?.let { app.engine.start(it) }
                    refresh()
                } else toast("Сначала выбери тест")
            }
        }
        bottom.addView(solveBtn)
        bottom.addView(Button(this).apply {
            text = "📄 Логи"
            textSize = 14f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
            setOnClickListener { startActivity(Intent(this@MainActivity, LogActivity::class.java)) }
        })
        outer.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        setContentView(outer)

        refresh()
        renderItems()
        load()
    }

    private val BLUE = Color.rgb(27, 77, 173)

    private fun step(text: String) = TextView(this).apply {
        this.text = text; textSize = 19f; setTextColor(BLUE); setPadding(0, 18, 0, 6)
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text; textSize = 13f; setTextColor(Color.rgb(110, 110, 110)); setPadding(0, 2, 0, 8)
    }

    private fun bigButton(text: String, click: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 16f; isAllCaps = false
        setPadding(16, 16, 16, 16)
        setOnClickListener { click() }
    }

    private fun field(label: String, value: String, onSave: (String) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(hint(label))
            val e = EditText(this@MainActivity).apply { setText(value); textSize = 14f }
            e.setOnFocusChangeListener { _, has -> if (!has) onSave(e.text.toString().trim()) }
            addView(e)
        }

    private fun dayTitle(raw: String): String {
        val d = raw.substringBefore("T").trim()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val cal = Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR, 1)
        val tomorrow = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        return when (d) {
            today -> "СЕГОДНЯ"
            tomorrow -> "ЗАВТРА"
            else -> try {
                SimpleDateFormat("d MMMM", Locale("ru")).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(d))
            } catch (_: Exception) { d }
        }
    }

    private fun renderItems() {
        hwContainer.removeAllViews()
        filterBtn.text = if (onlyTests) "Показывать: только ЦДЗ" else "Показывать: все задания"
        val visible = items.filter { !onlyTests || it.hasDigitalTest }
        if (visible.isEmpty()) {
            hwContainer.addView(hint("Ничего нет. Нажми «Обновить задания»."))
            return
        }
        // Группируем по ISO-дате — так порядок будет хронологическим.
        val groups = visible.groupBy { it.date.substringBefore("T").trim() }.toSortedMap()
        groups.forEach { (iso, list) ->
            val h = TextView(this).apply {
                text = "${dayTitle(iso)}  ·  ${list.size}"
                textSize = 15f
                setTextColor(BLUE)
                setBackgroundColor(Color.rgb(220, 228, 250))
                setPadding(16, 10, 16, 10)
            }
            hwContainer.addView(h)
            list.forEach { hw ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val b = bigButton("${hw.subject}: ${hw.title}") {
                    selectedId = hw.id
                    renderItems()
                    refresh()
                    toast("Выбрано: ${hw.title}")
                }
                val active = hw.id == selectedId
                b.setBackgroundColor(if (active) BLUE else Color.rgb(240, 242, 250))
                b.setTextColor(if (active) Color.WHITE else Color.rgb(35, 35, 35))
                b.textSize = 13f
                b.layoutParams = LinearLayout.LayoutParams(0, -1, 4f)
                row.addView(b)

                row.addView(Button(this).apply {
                    text = "🔎"
                    textSize = 15f
                    isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
                    setOnClickListener {
                        if (hw.materialUuid.isBlank()) {
                            toast("У задания нет материала — открой его в МЭШ")
                        } else {
                            startActivity(
                                Intent(this@MainActivity, CdzWebViewActivity::class.java)
                                    .putExtra("uuid", hw.materialUuid)
                                    .putExtra("entry", hw.entryId)
                            )
                        }
                    }
                })
                hwContainer.addView(row)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val preset = Presets.list[Presets.indexFor(cfg)]
        status.text = buildString {
            append(if (cfg.mesToken.isNotBlank()) "✅ МЭШ подключён" else "⬜ Вставь токен")
            append('\n').append("Нейросеть: ").append(preset.name)
            append('\n').append("Модель: ").append(cfg.model)
            append('\n').append(if (app.engine.running) "Решаю: ${app.engine.status}" else "Готов к работе")
        }
        brainInfo.text = "Сейчас: ${preset.name} → ${cfg.model}"
        solveBtn.isEnabled = selectedId.isNotBlank() && !app.engine.running
    }

    private fun load() {
        if (cfg.mesToken.isBlank()) { toast("Сначала вставь токен"); return }
        status.text = "Загружаю задания…"
        Thread {
            try {
                if (cfg.meshStudentId.isBlank()) MeshApi(cfg, log).fetchProfile()
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val fromCal = Calendar.getInstance()
                val fromDate = fromCal.time
                val toCal = Calendar.getInstance()
                toCal.add(Calendar.DAY_OF_YEAR, 14)
                val loaded = MeshApi(cfg, log).getHomeworks(fmt.format(fromDate), fmt.format(toCal.time))
                ui.post {
                    items = loaded
                    selectedId = ""
                    renderItems()
                    refresh()
                    toast("Заданий: ${loaded.size}, ЦДЗ: ${loaded.count { it.hasDigitalTest }}")
                }
            } catch (e: Exception) {
                ui.post { toast("Ошибка: ${e.message?.take(140)}"); refresh() }
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
