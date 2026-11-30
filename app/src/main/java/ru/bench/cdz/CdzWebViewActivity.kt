// language: Kotlin, file: CdzWebViewActivity.kt, target: Android 11+
package ru.bench.cdz

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import org.json.JSONObject

/**
 * Открывает материал ЦДЗ в WebView с cookie МЭШ и ловит JSON заданий
 * из запросов к /challenge/ через JS-хук (как в mesh_expressive).
 */
class CdzWebViewActivity : Activity() {

    private lateinit var web: WebView
    private val ui = Handler(Looper.getMainLooper())
    private var captured = false
    private var tries = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uuid = intent.getStringExtra("uuid").orEmpty()
        val cfg = (application as App).cfg
        val token = cfg.bearer()

        val label = TextView(this).apply {
            text = "Загружаю тест в браузере…\n(${uuid.take(18)}…)"
            textSize = 14f
            setPadding(24, 24, 24, 8)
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

        setContentView(android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(label)
            addView(web, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        })

        val entryId = intent.getStringExtra("entry").orEmpty()
        Thread {
            var url = ""
            try {
                val api = MeshApi((application as App).cfg, (application as App).log)
                val links = api.materialUrls(listOf(uuid), entryId)
                url = links.firstOrNull { it.contains("launch", true) || it.contains("challenge", true) }
                    ?: links.firstOrNull().orEmpty()
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_URL_ERR", e.message ?: "?")
            }
            val target = url.ifBlank { "https://uchebnik.mos.ru/cms/materials/$uuid/launch" }
            ui.post {
                label.text = "Открываю: ${target.take(90)}"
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
                if (raw.length > 20 && raw.contains("challenge", true)) {
                    captured = true
                    val tasks = CdzParser.parse(raw)
                    val prompt = CdzParser.prompt(tasks)
                    (application as App).log.meta(
                        "WEBVIEW_TASKS",
                        "задач=${tasks.size} сырых=${raw.length}",
                        raw.take(10000)
                    )
                    startActivity(
                        Intent(this@CdzWebViewActivity, DebugActivity::class.java)
                            .putExtra("raw", raw)
                            .putExtra("prompt", prompt)
                    )
                    finish()
                }
            }
            tries++
            if (tries < 120) ui.postDelayed(this, 1500)
        }
    }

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
