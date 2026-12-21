package cn.unn.timetable

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.app.AlertDialog
import android.graphics.Color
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

    // 学校一卡通/ISIMS 在微信里靠公众号授权免密进入，普通 WebView 打开
    // 会报 ERR_HTTP_RESPONSE_CODE_FAILURE 或只剩空白页。先用微信内置
    // 浏览器标识（UA + X-Requested-With）尝试；仍被拦时提示去微信公众号，
    // 微信的登录态 App 拿不到，不能承诺在 App 内直接打开。
    private val wechatUserAgent =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
            "Chrome/116.0.0.0 Mobile Safari/537.36 XWEB/1160065 MMWEBSDK/20231202 " +
            "MMWEBID/1234 MicroMessenger/8.0.47.2560(0x28002F35) WeChat/arm64 " +
            "NetType/WIFI Language/zh_CN ABI/arm64"

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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

    /** 学校站点（宿舍电量 / 一卡通）：没有取件码提取和二维码登录，改刷新/去微信打开。 */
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
                layoutParams = LinearLayout.LayoutParams(0, dp(44), weight)
                    .apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener { action() }
            })
        }
        barButton("‹ 返回", 0.8f) { finish() }
        bar.addView(TextView(this).apply {
            text = when {
                isSchool -> name
                mode == "identity" && platform == "sf" -> "顺丰 查件"
                mode == "identity" -> "$name 身份码"
                else -> "$name 包裹"
            }
            textSize = 17f
            setTextColor(theme.ink)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f)
        })
        if (isSchool) {
            barButton("刷新", 0.9f) {
                schoolFailureShown = false
                loadSchool(web.url ?: mobileUrl())
            }
            barButton("去微信打开", 1.1f) { showWeChatGuide() }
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

        if (!isSchool) {
            val actionBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), 0, dp(10), dp(8))
            }
            actionBar.addView(Button(this).apply {
                text = "提取本页取件码"
                isAllCaps = false; textSize = 15f
                setTextColor(Color.WHITE)
                setBackgroundColor(theme.accent)
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                    .apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener { extractFromPage() }
            })
            root.addView(actionBar)
        }
        root.addView(TextView(this).apply {
            text = if (platform == "electric")
                "已用微信浏览器标识打开学校 ISIMS 水电系统，点「用量记录」看宿舍电量实时用量和余额，" +
                    "充值前确认绑定房间无误。App 不保存账号密码；" +
                    "若仍打不开或空白，说明学校只认微信授权，点右上「去微信打开」从公众号进入。"
            else if (platform == "card")
                "已用微信浏览器标识打开学校一卡通，查看消费码、余额和水电费缴费。" +
                    "App 不保存账号密码；若仍打不开或空白，说明学校只认微信授权，点右上「去微信打开」从公众号进入。"
            else if (mode == "identity" && platform == "sf")
                "顺丰网页版无独立身份码，这里打开顺丰官方登录/查件页，自己登录查看包裹，App 不保存账号密码。"
            else if (mode == "identity")
                "在官方页面自己登录出示身份码，App 不保存你的账号密码。"
            else "在官方页面自己登录，App 不保存你的账号密码。看到取件码后点上面按钮提取，或复制短信回取件页粘贴。"
            textSize = 12f
            setTextColor(theme.muted)
            setPadding(dp(14), 0, dp(14), dp(8))
        })

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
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
                    // 兜底：仍撞上未知 scheme 错误页时回退到包裹/身份码网页版
                    if (request.isForMainFrame &&
                        error.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
                        toast("已留在网页版，登录后可继续查看")
                        view.loadUrl(mobileUrl())
                    } else if (isSchool && request.isForMainFrame) {
                        // 如一卡通的 ERR_HTTP_RESPONSE_CODE_FAILURE
                        showSchoolFailure()
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView, request: WebResourceRequest,
                    errorResponse: WebResourceResponse
                ) {
                    if (isSchool && request.isForMainFrame &&
                        errorResponse.statusCode >= 400) {
                        showSchoolFailure()
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (!isSchool) return
                    // ISIMS 被拦时页面能加载完但几乎空白（只剩校名），
                    // 等页面渲染一会儿再查正文，太短就提示去微信公众号。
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
        if (isSchool) loadSchool(mobileUrl()) else web.loadUrl(mobileUrl())
    }

    /** 返回 true 表示已拦截（非 http/https 不交给 WebView 加载）。 */
    private fun handleScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = Uri.parse(url).scheme?.lowercase()
        if (scheme == "http" || scheme == "https" || scheme == "about" ||
            scheme == "data" || scheme == "blob" || scheme == "javascript") return false
        if (scheme == "weixin") { openWeChat(); return true }
        // intent:// 带 fallback 时优先回网页版，避免跳走后回不来
        if (scheme == "intent") {
            val fallback = try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    .getStringExtra("browser_fallback_url")
            } catch (e: Exception) { null }
            if (!fallback.isNullOrBlank()) {
                web.loadUrl(fallback)
                return true
            }
        }
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            true
        } catch (e: ActivityNotFoundException) {
            toast("没装对应App或无法拉起，已留在网页版")
            true
        } catch (e: Exception) {
            toast("已留在网页版，登录后可继续查看")
            true
        }
    }

    /** 学校站点：带微信 WebView 的请求头加载，尽量过学校的微信校验。 */
    private fun loadSchool(url: String) {
        web.loadUrl(url, mapOf("X-Requested-With" to "com.tencent.mm"))
    }

    private fun openWeChat() {
        val launch = packageManager.getLaunchIntentForPackage("com.tencent.mm")
        try {
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("weixin://")))
            }
            toast("打开微信后搜学校公众号，从一卡通/水电费缴费进入")
        } catch (e: Exception) {
            toast("没找到微信，请手动打开微信进学校公众号")
        }
    }

    private fun showWeChatGuide() {
        AlertDialog.Builder(this)
            .setTitle("去微信公众号打开")
            .setMessage("学校一卡通/水电系统在微信里靠公众号授权免密进入，" +
                "App 拿不到微信的登录状态。点「打开微信」，搜索学校公众号，" +
                "从一卡通或水电费缴费入口进入，就能看宿舍电量用量记录和余额。")
            .setPositiveButton("打开微信") { _, _ -> openWeChat() }
            .setNegativeButton("留在此页", null)
            .show()
    }

    /** 微信 UA 也被拦（报错/空白）时的兜底：提示跳微信公众号，不让用户对着错误页。 */
    private fun showSchoolFailure() {
        if (!isSchool || schoolFailureShown || isFinishing) return
        schoolFailureShown = true
        AlertDialog.Builder(this)
            .setTitle("学校系统没打开")
            .setMessage("已经用微信浏览器标识尝试了，还是被学校拦下——" +
                "一卡通/水电系统只认微信公众号授权，App 内打不开。" +
                "点「打开微信」，搜索学校公众号，从一卡通或水电费缴费入口进入看用量。")
            .setPositiveButton("打开微信") { _, _ -> openWeChat() }
            .setNeutralButton("重新尝试") { _, _ ->
                schoolFailureShown = false
                loadSchool(mobileUrl())
            }
            .setNegativeButton("留在此页", null)
            .show()
    }

    private fun applyUserAgent() {
        web.settings.userAgentString = if (isSchool) wechatUserAgent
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
