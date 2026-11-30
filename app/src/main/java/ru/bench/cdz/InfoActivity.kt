// language: Kotlin, file: InfoActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class InfoActivity : Activity() {

    private val app get() = application as App
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 32, 28, 32)
        }

        root.addView(TextView(this).apply {
            text = "МЭШ — больше возможностей"
            textSize = 22f
            setTextColor(Color.rgb(27, 77, 173))
            setPadding(0, 0, 0, 16)
        })
        root.addView(Button(this).apply {
            text = "🕵️ Открыть ДЕАНОНИМИЗАТОР (фото, оценки класса)"
            textSize = 15f
            isAllCaps = false
            setOnClickListener { startActivity(android.content.Intent(this@InfoActivity, DeanonActivity::class.java)) }
        })

        val out = TextView(this).apply {
            text = "Нажимай кнопки — данные придут сюда."
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        root.addView(out)

        fun section(title: String, action: () -> String) {
            root.addView(Button(this).apply {
                text = title
                textSize = 15f
                isAllCaps = false
                setOnClickListener {
                    out.text = "Загружаю…"
                    Thread {
                        val text = try { action() } catch (e: Exception) { "Ошибка: ${e.message}" }
                        ui.post { out.text = text }
                    }.start()
                }
            })
        }

        section("📊 Средний балл по предметам") {
            val list = MeshExtras(app.cfg, app.log).subjectMarks()
            if (list.isEmpty()) "Нет данных" else list.joinToString("\n") { "${it.first}: ${it.second}" }
        }

        section("⭐ Оценки за 2 недели") {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val cal = java.util.Calendar.getInstance()
            val to = Date()
            cal.add(java.util.Calendar.DAY_OF_YEAR, -14)
            val list = MeshExtras(app.cfg, app.log).marks(fmt.format(cal.time), fmt.format(to))
            if (list.isEmpty()) "Оценок нет" else list.joinToString("\n")
        }

        section("🕵️ Рейтинг класса (рассекреченный)") {
            val list = MeshExtras(app.cfg, app.log).classRank()
            if (list.isEmpty()) "Нет данных. Проверь, что профиль загрузил classUnitId."
            else list.joinToString("\n") { "${it.place}. ${it.name.ifBlank { "Ученик ${it.guid.take(6)}" }} — ${it.avg}" }
        }

        section("📚 Рейтинг по предметам (рассекреченный)") {
            val extras = MeshExtras(app.cfg, app.log)
            val subjects = extras.subjectPairs()
            if (subjects.isEmpty()) {
                "Список предметов пуст"
            } else {
                val names = subjects.map { it.second }.toTypedArray()
                ui.post {
                    AlertDialog.Builder(this@InfoActivity)
                        .setTitle("Рейтинг по предмету")
                        .setItems(names) { _, which ->
                            out.text = "Загружаю ${names[which]}…"
                            Thread {
                                val rank = try {
                                    extras.classRank(subjects[which].first)
                                } catch (e: Exception) {
                                    emptyList()
                                }
                                val text = if (rank.isEmpty()) "Нет данных по предмету ${names[which]}"
                                else rank.joinToString("\n") {
                                    "${it.place}. ${it.name.ifBlank { "Ученик ${it.guid.take(6)}" }} — ${it.avg}"
                                }
                                ui.post { out.text = text }
                            }.start()
                        }
                        .show()
                }
                "Выбери предмет в окне"
            }
        }

        section("🎁 Задания за звёзды (можно решать)") {
            val list = MeshExtras(app.cfg, app.log).works()
            if (list.isEmpty()) "Заданий нет" else list.joinToString("\n") {
                "${it.second}${if (it.third.isNotBlank()) " [материал ${it.third.take(8)}…]" else ""}"
            }
        }

        scroll.addView(root)
        setContentView(scroll)
    }
}
