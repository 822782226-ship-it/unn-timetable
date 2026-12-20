package cn.unn.timetable

import android.app.Activity
import android.content.ContentValues
import android.graphics.Color
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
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
 * 网页登录，两个入口都保留：
 * 1) 微信扫码（默认）：桌面 UA 打开一网通办统一身份认证，页面显示微信扫码登录二维码
 *    （移动 UA 只会给公众号关注码，所以必须桌面 UA）。点「保存二维码」或长按二维码
 *    存到相册，微信扫一扫选相册图片确认登录，WebView 自动跳转进一网通办。
 * 2) 账号密码：直开正方教务登录页，填学号、密码、验证码。
 * 登录后保持登录态，进入个人课表页可抓表格解析导入。
 */
class WebLoginActivity : Activity() {

    companion object {
        private const val JW_LOGIN = "https://jw.unn.edu.cn/jwglxt/xtgl/login_slogin.html"
        private const val EHALL = "https://ehall.unn.edu.cn/"
    }

    private lateinit var web: WebView
    private lateinit var store: Store
    private var scanMode = true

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
            text = "登录教务"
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
            text = "微信扫码：点「保存二维码」存相册 → 微信扫一扫选相册图片确认登录 → 进「教务系统」→「个人课表查询」→ 点右上「导入本页课表」。也可切换账号密码登录。页面太小可双指缩放。"
            textSize = 13f
            setTextColor(Color.parseColor("#8A8578"))
            setPadding(dp(16), 0, dp(16), dp(8))
        })

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        switchRow.addView(Button(this).apply {
            text = "微信扫码登录"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { scanMode = true; web.loadUrl(EHALL) }
        })
        switchRow.addView(Button(this).apply {
            text = "账号密码登录"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { scanMode = false; web.loadUrl(JW_LOGIN) }
        })
        switchRow.addView(Button(this).apply {
            text = "保存二维码"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { saveQr() }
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
            // 桌面 UA：移动端只给公众号关注码，桌面版统一认证才有微信扫码登录码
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
                    // 扫码模式：自动切到微信扫码登录页签（不是公众号关注码）
                    if (scanMode) view?.evaluateJavascript(
                        "(function(){var els=document.querySelectorAll('a,button,span,div,li');" +
                        "for(var i=0;i<els.length;i++){var t=(els[i].innerText||'').trim();" +
                        "if(t==='微信扫码登录'||t==='扫码登录'||t==='微信登录'||t==='企业微信扫码')" +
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

        // 长按二维码图片保存到相册
        web.setOnLongClickListener {
            val hit = web.hitTestResult
            val url = hit.extra
            if ((hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                    hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) && url != null) {
                saveQrFromUrl(url); true
            } else false
        }
        web.loadUrl(EHALL)
    }

    /** 找页面里最大的二维码图（img 或 canvas），转 dataURL 交 Bridge 保存。 */
    private fun saveQr() {
        val js = """
            (function(){
              var best=null,bestArea=0;
              document.querySelectorAll('img,canvas').forEach(function(el){
                var w=el.naturalWidth||el.width||el.clientWidth, h=el.naturalHeight||el.height||el.clientHeight;
                var a=w*h;
                if(w>=80&&h>=80&&Math.abs(w-h)<w*0.3&&a>bestArea){best=el;bestArea=a;}
              });
              if(!best){UnnBridge.onQr('');return;}
              try{
                var c=document.createElement('canvas');
                c.width=best.naturalWidth||best.width||best.clientWidth;
                c.height=best.naturalHeight||best.height||best.clientHeight;
                c.getContext('2d').drawImage(best,0,0,c.width,c.height);
                UnnBridge.onQr(c.toDataURL('image/png'));
              }catch(e){ UnnBridge.onQr(best.src||''); }
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    private fun saveQrFromUrl(url: String) {
        if (url.startsWith("data:")) { saveQrData(url); return }
        Thread {
            try {
                val bytes = java.net.URL(url).openStream().readBytes()
                runOnUiThread { writeToAlbum(bytes) }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "保存失败：${'$'}{e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun saveQrData(dataUrl: String) {
        try {
            val b64 = dataUrl.substringAfter("base64,", "")
            if (b64.isEmpty()) throw Exception("没识别到二维码，先等二维码加载出来")
            writeToAlbum(Base64.decode(b64, Base64.DEFAULT))
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${'$'}{e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun writeToAlbum(bytes: ByteArray) {
        try {
            val name = "unn-login-qr-${'$'}{System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/南院课表")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("无法写入相册")
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            Toast.makeText(this, "二维码已存相册，打开微信扫一扫选相册图片登录", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${'$'}{e.message}，可截图后微信扫相册", Toast.LENGTH_LONG).show()
        }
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
        fun onQr(data: String) {
            runOnUiThread {
                if (data.isEmpty()) Toast.makeText(
                    this@WebLoginActivity, "没找到二维码，等页面加载完或点「微信扫码登录」刷新", Toast.LENGTH_LONG
                ).show() else if (data.startsWith("data:")) saveQrData(data) else saveQrFromUrl(data)
            }
        }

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
