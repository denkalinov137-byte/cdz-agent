// language: Kotlin, file: MainActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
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
    private lateinit var hwList: ListView
    private lateinit var solveBtn: Button
    private lateinit var token: EditText
    private lateinit var profileId: EditText
    private lateinit var studentId: EditText
    private lateinit var guid: EditText
    private lateinit var challenge: EditText

    private var items: List<HwItem> = emptyList()
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 24)
        }

        status = TextView(this).apply { textSize = 13f; setPadding(0, 0, 0, 12) }
        root.addView(status)

        root.addView(label("Токен МЭШ (JWT)"))
        token = field(cfg.mesToken, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        root.addView(token)

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        profileId = field(cfg.meshProfileId, InputType.TYPE_CLASS_NUMBER)
        profileId.hint = "Profile-Id"
        studentId = field(cfg.meshStudentId, InputType.TYPE_CLASS_NUMBER)
        studentId.hint = "Student-Id"
        row1.addView(profileId, lp(1f)); row1.addView(studentId, lp(1f))
        root.addView(row1)

        root.addView(label("Contingent GUID (из профиля)"))
        guid = field(cfg.contingentGuid)
        root.addView(guid)

        root.addView(label("Challenge ID (для отладки, можно пусто)"))
        challenge = field(cfg.challengeId, InputType.TYPE_CLASS_NUMBER)
        root.addView(challenge)

        root.addView(Button(this).apply {
            text = "Сохранить и проверить профиль"
            textSize = 13f
            setOnClickListener {
                saveFields()
                Thread {
                    try {
                        MeshApi(cfg, log).fetchProfile()
                        ui.post { toast("профиль ok: p=${cfg.meshProfileId} s=${cfg.meshStudentId}") }
                    } catch (e: Exception) {
                        ui.post { toast("ошибка профиля: ${e.message?.take(140)}") }
                    }
                }.start()
            }
        })

        root.addView(label("ЦДЗ на 2 недели"))
        hwList = ListView(this)
        root.addView(hwList, LinearLayout.LayoutParams(-1, 0, 1f))

        solveBtn = Button(this).apply {
            text = "Решить выбранное"
            textSize = 14f
            isEnabled = false
            setOnClickListener {
                val pos = hwList.checkedItemPosition
                if (pos >= 0 && pos < items.size && !app.engine.running) {
                    app.engine.start(items[pos])
                    refresh()
                } else toast("уже решается или не выбрано")
            }
        }
        root.addView(solveBtn)

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(Button(this).apply {
            text = "Обновить"; textSize = 12f
            setOnClickListener { load() }
        }, lp(1f))
        bar.addView(Button(this).apply {
            text = "Логи"; textSize = 12f
            setOnClickListener { startActivity(Intent(this@MainActivity, LogActivity::class.java)) }
        }, lp(1f))
        bar.addView(Button(this).apply {
            text = "ИИ"; textSize = 12f
            setOnClickListener { startActivity(Intent(this@MainActivity, ModelActivity::class.java)) }
        }, lp(1f))
        root.addView(bar)

        setContentView(ScrollView(this).apply { addView(root) })
        load()
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 12f; setPadding(0, 12, 0, 4)
    }

    private fun field(text: String, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            setText(text); textSize = 13f; this.inputType = inputType
        }

    private fun lp(weight: Float) =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)

    private fun saveFields() {
        cfg.mesToken = token.text.toString().trim()
        cfg.meshProfileId = profileId.text.toString().trim()
        cfg.meshStudentId = studentId.text.toString().trim()
        cfg.contingentGuid = guid.text.toString().trim()
        cfg.challengeId = challenge.text.toString().trim()
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    private val tick = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 1500) }
    }

    private fun refresh() {
        status.text = buildString {
            append("решатель: ").append(if (app.engine.running) app.engine.status else "готов").append('\n')
            append("токен: ").append(if (cfg.mesToken.isNotBlank()) "есть" else "нет")
            append("  профиль: ").append(cfg.meshProfileId.ifBlank { "?" })
            append("  ученик: ").append(cfg.meshStudentId.ifBlank { "?" }).append('\n')
            append("лог: ").append(log.file.name)
        }
        solveBtn.isEnabled = !app.engine.running && hwList.checkedItemPosition >= 0
    }

    private fun load() {
        saveFields()
        if (cfg.mesToken.isBlank()) { toast("введи токен МЭШ"); return }
        status.text = "загружаю ДЗ…"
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
                    hwList.adapter = ArrayAdapter(
                        this@MainActivity,
                        android.R.layout.simple_list_item_single_choice,
                        loaded.map {
                            "${it.subject} — ${it.title}" +
                                if (it.hasDigitalTest) " [ЦДЗ]" else ""
                        }
                    )
                    hwList.choiceMode = ListView.CHOICE_MODE_SINGLE
                    refresh()
                }
            } catch (e: Exception) {
                ui.post {
                    status.text = "ошибка: ${e.message?.take(200)}"
                    toast("ошибка API: ${e.message?.take(140)}")
                }
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
