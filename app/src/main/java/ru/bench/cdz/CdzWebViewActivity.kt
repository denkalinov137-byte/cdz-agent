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
    private lateinit var submitBtn: Button
    private lateinit var jsonBtn: Button
    private val ui = Handler(Looper.getMainLooper())
    private var captured = false
    private var tries = 0
    private var rawJson = ""
    private var tasks: List<CdzTask> = emptyList()
    private var attemptId = ""
    private var challengeUrl = ""
    private var answerPayloads = org.json.JSONArray()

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
        submitBtn = Button(this).apply {
            text = "📤 Отправить"
            textSize = 14f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
            setOnClickListener { submitAnswers() }
        }
        jsonBtn = Button(this).apply {
            text = "JSON"
            textSize = 13f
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
        bar.addView(submitBtn)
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
                    web.evaluateJavascript("window.__cdzAttempt || ''") { a ->
                        attemptId = runCatching { JSONObject("{\"v\":$a}").optString("v") }.getOrDefault("")
                    }
                    web.evaluateJavascript("window.__cdzChallengeUrl || ''") { u ->
                        challengeUrl = runCatching { JSONObject("{\"v\":$u}").optString("v") }.getOrDefault("")
                    }
                    (application as App).log.meta(
                        "WEBVIEW_TASKS",
                        "задач=${tasks.size} сырых=${raw.length} attempt=$attemptId",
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
                val payloads = org.json.JSONArray()
                tasks.forEach { t ->
                    val rawAnswer = answers[t.id] ?: answers[t.number] ?: return@forEach
                    val ua = CdzParser.userAnswer(t, rawAnswer)
                    payloads.put(
                        org.json.JSONObject()
                            .put("id", t.id)
                            .put("type", t.answerType)
                            .put("userAnswer", ua)
                    )
                }
                answerPayloads = payloads
                ui.post {
                    submitBtn.isEnabled = payloads.length() > 0
                    showAnswers(text, reply.text)
                }
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_SOLVE_ERR", e.message ?: "?")
                ui.post {
                    info.text = "Ошибка ИИ: ${e.message?.take(120)}"
                    solveBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun submitAnswers() {
        if (answerPayloads.length() == 0) return
        val app = application as App
        val cid = ExamApi(app.cfg, app.log).challengeId(challengeUrl.ifBlank { web.url.orEmpty() })
        val aid = attemptId
        if (cid.isBlank() || aid.isBlank()) {
            toast("Не найдены challenge/attempt id — открой задание заново")
            return
        }
        submitBtn.isEnabled = false
        info.text = "Отправляю ${answerPayloads.length()} ответов…"
        app.log.meta("WEBVIEW_SUBMIT", "challenge=$cid attempt=$aid answers=${answerPayloads.length()}")
        val js = """
(function(){
  window.__cdzSubmitResult = '';
  (async function(){
    try {
      var payloads = $answerPayloads;
      var cid = ${org.json.JSONObject.quote(cid)};
      var aid = ${org.json.JSONObject.quote(aid)};
      var base = '/webtests/exam/rest/secure';
      for (var i=0; i<payloads.length; i++) {
        var p = payloads[i];
        var ans = {'@answer_type': p.type};
        for (var k in p.userAnswer) ans[k] = p.userAnswer[k];
        var body = {challenge_task_id: p.id, challenge_attempt_id: aid, answer: ans};
        var fd = new FormData();
        fd.append('request', new Blob([JSON.stringify(body)], {type:'application/json'}));
        var r = await fetch(base + '/challenge/task/answer', {method:'POST', body:fd, credentials:'include'});
        if (!r.ok) { window.__cdzSubmitResult = 'Ошибка '+r.status+': '+(await r.text()).slice(0,200); return; }
      }
      var r2 = await fetch(base + '/challenge/'+cid+'/complete_attempt', {
        method:'POST', headers:{'Content-Type':'application/json'},
        body:JSON.stringify({challenge_id:cid}), credentials:'include'
      });
      window.__cdzSubmitResult = r2.ok ? 'ok' : ('Ошибка завершения '+r2.status);
    } catch(e) { window.__cdzSubmitResult = 'Ошибка: '+e; }
  })();
})();
""".trimIndent()
        web.evaluateJavascript(js, null)
        ui.post(submitPoll)
    }

    private val submitPoll = object : Runnable {
        override fun run() {
            web.evaluateJavascript("window.__cdzSubmitResult || ''") { result ->
                val v = runCatching { JSONObject("{\"v\":$result}").optString("v") }.getOrDefault("")
                if (v.isNotBlank()) {
                    (application as App).log.meta("WEBVIEW_SUBMIT_RESULT", v)
                    submitBtn.isEnabled = true
                    info.text = if (v == "ok") "Ответы отправлены ✅" else v
                    AlertDialog.Builder(this@CdzWebViewActivity)
                        .setTitle(if (v == "ok") "Готово" else "Результат отправки")
                        .setMessage(if (v == "ok") "Ответы отправлены и попытка завершена." else v)
                        .setPositiveButton("OK", null)
                        .show()
                } else {
                    ui.postDelayed(this, 1000)
                }
            }
        }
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
  function tryCap(t, u){
    if (!t) return;
    window.__cdzCap = t;
    if (u) window.__cdzChallengeUrl = u;
    try {
      var o = JSON.parse(t);
      var a = o.challenge_attempt_id || o.attempt_id ||
        (o.response && (o.response.challenge_attempt_id || o.response.attempt_id));
      if (a) window.__cdzAttempt = String(a);
      if (!a && u && u.indexOf('start-attempt') !== -1 && o.id) window.__cdzAttempt = String(o.id);
    } catch(e) {}
  }
  var of = window.fetch;
  if (of) {
    window.fetch = function(input, init){
      var u = typeof input === 'string' ? input : (input && input.url ? input.url : '');
      return of.apply(this, arguments).then(function(r){
        if (u.indexOf('/challenge/') !== -1 && r.clone) {
          r.clone().text().then(function(t){ tryCap(t, u); });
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
        tryCap(this.responseText, this.__cdzUrl);
      }
    });
    return os.apply(this, arguments);
  };
})();
""".trimIndent()
    }
}
