// language: Kotlin, file: DeanonActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.*
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Деанонимизатор»: всё, что МЭШ отдаёт про класс, но обычно спрятано в интерфейсе.
 */
class DeanonActivity : Activity() {

    private val app get() = application as App
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var out: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 28)
        }
        root.addView(TextView(this).apply {
            text = "🕵️ Деанонимизатор МЭШ"
            textSize = 22f
            setTextColor(BLUE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        })
        status = TextView(this).apply {
            text = "Нажимай кнопки — результат появится ниже."
            textSize = 13f
            setTextColor(Color.rgb(110, 110, 110))
            setPadding(0, 0, 0, 12)
        }
        root.addView(status)

        fun button(title: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = title
                textSize = 15f
                isAllCaps = false
                setOnClickListener {
                    status.text = "Загружаю: $title"
                    Thread {
                        try { action() } catch (e: Exception) {
                            ui.post { status.text = "Ошибка: ${e.message?.take(160)}" }
                        }
                    }.start()
                }
            })
        }

        out = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(out)

        button("📸 Фото класса (аватары одноклассников)") { showPhotos() }
        button("🎁 Рейтинг звёзд с именами") {
            val list = MeshExtras(app.cfg, app.log).starsRating()
            showText("Рейтинг звёзд", if (list.isEmpty()) "Нет данных" else list.joinToString("\n"))
        }
        button("📅 Рейтинг за сегодня (по уроку)") {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val list = MeshExtras(app.cfg, app.log).classRankWithDate(today)
            showText("Рейтинг на $today", if (list.isEmpty()) "Нет данных" else list.joinToString("\n") {
                "${it.place}. ${it.name.ifBlank { it.guid.take(8) }} — ${it.avg}"
            })
        }
        button("🎂 Дни рождения одноклассников") {
            val list = MeshExtras(app.cfg, app.log).birthdays()
            showText("Дни рождения", if (list.isEmpty()) "Сегодня именинников нет" else list.joinToString("\n"))
        }
        button("📊 Распределение оценок по классу") {
            val text = MeshExtras(app.cfg, app.log).classDistribution()
            showText("Как класс справился", text)
        }
        button("🚪 Турникеты: кто и когда приходил") {
            val list = MeshExtras(app.cfg, app.log).visits()
            showText("Посещения класса", if (list.isEmpty()) "Нет данных" else list.joinToString("\n"))
        }
        button("👨‍👩‍👧 Моя семья: все дети и ФИО") {
            val list = FullDeanon(app.cfg, app.log).family()
            showText("Семья", if (list.isEmpty()) "Нет данных" else list.joinToString("\n"))
        }
        button("🏫 Школа и классный руководитель") {
            showText("Школа", FullDeanon(app.cfg, app.log).schoolInfo())
        }
        button("👩‍🏫 Учителя по предметам") {
            val list = FullDeanon(app.cfg, app.log).teachers()
            showText("Учителя", if (list.isEmpty()) "Нет данных" else list.joinToString("\n"))
        }
        button("🎁 ВСЕ звёзды класса с ФИО и балансом") {
            val list = FullDeanon(app.cfg, app.log).fullStarsRating()
            showText("Звёзды класса", if (list.isEmpty()) "Нет данных" else list.joinToString("\n"))
        }
        button("📜 Достижения одноклассника (первый)") {
            val mate = MeshExtras(app.cfg, app.log).classmates().firstOrNull()
            showText("Достижения: ${mate?.second ?: "—"}",
                mate?.let { FullDeanon(app.cfg, app.log).portfolio(it.first) } ?: "Нет одноклассников")
        }
        button("📞 Контакты одноклассника (первый)") {
            val mate = MeshExtras(app.cfg, app.log).classmates().firstOrNull()
            showText("Контакты: ${mate?.second ?: "—"}",
                mate?.let { FullDeanon(app.cfg, app.log).contacts(it.first) } ?: "Нет одноклассников")
        }
        button("🔑 Роль и subsystem профиля") {
            showText("Роль", FullDeanon(app.cfg, app.log).profileInfo())
        }

        scroll.addView(root)
        setContentView(scroll)
    }

    private val BLUE = Color.rgb(27, 77, 173)

    private fun showText(title: String, text: String) {
        ui.post {
            status.text = title
            out.removeAllViews()
            out.addView(TextView(this).apply {
                this.text = text
                textSize = 14f
                setTextIsSelectable(true)
                setBackgroundColor(Color.rgb(245, 245, 245))
                setPadding(16, 16, 16, 16)
            })
        }
    }

    private fun showPhotos() {
        val mates = MeshExtras(app.cfg, app.log).classmates()
        ui.post {
            status.text = "Одноклассников: ${mates.size}. Гружу фото…"
            out.removeAllViews()
        }
        mates.forEach { (guid, name) ->
            Thread {
                val url = MeshExtras(app.cfg, app.log).avatar(guid)
                val bmp = runCatching {
                    url?.let { URL(it).openStream().use { s -> BitmapFactory.decodeStream(s) } }
                }.getOrNull()
                ui.post {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(8, 8, 8, 8)
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    row.addView(ImageView(this).apply {
                        if (bmp != null) {
                            val scaled = BitmapFactory.Options().apply { inSampleSize = 4 }
                            setImageBitmap(BitmapFactory.decodeStream(URL(url!!).openStream(), null, scaled))
                        } else {
                            setImageResource(android.R.drawable.ic_menu_camera)
                        }
                        layoutParams = LinearLayout.LayoutParams(110, 110)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    })
                    row.addView(TextView(this).apply {
                        text = if (bmp != null) name else "$name (фото нет)"
                        textSize = 14f
                        setPadding(16, 0, 0, 0)
                    })
                    out.addView(row)
                }
            }.start()
        }
    }
}
