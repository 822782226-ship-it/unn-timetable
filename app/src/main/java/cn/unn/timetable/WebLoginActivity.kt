package cn.unn.timetable

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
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
        private const val JW_LOGIN = "https://jw.unn.edu.cn/xtgl/login_slogin.html"
        private const val EHALL = "https://ehall.unn.edu.cn/"
        // 正方个人课表页（顶层打开，避开一网通办跨域 iframe 抓不到表格的问题）
        private const val JW_KB = "https://jw.unn.edu.cn/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151&layout=default"
        // 正方考试信息查询页（根路径部署，与课表同理不带 /jwglxt 前缀）
        private const val JW_EXAM = "https://jw.unn.edu.cn/kwgl/kscx_cxXsksxxIndex.html?gnmkdm=N358105&layout=default"
        // 正方学生成绩查询页（根路径部署 /cjcx/）
        private const val JW_GRADE = "https://jw.unn.edu.cn/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&layout=default"
    }

    private lateinit var web: WebView
    private lateinit var store: Store
    private var scanMode = true
    private var examMode = false
    private var gradeMode = false
    // 登录后自动流程（学超级课程表）：进教务 -> 个人课表查询 -> 自动抓课表导入
    private val handler = Handler(Looper.getMainLooper())
    private var clickedJw = false
    private var clickedKbcx = false
    private var autoGrabbedForUrl = ""
    private var autoMode = false
    private var jumpedToJw = false
    private var pendingGrab = false
    private val autoRunnable = object : Runnable {
        override fun run() {
            probePage()
            handler.postDelayed(this, 2500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        examMode = intent.getStringExtra("target") == "exam"
        gradeMode = intent.getStringExtra("target") == "grade"
        val theme = Themes.byId(store.themeId)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bg)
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
            text = when { examMode -> "考试查询 · 登录教务"; gradeMode -> "成绩查询 · 登录教务"; else -> "登录教务" }
            textSize = 16f
            setTextColor(theme.ink)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), dp(10), 0, 0)
        })
        bar.addView(Button(this).apply {
            text = when { examMode -> "导入本页考试"; gradeMode -> "导入本页成绩"; else -> "导入本页课表" }
            isAllCaps = false
            setOnClickListener { when { examMode -> grabExams(); gradeMode -> grabGrades(); else -> grabPage() } }
        })
        root.addView(bar)
        root.addView(TextView(this).apply {
            text = if (gradeMode)
                "微信扫码：点「保存二维码」存相册 → 微信扫一扫选相册图片确认登录。登录后会自动进入学生成绩查询并导入各科成绩、学分和绩点。也可切换账号密码登录。"
            else if (examMode)
                "微信扫码：点「保存二维码」存相册 → 微信扫一扫选相册图片确认登录。登录后会自动进入考试信息查询并导入考试时间、地点和座位。也可切换账号密码登录。"
            else
                "微信扫码：点「保存二维码」存相册 → 微信扫一扫选相册图片确认登录。登录后会自动进入教务并导入整学期课表，不用手动点。也可切换账号密码登录。页面太小可双指缩放。"
            textSize = 13f
            setTextColor(theme.muted)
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
        handler.postDelayed(autoRunnable, 2500)
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoRunnable)
        super.onDestroy()
    }

    /**
     * 每 2.5 秒探一次页面状态，登录成功后自动走完（学超级课程表一键导入）：
     * 一网通办首页点「教务系统」-> 教务里点「个人课表查询」-> 课表出来自动导入。
     * 每步只自动点一次，失败用户仍可手动点，右上按钮也可手动导入。
     */
    private fun probePage() {
        if (!::web.isInitialized) return
        val js = "(function(){var t=document.body?document.body.innerText:'';" +
            "function has(x){return t.indexOf(x)>=0;}" +
            "var login=has('微信扫码登录')||(has('密码')&&(has('账号登录')||has('用户登录')));" +
            "var table=(has('的课表')||has('课表信息'))&&(has('星期一')||has('星期二'));" +
            "var exam=has('考试信息查询')&&(has('课程名称')||has('考试时间'));" +
            "var grade=has('学生成绩查询')&&(has('课程名称')||has('课程代码'));" +
            "return (table?'T':'-')+(has('个人课表查询')?'K':'-')" +
            "+(has('教务系统')?'J':'-')+(login?'L':'-')+(exam?'E':'-')" +
            "+(has('考试信息查询')?'X':'-')+(grade?'G':'-')+(has('学生成绩查询')?'Y':'-')+'|'+location.href;})();"
        web.evaluateJavascript(js) { value ->
            val raw = value?.trim()?.trim('"') ?: return@evaluateJavascript
            val flags = raw.substringBefore('|')
            val url = raw.substringAfter('|', "")
            if (flags.length < 4) return@evaluateJavascript
            if (gradeMode) {
                when {
                    flags.getOrNull(6) == 'G' && autoGrabbedForUrl != url -> {
                        autoGrabbedForUrl = url
                        autoMode = true
                        Toast.makeText(this, "检测到成绩，正在自动导入…", Toast.LENGTH_SHORT).show()
                        grabGrades()
                    }
                    flags[3] == 'L' -> Unit
                    (flags[0] == 'T' || flags[1] == 'K' || flags[2] == 'J' ||
                        flags.getOrNull(7) == 'Y') && !jumpedToJw -> {
                        jumpedToJw = true
                        autoMode = true
                        Toast.makeText(this, "登录成功，正在打开学生成绩查询…", Toast.LENGTH_SHORT).show()
                        web.loadUrl(JW_GRADE)
                    }
                }
                return@evaluateJavascript
            }
            if (examMode) {
                when {
                    flags.getOrNull(4) == 'E' && autoGrabbedForUrl != url -> {
                        autoGrabbedForUrl = url
                        autoMode = true
                        Toast.makeText(this, "检测到考试安排，正在自动导入…", Toast.LENGTH_SHORT).show()
                        grabExams()
                    }
                    flags[3] == 'L' -> Unit
                    (flags[0] == 'T' || flags[1] == 'K' || flags[2] == 'J' ||
                        flags.getOrNull(5) == 'X') && !jumpedToJw -> {
                        jumpedToJw = true
                        autoMode = true
                        Toast.makeText(this, "登录成功，正在打开考试信息查询…", Toast.LENGTH_SHORT).show()
                        web.loadUrl(JW_EXAM)
                    }
                }
                return@evaluateJavascript
            }
            when {
                // 已登录且不在教务域名：顶层跳到教务课表页（iframe 里跨域抓不到，接口也调不了）
                flags[3] != 'L' && (flags[0] == 'T' || flags[1] == 'K' || flags[2] == 'J') &&
                    !url.contains("jw.unn.edu.cn") && !jumpedToJw -> {
                    jumpedToJw = true
                    autoMode = true
                    Toast.makeText(this, "登录成功，正在打开教务课表导入…", Toast.LENGTH_SHORT).show()
                    web.loadUrl(JW_KB)
                }
                flags[0] == 'T' && autoGrabbedForUrl != url -> {
                    autoGrabbedForUrl = url
                    autoMode = true
                    Toast.makeText(this, "检测到课表，正在自动导入…", Toast.LENGTH_SHORT).show()
                    grabPage()
                }
                flags[3] == 'L' -> Unit // 还在登录页，等用户扫码/输密码
                flags[1] == 'K' && !clickedKbcx -> {
                    clickedKbcx = true
                    Toast.makeText(this, "登录成功，正在打开个人课表…", Toast.LENGTH_SHORT).show()
                    clickByText("个人课表查询")
                }
                flags[2] == 'J' && !clickedJw -> {
                    clickedJw = true
                    Toast.makeText(this, "登录成功，正在进入教务系统…", Toast.LENGTH_SHORT).show()
                    clickByText("教务系统")
                }
            }
        }
    }

    /** 点页面里文字包含 target 的最小元素（点击会冒泡到卡片/菜单的处理器）。 */
    private fun clickByText(target: String) {
        val js = "(function(){var best=null,bestLen=1e9;" +
            "document.querySelectorAll('a,button,li,div,span').forEach(function(el){" +
            "var t=(el.innerText||'').trim();" +
            "if(t.indexOf('$target')>=0&&t.length<bestLen){best=el;bestLen=t.length;}});" +
            "if(best)best.click();})();"
        web.evaluateJavascript(js, null)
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
                runOnUiThread { Toast.makeText(this, "保存失败：${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun saveQrData(dataUrl: String) {
        try {
            val b64 = dataUrl.substringAfter("base64,", "")
            if (b64.isEmpty()) throw Exception("没识别到二维码，先等二维码加载出来")
            writeToAlbum(Base64.decode(b64, Base64.DEFAULT))
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun writeToAlbum(bytes: ByteArray) {
        try {
            val name = "unn-login-qr-${System.currentTimeMillis()}.png"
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
            Toast.makeText(this, "保存失败：${e.message}，可截图后微信扫相册", Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /**
     * 抓课表，两种正方视图都认：列表视图 星期|节次(1-2，不带“节”字)|课表信息（课程名/周数：/上课地点：/教师：），星期常 rowspan 合并；网格视图 星期在列头、节次在行头、课程在交叉单元格。页面里展开 rowspan/colspan 成网格解析，递归进 iframe，同时把原始行文本带回做成绩识别和 Kotlin 侧兜底解析。解析 JS 已用模拟正方页面（列表+网格）离线测试通过。
     */
    private fun grabPage() {
        val cur = web.url ?: ""
        if (!cur.contains("jw.unn.edu.cn")) {
            // 课表嵌在一网通办跨域 iframe 里时顶层抓不到，先顶层进教务再导入
            jumpedToJw = true
            autoGrabbedForUrl = ""
            Toast.makeText(this, "正在进入教务课表页导入…", Toast.LENGTH_SHORT).show()
            web.loadUrl(JW_KB)
            return
        }
        val js = """
            (function(){
            var courses=[], seen={}, rows=[], diag={host:location.host,path:location.pathname,tables:0,iframes:0,textLen:0,pageCourses:0,term:'',api:'未调用',kb:0,apiAttempts:[]};
            function docsOf(doc,out){
            out.push(doc);
            doc.querySelectorAll('iframe,frame').forEach(function(f){
            try{ if(f.contentDocument) docsOf(f.contentDocument,out);}catch(e){}
            });
            return out;
            }
            function txt(el){
            // 不能用 innerText：窄列视觉换行会把课程名切碎（【调】单独一行、名字断成几行）
            try{
            var c=el.cloneNode(true);
            c.querySelectorAll('br').forEach(function(b){ b.replaceWith(document.createTextNode('\n'));});
            c.querySelectorAll('p,div,li,tr').forEach(function(b){ b.appendChild(document.createTextNode('\n'));});
            return (c.textContent||'').replace(/\u00a0/g,' ');
            }catch(e){ return ((el.textContent||'')+'').replace(/\u00a0/g,' ');}
            }
            function lines(s){
            return s.split(/\n+/).map(function(x){
            return x.replace(/[-]/g,'').trim().replace(/\s+/g,' ');
            }).filter(function(x){ return x.length>0;});
            }
            function weekdayOf(s){
            var m=s.replace(/\s/g,'').match(/(?:星期|周)([一二三四五六日天])/);
            if(!m) return 0;
            var i='一二三四五六日天'.indexOf(m[1])+1;
            return i>7?7:i;
            }
            function cleanName(s){
            return (s||'').replace(/[-]/g,'')
            .replace(/^【[^】]*】/,'')
            .replace(/\s*[（(]\d+\s*[-~至]\s*\d+\s*节.*$/,'')
            .replace(/\s*第?\d+(?:\s*[-,，、]\s*\d+)*\s*周.*$/,'')
            .replace(/\s+/g,' ').trim();
            }
            function addCourse(name,teacher,room,weekday,start,end,weeks){
            name=cleanName(name);
            if(!name||name.length<2||name.length>40) return;
            if(/星期|节次|时间段|课表信息|课程名称/.test(name)) return;
            if(!weekday||weekday<1||weekday>7||!start||start<1||start>20) return;
            if(!end||end<start) end=start;
            var key=[weekday,start,end,name,weeks,room].join('|');
            if(seen[key]) return;
            seen[key]=1;
            courses.push({name:name,teacher:(teacher||'').trim(),room:(room||'').trim(),
            weekday:weekday,start:start,end:end,weeks:(weeks||'').trim()});
            }
            function parseInfo(text){
            var ls=lines(text);
            if(ls.length===0) return null;
            var joined=ls.join(' ');
            var compact=joined.replace(/\s+/g,'');
            var weeks='';
            var wm=compact.match(/周数[:：]([0-9][0-9,\-，、]*周(?:[（(][单双][)）])?(?:[,，、][0-9][0-9\-]*周(?:[（(][单双][)）])?)*)/);
            if(wm) weeks=wm[1];
            else{
            var wm2=compact.match(/(?:第)?(\d+(?:[-,，、]\d+)*周(?:[,，、]\d+(?:-\d+)?周)*)([（(][单双][)）])?/);
            if(wm2) weeks=wm2[1]+(wm2[2]||'');
            }
            var room='',teacher='';
            var rm=compact.match(/上课地点[:：](.+?)(?=(?:教师|教学班|校区|上课时间|周数)[:：]|$)/);
            if(rm) room=rm[1];
            var tm=compact.match(/教师[:：](.+?)(?=(?:教学班|校区|上课地点|周数)[:：]|$)/);
            if(tm) teacher=tm[1];
            var name='';
            if(/周数[:：]/.test(compact)){
            var before=compact.split(/周数[:：]/)[0];
            var parts=before.split(/(?:上课地点|教师|教学班|校区)[:：][^]*/);
            name=parts[parts.length-1];
            }else{
            // 网格视图：课程名在「(1-2节)第8周」标记之前，整段取（名字可能被切成多行）
            var cut=compact.search(/[（(]?\d+[-~至]\d+节|第\d+节|第?\d+(?:[-,，、]\d+)*周/);
            name=cut>0?compact.substring(0,cut):ls[0];
            if(!room||!teacher){
            var secLine=-1;
            for(var i=0;i<ls.length;i++){
            if(/节|周/.test(ls[i])&&/\d/.test(ls[i])){ secLine=i; break;}
            }
            var rest=secLine>=0?ls.slice(secLine+1):[];
            rest=rest.filter(function(x){ return!/学院|学部|系$|待筛选|已选上/.test(x);});
            if(!room&&rest.length>0) room=rest[0];
            if(!teacher&&rest.length>1&&rest[1].length<=8) teacher=rest[1];
            }
            }
            return {name:name,weeks:weeks,room:room,teacher:teacher,joined:joined,compact:compact};
            }
            function parseBlock(text,weekday,rowSection,rowspan){
            var info=parseInfo(text);
            if(!info) return;
            var sec=info.compact.match(/(\d+)[-~至](\d+)节/) ||
            info.compact.match(/第(\d+)节/);
            if(!sec&&!info.weeks) return;
            var start=sec?parseInt(sec[1]):rowSection;
            var end=sec&&sec[2]?parseInt(sec[2]):start+Math.max(1,rowspan||1)-1;
            addCourse(info.name,info.teacher,info.room,weekday,start,end,info.weeks);
            }
            function blocksOf(cell){
            var ls=lines(txt(cell));
            var starts=[];
            for(var i=0;i<ls.length;i++){
            if(/周数\s*[:：]/.test(ls[i])||/\d+\s*[-~至]\s*\d+\s*节.*周/.test(ls[i])){
            var st=i;
            if(i>0&&!/周数\s*[:：]|上课地点\s*[:：]|教师\s*[:：]|教学班/.test(ls[i-1])) st=i-1;
            if(starts.length===0||st>starts[starts.length-1]) starts.push(st);
            }
            }
            if(starts.length<=1) return [txt(cell)];
            starts[0]=0;
            var blocks=[];
            for(var k=0;k<starts.length;k++){
            var end=k+1<starts.length?starts[k+1]:ls.length;
            blocks.push(ls.slice(starts[k],end).join('\n'));
            }
            return blocks;
            }
            function parseListRow(rowTexts,rowCells){
            var weekday=0,start=0,end=0,infoIdx=-1,infoLen=0;
            for(var i=0;i<rowTexts.length;i++){
            var t=rowTexts[i].trim();
            if(!weekday&&/^(?:星期|周)[一二三四五六日天]$/.test(t.replace(/\s/g,'')))
            weekday=weekdayOf(t);
            var sm=t.match(/^(?:第)?(\d{1,2})\s*[-~至]\s*(\d{1,2})\s*节?$/) ||
            t.match(/^第\s*(\d{1,2})\s*节$/);
            if(!start&&sm){ start=parseInt(sm[1]); end=sm[2]?parseInt(sm[2]):start;}
            if(t.length>infoLen&&/周/.test(t)){ infoLen=t.length; infoIdx=i;}
            }
            if(!weekday||!start||infoIdx<0) return;
            var cell=rowCells[infoIdx];
            var blocks=cell?blocksOf(cell):[rowTexts[infoIdx]];
            blocks.forEach(function(b){
            var info=parseInfo(b);
            if(info&&info.weeks)
            addCourse(info.name,info.teacher,info.room,weekday,start,end,info.weeks);
            });
            }
            diag.iframes=document.querySelectorAll('iframe,frame').length;
            diag.textLen=document.body?document.body.innerText.length:0;
            docsOf(document,[]).forEach(function(doc){
            doc.querySelectorAll('table').forEach(function(table){
            diag.tables++;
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
            var headerRow=-1,colWeekday={},best=0;
            for(var r2=0;r2<grid.length;r2++){
            var map={},cnt=0;
            for(var c2=0;c2<(grid[r2]||[]).length;c2++){
            var e=grid[r2][c2];
            if(e&&e.origin){
            var w=weekdayOf(txt(e.el));
            if(w){ map[c2]=w; cnt++;}
            }
            }
            if(cnt>best){ best=cnt; headerRow=r2; colWeekday=map;}
            }
            if(best>=3){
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
            blocksOf(entry.el).forEach(function(b){
            b.split(/-{3,}|—{2,}/).forEach(function(part){
            parseBlock(part,colWeekday[col],rowSection,entry.rs);
            });
            });
            });
            }
            }
            for(var r4=0;r4<grid.length;r4++){
            var texts=[],cellsArr=[];
            for(var c4=0;c4<(grid[r4]||[]).length;c4++){
            var en=grid[r4][c4];
            texts.push(en?txt(en.el).trim().replace(/\s+/g,' '):'');
            cellsArr.push(en?en.el:null);
            }
            parseListRow(texts,cellsArr);
            }
            });
            // 锚点兜底：正方网格单元格 id 形如 4-1（星期-节次），课程块 .timetable_con
            doc.querySelectorAll('td[id]').forEach(function(cell){
            var m=(cell.id||'').match(/^([1-7])-(\d{1,2})$/);
            if(!m) return;
            var blocks=cell.querySelectorAll('.timetable_con');
            if(blocks.length===0){ parseBlock(txt(cell),parseInt(m[1]),parseInt(m[2]),1); }
            else blocks.forEach(function(b){ parseBlock(txt(b),parseInt(m[1]),parseInt(m[2]),1); });
            });
            });
            diag.pageCourses=courses.length;
            function send(){ UnnBridge.onGrab(JSON.stringify({courses:courses,rows:rows,diag:diag}),
            document.title, location.href); }
            // 优先走正方数据接口（学超级课程表）：同域 fetch 带登录 Cookie 拿 kbList JSON
            // 学年学期归一化：2026-2027 第1学期 => xnm=2026, xqm=3（第2学期=12, 第3学期=16）
            // 下拉框 value 与显示可能不一致（value=3 显示1，或 value=1 显示1），按显示文本映射，
            // 再依次试原始 value 和按日期推算，全部记录到诊断。
            function selInfo(id,name){
              var el=document.querySelector('#'+id)||document.querySelector('select[name="'+name+'"]');
              if(!el) return {value:'',text:''};
              var opt=el.options&&el.selectedIndex>=0?el.options[el.selectedIndex]:null;
              return {value:el.value||'',text:opt?(opt.text||'').trim():''};
            }
            function termCombos(){
              var a=selInfo('xnm','xnm'), b=selInfo('xqm','xqm');
              var combos=[], seenCombo={};
              function push(xnm,xqm,src){
                if(!xnm||!xqm) return;
                var k=xnm+'/'+xqm;
                if(seenCombo[k]) return;
                seenCombo[k]=1; combos.push({xnm:''+xnm,xqm:''+xqm,src:src});
              }
              var yearM=(a.text+' '+a.value).match(/(20\d{2})/);
              var termMap={'1':'3','2':'12','3':'16'};
              var codeFromText=termMap[b.text.replace(/\s/g,'')]||'';
              var codeFromValue=(b.value==='3'||b.value==='12'||b.value==='16')?b.value:'';
              if(yearM) push(yearM[1],codeFromText||codeFromValue,'下拉显示归一化');
              push(a.value,b.value,'下拉原始value');
              var d=new Date(),y=d.getFullYear(),m=d.getMonth()+1;
              if(m>=8) push(y,'3','日期推算');
              else if(m===1) push(y-1,'3','日期推算');
              else push(y-1,'12','日期推算');
              diag.term='学年下拉 value='+a.value+' 显示='+a.text+
                '；学期下拉 value='+b.value+' 显示='+b.text+
                '；尝试组合 '+combos.map(function(c){return 'xnm='+c.xnm+',xqm='+c.xqm+'('+c.src+')';}).join(' / ');
              return combos;
            }
            function parseKb(list){
              (list||[]).forEach(function(k){
                var wd=parseInt(k.xqj||0);
                if(!(wd>=1&&wd<=7)) wd=weekdayOf(''+(k.xqjmc||k.xqj||''));
                var sec=(''+(k.jcs||k.jcor||k.jc||'')).match(/(\d+)\s*[-~至]\s*(\d+)/);
                var start=0,end=0;
                if(sec){ start=parseInt(sec[1]); end=parseInt(sec[2]); }
                else{
                  var jc=(''+(k.jcs||k.jcor||k.jc||'')).replace(/\s/g,'');
                  var m4=jc.match(/^(\d{2})(\d{2})$/);
                  if(m4){ start=parseInt(m4[1]); end=parseInt(m4[2]); }
                  else if(/^\d+$/.test(jc)){ start=parseInt(jc); end=start; }
                }
                addCourse(k.kcmc||k.kc_mc||'',k.xm||k.jsxm||'',k.cdmc||k.cd_mc||k.jxdd||'',
                  wd,start,end,k.zcd||k.zc||'');
              });
            }
            // 开源正方适配实测：个人课表数据接口 cxXsgrkb，gnmkdm 多为 N2151
            var pageCourses=courses, pageSeen=seen;
            var attempts=[];
            var dir=location.pathname.replace(/[^\/]*$/,'');
            var bases=[];
            [dir,'/kbcx/','/jwglxt/kbcx/'].forEach(function(b){
              if(b&&bases.indexOf(b)<0) bases.push(b);
            });
            var combos=termCombos();
            combos.forEach(function(c){
              bases.forEach(function(b){
                attempts.push({url:b+'xskbcx_cxXsgrkb.html?gnmkdm=N2151',combo:c});
              });
            });
            var first=combos[0];
            bases.forEach(function(b){
              attempts.push({url:b+'xskbcx_cxXsKb.html?gnmkdm=N2151',combo:first});
            });
            bases.forEach(function(b){
              attempts.push({url:b+'xskbcx_cxXsgrkb.html?gnmkdm=N253508',combo:first});
            });
            function tryApi(i){
              if(i>=attempts.length){ courses=pageCourses; seen=pageSeen; send(); return; }
              var at=attempts[i];
              var body='xnm='+encodeURIComponent(at.combo.xnm)+'&xqm='+encodeURIComponent(at.combo.xqm)+
                '&kzlx=ck&xsdm=&kclbdm=&kclxdm=';
              var label=at.url+' xnm='+at.combo.xnm+' xqm='+at.combo.xqm;
              fetch(at.url,{method:'POST',credentials:'include',
                headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8',
                'X-Requested-With':'XMLHttpRequest'},body:body})
              .then(function(r){ diag.api='HTTP '+r.status; return r.text().then(function(t){return {status:r.status,t:t};}); })
              .then(function(res){
                var note=label+' -> HTTP '+res.status+' 响应'+res.t.length+'字';
                try{
                  var j=JSON.parse(res.t);
                  var list=j.kbList||j.kbList2||[];
                  diag.kb=list.length;
                  note+=' kbList='+list.length+'条';
                  if(list.length){
                    courses=[]; seen={}; parseKb(list);
                    note+=' 解析出'+courses.length+'门';
                    diag.apiAttempts.push(note);
                    if(courses.length){ send(); return; }
                    // 接口有数据但字段没解析出来：不能清掉页面解析结果，继续试下一个
                    courses=pageCourses; seen=pageSeen;
                  }else{
                    note+=' 顶层字段='+Object.keys(j).slice(0,8).join(',');
                    diag.apiAttempts.push(note);
                  }
                }catch(e){
                  note+=' 非JSON'+(/login|登录|统一身份/.test(res.t)?'(疑似登录页)':'');
                  diag.apiAttempts.push(note);
                }
                tryApi(i+1);
              })
              .catch(function(e){
                diag.api='请求失败';
                diag.apiAttempts.push(label+' -> 请求失败 '+(e&&e.message?e.message:e));
                tryApi(i+1);
              });
            }
            tryApi(0);
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }


    /**
     * 抓考试安排：先解析考试信息查询页表格（表头定位课程名称/考试时间/
     * 考试地点/座位号），再试正方数据接口（路径按当前页目录推导，
     * 根路径部署为 /kwgl/，不套 /jwglxt 前缀）。失败诊断可复制。
     */
    private fun grabExams() {
        val cur = web.url ?: ""
        if (!cur.contains("jw.unn.edu.cn")) {
            jumpedToJw = true
            autoGrabbedForUrl = ""
            Toast.makeText(this, "正在进入教务考试信息查询…", Toast.LENGTH_SHORT).show()
            web.loadUrl(JW_EXAM)
            return
        }
        val js = """
            (function(){
            var exams=[], seen={}, diag={host:location.host,path:location.pathname,tables:0,iframes:0,textLen:0,pageExams:0,term:'',apiAttempts:[]};
            function txt(el){
            try{
            var c=el.cloneNode(true);
            c.querySelectorAll('br').forEach(function(b){ b.replaceWith(document.createTextNode(' '));});
            return (c.textContent||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();
            }catch(e){ return ((el.textContent||'')+'').replace(/\s+/g,' ').trim();}
            }
            function addExam(course,time,room,seat){
            course=(course||'').trim(); time=(time||'').trim();
            room=(room||'').trim(); seat=(seat||'').trim();
            if(!course||course.length<2||course.length>60) return;
            if(/课程名称|考试名称/.test(course)) return;
            if(!time&&!room) return;
            var key=[course,time,room,seat].join('|');
            if(seen[key]) return;
            seen[key]=1;
            exams.push({course:course,time:time,room:room,seat:seat});
            }
            diag.iframes=document.querySelectorAll('iframe,frame').length;
            diag.textLen=document.body?document.body.innerText.length:0;
            var docs=[document];
            document.querySelectorAll('iframe,frame').forEach(function(f){
            try{ if(f.contentDocument) docs.push(f.contentDocument);}catch(e){}
            });
            docs.forEach(function(doc){
            doc.querySelectorAll('table').forEach(function(table){
            diag.tables++;
            var trs=table.querySelectorAll('tr');
            var header=null,map={};
            for(var r=0;r<trs.length;r++){
            var cells=trs[r].cells||[];
            var texts=[];
            for(var i=0;i<cells.length;i++) texts.push(txt(cells[i]));
            if(header===null){
            var m={};
            texts.forEach(function(t,idx){
            if(/课程名称/.test(t)) m.course=idx;
            else if(/考试时间/.test(t)) m.time=idx;
            else if(/考试地点|考试教室|考场/.test(t)) m.room=idx;
            else if(/座位/.test(t)) m.seat=idx;
            });
            if(m.course!==undefined&&(m.time!==undefined||m.room!==undefined)){
            header=r; map=m; continue;
            }
            }else{
            addExam(texts[map.course],map.time!==undefined?texts[map.time]:'',
            map.room!==undefined?texts[map.room]:'',
            map.seat!==undefined?texts[map.seat]:'');
            }
            }
            });
            });
            diag.pageExams=exams.length;
            function send(){ UnnBridge.onGrabExams(JSON.stringify({exams:exams,diag:diag}),
            document.title, location.href); }
            function selInfo(id,name){
              var el=document.querySelector('#'+id)||document.querySelector('select[name="'+name+'"]');
              if(!el) return {value:'',text:''};
              var opt=el.options&&el.selectedIndex>=0?el.options[el.selectedIndex]:null;
              return {value:el.value||'',text:opt?(opt.text||'').trim():''};
            }
            function termCombos(){
              var a=selInfo('xnm','xnm'), b=selInfo('xqm','xqm');
              var combos=[], seenCombo={};
              function push(xnm,xqm,src){
                if(!xnm||!xqm) return;
                var k=xnm+'/'+xqm;
                if(seenCombo[k]) return;
                seenCombo[k]=1; combos.push({xnm:''+xnm,xqm:''+xqm,src:src});
              }
              var yearM=(a.text+' '+a.value).match(/(20\d{2})/);
              var termMap={'1':'3','2':'12','3':'16'};
              var codeFromText=termMap[b.text.replace(/\s/g,'')]||'';
              var codeFromValue=(b.value==='3'||b.value==='12'||b.value==='16')?b.value:'';
              if(yearM) push(yearM[1],codeFromText||codeFromValue,'下拉显示归一化');
              push(a.value,b.value,'下拉原始value');
              var d=new Date(),y=d.getFullYear(),m=d.getMonth()+1;
              if(m>=8) push(y,'3','日期推算');
              else if(m===1) push(y-1,'3','日期推算');
              else push(y-1,'12','日期推算');
              diag.term='学年下拉 value='+a.value+' 显示='+a.text+
                '；学期下拉 value='+b.value+' 显示='+b.text+
                '；尝试组合 '+combos.map(function(c){return 'xnm='+c.xnm+',xqm='+c.xqm+'('+c.src+')';}).join(' / ');
              return combos;
            }
            var pageExams=exams, pageSeen=seen;
            var dir=location.pathname.replace(/[^\/]*$/,'');
            var bases=[];
            [dir,'/kwgl/','/jwglxt/kwgl/'].forEach(function(b){
              if(b&&bases.indexOf(b)<0) bases.push(b);
            });
            var attempts=[];
            termCombos().forEach(function(c){
              bases.forEach(function(b){
                attempts.push({url:b+'kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105',combo:c});
              });
            });
            function tryApi(i){
              if(i>=attempts.length){ exams=pageExams; seen=pageSeen; send(); return; }
              var at=attempts[i];
              var body='xnm='+encodeURIComponent(at.combo.xnm)+'&xqm='+encodeURIComponent(at.combo.xqm)+
                '&ksmcdmb_id=&kch=&kc=&ksrq=&_search=false&nd='+Date.now()+
                '&queryModel.showCount=100&queryModel.currentPage=1'+
                '&queryModel.sortName=&queryModel.sortOrder=asc&time=0';
              var label=at.url+' xnm='+at.combo.xnm+' xqm='+at.combo.xqm;
              fetch(at.url,{method:'POST',credentials:'include',
                headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8',
                'X-Requested-With':'XMLHttpRequest'},body:body})
              .then(function(r){ return r.text().then(function(t){return {status:r.status,t:t};}); })
              .then(function(res){
                var note=label+' -> HTTP '+res.status+' 响应'+res.t.length+'字';
                try{
                  var j=JSON.parse(res.t);
                  var list=j.items||[];
                  note+=' items='+list.length+'条';
                  if(list.length){
                    exams=[]; seen={};
                    list.forEach(function(k){
                      addExam(k.kcmc||'',k.kssj||'',k.cdmc||k.jxdd||'',k.zwh||'');
                    });
                    note+=' 解析出'+exams.length+'门';
                    diag.apiAttempts.push(note);
                    if(exams.length){ send(); return; }
                    exams=pageExams; seen=pageSeen;
                  }else{
                    note+=' 顶层字段='+Object.keys(j).slice(0,8).join(',');
                    diag.apiAttempts.push(note);
                  }
                }catch(e){
                  note+=' 非JSON'+(/login|登录|统一身份/.test(res.t)?'(疑似登录页)':'');
                  diag.apiAttempts.push(note);
                }
                tryApi(i+1);
              })
              .catch(function(e){
                diag.apiAttempts.push(label+' -> 请求失败 '+(e&&e.message?e.message:e));
                tryApi(i+1);
              });
            }
            tryApi(0);
            })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }


    /**
     * 抓成绩：先解析学生成绩查询页表格（表头定位学年/学期/课程名称/成绩/学分/绩点），
     * 再试正方数据接口（路径按当前页目录推导，根路径 /cjcx/，学年学期可空查全部）。
     * 失败诊断可复制。
     */
    private fun grabGrades() {
        val cur = web.url ?: ""
        if (!cur.contains("jw.unn.edu.cn")) {
            jumpedToJw = true
            autoGrabbedForUrl = ""
            Toast.makeText(this, "正在进入教务学生成绩查询…", Toast.LENGTH_SHORT).show()
            web.loadUrl(JW_GRADE)
            return
        }
        val js = """
            (function(){
            var grades=[], seen={}, diag={host:location.host,path:location.pathname,tables:0,iframes:0,textLen:0,pageGrades:0,term:'',apiAttempts:[]};
            function txt(el){
            try{
            var c=el.cloneNode(true);
            c.querySelectorAll('br').forEach(function(b){ b.replaceWith(document.createTextNode(' '));});
            return (c.textContent||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();
            }catch(e){ return ((el.textContent||'')+'').replace(/\s+/g,' ').trim();}
            }
            function addGrade(course,score,credit,point,term){
            course=(course||'').trim(); score=(score||'').trim();
            credit=(credit||'').trim(); point=(point||'').trim(); term=(term||'').trim();
            if(!course||course.length<2||course.length>60) return;
            if(/课程名称|课程代码/.test(course)) return;
            if(!score) return;
            var key=[course,score,credit,point,term].join('|');
            if(seen[key]) return;
            seen[key]=1;
            grades.push({course:course,score:score,credit:credit,point:point,term:term});
            }
            diag.iframes=document.querySelectorAll('iframe,frame').length;
            diag.textLen=document.body?document.body.innerText.length:0;
            var docs=[document];
            document.querySelectorAll('iframe,frame').forEach(function(f){
            try{ if(f.contentDocument) docs.push(f.contentDocument);}catch(e){}
            });
            docs.forEach(function(doc){
            doc.querySelectorAll('table').forEach(function(table){
            diag.tables++;
            var trs=table.querySelectorAll('tr');
            var header=null,map={};
            for(var r=0;r<trs.length;r++){
            var cells=trs[r].cells||[];
            var texts=[];
            for(var i=0;i<cells.length;i++) texts.push(txt(cells[i]));
            if(header===null){
            var m={};
            texts.forEach(function(t,idx){
            if(t==='学年') m.year=idx;
            else if(t==='学期') m.term=idx;
            else if(/课程名称/.test(t)) m.course=idx;
            else if(t==='成绩'||/总评成绩|最终成绩/.test(t)) m.score=idx;
            else if(t==='学分') m.credit=idx;
            else if(t==='绩点') m.point=idx;
            });
            if(m.course!==undefined&&m.score!==undefined){
            header=r; map=m; continue;
            }
            }else{
            var term=((map.year!==undefined?texts[map.year]:'')+' '+
              (map.term!==undefined?('第'+texts[map.term]+'学期'):'')).trim();
            addGrade(texts[map.course],texts[map.score],
            map.credit!==undefined?texts[map.credit]:'',
            map.point!==undefined?texts[map.point]:'',term);
            }
            }
            });
            });
            diag.pageGrades=grades.length;
            function send(){ UnnBridge.onGrabGrades(JSON.stringify({grades:grades,diag:diag}),
            document.title, location.href); }
            function selInfo(id,name){
              var el=document.querySelector('#'+id)||document.querySelector('select[name="'+name+'"]');
              if(!el) return {value:'',text:''};
              var opt=el.options&&el.selectedIndex>=0?el.options[el.selectedIndex]:null;
              return {value:el.value||'',text:opt?(opt.text||'').trim():''};
            }
            var a=selInfo('xnm','xnm'), b=selInfo('xqm','xqm');
            diag.term='学年下拉 value='+a.value+' 显示='+a.text+
              '；学期下拉 value='+b.value+' 显示='+b.text;
            var pageGrades=grades, pageSeen=seen;
            var dir=location.pathname.replace(/[^\/]*$/,'');
            var bases=[];
            [dir,'/cjcx/','/jwglxt/cjcx/'].forEach(function(x){
              if(x&&bases.indexOf(x)<0) bases.push(x);
            });
            var attempts=[];
            bases.forEach(function(x){
              attempts.push(x+'cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005');
            });
            function tryApi(i){
              if(i>=attempts.length){ grades=pageGrades; seen=pageSeen; send(); return; }
              var url=attempts[i];
              var body='xnm=&xqm=&_search=false&nd='+Date.now()+
                '&queryModel.showCount=500&queryModel.currentPage=1'+
                '&queryModel.sortName=&queryModel.sortOrder=asc&time=0';
              fetch(url,{method:'POST',credentials:'include',
                headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8',
                'X-Requested-With':'XMLHttpRequest'},body:body})
              .then(function(r){ return r.text().then(function(t){return {status:r.status,t:t};}); })
              .then(function(res){
                var note=url+' xnm= xqm= -> HTTP '+res.status+' 响应'+res.t.length+'字';
                try{
                  var j=JSON.parse(res.t);
                  var list=j.items||[];
                  note+=' items='+list.length+'条';
                  if(list.length){
                    grades=[]; seen={};
                    list.forEach(function(k){
                      var term=((k.xnmmc||'')+' '+(k.xqmmc?('第'+k.xqmmc+'学期'):'')).trim();
                      addGrade(k.kcmc||'',k.cj||'',k.xf||'',k.jd||'',term);
                    });
                    note+=' 解析出'+grades.length+'门';
                    diag.apiAttempts.push(note);
                    if(grades.length){ send(); return; }
                    grades=pageGrades; seen=pageSeen;
                  }else{
                    note+=' 顶层字段='+Object.keys(j).slice(0,8).join(',');
                    diag.apiAttempts.push(note);
                  }
                }catch(e){
                  note+=' 非JSON'+(/login|登录|统一身份/.test(res.t)?'(疑似登录页)':'');
                  diag.apiAttempts.push(note);
                }
                tryApi(i+1);
              })
              .catch(function(e){
                diag.apiAttempts.push(url+' -> 请求失败 '+(e&&e.message?e.message:e));
                tryApi(i+1);
              });
            }
            tryApi(0);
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
        fun onGrabGrades(json: String, title: String, url: String) {
            runOnUiThread {
                try {
                    val root = JSONObject(json)
                    val grades = mutableListOf<Grade>()
                    val arr = root.optJSONArray("grades") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val course = o.optString("course").trim()
                        if (course.isEmpty()) continue
                        grades.add(Grade(
                            course = course,
                            score = o.optString("score").trim(),
                            credit = o.optString("credit").trim(),
                            point = o.optString("point").trim(),
                            term = o.optString("term").trim()
                        ))
                    }
                    if (grades.isEmpty()) {
                        val d = root.optJSONObject("diag")
                        val attempts = d?.optJSONArray("apiAttempts")
                        val diagText = buildString {
                            appendLine("没导入到成绩。选好学年学期点「查询」后，再点右上「导入本页成绩」。")
                            appendLine()
                            appendLine("诊断信息（可长按选择或点复制发给开发者）：")
                            if (d != null) {
                                appendLine("域名：" + d.optString("host"))
                                appendLine("路径：" + d.optString("path"))
                                appendLine("表格：" + d.optInt("tables") + " 个，框架：" +
                                    d.optInt("iframes") + " 个，页面文本：" + d.optInt("textLen") + " 字")
                                appendLine("页面解析成绩：" + d.optInt("pageGrades") + " 门")
                                appendLine("学年学期：" + d.optString("term"))
                                appendLine("接口尝试：")
                                if (attempts != null && attempts.length() > 0) {
                                    for (i in 0 until attempts.length())
                                        appendLine((i + 1).toString() + ". " + attempts.optString(i))
                                } else appendLine("（无）")
                            } else appendLine("（无诊断数据）")
                        }.trim()
                        val tv = TextView(this@WebLoginActivity).apply {
                            text = diagText
                            textSize = 14f
                            setTextIsSelectable(true)
                            setPadding(dp(20), dp(16), dp(20), dp(8))
                        }
                        android.app.AlertDialog.Builder(this@WebLoginActivity)
                            .setTitle("成绩导入失败")
                            .setView(ScrollView(this@WebLoginActivity).apply { addView(tv) })
                            .setPositiveButton("复制诊断") { _, _ ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("成绩导入诊断", diagText))
                                Toast.makeText(this@WebLoginActivity, "诊断已复制", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("关闭", null)
                            .show()
                        autoMode = false
                        return@runOnUiThread
                    }
                    val preview = grades.take(10).joinToString("\n") {
                        it.course + " " + it.score +
                            if (it.credit.isNotEmpty()) " 学分" + it.credit else ""
                    } + if (grades.size > 10) "\n…共 " + grades.size + " 门" else ""
                    android.app.AlertDialog.Builder(this@WebLoginActivity)
                        .setTitle("导入预览：" + grades.size + " 门成绩")
                        .setMessage(preview)
                        .setPositiveButton("确认导入") { _, _ ->
                            store.saveGrades(grades)
                            store.lastSync = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date())
                            Toast.makeText(this@WebLoginActivity,
                                "导入成功：" + grades.size + " 门成绩，回生活页看", Toast.LENGTH_LONG).show()
                            finish()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(this@WebLoginActivity, "成绩导入失败：" + e.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun onGrabExams(json: String, title: String, url: String) {
            runOnUiThread {
                try {
                    val root = JSONObject(json)
                    val exams = mutableListOf<Exam>()
                    val arr = root.optJSONArray("exams") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val course = o.optString("course").trim()
                        if (course.isEmpty()) continue
                        exams.add(Exam(
                            course = course,
                            time = o.optString("time").trim(),
                            room = o.optString("room").trim(),
                            seat = o.optString("seat").trim()
                        ))
                    }
                    if (exams.isEmpty()) {
                        val d = root.optJSONObject("diag")
                        val attempts = d?.optJSONArray("apiAttempts")
                        val diagText = buildString {
                            appendLine("没导入到考试安排。选好学年学期点「查询」后，再点右上「导入本页考试」。")
                            appendLine()
                            appendLine("诊断信息（可长按选择或点复制发给开发者）：")
                            if (d != null) {
                                appendLine("域名：" + d.optString("host"))
                                appendLine("路径：" + d.optString("path"))
                                appendLine("表格：" + d.optInt("tables") + " 个，框架：" +
                                    d.optInt("iframes") + " 个，页面文本：" + d.optInt("textLen") + " 字")
                                appendLine("页面解析考试：" + d.optInt("pageExams") + " 门")
                                appendLine("学年学期：" + d.optString("term"))
                                appendLine("接口尝试：")
                                if (attempts != null && attempts.length() > 0) {
                                    for (i in 0 until attempts.length())
                                        appendLine((i + 1).toString() + ". " + attempts.optString(i))
                                } else appendLine("（无）")
                            } else appendLine("（无诊断数据）")
                        }.trim()
                        val tv = TextView(this@WebLoginActivity).apply {
                            text = diagText
                            textSize = 14f
                            setTextIsSelectable(true)
                            setPadding(dp(20), dp(16), dp(20), dp(8))
                        }
                        android.app.AlertDialog.Builder(this@WebLoginActivity)
                            .setTitle("考试导入失败")
                            .setView(ScrollView(this@WebLoginActivity).apply { addView(tv) })
                            .setPositiveButton("复制诊断") { _, _ ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("考试导入诊断", diagText))
                                Toast.makeText(this@WebLoginActivity, "诊断已复制", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("关闭", null)
                            .show()
                        autoMode = false
                        return@runOnUiThread
                    }
                    val preview = exams.sortedBy { it.time }.take(10).joinToString("\n") {
                        it.course + " " + it.time + " " + it.room +
                            if (it.seat.isNotEmpty()) " 座位" + it.seat else ""
                    } + if (exams.size > 10) "\n…共 " + exams.size + " 门" else ""
                    android.app.AlertDialog.Builder(this@WebLoginActivity)
                        .setTitle("导入预览：" + exams.size + " 门考试")
                        .setMessage(preview)
                        .setPositiveButton("确认导入") { _, _ ->
                            store.saveExams(exams)
                            store.lastSync = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date())
                            Toast.makeText(this@WebLoginActivity,
                                "导入成功：" + exams.size + " 门考试，回生活页看地点", Toast.LENGTH_LONG).show()
                            finish()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(this@WebLoginActivity, "考试导入失败：" + e.message, Toast.LENGTH_LONG).show()
                }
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
                        val d = root.optJSONObject("diag")
                        val attempts = d?.optJSONArray("apiAttempts")
                        val diagText = buildString {
                            appendLine("没导入到课表。选好学年学期点「查询」后，再点右上「导入本页课表」。")
                            appendLine()
                            appendLine("诊断信息（可长按选择或点复制发给开发者）：")
                            if (d != null) {
                                appendLine("域名：${d.optString("host")}")
                                appendLine("路径：${d.optString("path")}")
                                appendLine("表格：${d.optInt("tables")} 个，框架：${d.optInt("iframes")} 个，页面文本：${d.optInt("textLen")} 字")
                                appendLine("页面解析课程：${d.optInt("pageCourses")} 门")
                                appendLine("学年学期：${d.optString("term")}")
                                appendLine("接口尝试：")
                                if (attempts != null && attempts.length() > 0) {
                                    for (i in 0 until attempts.length())
                                        appendLine("${i + 1}. ${attempts.optString(i)}")
                                } else appendLine("（无）")
                            } else appendLine("（无诊断数据）")
                        }.trim()
                        val tv = TextView(this@WebLoginActivity).apply {
                            text = diagText
                            textSize = 14f
                            setTextIsSelectable(true)
                            setPadding(dp(20), dp(16), dp(20), dp(8))
                        }
                        android.app.AlertDialog.Builder(this@WebLoginActivity)
                            .setTitle("导入失败")
                            .setView(ScrollView(this@WebLoginActivity).apply { addView(tv) })
                            .setPositiveButton("复制诊断") { _, _ ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("课表导入诊断", diagText))
                                Toast.makeText(this@WebLoginActivity, "诊断已复制", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("关闭", null)
                            .show()
                        autoMode = false
                        return@runOnUiThread
                    }
                    // 导入预览确认（学 Sleepy：抓取 -> 预览 -> 导入），防抓错覆盖
                    val preview = courses.take(10).joinToString("\n") {
                        "周${"一二三四五六日"[it.weekday - 1]} ${it.startSection}-${it.endSection}节 ${it.name}"
                    } + if (courses.size > 10) "\n…共 ${courses.size} 门" else ""
                    android.app.AlertDialog.Builder(this@WebLoginActivity)
                        .setTitle("导入预览：${courses.size} 门课")
                        .setMessage(preview.ifEmpty { "${grades.size} 条成绩" })
                        .setPositiveButton("确认导入") { _, _ ->
                            if (courses.isNotEmpty()) {
                                val manual = store.loadCourses().filter { it.source == "manual" }
                                store.saveCourses(courses + manual)
                            }
                            if (grades.isNotEmpty()) store.saveGrades(grades)
                            store.lastSync = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date())
                            Toast.makeText(this@WebLoginActivity,
                                "导入成功：${courses.size} 门课", Toast.LENGTH_LONG).show()
                            finish()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(this@WebLoginActivity, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

/** 识别一行课表（JS 没解析到时的兜底）：认列表视图的周数/上课地点/教师标签。 */
private fun parseCourse(cells: List<String>): Course? {
val joined = cells.joinToString(" ")
val weekday = when {
joined.contains("星期一") || joined.contains("周一") -> 1
joined.contains("星期二") || joined.contains("周二") -> 2
joined.contains("星期三") || joined.contains("周三") -> 3
joined.contains("星期四") || joined.contains("周四") -> 4
joined.contains("星期五") || joined.contains("周五") -> 5
joined.contains("星期六") || joined.contains("周六") -> 6
joined.contains("星期日") || joined.contains("星期天") || joined.contains("周日") -> 7
else -> return null
}
val section = Regex("""(\d+)\s*[-~至]\s*(\d+)\s*节""").find(joined)
?: cells.firstNotNullOfOrNull {
Regex("""^(?:第)?(\d{1,2})\s*[-~至]\s*(\d{1,2})节?$""").find(it.trim())
}
?: Regex("""第\s*(\d+)\s*节""").find(joined)?: return null
val start = section.groupValues[1].toInt()
val end = section.groupValues.getOrNull(2)?.toIntOrNull()?: start
val info = cells.maxByOrNull { it.length}?: return null
val name = if (info.contains("周数")) {
info.substringBefore("周数").trim().trimEnd('：', ':')
.substringAfterLast(' ').removePrefix("").trim()
} else {
cells.firstOrNull {
it.length in 2..30 &&!it.contains("周") &&!it.contains("节") &&
!it.contains("星期")
}?: return null
}
if (name.length < 2 || name.contains("课表信息") || name.contains("课程名称")) return null
val weeks = Regex(
"""周数\s*[:：]\s*([0-9][0-9,\-，、\s]*周(?:\s*[（(][单双][)）])?(?:\s*[,，、]\s*[0-9][0-9\-]*\s*周(?:\s*[（(][单双][)）])?)*)"""
).find(joined)?.groupValues?.get(1)?.replace(Regex("""\s"""), "")
?: Regex("""[\d,\-，]+周(\([单双]\))?""").find(joined)?.value?: ""
val room = Regex("""上课地点\s*[:：]\s*(.+?)(?=\s*(?:教师|教学班|校区)\s*[:：]|$)""")
.find(joined)?.groupValues?.get(1)?.trim()
?: cells.firstOrNull { it.contains("教室")}?: ""
val teacher = Regex("""教师\s*[:：]\s*(.+?)(?=\s*(?:教学班|校区|上课地点)\s*[:：]|$)""")
.find(joined)?.groupValues?.get(1)?.trim()
?: cells.firstOrNull {
it.length in 2..4 && it.all { ch -> ch in '一'..'鿿'} && it!= name
}?: ""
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
