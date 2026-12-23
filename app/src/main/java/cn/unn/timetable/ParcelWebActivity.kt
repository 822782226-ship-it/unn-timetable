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
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONTokener

/**
 * 官方网页入口：淘宝 / 拼多多 / 京东 / 顺丰包裹与身份码。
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
    private var lastSchemeToastAt = 0L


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

    private fun mobileUrl(): String = if (mode == "identity") identityUrl() else when (platform) {
        "pinduoduo" -> "https://mobile.yangkeduo.com/orders.html"
        "jd" -> "https://wqs.jd.com/order/orderlist_merge.shtml"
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
        root.addView(bar)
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
        root.addView(TextView(this).apply {
            text = if (mode == "identity" && platform == "sf")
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
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView, request: WebResourceRequest
                ): Boolean = handleScheme(request.url?.toString())

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean =
                    handleScheme(url)

                override fun onReceivedError(
                    view: WebView, request: WebResourceRequest, error: WebResourceError
                ) {
                    if (request.isForMainFrame &&
                        error.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
                        schemeToast()
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    injectStayInApp(view)
                }
            }
            webChromeClient = WebChromeClient()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        applyUserAgent()
        root.addView(web)
        setContentView(root)
        web.loadUrl(mobileUrl())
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

    private fun applyUserAgent() {
        web.settings.userAgentString = if (desktop)
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
        else null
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
