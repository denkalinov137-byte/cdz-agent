// language: Kotlin, file: DebugActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.*

class DebugActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val raw = intent.getStringExtra("raw") ?: ""
        val prompt = intent.getStringExtra("prompt") ?: ""

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 32, 28, 32)
        }

        content.addView(TextView(this).apply {
            text = "Бета: задания как они приходят"
            textSize = 20f
            setTextColor(Color.rgb(27, 77, 173))
            setPadding(0, 0, 0, 12)
        })
        content.addView(TextView(this).apply {
            text = "Сырой JSON от сервера (чтобы понять структуру):"
            textSize = 15f
            setPadding(0, 8, 0, 6)
        })
        val rawView = TextView(this).apply {
            text = raw.ifBlank { "нет данных" }
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setBackgroundColor(Color.rgb(245, 245, 245))
            setPadding(16, 16, 16, 16)
        }
        content.addView(rawView)

        content.addView(TextView(this).apply {
            text = "Промпт для нейросети (готовый):"
            textSize = 15f
            setPadding(0, 16, 0, 6)
        })
        val promptView = TextView(this).apply {
            text = prompt.ifBlank { "Промпт не сформировался" }
            textSize = 13f
            setTextIsSelectable(true)
            setBackgroundColor(Color.rgb(235, 240, 255))
            setPadding(16, 16, 16, 16)
        }
        content.addView(promptView)

        scroll.addView(content)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 24)
        }
        bottom.addView(Button(this).apply {
            text = "Копировать JSON"
            textSize = 14f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener { copy("raw", raw); toast("JSON скопирован") }
        })
        bottom.addView(Button(this).apply {
            text = "Копировать промпт"
            textSize = 14f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener { copy("prompt", prompt); toast("Промпт скопирован") }
        })
        outer.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        setContentView(outer)
    }

    private fun copy(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
