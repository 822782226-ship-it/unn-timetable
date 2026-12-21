package cn.unn.timetable

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * 南院课表：取件码 / 课表 / 学分 / 考试 / 生活。
 * 体验对照超级课程表与 WakeUp：周课表日期行+节次时间+跨节合并彩色块、
 * 左右滑切周、点周次选周、今日时间线、课程详情/编辑、空教室参考。
 * 纯原生 View 程序化 UI，无第三方依赖，浅色风格。
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private var tab = 1 // 0取件码 1课表 2学分 3考试 4生活
    private val tabButtons = mutableListOf<Button>()

    /** 周课表正在看的周；null 表示跟随当前周。 */
    private var viewedWeek: Int? = null
    private var showNonCurrent = false
    private var freeSection = 1
    private var gradeQuery = ""

    private val bg = Color.parseColor("#FFF8E7")
    private val ink = Color.parseColor("#2B2B2B")
    private val muted = Color.parseColor("#8A8578")
    private val accent = Color.parseColor("#FF9F2E")

    // 课程块配色：浅底 + 深色顶条（超表同款），同名课程颜色固定
    private val blockPalette = listOf(
        "#E3E0FF" to "#8B7CF6", "#FFE3EC" to "#F2799F", "#D9F2E2" to "#4CAF7D",
        "#FFF0D6" to "#F5A623", "#D9ECFF" to "#4A90D9", "#FFE8D6" to "#F07D3C",
        "#E2F4F1" to "#2BA8A0", "#F3E2FF" to "#A05CD6"
    ).map { Color.parseColor(it.first) to Color.parseColor(it.second) }
    private val cardColors = blockPalette.map { it.first }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        freeSection = currentOrNextSection()
        buildShell()
        render()
        Updater.check(this, manual = false)
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) render()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    // 周课表左右滑切周（学超表/WakeUp 手势）
    private var touchDownX = 0f
    private var touchDownY = 0f
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (tab == 1) {
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = ev.x; touchDownY = ev.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - touchDownX
                    val dy = ev.y - touchDownY
                    if (abs(dx) > dp(72) && abs(dx) > abs(dy) * 2) {
                        val w = viewedWeek ?: store.computedWeek()
                        viewedWeek = if (dx < 0) (w + 1).coerceAtMost(30)
                                     else (w - 1).coerceAtLeast(1)
                        render()
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(8))
        }
        titleView = TextView(this).apply {
            textSize = 26f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        }
        subtitleView = TextView(this).apply {
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(4), 0, 0)
        }
        header.addView(titleView)
        header.addView(subtitleView)
        root.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(24))
        }
        scroll.addView(content)
        root.addView(scroll)

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(6), dp(6), dp(6), dp(10))
            elevation = dp(8).toFloat()
        }
        val labels = listOf("取件码", "课表", "学分", "考试", "生活")
        labels.forEachIndexed { index, label ->
            val btn = Button(this).apply {
                text = label
                textSize = 14f
                isAllCaps = false
                background = null
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                setOnClickListener {
                    tab = index
                    render()
                }
            }
            tabButtons.add(btn)
            bottom.addView(btn)
        }
        root.addView(bottom)
        setContentView(root)
    }

    private fun render() {
        tabButtons.forEachIndexed { i, btn ->
            btn.setTextColor(if (i == tab) accent else muted)
            btn.typeface = if (i == tab) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        titleView.setOnClickListener(null)
        content.removeAllViews()
        when (tab) {
            0 -> renderHome()
            1 -> renderWeek()
            2 -> renderCredits()
            3 -> renderExams()
            else -> renderMine()
        }
    }

    private fun todayWeekday(): Int {
        val d = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return if (d == Calendar.SUNDAY) 7 else d - 1
    }

    private fun weekdayName(w: Int) =
        listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")[w]

    private fun weekdayShort(w: Int) =
        listOf("", "一", "二", "三", "四", "五", "六", "日")[w]

    /** 某周某星期几的日期。 */
    private fun dateOf(week: Int, weekday: Int): Calendar {
        val c = store.mondayOfWeek(week)
        c.add(Calendar.DAY_OF_MONTH, weekday - 1)
        return c
    }

    private fun isToday(cal: Calendar): Boolean {
        val now = Calendar.getInstance()
        return cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    }

    /** 现在正在上/下一节是第几节（空教室默认选节用）。 */
    private fun currentOrNextSection(): Int {
        val now = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
        for ((i, t) in SECTION_TIMES.withIndex()) {
            if (now <= t.second) return i + 1
        }
        return 1
    }

    private fun card(color: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(color)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun text(s: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun emptyHint(s: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        val c = card(Color.WHITE)
        c.addView(text(s, 15f, muted))
        if (actionLabel != null && action != null) {
            c.addView(Button(this).apply {
                text = actionLabel; isAllCaps = false; textSize = 15f
                setTextColor(Color.WHITE); background = rounded(accent, 12)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
                ).apply { topMargin = dp(12) }
                setOnClickListener { action() }
            })
        }
        content.addView(c)
    }

    private fun blockColors(course: Course): Pair<Int, Int> =
        blockPalette[(course.name.hashCode() and 0x7fffffff) % blockPalette.size]

    private fun goImport() {
        startActivity(android.content.Intent(this, WebLoginActivity::class.java))
    }

    /** 课程详情（学超表点块看详情）：日期/节次时间/周次/教室/教师，可编辑删除。 */
    private fun showCourseDetail(course: Course, week: Int) {
        val date = dateOf(week, course.weekday)
        val dateStr = SimpleDateFormat("M月d日", Locale.CHINA).format(date.time)
        val msg = StringBuilder()
        msg.append("${weekdayName(course.weekday)} $dateStr · 第${week}周\n")
        msg.append("第${course.startSection}-${course.endSection}节")
        val range = courseTimeRange(course)
        if (range.isNotEmpty()) msg.append("  $range")
        if (course.weeks.isNotEmpty()) msg.append("\n周次：${course.weeks}")
        if (course.room.isNotEmpty()) msg.append("\n教室：${course.room}")
        if (course.teacher.isNotEmpty()) msg.append("\n教师：${course.teacher}")
        AlertDialog.Builder(this)
            .setTitle(course.name)
            .setMessage(msg.toString())
            .setPositiveButton("编辑") { _, _ -> showAddCourse(editing = course) }
            .setNeutralButton("删除") { _, _ -> confirmDelete(course) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun confirmDelete(course: Course) {
        AlertDialog.Builder(this)
            .setTitle(course.name)
            .setMessage("删除这门课？重新导入课表会恢复教务里的课。")
            .setPositiveButton("删除") { _, _ ->
                val list = store.loadCourses()
                list.remove(course)
                store.saveCourses(list)
                toast("已删除")
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 今日/列表课程卡：左侧时间轴 + 课程名@教室 + 状态。 */
    private fun courseCard(course: Course, week: Int, showWeekday: Boolean = false) {
        val (bgColor, _) = blockColors(course)
        val c = card(bgColor)
        val head = if (showWeekday) "${weekdayName(course.weekday)} · " else ""
        val title = course.name +
            if (course.room.isNotEmpty()) " @${course.room}" else ""
        c.addView(text("$head$title", 17f, ink, bold = true))
        val meta = mutableListOf<String>()
        meta.add("第${course.startSection}-${course.endSection}节")
        val range = courseTimeRange(course)
        if (range.isNotEmpty()) meta.add(range)
        if (course.teacher.isNotEmpty()) meta.add(course.teacher)
        if (course.weeks.isNotEmpty()) meta.add(course.weeks)
        c.addView(text(meta.joinToString(" · "), 13f, Color.parseColor("#5C574C")).apply {
            setPadding(0, dp(4), 0, 0)
        })
        c.setOnClickListener { showCourseDetail(course, week) }
        c.setOnLongClickListener { confirmDelete(course); true }
        content.addView(c)
    }

    // ---------- 取件码 / 今日（超表首页：今日时间线 + 快捷入口） ----------
    private fun renderHome() {
        val week = store.computedWeek()
        val dateStr = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
        titleView.text = "校园助手"
        subtitleView.text = "$dateStr · 第${week}周 · ${store.termLabel}"
        val wd = todayWeekday()
        val all = store.loadCourses()
        val today = all.filter { it.weekday == wd && courseInWeek(it, week) }
            .sortedBy { it.startSection }

        // 下一节课提醒卡
        val now = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
        val next = today.firstOrNull { sectionEnd(it.endSection) >= now }
        val hero = card(if (next != null) accent else Color.WHITE)
        if (next == null) {
            hero.addView(text(
                if (all.isEmpty()) "还没导入课表" else "今天的课上完了 🎉",
                18f, ink, bold = true))
            hero.addView(text(
                if (all.isEmpty()) "登录教务一键导入整学期课表"
                else "明天见，记得看明日预告",
                14f, muted).apply { setPadding(0, dp(6), 0, 0) })
            if (all.isEmpty()) {
                hero.addView(Button(this).apply {
                    text = "登录教务导入课表"; isAllCaps = false; textSize = 16f
                    setTextColor(Color.WHITE); background = rounded(accent, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
                    ).apply { topMargin = dp(12) }
                    setOnClickListener { goImport() }
                })
            }
        } else {
            val inClass = sectionStart(next.startSection) <= now
            hero.addView(text(if (inClass) "正在上课" else "下一节课", 13f,
                Color.WHITE))
            hero.addView(text(next.name, 22f, Color.WHITE, bold = true)
                .apply { setPadding(0, dp(4), 0, 0) })
            hero.addView(text(
                "第${next.startSection}-${next.endSection}节 ${courseTimeRange(next)}" +
                    (if (next.room.isNotEmpty()) " · ${next.room}" else "") +
                    (if (next.teacher.isNotEmpty()) " · ${next.teacher}" else ""),
                14f, Color.WHITE).apply { setPadding(0, dp(6), 0, 0) })
            hero.setOnClickListener { showCourseDetail(next, week) }
        }
        content.addView(hero)

        // 快捷入口（学超表一站式宫格）
        val entries = listOf(
            "周课表" to { tab = 1; render() },
            "空教室" to { tab = 1; viewedWeek = null; render(); showFreeRooms() },
            "考试" to { tab = 3; render() },
            "学分成绩" to { tab = 2; render() }
        )
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        entries.forEach { (label, action) ->
            grid.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 15f
                setTextColor(ink); background = rounded(Color.WHITE, 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        content.addView(grid)

        content.addView(text("今日课程", 17f, ink, bold = true)
            .apply { setPadding(dp(4), dp(6), 0, dp(8)) })
        if (today.isEmpty()) {
            emptyHint(if (all.isEmpty()) "课表是空的，先导入吧。" else "今天没课 🎉")
        } else {
            today.forEach { course ->
                val done = sectionEnd(course.endSection) < now
                val c = card(if (done) Color.parseColor("#F1EDE2")
                             else blockColors(course).first)
                val title = course.name +
                    if (course.room.isNotEmpty()) " @${course.room}" else ""
                c.addView(text(title, 16f, if (done) muted else ink, bold = true))
                c.addView(text(
                    "第${course.startSection}-${course.endSection}节 ${courseTimeRange(course)}" +
                        (if (course.teacher.isNotEmpty()) " · ${course.teacher}" else "") +
                        (if (done) " · 已结束" else ""),
                    13f, muted).apply { setPadding(0, dp(4), 0, 0) })
                c.setOnClickListener { showCourseDetail(course, week) }
                c.setOnLongClickListener { confirmDelete(course); true }
                content.addView(c)
            }
        }

        // 明日预告（周日看下周一）
        val tomorrowWd = if (wd == 7) 1 else wd + 1
        val tomorrowWeek = if (wd == 7) week + 1 else week
        val tomorrow = all.filter {
            it.weekday == tomorrowWd && courseInWeek(it, tomorrowWeek)
        }.sortedBy { it.startSection }
        if (tomorrow.isNotEmpty()) {
            content.addView(text("明日预告", 17f, ink, bold = true)
                .apply { setPadding(dp(4), dp(10), 0, dp(8)) })
            tomorrow.forEach { courseCard(it, tomorrowWeek) }
        }

        // 取件码：粘贴短信/通知自动提取（淘宝/拼多多无个人接口，不直连账号）
        content.addView(text("取件码", 17f, ink, bold = true)
            .apply { setPadding(dp(4), dp(10), 0, dp(4)) })
        content.addView(text(
            "淘宝、拼多多没有开放个人取件码接口，不能直连你的账号自动同步。" +
                "收到取件短信/通知后复制粘贴进来，App 自动提取取件码和取件点。",
            12f, muted).apply { setPadding(dp(4), 0, 0, dp(8)) })
        // 淘宝/拼多多官方网页入口 + 身份码出示
        val entryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        fun entry(label: String, color: Int, action: () -> Unit) {
            entryRow.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 15f
                setTextColor(Color.WHITE); background = rounded(color, 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        entry("淘宝包裹", Color.parseColor("#FF6A00")) { openParcel("taobao") }
        entry("拼多多包裹", Color.parseColor("#E02E24")) { openParcel("pinduoduo") }
        entry("身份码", Color.parseColor("#2B6CB0")) { showIdentityCode() }
        content.addView(entryRow)
        content.addView(text(
            "淘宝/拼多多在官方页面自己登录查看包裹（支持二维码登录），App 不保存账号密码；" +
                "身份码自己填写后生成条形码大图出示。",
            12f, muted).apply { setPadding(dp(4), 0, 0, dp(8)) })
        val pc = card(Color.WHITE)
        val codes = store.pickupCodes.lines().filter { it.isNotBlank() }
        if (codes.isEmpty()) pc.addView(text("还没有取件码，粘贴短信提取或手动添加", 14f, muted))
        codes.forEach { code ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text(code, 19f, ink, bold = true).apply {
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("取件码", code))
                    toast("已复制，取完长按删除")
                }
                setOnLongClickListener {
                    store.pickupCodes = codes.filter { it != code }.joinToString("\n")
                    toast("已取走删除"); render(); true
                }
            })
            row.addView(Button(this).apply {
                text = "二维码"; isAllCaps = false; textSize = 13f
                setTextColor(ink); background = rounded(Color.parseColor("#F5F0E2"), 10)
                layoutParams = LinearLayout.LayoutParams(dp(76), dp(42))
                setOnClickListener {
                    // 只编码取件码本体（去掉取件点后缀）
                    showCodeImage(code.substringBefore(" · ").trim(), qr = true,
                        title = "取件码二维码")
                }
            })
            pc.addView(row)
        }
        if (codes.isNotEmpty()) pc.addView(text("点取件码复制 · 长按表示已取走删除", 12f, muted)
            .apply { setPadding(0, dp(6), 0, 0) })
        val points = store.pickupPoints.lines().filter { it.isNotBlank() }
        if (points.isNotEmpty()) {
            pc.addView(text("常用取件点：" + points.joinToString("、"), 13f, muted)
                .apply { setPadding(0, dp(8), 0, 0) })
        }
        content.addView(pc)
        val pickupTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        fun pickupTool(label: String, primary: Boolean, action: () -> Unit) {
            pickupTools.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 14f
                setTextColor(if (primary) Color.WHITE else ink)
                background = rounded(if (primary) accent else Color.WHITE, 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        pickupTool("粘贴短信提取", true) { showPastePickup() }
        pickupTool("手动添加", false) {
            val input = EditText(this@MainActivity).apply {
                hint = if (points.isEmpty()) "如 3-2-5012 菜鸟驿站"
                       else "如 3-2-5012 ${points.first()}"
            }
            AlertDialog.Builder(this@MainActivity).setTitle("添加取件码")
                .setView(input)
                .setPositiveButton("保存") { _, _ ->
                    val v = input.text.toString().trim()
                    if (v.isNotEmpty()) {
                        store.pickupCodes = (codes + v).distinct().joinToString("\n")
                        render()
                    }
                }.setNegativeButton("取消", null).show()
        }
        pickupTool("常用取件点", false) { showPickupPoints() }
        content.addView(pickupTools)
    }


    private fun openParcel(platform: String) {
        startActivity(android.content.Intent(this, ParcelWebActivity::class.java)
            .putExtra("platform", platform))
    }

    /** 生成条形码/二维码位图（ZXing）。 */
    private fun codeBitmap(content: String, qr: Boolean, widthPx: Int, heightPx: Int): Bitmap? {
        return try {
            val format = if (qr) com.google.zxing.BarcodeFormat.QR_CODE
                         else com.google.zxing.BarcodeFormat.CODE_128
            val matrix = com.google.zxing.MultiFormatWriter()
                .encode(content, format, widthPx, heightPx)
            val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            for (x in 0 until widthPx) {
                for (y in 0 until heightPx) {
                    bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        } catch (e: Exception) { null }
    }

    /** 大图出示条形码/二维码，自动调到最亮方便扫码，关闭恢复。 */
    private fun showCodeImage(content: String, qr: Boolean, title: String) {
        val screenW = resources.displayMetrics.widthPixels
        val imgW = (screenW * 0.82).toInt()
        val imgH = if (qr) imgW else (imgW * 0.42).toInt()
        val bmp = codeBitmap(content, qr, imgW, imgH)
        if (bmp == null) { toast("生成失败，检查号码格式"); return }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        layout.addView(ImageView(this).apply {
            setImageBitmap(bmp)
            layoutParams = LinearLayout.LayoutParams(imgW, imgH)
        })
        layout.addView(text(content.chunked(4).joinToString(" "), 20f, ink, bold = true)
            .apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, 0)
            })
        val oldBrightness = window.attributes.screenBrightness
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(layout)
            .setPositiveButton(if (qr) "切条形码" else "切二维码") { _, _ ->
                window.attributes = window.attributes.apply {
                    screenBrightness = oldBrightness
                }
                showCodeImage(content, !qr, title)
            }
            .setNegativeButton("关闭") { _, _ ->
                window.attributes = window.attributes.apply {
                    screenBrightness = oldBrightness
                }
            }
            .setOnCancelListener {
                window.attributes = window.attributes.apply {
                    screenBrightness = oldBrightness
                }
            }
            .show()
    }

    /** 菜鸟身份码：用户自己填写（手机号/身份码），只存本机，可修改清除。 */
    private fun showIdentityCode() {
        val saved = store.identityCode
        if (saved.isEmpty()) {
            editIdentityCode()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        val screenW = resources.displayMetrics.widthPixels
        val imgW = (screenW * 0.82).toInt()
        val bmp = codeBitmap(saved, qr = false, imgW, (imgW * 0.42).toInt())
        if (bmp != null) layout.addView(ImageView(this).apply {
            setImageBitmap(bmp)
            layoutParams = LinearLayout.LayoutParams(imgW, (imgW * 0.42).toInt())
        })
        layout.addView(text(saved.chunked(4).joinToString(" "), 22f, ink, bold = true)
            .apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, 0)
            })
        layout.addView(text("出示给驿站扫码取件", 13f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        val oldBrightness = window.attributes.screenBrightness
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        fun restore() {
            window.attributes = window.attributes.apply {
                screenBrightness = oldBrightness
            }
        }
        AlertDialog.Builder(this)
            .setTitle("身份码")
            .setView(layout)
            .setPositiveButton("二维码") { _, _ ->
                restore(); showCodeImage(saved, qr = true, title = "身份码二维码")
            }
            .setNeutralButton("修改/清除") { _, _ -> restore(); editIdentityCode() }
            .setNegativeButton("关闭") { _, _ -> restore() }
            .setOnCancelListener { restore() }
            .show()
    }

    private fun editIdentityCode() {
        val input = EditText(this).apply {
            hint = "填手机号或菜鸟身份码"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(store.identityCode)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this).setTitle("设置身份码")
            .setMessage("号码只保存在你手机本地，不上传。")
            .setView(input)
            .setPositiveButton("保存并出示") { _, _ ->
                val v = input.text.toString().trim().replace(" ", "")
                if (v.isEmpty()) {
                    toast("先填号码")
                } else {
                    store.identityCode = v
                    showIdentityCode()
                }
            }
            .setNeutralButton("清除") { _, _ ->
                store.identityCode = ""
                toast("已清除身份码")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showPastePickup() {
        val input = EditText(this).apply {
            hint = "把取件短信或淘宝/拼多多通知整段粘贴到这里"
            minLines = 4
            gravity = Gravity.TOP
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        // 预填剪贴板，省一步粘贴（用户点按钮才读）
        try {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
            if (!clip.isNullOrBlank() && parsePickupCodes(clip).isNotEmpty()) {
                input.setText(clip)
            }
        } catch (e: Exception) { /* 剪贴板不可用就手动粘贴 */ }
        AlertDialog.Builder(this).setTitle("粘贴短信提取取件码")
            .setView(input)
            .setPositiveButton("提取") { _, _ ->
                val extracted = parsePickupCodes(input.text.toString())
                if (extracted.isEmpty()) {
                    toast("没识别到取件码，检查粘贴内容或手动添加")
                } else {
                    val existing = store.pickupCodes.lines().filter { it.isNotBlank() }
                    store.pickupCodes = (extracted + existing).distinct().joinToString("\n")
                    toast("已提取 ${extracted.size} 个取件码")
                    render()
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showPickupPoints() {
        val input = EditText(this).apply {
            hint = "一行一个，如：\n菜鸟驿站·学生公寓\n妈妈驿站·西门"
            minLines = 4
            gravity = Gravity.TOP
            setText(store.pickupPoints)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this).setTitle("常用取件点")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                store.pickupPoints = input.text.toString().trim()
                render()
            }.setNegativeButton("取消", null).show()
    }

    /**
     * 空教室参考：学校没有公开实时空教室数据，这里按已导入课表里
     * 出现过的教室推算某节没被自己的课占用的教室，明确标注非实时。
     */
    private fun showFreeRooms() {
        val week = store.computedWeek()
        val wd = todayWeekday()
        val all = store.loadCourses()
        val rooms = all.map { it.room }.filter { it.isNotEmpty() }.distinct().sorted()
        if (rooms.isEmpty()) {
            AlertDialog.Builder(this).setTitle("空教室")
                .setMessage("还没有教室数据，先导入课表。")
                .setPositiveButton("知道了", null).show()
            return
        }
        fun message(section: Int): String {
            val busy = all.filter {
                it.weekday == wd && courseInWeek(it, week) &&
                    section in it.startSection..it.endSection
            }.map { it.room }.toSet()
            val free = rooms.filter { it !in busy }
            return "今天${weekdayName(wd)} 第${section}节 " +
                "${sectionStart(section)}-${sectionEnd(section)}\n\n" +
                (if (free.isEmpty()) "常用教室这节都有课"
                 else free.joinToString("\n") { "· $it" }) +
                "\n\n按已导入课表推算的常用教室，非学校实时空教室数据，去之前留意门口课表。"
        }
        val labels = (1..12).map { "第${it}节 ${sectionStart(it)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("空教室参考 · 选节次")
            .setItems(labels) { _, which ->
                freeSection = which + 1
                AlertDialog.Builder(this)
                    .setTitle("空教室参考")
                    .setMessage(message(freeSection))
                    .setPositiveButton("知道了", null)
                    .setNeutralButton("换一节") { _, _ -> showFreeRooms() }
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 周课表（超表同款：周次学期 / 日期行 / 节次时间 / 跨节合并块） ----------
    private fun renderWeek() {
        val current = store.computedWeek()
        val week = viewedWeek ?: current
        titleView.text = "第${week}周 ▾"
        subtitleView.text = store.termLabel +
            if (week == current) " · 本周" else " · 点标题选周，左右滑切周"
        titleView.setOnClickListener { showWeekPicker(week) }

        // 工具行：上一周 / 回到本周 / 下一周 / 非本周 / 加课
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        fun tool(label: String, active: Boolean = false, action: () -> Unit) {
            tools.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 13f
                setTextColor(if (active) Color.WHITE else ink)
                background = rounded(if (active) accent else Color.WHITE, 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    .apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener { action() }
            })
        }
        tool("‹ 上一周") { viewedWeek = (week - 1).coerceAtLeast(1); render() }
        tool("回到本周", active = week == current) { viewedWeek = null; render() }
        tool("下一周 ›") { viewedWeek = (week + 1).coerceAtMost(30); render() }
        tool(if (showNonCurrent) "非本周✓" else "非本周", active = showNonCurrent) {
            showNonCurrent = !showNonCurrent; render()
        }
        tool("＋加课") { showAddCourse() }
        content.addView(tools)

        val all = store.loadCourses()
        if (all.isEmpty()) {
            emptyHint("课表是空的。登录教务一键导入整学期课表，或手动加课。",
                "登录教务导入") { goImport() }
            return
        }

        val sectionHeight = dp(58)
        val timeColWidth = dp(46)

        // 日期行：左上角月份 + 星期/日期，今天黑底白字（超表同款）
        val monday = dateOf(week, 1)
        val sunday = dateOf(week, 7)
        val dateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val monthLabel = if (monday.get(Calendar.MONTH) == sunday.get(Calendar.MONTH))
            "${monday.get(Calendar.MONTH) + 1}月"
        else "${monday.get(Calendar.MONTH) + 1}/${sunday.get(Calendar.MONTH) + 1}月"
        dateRow.addView(text(monthLabel, 12f, muted, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                timeColWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        for (wd in 1..7) {
            val date = dateOf(week, wd)
            val today = isToday(date)
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            cell.addView(text(weekdayShort(wd), 13f,
                if (today) ink else muted, bold = today).apply {
                gravity = Gravity.CENTER
            })
            cell.addView(text("${date.get(Calendar.DAY_OF_MONTH)}", 15f,
                if (today) Color.WHITE else if (wd >= 6) muted else ink,
                bold = true).apply {
                gravity = Gravity.CENTER
                if (today) {
                    background = rounded(Color.parseColor("#222222"), 10)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
            })
            dateRow.addView(cell)
        }
        content.addView(dateRow)

        // 主网格：左侧节次+时间，右侧 7 列，课程跨节合并成一块
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Color.WHITE, 14)
            setPadding(dp(2), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val timeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                timeColWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for (section in 1..12) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, sectionHeight)
                setPadding(0, dp(4), 0, 0)
            }
            cell.addView(text("$section", 14f, ink, bold = true)
                .apply { gravity = Gravity.CENTER })
            cell.addView(text(sectionStart(section), 9f, muted)
                .apply { gravity = Gravity.CENTER })
            cell.addView(text(sectionEnd(section), 9f, muted)
                .apply { gravity = Gravity.CENTER })
            timeCol.addView(cell)
        }
        grid.addView(timeCol)

        val weekCourses = all.filter { courseInWeek(it, week) }
        val otherCourses = if (showNonCurrent)
            all.filter { !courseInWeek(it, week) } else emptyList()

        for (wd in 1..7) {
            val date = dateOf(week, wd)
            val today = isToday(date)
            val column = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, sectionHeight * 12, 1f)
                if (today) setBackgroundColor(Color.parseColor("#FFF3DC"))
            }
            // 节次分隔线
            for (section in 1..12) {
                column.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor("#F3EEE1"))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { topMargin = sectionHeight * section - dp(1) }
                })
            }
            // 点空白格加课（预填星期/节次）
            column.setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_UP) {
                    val section = (ev.y / sectionHeight).toInt() + 1
                    if (section in 1..12) {
                        showAddCourse(prefillWeekday = wd, prefillSection = section)
                    }
                }
                true
            }
            val dayCourses = weekCourses.filter { it.weekday == wd }
                .sortedWith(compareBy({ it.startSection }, { it.endSection }))
            val dayOther = otherCourses.filter { it.weekday == wd }
            // 重叠课程分栏，避免互相盖住
            fun lanesOf(list: List<Course>): Map<Course, Pair<Int, Int>> {
                val result = mutableMapOf<Course, Pair<Int, Int>>()
                val placed = mutableListOf<Course>()
                for (c in list) {
                    val overlapping = placed.filter {
                        c.startSection <= it.endSection && it.startSection <= c.endSection
                    }
                    val usedLanes = overlapping.mapNotNull { result[it]?.first }.toSet()
                    var lane = 0
                    while (lane in usedLanes) lane++
                    result[c] = lane to 1
                    placed.add(c)
                }
                for (c in list) {
                    val group = list.filter {
                        c.startSection <= it.endSection && it.startSection <= c.endSection
                    }
                    val total = (group.mapNotNull { result[it]?.first }.maxOrNull() ?: 0) + 1
                    result[c] = (result[c]?.first ?: 0) to total
                }
                return result
            }
            val lanes = lanesOf(dayCourses)
            dayOther.forEach { course ->
                column.addView(courseBlock(course, week, sectionHeight,
                    lane = 0, laneTotal = 1, ghost = true))
            }
            dayCourses.forEach { course ->
                val (lane, total) = lanes[course] ?: (0 to 1)
                column.addView(courseBlock(course, week, sectionHeight,
                    lane = lane, laneTotal = total, ghost = false))
            }
            grid.addView(column)
        }
        content.addView(grid)
        content.addView(text(
            "点课程块看详情 · 长按删除 · 点空白格加课 · 左右滑切周",
            12f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
    }

    /** 跨节合并课程块：深色顶条 + 课程名@教室（超表同款）。 */
    private fun courseBlock(
        course: Course, week: Int, sectionHeight: Int,
        lane: Int, laneTotal: Int, ghost: Boolean
    ): View {
        val (bgColor, topColor) = blockColors(course)
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                if (ghost) Color.parseColor("#F1EDE2") else bgColor, 10)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                sectionHeight * (course.endSection - course.startSection + 1) - dp(4)
            ).apply {
                topMargin = sectionHeight * (course.startSection - 1) + dp(2)
                leftMargin = dp(2); rightMargin = dp(2)
            }
            elevation = dp(1).toFloat()
        }
        block.addView(View(this).apply {
            setBackgroundColor(if (ghost) Color.parseColor("#D8D2C2") else topColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6))
        })
        val label = course.name +
            (if (course.room.isNotEmpty()) "@${course.room}" else "") +
            (if (ghost) "\n非本周" else "")
        block.addView(text(label, 11f, if (ghost) muted else ink).apply {
            setPadding(dp(4), dp(3), dp(4), dp(3))
            setLineSpacing(0f, 1.05f)
        })
        block.setOnClickListener { showCourseDetail(course, week) }
        block.setOnLongClickListener { confirmDelete(course); true }
        if (laneTotal > 1) {
            block.post {
                val parent = block.parent as? View ?: return@post
                val colWidth = parent.width
                if (colWidth > 0) {
                    val lp = block.layoutParams as FrameLayout.LayoutParams
                    lp.width = colWidth / laneTotal - dp(4)
                    lp.leftMargin = colWidth / laneTotal * lane + dp(2)
                    lp.rightMargin = 0
                    block.layoutParams = lp
                }
            }
        }
        return block
    }

    /** 点标题选周（学 WakeUp 周次选择器）。 */
    private fun showWeekPicker(currentViewed: Int) {
        val current = store.computedWeek()
        val labels = (1..25).map { w ->
            val monday = dateOf(w, 1)
            val dateStr = SimpleDateFormat("M月d日", Locale.CHINA).format(monday.time)
            "第${w}周 · $dateStr 起" + if (w == current) "（本周）" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择周次")
            .setSingleChoiceItems(labels, currentViewed - 1) { dialog, which ->
                viewedWeek = which + 1
                dialog.dismiss()
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 学分 / 成绩（汇总卡 + 搜索 + 成绩列表） ----------
    private fun renderCredits() {
        titleView.text = "学分"
        val grades = store.loadGrades()
        val totalCredit = grades.sumOf { it.credit.toDoubleOrNull() ?: 0.0 }
        val weighted = grades.sumOf {
            (it.credit.toDoubleOrNull() ?: 0.0) * (it.point.toDoubleOrNull() ?: 0.0)
        }
        val gpa = if (totalCredit > 0) weighted / totalCredit else 0.0
        subtitleView.text = if (grades.isEmpty()) "同步成绩后显示学分与绩点"
            else "共 ${grades.size} 门课" +
                if (store.lastSync.isNotEmpty()) " · 上次同步 ${store.lastSync}" else ""
        if (grades.isEmpty()) {
            emptyHint("还没有成绩数据。登录教务同步后，这里显示已修学分、平均绩点和每门成绩。",
                "登录教务同步") { goImport() }
            return
        }
        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        listOf(
            "已修学分" to "%.1f".format(totalCredit),
            "平均绩点" to "%.2f".format(gpa),
            "课程数" to "${grades.size}"
        ).forEach { (label, value) ->
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(Color.WHITE, 14)
                setPadding(dp(8), dp(14), dp(8), dp(14))
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
            }
            c.addView(text(value, 22f, ink, bold = true).apply { gravity = Gravity.CENTER })
            c.addView(text(label, 12f, muted).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            summary.addView(c)
        }
        content.addView(summary)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val search = EditText(this).apply {
            hint = "搜课程名"
            setText(gradeQuery)
            background = rounded(Color.WHITE, 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchRow.addView(search)
        searchRow.addView(Button(this).apply {
            text = "搜索"; isAllCaps = false; textSize = 15f
            setTextColor(Color.WHITE); background = rounded(accent, 12)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(48))
                .apply { leftMargin = dp(8) }
            setOnClickListener {
                gradeQuery = search.text.toString().trim()
                render()
            }
        })
        content.addView(searchRow)

        val shown = grades.filter {
            gradeQuery.isEmpty() || it.course.contains(gradeQuery)
        }
        if (shown.isEmpty()) {
            emptyHint("没搜到「$gradeQuery」")
            return
        }
        shown.forEach { g ->
            val scoreNum = g.score.toDoubleOrNull()
            val scoreColor = when {
                scoreNum == null -> ink
                scoreNum >= 90 -> Color.parseColor("#2E9E5B")
                scoreNum >= 60 -> accent
                else -> Color.parseColor("#D9534F")
            }
            val c = card(Color.WHITE)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text(g.course, 16f, ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(text(g.score, 20f, scoreColor, bold = true))
            c.addView(row)
            val meta = mutableListOf<String>()
            if (g.credit.isNotEmpty()) meta.add("${g.credit} 学分")
            if (g.point.isNotEmpty()) meta.add("绩点 ${g.point}")
            if (g.term.isNotEmpty()) meta.add(g.term)
            if (meta.isNotEmpty()) c.addView(text(meta.joinToString(" · "), 13f, muted)
                .apply { setPadding(0, dp(4), 0, 0) })
            content.addView(c)
        }
    }

    // ---------- 考试（按时间排序 + 倒计时） ----------
    private fun renderExams() {
        titleView.text = "考试"
        subtitleView.text = if (store.lastSync.isNotEmpty())
            "上次同步 ${store.lastSync}" else "同步后显示考试安排"
        val exams = store.loadExams()
        if (exams.isEmpty()) {
            emptyHint("还没有考试安排。登录教务同步后，学校排考会显示在这里，并自动算倒计时。",
                "登录教务同步") { goImport() }
            return
        }
        fun examDate(e: Exam): Calendar? {
            val m = Regex("""(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})""").find(e.time)
                ?: return null
            val cal = Calendar.getInstance()
            cal.set(m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1,
                m.groupValues[3].toInt(), 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal
        }
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val sorted = exams.sortedBy { examDate(it)?.timeInMillis ?: Long.MAX_VALUE }
        val upcoming = sorted.count {
            val d = examDate(it); d == null || d.timeInMillis >= today.timeInMillis
        }
        subtitleView.text = "共 ${exams.size} 场 · 还剩 $upcoming 场" +
            if (store.lastSync.isNotEmpty()) " · 上次同步 ${store.lastSync}" else ""
        sorted.forEachIndexed { i, e ->
            val date = examDate(e)
            val days = if (date == null) null
                else ((date.timeInMillis - today.timeInMillis) / 86400000L).toInt()
            val done = days != null && days < 0
            val c = card(if (done) Color.parseColor("#F1EDE2")
                         else cardColors[(i + 2) % cardColors.size])
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text(e.course, 17f, if (done) muted else ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (days != null) {
                row.addView(text(
                    when {
                        days < 0 -> "已结束"
                        days == 0 -> "今天考试"
                        days == 1 -> "明天考试"
                        else -> "还有${days}天"
                    }, 14f, if (done) muted else Color.parseColor("#D9534F"),
                    bold = true))
            }
            c.addView(row)
            val meta = mutableListOf<String>()
            if (e.time.isNotEmpty()) meta.add(e.time)
            if (e.room.isNotEmpty()) meta.add(e.room)
            if (e.seat.isNotEmpty()) meta.add("座位 ${e.seat}")
            if (meta.isNotEmpty()) c.addView(text(meta.joinToString(" · "), 13f,
                Color.parseColor("#5C574C")).apply { setPadding(0, dp(4), 0, 0) })
            content.addView(c)
        }
    }

    // ---------- 生活 / 我的 ----------
    private fun renderMine() {
        titleView.text = "生活"
        subtitleView.text = "南宁学院 · 正方教务 jw.unn.edu.cn"
        val c = card(Color.WHITE)
        c.addView(text("教务导入", 17f, ink, bold = true))
        c.addView(text(
            "微信扫码或账号密码登录教务，自动导入整学期课表、成绩、考试。",
            13f, muted
        ).apply { setPadding(0, dp(6), 0, dp(12)) })
        c.addView(Button(this).apply {
            text = "登录教务（扫码 / 账号密码）"
            isAllCaps = false; textSize = 16f
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#07C160"), 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
            setOnClickListener { goImport() }
        })
        c.addView(text(
            "扫码：保存二维码到相册，微信扫一扫选相册图片确认；登录后自动进入教务导入。",
            13f, muted
        ).apply { setPadding(0, dp(8), 0, dp(12)) })

        val idInput = EditText(this).apply {
            hint = "学号"
            setText(store.studentId)
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(Color.parseColor("#F5F0E2"), 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val pwdInput = EditText(this).apply {
            hint = "教务密码（只加密存本机）"
            setText(store.loadPassword())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = rounded(Color.parseColor("#F5F0E2"), 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        c.addView(idInput)
        c.addView(pwdInput)
        c.addView(Button(this).apply {
            text = "学号密码直连同步"
            isAllCaps = false; textSize = 16f
            setTextColor(Color.WHITE); background = rounded(accent, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                val id = idInput.text.toString().trim()
                val pwd = pwdInput.text.toString()
                if (id.isEmpty() || pwd.isEmpty()) {
                    toast("先填学号和密码")
                    return@setOnClickListener
                }
                store.studentId = id
                store.savePassword(pwd)
                isEnabled = false
                text = "同步中…"
                thread {
                    try {
                        val result = ZhengfangClient().syncAll(id, pwd)
                        runOnUiThread {
                            val manual = store.loadCourses().filter { it.source == "manual" }
                            store.saveCourses(result.courses + manual)
                            if (result.grades.isNotEmpty()) store.saveGrades(result.grades)
                            if (result.exams.isNotEmpty()) store.saveExams(result.exams)
                            store.lastSync = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
                                .format(Date())
                            toast("同步成功：${result.courses.size} 门课")
                            viewedWeek = null
                            tab = 1
                            render()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            isEnabled = true
                            text = "学号密码直连同步"
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("同步失败")
                                .setMessage(
                                    (e.message ?: "网络或教务系统异常") +
                                        "\n\n可以改用上面的扫码登录导入，效果一样。"
                                )
                                .setPositiveButton("知道了", null)
                                .show()
                        }
                    }
                }
            }
        })
        content.addView(c)

        // 课表设置：学期名 / 开学日期 / 当前周校准（周次算准的关键）
        content.addView(text("课表设置", 17f, ink, bold = true)
            .apply { setPadding(dp(4), dp(6), 0, dp(8)) })
        fun settingButton(label: String, action: () -> Unit) {
            content.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 15f
                setTextColor(ink); background = rounded(Color.WHITE, 14)
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(16), 0, dp(16), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
                ).apply { bottomMargin = dp(10) }
                setOnClickListener { action() }
            })
        }
        settingButton("学期名称：${store.termLabel}") {
            val input = EditText(this).apply { setText(store.termLabel) }
            AlertDialog.Builder(this).setTitle("学期名称")
                .setView(input)
                .setPositiveButton("保存") { _, _ ->
                    val v = input.text.toString().trim()
                    if (v.isNotEmpty()) { store.termLabel = v; render() }
                }.setNegativeButton("取消", null).show()
        }
        val startStr = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
            .format(store.termStartMonday().time)
        settingButton("开学日期（第1周周一）：$startStr") {
            val cal = store.termStartMonday()
            android.app.DatePickerDialog(this, { _, y, m, d ->
                store.termStart = "%04d-%02d-%02d".format(y, m + 1, d)
                viewedWeek = null
                toast("已设置，当前第${store.computedWeek()}周")
                render()
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)).show()
        }
        settingButton("校准当前周（现在第${store.computedWeek()}周）") {
            val input = EditText(this).apply {
                hint = "如 17"
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(store.computedWeek().toString())
            }
            AlertDialog.Builder(this).setTitle("本周是第几周？")
                .setMessage("按学校校历填，App 会反推开学日期，之后自动算周次和日期。")
                .setView(input)
                .setPositiveButton("校准") { _, _ ->
                    val w = input.text.toString().toIntOrNull()
                    if (w != null && w in 1..30) {
                        store.calibrateCurrentWeek(w)
                        viewedWeek = null
                        toast("已校准为第${w}周")
                        render()
                    } else toast("填 1-30 的周次")
                }.setNegativeButton("取消", null).show()
        }
        settingButton("＋ 手动加课") { showAddCourse() }
        settingButton("空教室参考") { showFreeRooms() }
        settingButton("导出课表（ICS 日历）") { exportIcs() }
        settingButton("检查更新（当前 v${Updater.currentVersionName(this)}）") {
            Updater.check(this, manual = true)
        }
        content.addView(text("有新版会在应用内直接下载安装，不用去网页下载。",
            13f, muted).apply { setPadding(dp(4), 0, 0, dp(10)) })
        content.addView(Button(this).apply {
            text = "清除账号和密码"
            isAllCaps = false
            setTextColor(Color.parseColor("#D9534F"))
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
            setOnClickListener {
                store.clearAccount()
                toast("已清除")
                render()
            }
        })
        content.addView(text(
            "南院课表 · 开源项目，非学校官方应用。\n课表数据以学校教务系统为准。",
            12f, muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })
    }

    /** 导出 ICS：按开学日期+周次+节次作息生成真实日期时间事件。 */
    private fun exportIcs() {
        val courses = store.loadCourses()
        if (courses.isEmpty()) { toast("课表是空的，先导入"); return }
        val sb = StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//unn-timetable//CN\r\n")
        val days = listOf("", "MO", "TU", "WE", "TH", "FR", "SA", "SU")
        val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.CHINA)
        courses.forEachIndexed { i, c ->
            val first = firstWeekOf(c)
            val date = dateOf(first, c.weekday)
            val start = sectionStart(c.startSection).replace(":", "") + "00"
            val end = sectionEnd(c.endSection).replace(":", "") + "00"
            sb.append("BEGIN:VEVENT\r\nUID:unn-$i@unn-timetable\r\n")
            sb.append("SUMMARY:${c.name}\r\n")
            if (c.room.isNotEmpty()) sb.append("LOCATION:${c.room}\r\n")
            sb.append("DESCRIPTION:${c.teacher} ${c.weeks} " +
                "第${c.startSection}-${c.endSection}节\r\n")
            sb.append("DTSTART:${dateFmt.format(date.time)}T$start\r\n")
            sb.append("DTEND:${dateFmt.format(date.time)}T$end\r\n")
            sb.append("RRULE:FREQ=WEEKLY;BYDAY=${days[c.weekday]};COUNT=18\r\n")
            sb.append("END:VEVENT\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "南院课表.ics")
            putExtra(android.content.Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(android.content.Intent.createChooser(intent, "导出课表 ICS"))
    }

    /** 手动加课 / 编辑课程，空白格点击时预填星期节次。 */
    private fun showAddCourse(
        prefillWeekday: Int? = null,
        prefillSection: Int? = null,
        editing: Course? = null
    ) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun field(hint: String, value: String = "", number: Boolean = false): EditText {
            val e = EditText(this).apply {
                this.hint = hint
                setText(value)
                if (number) inputType = InputType.TYPE_CLASS_NUMBER
            }
            form.addView(e)
            return e
        }
        val name = field("课程名（必填）", editing?.name ?: "")
        val weekday = field("星期几 1-7（1=周一）",
            (editing?.weekday ?: prefillWeekday ?: todayWeekday()).toString(), true)
        val start = field("开始节次，如 1",
            (editing?.startSection ?: prefillSection ?: 1).toString(), true)
        val end = field("结束节次，如 2",
            (editing?.endSection ?: prefillSection?.plus(1) ?: 2).toString(), true)
        val room = field("教室", editing?.room ?: "")
        val teacher = field("老师", editing?.teacher ?: "")
        val weeks = field("周次，如 1-16周", editing?.weeks ?: "1-18周")
        AlertDialog.Builder(this)
            .setTitle(if (editing != null) "编辑课程" else "手动加课")
            .setView(form)
            .setPositiveButton(if (editing != null) "保存" else "添加") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isEmpty()) {
                    toast("课程名不能为空")
                    return@setPositiveButton
                }
                val wd = weekday.text.toString().toIntOrNull()?.coerceIn(1, 7) ?: 1
                val s = (start.text.toString().toIntOrNull() ?: 1).coerceIn(1, 12)
                val e2 = (end.text.toString().toIntOrNull() ?: s).coerceIn(s, 12)
                val list = store.loadCourses()
                if (editing != null) list.remove(editing)
                list.add(Course(
                    name = n,
                    teacher = teacher.text.toString().trim(),
                    room = room.text.toString().trim(),
                    weekday = wd,
                    startSection = s,
                    endSection = e2,
                    weeks = weeks.text.toString().trim(),
                    source = editing?.source ?: "manual"
                ))
                store.saveCourses(list)
                toast(if (editing != null) "已保存" else "已添加")
                tab = 1
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(s: String) =
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
