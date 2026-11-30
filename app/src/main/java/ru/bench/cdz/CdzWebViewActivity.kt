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

/**
 * Тест ЦДЗ прямо в WebView: сам находит challenge/attempt, получает вопросы,
 * решает нейросетью и отправляет ответы в сессии браузера.
 */
class CdzWebViewActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var info: TextView
    private lateinit var autoBtn: Button
    private lateinit var solveBtn: Button
    private lateinit var submitBtn: Button
    private lateinit var jsonBtn: Button
    private val ui = Handler(Looper.getMainLooper())
    private var captured = false
    private var tries = 0
    private var rawJson = ""
    private var tasks: List<CdzTask> = emptyList()
    private var attemptId = ""
    private var challengeId = ""
    private var answerPayloads = org.json.JSONArray()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uuid = intent.getStringExtra("uuid").orEmpty()
        val cfg = (application as App).cfg
        val token = cfg.bearer()

        info = TextView(this).apply {
            text = "Открываю тест…\n${uuid.take(20)}"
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
                view?.evaluateJavascript(BOOTSTRAP, null)
            }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 10, 12, 20)
        }
        autoBtn = Button(this).apply {
            text = "🚀 Решить и отправить"
            textSize = 14f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            setOnClickListener { solve(auto = true) }
        }
        root.addView(bar)
        val bar2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 4, 12, 20)
        }
        solveBtn = Button(this).apply {
            text = "🤖 Решить"
            textSize = 13f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
            setOnClickListener { solve(auto = false) }
        }
        submitBtn = Button(this).apply {
            text = "📤 Отправить"
            textSize = 13f
            isAllCaps = false
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, -2, 2f)
            setOnClickListener { submitAnswers() }
        }
        jsonBtn = Button(this).apply {
            text = "JSON"
            textSize = 12f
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
        bar2.addView(solveBtn); bar2.addView(submitBtn); bar2.addView(jsonBtn)
        root.addView(bar2, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        val entryId = intent.getStringExtra("entry").orEmpty()
        Thread {
            var url = ""
            try {
                val api = MeshApi(cfg, (application as App).log)
                val links = api.materialUrls(listOf(uuid), entryId)
                url = links.firstOrNull { it.contains("challenge", true) }
                    ?: links.firstOrNull { it.startsWith("https://uchebnik.mos.ru") && !it.contains("launch?") }
                    ?: links.firstOrNull().orEmpty()
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_URL_ERR", e.message ?: "?")
            }
            val target = url.ifBlank { "https://uchebnik.mos.ru/cms/materials/$uuid/launch" }
            ui.post {
                info.text = "Открываю: ${target.take(80)}"
                web.loadUrl(target)
            }
        }.start()
        ui.post(poll)
    }

    private val poll = object : Runnable {
        override fun run() {
            web.evaluateJavascript("window.__cdzCap || ''") { result ->
                val raw = runCatching { JSONObject("{\"v\":$result}").optString("v") }.getOrDefault("")
                if (raw.length > 20 && (raw.contains("challenge", true) || raw.contains("\"tasks\"", true))) {
                    captured = true
                    rawJson = raw
                    tasks = CdzParser.parse(raw)
                    web.evaluateJavascript("window.__cdzAttempt || ''") { a ->
                        attemptId = runCatching { JSONObject("{\"v\":$a}").optString("v") }.getOrDefault("")
                    }
                    web.evaluateJavascript("window.__cdzChallengeId || ''") { c ->
                        challengeId = runCatching { JSONObject("{\"v\":$c}").optString("v") }.getOrDefault("")
                        if (challengeId.isBlank()) {
                            challengeId = ExamApi((application as App).cfg, (application as App).log)
                                .challengeId(web.url.orEmpty())
                        }
                        (application as App).log.meta(
                            "WEBVIEW_TASKS",
                            "задач=${tasks.size} cid=$challengeId aid=$attemptId",
                            raw.take(10000)
                        )
                        info.text = "Вопросов: ${tasks.size}. cid=$challengeId attempt=${attemptId.take(8)}"
                        autoBtn.isEnabled = tasks.isNotEmpty()
                        solveBtn.isEnabled = tasks.isNotEmpty()
                        jsonBtn.isEnabled = true
                    }
                }
            }
            tries++
            if (tries < 240) ui.postDelayed(this, 1500)
        }
    }

    private fun solve(auto: Boolean) {
        if (tasks.isEmpty()) return
        autoBtn.isEnabled = false
        solveBtn.isEnabled = false
        info.text = "Считаю ответы…"
        Thread {
            try {
                val app = application as App
                val brain: Brain = if (app.cfg.mode == "opencode") OpenCodeBrain(app.cfg) else OpenAIBrain(app.cfg)
                val prompt = CdzParser.prompt(tasks)
                val reply = brain.ask(SolverEngine.SYSTEM, prompt, null)
                val answers = CdzParser.answers(reply.text)
                app.log.step(1, rawJson.hashCode(), prompt, reply.text, reply.ms)
                val payloads = org.json.JSONArray()
                tasks.forEach { t ->
                    val a = answers[t.id] ?: answers[t.number] ?: return@forEach
                    payloads.put(
                        JSONObject()
                            .put("id", t.id)
                            .put("type", t.answerType)
                            .put("userAnswer", CdzParser.userAnswer(t, a))
                    )
                }
                answerPayloads = payloads
                val text = buildString {
                    append("Ответов: ${payloads.length()}/${tasks.size}\n\n")
                    tasks.forEachIndexed { i, t ->
                        append("${i + 1}. ${t.subjectText()}: ${answers[t.id] ?: answers[t.number] ?: "—"}\n")
                    }
                }
                ui.post {
                    submitBtn.isEnabled = payloads.length() > 0
                    if (auto && payloads.length() > 0) {
                        info.text = "Ответы готовы, отправляю…"
                        submitAnswers()
                    } else {
                        autoBtn.isEnabled = true
                        solveBtn.isEnabled = true
                        showAnswers(text, reply.text)
                    }
                }
            } catch (e: Exception) {
                (application as App).log.meta("WEBVIEW_SOLVE_ERR", e.message ?: "?")
                ui.post {
                    info.text = "Ошибка ИИ: ${e.message?.take(120)}"
                    autoBtn.isEnabled = true
                    solveBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun submitAnswers() {
        if (answerPayloads.length() == 0) return
        if (challengeId.isBlank() || attemptId.isBlank()) {
            toast("Нет challenge/attempt id — перезапусти тест")
            return
        }
        submitBtn.isEnabled = false
        info.text = "Отправляю ${answerPayloads.length()} ответов…"
        (application as App).log.meta("WEBVIEW_SUBMIT", "cid=$challengeId aid=$attemptId n=${answerPayloads.length()}")
        val js = """
(function(){
  window.__cdzSubmitResult = '';
  (async function(){
    try {
      var payloads = $answerPayloads;
      var cid = ${JSONObject.quote(challengeId)};
      var aid = ${JSONObject.quote(attemptId)};
      var base = '/webtests/exam/rest/secure';
      var ok = 0;
      for (var i=0; i<payloads.length; i++) {
        var p = payloads[i];
        var ans = {'@answer_type': p.type};
        for (var k in p.userAnswer) ans[k] = p.userAnswer[k];
        var fd = new FormData();
        fd.append('request', new Blob([JSON.stringify({challenge_task_id:p.id, challenge_attempt_id:aid, answer:ans})], {type:'application/json'}));
        var r = await fetch(base+'/challenge/task/answer', {method:'POST', body:fd, credentials:'include'});
        if (!r.ok) { window.__cdzSubmitResult='Ошибка '+r.status+' на ответе '+(i+1)+': '+(await r.text()).slice(0,160); return; }
        ok++;
      }
      var r2 = await fetch(base+'/challenge/'+cid+'/complete_attempt', {
        method:'POST', headers:{'Content-Type':'application/json'},
        body:JSON.stringify({challenge_id:cid}), credentials:'include'
      });
      var rr = await r2.text();
      window.__cdzSubmitResult = r2.ok ? ('ok:'+ok) : ('complete HTTP '+r2.status+': '+rr.slice(0,160));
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
                    autoBtn.isEnabled = true
                    info.text = "Отправлено: $v"
                    AlertDialog.Builder(this@CdzWebViewActivity)
                        .setTitle(if (v.startsWith("ok")) "Готово ✅" else "Результат")
                        .setMessage("Ответов отправлено: $v")
                        .setPositiveButton("OK", null)
                        .show()
                } else ui.postDelayed(this, 1000)
            }
        }
    }

    private fun CdzTask.subjectText(): String = text.take(70)

    private fun showAnswers(text: String, rawReply: String) {
        AlertDialog.Builder(this)
            .setTitle("Ответы для теста")
            .setMessage(text)
            .setPositiveButton("Копировать") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("cdz-answers", text))
                toast("Ответы скопированы")
            }
            .setNeutralButton("Сырой ответ ИИ") { _, _ ->
                AlertDialog.Builder(this).setTitle("Ответ модели")
                    .setMessage(rawReply.take(4000)).setPositiveButton("OK", null).show()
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
  function tryCap(t,u){
    if(!t) return;
    window.__cdzCap=t;
    if(u) window.__cdzChallengeUrl=u;
    try{
      var o=JSON.parse(t);
      var a=o.challenge_attempt_id||o.attempt_id||(o.response&&(o.response.challenge_attempt_id||o.response.attempt_id));
      if(a) window.__cdzAttempt=String(a);
      var cid=o.challenge_id||(o.response&&o.response.challenge_id);
      if(cid) window.__cdzChallengeId=String(cid);
      if(u){var m=u.match(/challenge\/(\d+)/);if(m)window.__cdzChallengeId=m[1];}
    }catch(e){}
  }
  var of=window.fetch;
  if(of){
    window.fetch=function(input,init){
      var u=typeof input==='string'?input:(input&&input.url?input.url:'');
      return of.apply(this,arguments).then(function(r){
        if(u.indexOf('/challenge/')!==-1&&r.clone) r.clone().text().then(function(t){tryCap(t,u);});
        return r;
      });
    };
  }
  var oo=XMLHttpRequest.prototype.open, os=XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open=function(m,u){this.__cdzUrl=String(u||'');return oo.apply(this,arguments);};
  XMLHttpRequest.prototype.send=function(){
    this.addEventListener('loadend',function(){
      if(String(this.__cdzUrl).indexOf('/challenge/')!==-1) tryCap(this.responseText,this.__cdzUrl);
    });
    return os.apply(this,arguments);
  };
})();
""".trimIndent()

        private val BOOTSTRAP = """
(function(){
  if(window.__cdzBooted) return;
  window.__cdzBooted=true;
  setTimeout(async function(){
    try{
      var u=location.href;
      var m=u.match(/challenge\/(\d+)/)||u.match(/challenge[_-]?id[=:](\d+)/i)||u.match(/[?&]id=(\d+)/);
      if(!m) return;
      var cid=m[1];
      window.__cdzChallengeId=cid;
      var base='/webtests/exam/rest/secure';
      var sr=await fetch(base+'/challenge/'+cid+'/start-attempt',{
        method:'POST',headers:{'Content-Type':'application/json'},
        body:JSON.stringify({challenge_id:cid}),credentials:'include'});
      var sj=await sr.json();
      var aid=sj.challenge_attempt_id||sj.attempt_id||sj.id||
        (sj.response&&(sj.response.challenge_attempt_id||sj.response.attempt_id));
      if(!aid) return;
      window.__cdzAttempt=String(aid);
      var ar=await fetch(base+'/challenge/'+cid+'/assignments/my?attemptId='+aid,{credentials:'include'});
      var at=await ar.text();
      if(at&&at.length>20) window.__cdzCap=at;
    }catch(e){window.__cdzBootErr=String(e);}
  },2500);
})();
""".trimIndent()
    }
}
