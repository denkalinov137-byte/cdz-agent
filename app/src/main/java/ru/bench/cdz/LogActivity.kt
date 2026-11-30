// language: Kotlin, file: LogActivity.kt, target: Android 11+
package ru.bench.cdz

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class LogActivity : Activity() {

    private lateinit var body: TextView
    private lateinit var scroll: ScrollView
    private val h = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            val text = (application as App).log.pretty()
            if (body.text.toString() != text) {
                val child = scroll.getChildAt(0)
                val atBottom = child.bottom - (scroll.height + scroll.scrollY) < 120
                body.text = text
                if (atBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            h.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(Button(this).apply {
            text = "Поделиться"
            setOnClickListener { share() }
        })
        bar.addView(Button(this).apply {
            text = "Обновить"
            setOnClickListener { h.post(tick) }
        })
        bar.addView(Button(this).apply {
            text = "Вниз"
            setOnClickListener { scroll.fullScroll(View.FOCUS_DOWN) }
        })
        root.addView(bar)

        body = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(24, 24, 24, 120)
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        body.text = (application as App).log.pretty()
        h.post(tick)
    }

    override fun onPause() {
        h.removeCallbacks(tick)
        super.onPause()
    }

    private fun share() {
        val f = (application as App).log.file
        val uri = runCatching {
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
        }.getOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Отправить лог"))
    }
}
