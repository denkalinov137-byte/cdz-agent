// language: Kotlin, file: CdzWebViewActivity.kt, target: Android 11+
package ru.bench.cdz

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONObject
import java.net.URLDecoder

/**
 * Открывает материал ЦДЗ в WebView с cookie МЭШ, ловит JSON заданий
 * и позволяет решить их нейросеть прямо здесь.
 */
class CdzWebViewActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var info: TextView
    private lateinit var solveBtn: Button
    private lateinit var jsonBtn: Button
    private val ui = Handler(Looper.getMainLooper())
    private var captured = false
    private var tries = 0
    private var rawJson = ""
    private var tasks: List<CdzTask> = emptyList()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uuid = intent.getStringExtra("uuid").orEmpty()
        val cfg = (application as App).cfg
        val token = cfg.bearer()

        info = TextView(this).apply {
            text = "Загружаю тест… (${uuid.take(18)}…)"
            textSize = 14f
            setPadding(24, 20, 24, 8)
            setTextColor(Color.rgb(27, 77, 173))
        }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        val cm = CookieManager.getInstance().apply { setAcceptCookie(true) }
        listOf("https://uchebnik.mos.ru", "https://school.mos.ru").forEach { host ->
            cm.setCookie(host, "aupd_token=$token; Domain=.mos.ru; Path=/; Secure")
            cm.setCookie(host, "aupd_current_role=${cfg.rolePair()}; Domain=.mos.ru; Path=/; Secure")
            if (cfg.contingentGuid.isNotBlank()) {
                cm.setCookie(host, "student_person_id=${cfg.contingentGuid}; Domain=.mos.ru; Path=/; Secure")
            }
        }
        cm.setAcceptThirdPartyCookies(web, true)

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript(HOOK, null)
            }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 24)
        }
        solveBtn = Button(this).apply {
            text = "🤖 Решить ИИ"
            textSize = 15f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
            setOnClickListener { solveWithAi() }
        }
        jsonBtn = Button(this).apply {
            text = "JSON"
            textSize = 14f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener {
                startActivity(
                    Intent(this@CdzWebViewActivity, DebugActivity::class.java)
                        .putExtra("raw", rawJson)
                        .putExtra("prompt", CdzParser.prompt(tasks))
                )
            }
        }
        bar.addView(solveBtn)
        bar.addView(jsonBtn)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        val entryId = intent.getStringExtra("entry").orEmpty()
        Thread {
            var url = ""
            try {
                val api = MeshApi(cfg, (application as App).log)
                val links = api.materialUrls(listOf(uuid), entryId)
                url = links.firstOrNull { it.contains("challenge", true) }
                    ?: links.firstOrNull { it.startsWith("https://uchebnik.mos.ru") }
                    ?: links.firstOrNull().orEmpty()
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_URL_ERR", e.message ?: "?")
            }
            val target = url.ifBlank { "https://uchebnik.mos.ru/cms/materials/$uuid/launch" }
            ui.post {
                info.text = "Открываю: ${target.take(90)}"
                web.loadUrl(target)
            }
        }.start()
        ui.post(poll)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (captured) return
            web.evaluateJavascript("window.__cdzCap || ''") { result ->
                val raw = runCatching { JSONObject("{\"v\":$result}").optString("v") }.getOrDefault("")
                if (raw.length > 20 && (raw.contains("challenge", true) || raw.contains("\"tasks\"", true))) {
                    captured = true
                    rawJson = raw
                    tasks = CdzParser.parse(raw)
                    (application as App).log.meta(
                        "WEBVIEW_TASKS",
                        "задач=${tasks.size} сырых=${raw.length}",
                        raw.take(10000)
                    )
                    info.text = "Заданий получено: ${tasks.size}. Нажми «Решить ИИ»."
                    solveBtn.isEnabled = tasks.isNotEmpty()
                    jsonBtn.isEnabled = true
                }
            }
            tries++
            if (tries < 180) ui.postDelayed(this, 1500)
        }
    }

    private fun solveWithAi() {
        if (tasks.isEmpty()) return
        solveBtn.isEnabled = false
        info.text = "Считаю ответы…"
        Thread {
            try {
                val cfg = (application as App).cfg
                val brain: Brain = if (cfg.mode == "opencode") OpenCodeBrain(cfg) else OpenAIBrain(cfg)
                val prompt = CdzParser.prompt(tasks)
                val reply = brain.ask(SolverEngine.SYSTEM, prompt, null)
                val answers = CdzParser.answers(reply.text)
                (application as App).log.step(1, rawJson.hashCode(), prompt, reply.text, reply.ms)
                val text = buildString {
                    append("Ответы ИИ (${answers.size}/${tasks.size}):\n\n")
                    tasks.forEachIndexed { i, t ->
                        val a = answers[t.id] ?: answers[t.number] ?: "—"
                        append("${i + 1}. ${t.subjectText()}: $a\n")
                    }
                }
                ui.post { showAnswers(text, reply.text) }
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_SOLVE_ERR", e.message ?: "?")
                ui.post {
                    info.text = "Ошибка ИИ: ${e.message?.take(120)}"
                    solveBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun CdzTask.subjectText(): String = text.take(70)

    private fun showAnswers(text: String, rawReply: String) {
        solveBtn.isEnabled = true
        info.text = "Готово! Ответы ниже."
        AlertDialog.Builder(this)
            .setTitle("Ответы для теста")
            .setMessage(text)
            .setPositiveButton("Копировать") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("cdz-answers", text))
                toast("Ответы скопированы")
            }
            .setNeutralButton("Сырой ответ ИИ") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Ответ модели")
                    .setMessage(rawReply.take(4000))
                    .setPositiveButton("OK", null)
                    .show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private val HOOK = """
(function(){
  if (window.__cdzHooked) return;
  window.__cdzHooked = true;
  var of = window.fetch;
  if (of) {
    window.fetch = function(input, init){
      var u = typeof input === 'string' ? input : (input && input.url ? input.url : '');
      return of.apply(this, arguments).then(function(r){
        if (u.indexOf('/challenge/') !== -1 && r.clone) {
          r.clone().text().then(function(t){ window.__cdzCap = t; });
        }
        return r;
      });
    };
  }
  var oo = XMLHttpRequest.prototype.open, os = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function(m, u){
    this.__cdzUrl = String(u || '');
    return oo.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function(){
    this.addEventListener('loadend', function(){
      if (String(this.__cdzUrl).indexOf('/challenge/') !== -1) {
        window.__cdzCap = this.responseText;
      }
    });
    return os.apply(this, arguments);
  };
})();
""".trimIndent()
    }
}
