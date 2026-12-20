package cn.unn.timetable

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 网页登录：WebView 用桌面 UA 直开正方教务登录页 jw.unn.edu.cn，
 * 用户填学号、密码、验证码登录（手机扫一网通办二维码只会进公众号，不能用）。
 * 也可切到桌面版一网通办，页面会自动点「账号登录」。
 * 登录后保持登录态，进入个人课表页可抓表格解析导入。
 */
class WebLoginActivity : Activity() {

    companion object {
        private const val JW_LOGIN = "https://jw.unn.edu.cn/jwglxt/xtgl/login_slogin.html"
        private const val EHALL = "https://ehall.unn.edu.cn/"
    }

    private lateinit var web: WebView
    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FFF8E7"))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        bar.addView(Button(this).apply {
            text = "← 返回"
            isAllCaps = false
            setOnClickListener { finish() }
        })
        bar.addView(TextView(this).apply {
            text = "网页登录教务"
            textSize = 16f
            setTextColor(Color.parseColor("#2B2B2B"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), dp(10), 0, 0)
        })
        bar.addView(Button(this).apply {
            text = "导入本页课表"
            isAllCaps = false
            setOnClickListener { grabPage() }
        })
        root.addView(bar)
        root.addView(TextView(this).apply {
            text = "填学号、密码、验证码登录教务 → 打开「个人课表查询」→ 点右上「导入本页课表」。页面太小可双指缩放。"
            textSize = 13f
            setTextColor(Color.parseColor("#8A8578"))
            setPadding(dp(16), 0, dp(16), dp(8))
        })

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        switchRow.addView(Button(this).apply {
            text = "教务账号登录"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { web.loadUrl(JW_LOGIN) }
        })
        switchRow.addView(Button(this).apply {
            text = "一网通办(桌面版)"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { web.loadUrl(EHALL) }
        })
        root.addView(switchRow)

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            // 桌面 UA：一网通办移动端只给公众号二维码，桌面版才有账号密码登录
            settings.userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    CookieManager.getInstance().flush()
                    // 一网通办/统一认证默认可能是扫码页，自动切到账号密码登录
                    view?.evaluateJavascript(
                        "(function(){var els=document.querySelectorAll('a,button,span,div,li');" +
                        "for(var i=0;i<els.length;i++){var t=(els[i].innerText||'').trim();" +
                        "if(t==='账号登录'||t==='密码登录'||t==='用户名登录'||t==='账号密码登录')" +
                        "{els[i].click();break;}}})();", null
                    )
                }
            }
            addJavascriptInterface(Bridge(), "UnnBridge")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        root.addView(web)
        setContentView(root)

        web.loadUrl(JW_LOGIN)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 抓当前页面所有表格文本，交给 Bridge 解析。 */
    private fun grabPage() {
        val js = """
            (function(){
              var rows=[];
              var docs=[document];
              document.querySelectorAll('iframe').forEach(function(f){
                try{ if(f.contentDocument) docs.push(f.contentDocument); }catch(e){}
              });
              docs.forEach(function(doc){
              doc.querySelectorAll('table tr').forEach(function(tr){
                var cells=[];
                tr.querySelectorAll('td,th').forEach(function(td){
                  cells.push((td.innerText||'').trim().replace(/\s+/g,' '));
                });
                if(cells.join('').length>0) rows.push(cells);
              });
              });
              UnnBridge.onRows(JSON.stringify(rows), document.title, location.href);
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun onRows(json: String, title: String, url: String) {
            runOnUiThread {
                try {
                    val arr = JSONArray(json)
                    val courses = mutableListOf<Course>()
                    val grades = mutableListOf<Grade>()
                    for (i in 0 until arr.length()) {
                        val row = arr.getJSONArray(i)
                        val cells = (0 until row.length()).map { row.optString(it) }
                        parseCourse(cells)?.let { courses.add(it) }
                        parseGrade(cells)?.let { grades.add(it) }
                    }
                    if (courses.isEmpty() && grades.isEmpty()) {
                        Toast.makeText(
                            this@WebLoginActivity,
                            "本页没识别到课表/成绩，先登录进入「个人课表查询」再导入",
                            Toast.LENGTH_LONG
                        ).show()
                        return@runOnUiThread
                    }
                    if (courses.isNotEmpty()) {
                        val manual = store.loadCourses().filter { it.source == "manual" }
                        store.saveCourses(courses + manual)
                    }
                    if (grades.isNotEmpty()) store.saveGrades(grades)
                    store.lastSync = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date())
                    Toast.makeText(
                        this@WebLoginActivity,
                        "导入成功：${courses.size} 门课，${grades.size} 条成绩",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                } catch (e: Exception) {
                    Toast.makeText(this@WebLoginActivity, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** 识别一行课表：含周几/节次信息时提取课程名、教师、教室、周次。 */
    private fun parseCourse(cells: List<String>): Course? {
        val joined = cells.joinToString(" ")
        val weekday = when {
            joined.contains("周一") || joined.contains("星期一") -> 1
            joined.contains("周二") || joined.contains("星期二") -> 2
            joined.contains("周三") || joined.contains("星期三") -> 3
            joined.contains("周四") || joined.contains("星期四") -> 4
            joined.contains("周五") || joined.contains("星期五") -> 5
            joined.contains("周六") || joined.contains("星期六") -> 6
            joined.contains("周日") || joined.contains("星期日") || joined.contains("星期天") -> 7
            else -> return null
        }
        val section = Regex("""(\d+)\s*[-~至]\s*(\d+)\s*节""").find(joined)
            ?: Regex("""第\s*(\d+)\s*节""").find(joined) ?: return null
        val start = section.groupValues[1].toInt()
        val end = section.groupValues.getOrNull(2)?.toIntOrNull() ?: start
        val name = cells.firstOrNull { it.length in 2..30 && !it.contains("周") && !it.contains("节") }
            ?: return null
        if (name.contains("课程") && name.length < 6) return null
        val weeks = Regex("""[\d,\-，]+周(\([单双]\))?""").find(joined)?.value ?: ""
        val room = cells.firstOrNull {
            it.contains("教室") || Regex("""[A-Za-z]?\d{3,4}""").matches(it)
        } ?: ""
        val teacher = cells.firstOrNull {
            it.length in 2..4 && it.all { ch -> ch in '一'..'鿿' } && it != name
        } ?: ""
        return Course(name, teacher, room, weekday, start, end, weeks, "sync")
    }

    /** 识别一行成绩：含数字分数且有课程名。 */
    private fun parseGrade(cells: List<String>): Grade? {
        if (cells.size < 3) return null
        val score = cells.firstOrNull { Regex("""\d{1,3}(\.\d+)?""").matches(it) } ?: return null
        val name = cells.firstOrNull { it.length in 2..30 && it.any { ch -> ch in '一'..'鿿' } }
            ?: return null
        if (name.contains("课程名称") || name == "成绩") return null
        return Grade(course = name, score = score)
    }

    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
