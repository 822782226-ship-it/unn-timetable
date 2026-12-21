package cn.unn.timetable

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.EditText
import org.json.JSONTokener

/**
 * 官方网页入口：淘宝 / 拼多多 / 京东 / 顺丰包裹与身份码，
 * 以及学校一卡通（card.unn.edu.cn）和 ISIMS 水电费（wdkzf.unn.edu.cn，
 * 宿舍电量实时用量在「用量记录」里）。
 * 打开官方页面，用户自己登录查看；App 不索要、不保存账号密码，
 * 登录态由 WebView Cookie 保持在本机。
 * 「提取本页取件码」只读取当前页面文字，用与短信粘贴相同的规则提取。
 * 「二维码登录」切桌面版官方登录页，用对应平台 App 扫码登录。
 */
class ParcelWebActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var store: Store
    private var platform = "taobao"
    private var mode = "parcel" // parcel 包裹 / identity 官方身份码
    private var desktop = false
    private var schoolFailureShown = false
    private var schoolEntry = "direct" // direct 直达 / ehall 一网通办 / link 粘贴链接
    private var ehallAutoClicked = false
    private var lastSchoolError = ""
    private var lastSchemeToastAt = 0L

    // 学校一卡通/ISIMS 在微信里靠公众号授权免密进入，普通 WebView 打开
    // 会报 ERR_HTTP_RESPONSE_CODE_FAILURE 或只剩空白页。先用微信内置
    // 浏览器标识（UA + X-Requested-With）尝试；仍被拦时换一网通办/粘贴链接等 App 内入口，
    // 微信的登录态 App 拿不到，不能承诺在 App 内直接打开。
    private val wechatUserAgent =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
            "Chrome/116.0.0.0 Mobile Safari/537.36 XWEB/1160065 MMWEBSDK/20231202 " +
            "MMWEBID/1234 MicroMessenger/8.0.47.2560(0x28002F35) WeChat/arm64 " +
            "NetType/WIFI Language/zh_CN ABI/arm64"

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 14, strokeColor: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    // 官方身份码页（用户自己登录出示，App 不保存账号密码）
    private fun identityUrl(): String = when (platform) {
        "pinduoduo" -> "https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"
        // 京东官方身份码网页（自己登录出示）
        "jd" -> "https://convenient-h5.jd.com/identityCode?channel=xueshengjirukou"
        // 顺丰网页版无独立身份码页，进官方登录/查件页自己登录查看
        "sf" -> "https://www.sf-express.com/chn/sc/login"
        else -> "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/" +
            "last-mile-fe/end-collect-platform/identity-code"
    }

    /** 学校站点（宿舍电量 / 一卡通）：没有取件码提取和二维码登录，改刷新/一网通办。 */
    private val isSchool: Boolean get() = platform == "electric" || platform == "card"

    private fun mobileUrl(): String = if (mode == "identity") identityUrl() else when (platform) {
        // 学校 ISIMS 智能收费系统（水电费）：自己登录，点「用量记录」看宿舍电量实时用量
        "electric" -> "https://wdkzf.unn.edu.cn/"
        // 学校一卡通：消费码、卡片充值、水电费缴费入口
        "card" -> "https://card.unn.edu.cn/"
        "pinduoduo" -> "https://mobile.yangkeduo.com/orders.html"
        // 京东手机版订单列表（自己登录看物流/取件码）
        "jd" -> "https://wqs.jd.com/order/orderlist_merge.shtml"
        // 顺丰官方手机版运单查询（自己登录/输运单号查件）
        "sf" -> "https://www.sf-express.com/mobile/cn/sc/dynamic_functions/waybill"
        else -> "https://h5.m.taobao.com/awp/mtb/mtb.htm#!/awp/mtb/olist.htm?tabCode=all"
    }

    private fun qrLoginUrl(): String = when (platform) {
        "pinduoduo" -> "https://www.pinduoduo.com/"
        "jd" -> "https://passport.jd.com/new/login.aspx"
        "sf" -> "https://www.sf-express.com/chn/sc/login"
        else -> "https://login.taobao.com/"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val theme = Themes.byId(store.themeId)
        platform = intent.getStringExtra("platform") ?: "taobao"
        mode = intent.getStringExtra("mode") ?: "parcel"
        val name = when (platform) {
            "pinduoduo" -> "拼多多"
            "jd" -> "京东"
            "sf" -> "顺丰"
            "electric" -> "宿舍电量"
            "card" -> "一卡通"
            else -> "淘宝"
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bg)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(6))
        }
        fun barButton(label: String, weight: Float = 1f, action: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 13f
                setTextColor(theme.ink)
                background = rounded(theme.surface, 14, theme.line)
                layoutParams = LinearLayout.LayoutParams(0, dp(44), weight)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        barButton("‹ 返回", 0.85f) { finish() }
        bar.addView(TextView(this).apply {
            text = when {
                isSchool -> name
                mode == "identity" && platform == "sf" -> "顺丰 查件"
                mode == "identity" -> "$name 身份码"
                else -> "$name 包裹"
            }
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.ink)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f)
        })
        if (isSchool) {
            barButton("刷新", 0.9f) {
                schoolFailureShown = false
                if (schoolEntry == "ehall") web.reload()
                else loadSchool(web.url ?: mobileUrl())
            }
            barButton("一网通办", 1.1f) { openEhall() }
        } else {
            barButton("二维码登录", 1.1f) {
                desktop = true
                applyUserAgent()
                web.loadUrl(qrLoginUrl())
                toast("桌面版官方登录页，用${name}App扫码登录，登录后点「手机版」" +
                    if (mode == "identity") "出示身份码" else "看包裹")
            }
            barButton("手机版", 0.9f) {
                desktop = false
                applyUserAgent()
                web.loadUrl(mobileUrl())
            }
        }
        root.addView(bar)

        if (isSchool) {
            val entryBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), 0, dp(10), dp(8))
            }
            fun entryButton(label: String, action: () -> Unit) {
                entryBar.addView(Button(this).apply {
                    text = label; isAllCaps = false; textSize = 14f
                    setTextColor(theme.ink)
                    background = rounded(theme.surface, 14, theme.line)
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                        .apply { setMargins(dp(3), 0, dp(3), 0) }
                    setOnClickListener { action() }
                })
            }
            entryButton("直达") { openDirect() }
            entryButton("一网通办登录") { openEhall() }
            entryButton("粘贴微信链接") { showPasteLink() }
            root.addView(entryBar)
        }
        if (!isSchool) {
            val actionBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), 0, dp(10), dp(8))
            }
            actionBar.addView(Button(this).apply {
                text = "提取本页取件码"
                isAllCaps = false; textSize = 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                background = rounded(theme.accent, 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { extractFromPage() }
            })
            root.addView(actionBar)
        }
        root.addView(TextView(this).apply {
            text = if (platform == "electric")
                "就在 App 里看：先用微信浏览器标识直达学校 ISIMS 水电系统，点「用量记录」看宿舍电量。" +
                    "直达被拦就点「一网通办登录」扫码登录，登录后自动找水电应用进入；" +
                    "还不行就在微信里复制该页链接，回来点「粘贴微信链接」在 App 内打开。充值前确认绑定房间无误。"
            else if (platform == "card")
                "就在 App 里看：先用微信浏览器标识直达学校一卡通。" +
                    "直达被拦就点「一网通办登录」扫码登录，登录后自动找一卡通应用进入；" +
                    "还不行就在微信里复制该页链接，回来点「粘贴微信链接」在 App 内打开。"
            else if (mode == "identity" && platform == "sf")
                "顺丰网页版无独立身份码，这里打开顺丰官方登录/查件页，自己登录查看包裹，App 不保存账号密码。"
            else if (mode == "identity")
                "在官方页面自己登录出示身份码，App 不保存你的账号密码。"
            else "在官方页面自己登录，App 不保存你的账号密码。看到取件码后点上面按钮提取，或复制短信回取件页粘贴。"
            textSize = 12f
            setTextColor(theme.muted)
            background = rounded(theme.soft, 12)
            setLineSpacing(0f, 1.15f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(13), 0, dp(13), dp(10)) }
        })

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = !isSchool
            settings.useWideViewPort = true
            if (isSchool) {
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
            }
            // 学校一卡通/水电页可能混排 http 资源，不拦
            if (isSchool) settings.mixedContentMode =
                android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = object : WebViewClient() {
                // 各平台网页常跳转 pinduoduo://、taobao://、jd:// 等 App scheme，
                // WebView 直接加载会报 ERR_UNKNOWN_URL_SCHEME。拦截后尝试拉起
                // 对应 App，拉不起就留在网页版，不让页面变成错误页。
                override fun shouldOverrideUrlLoading(
                    view: WebView, request: WebResourceRequest
                ): Boolean = handleScheme(request.url?.toString())

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean =
                    handleScheme(url)

                override fun onReceivedError(
                    view: WebView, request: WebResourceRequest, error: WebResourceError
                ) {
                    // 未知 scheme 已在 handleScheme 拦截；这里不再重载页面，
                    // 避免身份码生成中反复重载、反复触发跳转。
                    if (request.isForMainFrame &&
                        error.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
                        schemeToast()
                    } else if (isSchool && request.isForMainFrame) {
                        // 如一卡通的 ERR_HTTP_RESPONSE_CODE_FAILURE
                        lastSchoolError = "错误码 ${error.errorCode} ${error.description ?: ""}"
                        showSchoolFailure()
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView, request: WebResourceRequest,
                    errorResponse: WebResourceResponse
                ) {
                    if (isSchool && request.isForMainFrame &&
                        errorResponse.statusCode >= 400) {
                        lastSchoolError = "HTTP ${errorResponse.statusCode}"
                        showSchoolFailure()
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (!isSchool) { injectStayInApp(view); return }
                    if (schoolEntry == "ehall") { tryAutoOpenFromEhall(view, url); return }
                    // ISIMS 被拦时页面能加载完但几乎空白（只剩校名），
                    // 等页面渲染一会儿再查正文，太短就提示换 App 内入口。
                    view.postDelayed({
                        if (isFinishing || schoolFailureShown) return@postDelayed
                        view.evaluateJavascript(
                            "(function(){return document.body?document.body.innerText:'';})()"
                        ) { raw ->
                            val text = try {
                                JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
                            } catch (e: Exception) { "" }
                            val t = text.trim()
                            if (t.length < 20 || t.contains("请在微信") ||
                                t.contains("微信客户端打开")) {
                                showSchoolFailure()
                            }
                        }
                    }, 2500)
                }
            }
            webChromeClient = WebChromeClient()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        applyUserAgent()
        root.addView(web)
        setContentView(root)
        if (isSchool) {
            val saved = store.schoolLink(platform)
            if (saved.startsWith("http")) {
                schoolEntry = "link"; loadSchool(saved)
            } else loadSchool(mobileUrl())
        } else web.loadUrl(mobileUrl())
    }

    /** 跳转被拦截时的提示，节流避免页面反复触发时刷屏。 */
    private fun schemeToast() {
        val now = System.currentTimeMillis()
        if (now - lastSchemeToastAt < 8000) return
        lastSchemeToastAt = now
        toast("已拦截跳转到外部App，留在本软件里继续")
    }

    /**
     * 页面加载后注入：隐藏「打开拼多多APP」等拉起按钮，拦截非 http 链接点击。
     * 身份码页生成中会自动尝试跳 App，靠这里 + handleScheme 双重拦截留在 App 内。
     */
    private fun injectStayInApp(view: WebView) {
        view.evaluateJavascript(
            "(function(){if(window.__unnStay)return;window.__unnStay=1;" +
            "document.addEventListener('click',function(e){" +
            "var a=e.target&&e.target.closest?e.target.closest('a'):null;" +
            "if(a&&a.href&&!/^https?:/i.test(a.href)){e.preventDefault();e.stopPropagation();}" +
            "},true);" +
            "function hide(){var els=document.querySelectorAll('a,button,div,span');" +
            "for(var i=0;i<els.length;i++){var t=(els[i].innerText||'').trim();" +
            "if(t.length<=16&&/^打开.*(APP|App|app)$/.test(t))els[i].style.display='none';}}" +
            "hide();setInterval(hide,1500);})()",
            null
        )
    }

    /**
     * 返回 true 表示已拦截：所有非 http/https scheme 一律留在 App 内，
     * 不再拉起拼多多/淘宝/京东/微信等外部 App（用户明确要留在本软件里）。
     * intent:// 带网页 fallback 时加载 fallback，其余直接吞掉。
     */
    private fun handleScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = Uri.parse(url).scheme?.lowercase()
        if (scheme == "http" || scheme == "https" || scheme == "about" ||
            scheme == "data" || scheme == "blob" || scheme == "javascript") return false
        if (scheme == "intent") {
            val fallback = try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    .getStringExtra("browser_fallback_url")
            } catch (e: Exception) { null }
            if (!fallback.isNullOrBlank() && fallback.startsWith("http")) {
                web.loadUrl(fallback)
                return true
            }
        }
        schemeToast()
        return true
    }

    /** 学校站点：带微信 WebView 的请求头加载，尽量过学校的微信校验。 */
    private fun loadSchool(url: String) {
        web.loadUrl(url, mapOf("X-Requested-With" to "com.tencent.mm"))
    }

    /** 直达：微信 UA 打开学校水电/一卡通根入口。 */
    private fun openDirect() {
        schoolEntry = "direct"; schoolFailureShown = false; lastSchoolError = ""
        applyUserAgent(); loadSchool(mobileUrl())
    }

    /**
     * 一网通办入口：桌面 UA 打开 ehall（和教务扫码登录同一套），
     * 用户扫码登录后，自动在门户里找水电/一卡通应用点进去，
     * 学校单点登录带票据进子系统，全程在 App 内，不跳微信。
     */
    private fun openEhall() {
        schoolEntry = "ehall"; schoolFailureShown = false
        ehallAutoClicked = false; lastSchoolError = ""
        applyUserAgent()
        web.loadUrl("https://ehall.unn.edu.cn/")
        toast("扫码登录一网通办，登录后自动找" +
            if (platform == "electric") "水电应用" else "一卡通应用")
    }

    /** ehall 登录完成（页面出现应用且不在登录页）后，自动点水电/一卡通应用。 */
    private fun tryAutoOpenFromEhall(view: WebView, url: String?) {
        if (ehallAutoClicked) return
        val u = url ?: ""
        if (!u.contains("ehall.unn.edu.cn")) return
        val keywords = if (platform == "electric")
            "'水电费','宿舍电量','水电','电费','用量'"
        else "'一卡通','校园卡','水电费','消费码'"
        view.postDelayed({
            if (isFinishing || ehallAutoClicked || schoolEntry != "ehall") return@postDelayed
            view.evaluateJavascript(
                "(function(){var t=document.body?document.body.innerText:'';" +
                "if(t.indexOf('微信扫码登录')>=0&&t.indexOf('退出')<0)return 'login';" +
                "var kws=[$keywords];var els=document.querySelectorAll('a,button,div,span,li');" +
                "var best=null,bestLen=999;" +
                "for(var i=0;i<els.length;i++){var x=(els[i].innerText||'').trim();" +
                "if(!x||x.length>20)continue;" +
                "for(var j=0;j<kws.length;j++){if(x.indexOf(kws[j])>=0&&x.length<bestLen)" +
                "{best=els[i];bestLen=x.length;break;}}}" +
                "if(best){best.click();return 'clicked:'+(best.innerText||'').trim();}" +
                "return 'notfound';})()"
            ) { raw ->
                val r = try {
                    JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
                } catch (e: Exception) { "" }
                if (r.startsWith("clicked")) {
                    ehallAutoClicked = true
                    // 进子系统后切回微信 UA，后续页面按微信端渲染
                    schoolEntry = "direct"; applyUserAgent()
                    toast("已进入${r.removePrefix("clicked:")}，在 App 里看")
                }
            }
        }, 2000)
    }

    /** 粘贴微信里复制的页面链接，在 App 内用微信 UA 打开并记住（只存本机）。 */
    private fun showPasteLink() {
        val input = EditText(this).apply {
            hint = "粘贴在微信里复制的链接"
            setText(store.schoolLink(platform))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("粘贴微信链接")
            .setMessage("在微信打开" +
                (if (platform == "electric") "水电用量" else "一卡通") +
                "页面，点右上角「···」→「复制链接」，回来粘贴到这里，" +
                "之后就在 App 里打开，链接只存在你手机上。")
            .setView(input)
            .setPositiveButton("在 App 内打开") { _, _ ->
                val link = input.text.toString().trim()
                if (!link.startsWith("http")) {
                    toast("链接不对，要以 http 开头")
                } else {
                    store.setSchoolLink(platform, link)
                    schoolEntry = "link"; schoolFailureShown = false
                    applyUserAgent(); loadSchool(link)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 直达被拦（报错/空白）时的兜底：换 App 内其他入口，不跳微信。 */
    private fun showSchoolFailure() {
        if (!isSchool || schoolFailureShown || isFinishing) return
        if (schoolEntry == "ehall") return
        schoolFailureShown = true
        val where = try {
            val uri = Uri.parse(web.url ?: mobileUrl())
            "${uri.host ?: ""}${uri.path ?: ""}"
        } catch (e: Exception) { "" }
        AlertDialog.Builder(this)
            .setTitle("直达被学校拦下了")
            .setMessage("已用微信浏览器标识直达，还是没打开" +
                (if (lastSchoolError.isNotBlank()) "（$lastSchoolError，$where）" else "") +
                "。换 App 内入口：一网通办扫码登录后自动进" +
                (if (platform == "electric") "水电应用" else "一卡通应用") +
                "；或粘贴微信里复制的链接在 App 内打开。都不用跳微信。")
            .setPositiveButton("一网通办登录") { _, _ -> openEhall() }
            .setNeutralButton("粘贴微信链接") { _, _ -> showPasteLink() }
            .setNegativeButton("留在此页", null)
            .show()
    }

    private fun applyUserAgent() {
        web.settings.userAgentString = if (isSchool && schoolEntry == "ehall")
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        else if (isSchool) wechatUserAgent
        else if (desktop)
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
        else null // 手机版用默认 UA
    }

    private fun extractFromPage() {
        web.evaluateJavascript(
            "(function(){return document.body?document.body.innerText:'';})()"
        ) { raw ->
            val pageText = try {
                JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
            } catch (e: Exception) { "" }
            val extracted = parsePickupCodes(pageText)
            if (extracted.isEmpty()) {
                AlertDialog.Builder(this)
                    .setTitle("没提取到取件码")
                    .setMessage("先登录并打开包裹/物流详情页，页面上出现取件码后再点提取。" +
                        "也可以复制取件短信，回取件页粘贴提取。")
                    .setPositiveButton("知道了", null).show()
            } else {
                val existing = store.pickupCodes.lines().filter { it.isNotBlank() }
                store.pickupCodes = (extracted + existing).distinct().joinToString("\n")
                AlertDialog.Builder(this)
                    .setTitle("已提取 ${extracted.size} 个取件码")
                    .setMessage(extracted.joinToString("\n"))
                    .setPositiveButton("回取件页") { _, _ -> finish() }
                    .setNegativeButton("继续看包裹", null)
                    .show()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack()
        else super.onBackPressed()
    }

    private fun toast(s: String) =
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
