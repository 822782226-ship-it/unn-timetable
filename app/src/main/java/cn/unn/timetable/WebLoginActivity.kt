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

    /**
     * 抓课表：正方课表是网格表，星期在列头、节次在行头、课程在交叉单元格里
     * （含课程名、(1-2节)第8周、教室、教师），旧版按行找“星期一”必然漏掉。
     * 这里在页面里展开 rowspan/colspan 成网格，按列头星期 + 行头节次解析每个
     * 单元格，递归进 iframe；同时把原始行文本带回做成绩/列表视图兜底。
     */
    private fun grabPage() {
        val js = """
            (function(){
              var courses=[], seen={}, rows=[];
              function docsOf(doc,out){
                out.push(doc);
                doc.querySelectorAll('iframe,frame').forEach(function(f){
                  try{ if(f.contentDocument) docsOf(f.contentDocument,out); }catch(e){}
                });
                return out;
              }
              function txt(el){ return ((el.innerText||el.textContent||'')+'').replace(/ /g,' '); }
              function lines(s){
                return s.split(/\n+/).map(function(x){
                  return x.replace(/[-]/g,'').trim().replace(/\s+/g,' ');
                }).filter(function(x){ return x.length>0; });
              }
              function weekdayOf(s){
                var m=s.replace(/\s/g,'').match(/(?:星期|周)([一二三四五六日天])/);
                if(!m) return 0;
                var i='一二三四五六日天'.indexOf(m[1])+1;
                return i>7?7:i;
              }
              function parseBlock(text, weekday, rowSection, rowspan){
                var ls=lines(text);
                if(ls.length===0) return;
                var joined=ls.join(' ');
                var sec=joined.match(/(\d+)\s*[-~至]\s*(\d+)\s*节/) ||
                        joined.match(/第\s*(\d+)\s*节/);
                var wk=joined.match(/(?:第)?(\d+(?:\s*[-,，、]\s*\d+)*)\s*周(\s*[（(][单双][)）])?/);
                if(!sec && !wk) return;
                var secLine=-1;
                for(var i=0;i<ls.length;i++){
                  if(/节|周/.test(ls[i]) && /\d/.test(ls[i])){ secLine=i; break; }
                }
                var name=ls[0].replace(/^【[^】]*】/,'')
                  .replace(/\s*[（(]\d+\s*[-~至]\s*\d+\s*节.*$/,'')
                  .replace(/\s*第?\d+(?:\s*[-,，、]\s*\d+)*\s*周.*$/,'').trim();
                if(!name || name.length<2 || /星期|节次|时间段|课程名称/.test(name)) return;
                var start=sec?parseInt(sec[1]):rowSection;
                if(!start) return;
                var end=sec&&sec[2]?parseInt(sec[2]):start+Math.max(1,rowspan||1)-1;
                var weeks=wk?(wk[1].replace(/\s/g,'')+'周'+(wk[2]?wk[2].replace(/\s/g,''):'')):'';
                var rest=secLine>=0?ls.slice(secLine+1):[];
                rest=rest.filter(function(x){
                  return !/学院|学部|系$|待筛选|已选上/.test(x);
                });
                var room=rest.length>0?rest[0]:'';
                var teacher=rest.length>1?rest[1]:'';
                if(teacher.length>8) teacher='';
                var key=[weekday,start,end,name,weeks,room].join('|');
                if(seen[key]) return;
                seen[key]=1;
                courses.push({name:name,teacher:teacher,room:room,weekday:weekday,
                              start:start,end:end,weeks:weeks});
              }
              docsOf(document,[]).forEach(function(doc){
                doc.querySelectorAll('table').forEach(function(table){
                  var grid=[];
                  var trs=table.querySelectorAll('tr');
                  for(var r=0;r<trs.length;r++){
                    grid[r]=grid[r]||[];
                    var cells=trs[r].cells||[];
                    var rowTexts=[];
                    var c=0;
                    for(var i=0;i<cells.length;i++){
                      while(grid[r][c]) c++;
                      var cell=cells[i];
                      var rs=cell.rowSpan||1, cs=cell.colSpan||1;
                      for(var dr=0;dr<rs;dr++){
                        grid[r+dr]=grid[r+dr]||[];
                        for(var dc=0;dc<cs;dc++)
                          grid[r+dr][c+dc]={el:cell,origin:(dr===0&&dc===0),rs:rs};
                      }
                      rowTexts.push(txt(cell).trim().replace(/\s+/g,' '));
                      c+=cs;
                    }
                    if(rowTexts.join('').length>0) rows.push(rowTexts);
                  }
                  var headerRow=-1, colWeekday={}, best=0;
                  for(var r2=0;r2<grid.length;r2++){
                    var map={}, cnt=0;
                    for(var c2=0;c2<(grid[r2]||[]).length;c2++){
                      var e=grid[r2][c2];
                      if(e&&e.origin){
                        var w=weekdayOf(txt(e.el));
                        if(w){ map[c2]=w; cnt++; }
                      }
                    }
                    if(cnt>best){ best=cnt; headerRow=r2; colWeekday=map; }
                  }
                  if(best<3) return;
                  var minCol=Math.min.apply(null,Object.keys(colWeekday).map(Number));
                  for(var r3=headerRow+1;r3<grid.length;r3++){
                    var rowSection=0;
                    for(var c3=0;c3<minCol;c3++){
                      var he=grid[r3]&&grid[r3][c3];
                      if(he){
                        var hm=txt(he.el).trim().match(/^(\d{1,2})(?:\s*[-~至]\s*\d{1,2})?$/);
                        if(hm) rowSection=parseInt(hm[1]);
                      }
                    }
                    Object.keys(colWeekday).forEach(function(colKey){
                      var col=Number(colKey);
                      var entry=grid[r3]&&grid[r3][col];
                      if(!entry||!entry.origin) return;
                      var cell=entry.el;
                      var blocks=[];
                      cell.querySelectorAll('div').forEach(function(d){
                        var t=txt(d);
                        if(!/节|周/.test(t)||!/\d/.test(t)) return;
                        var inner=false;
                        d.querySelectorAll('div').forEach(function(sub){
                          if(/节|周/.test(txt(sub))) inner=true;
                        });
                        if(!inner) blocks.push(t);
                      });
                      if(blocks.length===0) blocks=[txt(cell)];
                      blocks.forEach(function(b){
                        b.split(/-{3,}|—{2,}/).forEach(function(part){
                          parseBlock(part,colWeekday[col],rowSection,entry.rs);
                        });
                      });
                    });
                  }
                });
              });
              UnnBridge.onGrab(JSON.stringify({courses:courses,rows:rows}),
                               document.title, location.href);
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
        fun onGrab(json: String, title: String, url: String) {
            runOnUiThread {
                try {
                    val root = JSONObject(json)
                    val courses = mutableListOf<Course>()
                    val carr = root.optJSONArray("courses") ?: JSONArray()
                    for (i in 0 until carr.length()) {
                        val o = carr.getJSONObject(i)
                        val name = o.optString("name").trim()
                        val weekday = o.optInt("weekday")
                        val start = o.optInt("start")
                        if (name.isEmpty() || weekday !in 1..7 || start <= 0) continue
                        courses.add(
                            Course(
                                name = name,
                                teacher = o.optString("teacher").trim(),
                                room = o.optString("room").trim(),
                                weekday = weekday,
                                startSection = start,
                                endSection = o.optInt("end", start).coerceAtLeast(start),
                                weeks = o.optString("weeks").trim(),
                                source = "sync"
                            )
                        )
                    }
                    val grades = mutableListOf<Grade>()
                    val rarr = root.optJSONArray("rows") ?: JSONArray()
                    for (i in 0 until rarr.length()) {
                        val row = rarr.getJSONArray(i)
                        val cells = (0 until row.length()).map { row.optString(it) }
                        // 列表视图兜底：网格没解析到时才按行识别
                        if (courses.isEmpty()) parseCourse(cells)?.let { courses.add(it) }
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
        if (cells.any { it.contains("星期") || it.contains("节次") || it.contains("时间段") }) return null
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
