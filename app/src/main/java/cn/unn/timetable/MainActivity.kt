package cn.unn.timetable

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
 * 南院课表：取件码 / 课表 / 考试 / 生活。
 * 体验对照超级课程表与 WakeUp：周课表日期行+节次时间+跨节合并彩色块、
 * 左右滑切周、点周次选周、今日时间线、课程详情/编辑、空教室参考。
 * 纯原生 View 程序化 UI，无第三方依赖，浅色风格。
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var theme: AppTheme
    private lateinit var rootView: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var gearBtn: TextView
    private lateinit var backBtn: TextView
    private var previousTab = 1 // 进设置页前的页面，返回键回这里
    private lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private var tab = 1 // 0取件码 1课表 2考试 3生活 4课表设置
    private val tabViews = mutableListOf<LinearLayout>()

    /** 周课表正在看的周；null 表示跟随当前周。 */
    private var viewedWeek: Int? = null
    private var showNonCurrent = false
    private var freeSection = 1
    private var smsScanning = false
    private var lastSmsScanAt = 0L

    // 全部配色走当前主题（个性换肤），见 Theme.kt
    private val bg: Int get() = theme.bg
    private val surface: Int get() = theme.surface
    private val ink: Int get() = theme.ink
    private val muted: Int get() = theme.muted
    private val accent: Int get() = theme.accent
    private val soft: Int get() = theme.soft
    private val line: Int get() = theme.line

    // 课程块配色：浅底 + 深色顶条（超表同款），同名课程颜色固定
    private val blockPalette: List<Pair<Int, Int>> get() = theme.palette

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        theme = Themes.byId(store.themeId)
        showNonCurrent = store.showNonCurrent
        freeSection = currentOrNextSection()
        buildShell()
        render()
        Updater.check(this, manual = false)
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) render()
        // 已授权短信时，回到 App 自动补扫一遍（新短信另有广播实时提取）
        maybeAutoScanSms()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 设置页是同 Activity 内的子页，系统返回先回进设置前的页面，不直接退出
        if (tab == 4) {
            tab = previousTab
            render()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun openSettings() {
        if (tab != 4) previousTab = tab
        tab = 4
        render()
    }

    private fun goBackFromSettings() {
        tab = previousTab
        render()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != SMS_PERMISSION_REQUEST) return
        if (grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toast("已授权，正在扫描短信提取取件码")
            scanSmsPickup(manual = true)
        } else {
            AlertDialog.Builder(this)
                .setTitle("没拿到短信权限")
                .setMessage("不授权就不能自动读短信提取取件码。" +
                    "可以再点「短信自动提取」授权，或用「粘贴短信提取」手动粘贴。")
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(
        color: Int, radiusDp: Int = 16, strokeColor: Int? = null
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    /** 主题强调色渐变（今日提醒卡等主视觉）。 */
    private fun accentGradient(radiusDp: Int = 18): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.accent, theme.accentDark)
        ).apply { cornerRadius = dp(radiusDp).toFloat() }

    // 上课时间走设置里可改的作息（默认南宁学院作息）
    private fun sectionStart(section: Int): String =
        store.sectionTimes().getOrNull(section - 1)?.first ?: ""

    private fun sectionEnd(section: Int): String =
        store.sectionTimes().getOrNull(section - 1)?.second ?: ""

    private fun courseTimeRange(course: Course): String =
        courseTimeRange(course, store.sectionTimes())

    /** 换肤即时生效：外壳配色 + 状态栏 + 重绘当前页。 */
    private fun applyTheme() {
        if (::rootView.isInitialized) rootView.setBackgroundColor(bg)
        if (::bottomBar.isInitialized) bottomBar.setBackgroundColor(surface)
        if (::titleView.isInitialized) titleView.setTextColor(ink)
        if (::subtitleView.isInitialized) subtitleView.setTextColor(muted)
        if (::gearBtn.isInitialized) {
            gearBtn.setTextColor(ink)
            gearBtn.background = rounded(surface, 20, line)
        }
        if (::backBtn.isInitialized) {
            backBtn.setTextColor(ink)
            backBtn.background = rounded(surface, 20, line)
        }
        window.statusBarColor = bg
        window.navigationBarColor = surface
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            if (theme.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        render()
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
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        // 顶栏：标题 + 右上设置齿轮（学超表课表设置入口）
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(16), dp(8))
        }
        backBtn = TextView(this).apply {
            text = "‹"
            textSize = 28f
            setTextColor(ink)
            gravity = Gravity.CENTER
            background = rounded(surface, 20, line)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                .apply { rightMargin = dp(10) }
            visibility = View.GONE
            contentDescription = "返回"
            setOnClickListener { goBackFromSettings() }
        }
        header.addView(backBtn)
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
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
        titleCol.addView(titleView)
        titleCol.addView(subtitleView)
        header.addView(titleCol)
        gearBtn = TextView(this).apply {
            text = "⚙"
            textSize = 20f
            setTextColor(ink)
            gravity = Gravity.CENTER
            background = rounded(surface, 20, line)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { openSettings() }
        }
        header.addView(gearBtn)
        rootView.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(24))
        }
        scroll.addView(content)
        rootView.addView(scroll)

        // 底栏：图标+文字，选中药丸底（学超表底栏）
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(surface)
            setPadding(dp(10), dp(8), dp(10), dp(12))
            elevation = dp(10).toFloat()
        }
        val tabs = listOf("📦" to "取件码", "🗓" to "课表", "📝" to "考试", "🌿" to "生活")
        tabs.forEachIndexed { index, (icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f)
                    .apply { setMargins(dp(4), 0, dp(4), 0) }
                setOnClickListener {
                    tab = index
                    render()
                    if (index == 0) maybeAutoScanSms()
                }
            }
            item.addView(TextView(this).apply {
                text = icon
                textSize = 19f
                gravity = Gravity.CENTER
            })
            item.addView(TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
            tabViews.add(item)
            bottomBar.addView(item)
        }
        rootView.addView(bottomBar)
        setContentView(rootView)
        window.statusBarColor = bg
        window.navigationBarColor = surface
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            if (theme.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    }

    private fun render() {
        tabViews.forEachIndexed { i, item ->
            val selected = i == tab
            item.background = if (selected) rounded(soft, 16) else null
            val label = item.getChildAt(1) as TextView
            label.setTextColor(if (selected) accent else muted)
            label.typeface =
                if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        gearBtn.setTextColor(if (tab == 4) accent else ink)
        if (::backBtn.isInitialized) {
            backBtn.visibility = if (tab == 4) View.VISIBLE else View.GONE
        }
        titleView.setOnClickListener(null)
        content.removeAllViews()
        when (tab) {
            0 -> renderHome()
            1 -> renderWeek()
            2 -> renderExam()
            4 -> renderSettings()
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
        for ((i, t) in store.sectionTimes().withIndex()) {
            if (now <= t.second) return i + 1
        }
        return 1
    }

    private fun card(color: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(color, 18, line)
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    /** 分区标题：主题色小竖条 + 粗体字。 */
    private fun sectionTitle(s: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(12), 0, dp(8))
        }
        row.addView(View(this).apply {
            background = rounded(accent, 3)
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(18))
                .apply { rightMargin = dp(8) }
        })
        row.addView(text(s, 17f, ink, bold = true))
        content.addView(row)
    }

    private fun text(s: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun emptyHint(s: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        val c = card(surface)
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

    /** 考试地址查询：登录教务后自动进考试信息查询并导入时间/地点/座位。 */
    private fun goExam() {
        startActivity(android.content.Intent(this, WebLoginActivity::class.java)
            .putExtra("target", "exam"))
    }

    /** 成绩查询：登录教务后自动进学生成绩查询并导入。 */
    private fun goGrade() {
        startActivity(android.content.Intent(this, WebLoginActivity::class.java)
            .putExtra("target", "grade"))
    }

    /** 周次文案整理成超表样式：第3-4周 | 第6-8周 | ... */
    private fun prettyWeeks(weeks: String): String =
        weeks.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString(" | ") { part ->
                if (part.startsWith("第")) part else "第$part"
            }

    /**
     * 课程详情（对照超级课程表截图）：浅蓝灰大圆角卡、标题粗体+右上「编辑」药丸、
     * 周次 / 星期|节次|时间 / 教室 / 老师分行排齐，底部删除 + 👀。
     */
    private fun showCourseDetail(course: Course, week: Int) {
        val date = dateOf(week, course.weekday)
        val dateStr = SimpleDateFormat("M月d日", Locale.CHINA).format(date.time)
        val cardBg = if (theme.dark) theme.surface
                     else Color.parseColor("#EEF3F8")
        val pillBg = if (theme.dark) theme.soft else Color.WHITE
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cardBg, 22)
            setPadding(dp(22), dp(20), dp(22), dp(16))
        }
        lateinit var dialog: AlertDialog
        // 标题行：课程名 + 编辑药丸
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text(course.name, 20f, ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setLineSpacing(0f, 1.1f)
        })
        head.addView(TextView(this).apply {
            text = "编辑"; textSize = 13f; setTextColor(muted)
            gravity = Gravity.CENTER
            background = rounded(pillBg, 10)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) }
            setOnClickListener {
                dialog.dismiss()
                showAddCourse(editing = course)
            }
        })
        layout.addView(head)
        fun infoLine(value: String, size: Float, color: Int, topDp: Int) {
            if (value.isBlank()) return
            layout.addView(text(value, size, color).apply {
                setPadding(0, dp(topDp), 0, 0)
                setLineSpacing(0f, 1.2f)
            })
        }
        infoLine(prettyWeeks(course.weeks), 16f, ink, 16)
        val range = courseTimeRange(course)
        infoLine(
            "${weekdayName(course.weekday)} | 第${course.startSection}-${course.endSection}节" +
                (if (range.isNotEmpty()) " | $range" else ""),
            15f, muted, 10)
        infoLine(if (course.room.isNotEmpty()) "教室：${course.room}" else "",
            15f, muted, 10)
        infoLine(if (course.teacher.isNotEmpty()) "老师：${course.teacher}" else "",
            15f, muted, 8)
        // 底部行：删除（左） · 日期周次（中） · 👀（右）
        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18), 0, 0)
        }
        foot.addView(TextView(this).apply {
            text = "删除"; textSize = 13f
            setTextColor(Color.parseColor("#E05252"))
            gravity = Gravity.CENTER
            background = rounded(pillBg, 10)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener {
                dialog.dismiss()
                confirmDelete(course)
            }
        })
        foot.addView(text("$dateStr · 第${week}周", 12f, muted).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        foot.addView(text("👀", 16f, ink))
        layout.addView(foot)
        dialog = AlertDialog.Builder(this).setView(layout).create()
        dialog.show()
        // 弹窗本身透明，只露出圆角卡；宽度占屏宽 92%，左右留白整齐
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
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
        c.addView(text(meta.joinToString(" · "), 13f, muted).apply {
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
        val hero = card(if (next != null) accent else surface)
        if (next != null) hero.background = accentGradient()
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
            "登录导入" to { goImport() },
            "考试" to { tab = 2; render() },
            "生活" to { tab = 3; render() }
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
                setTextColor(ink); background = rounded(surface, 16, line)
                layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        content.addView(grid)

        sectionTitle("今日课程")
        if (today.isEmpty()) {
            emptyHint(if (all.isEmpty()) "课表是空的，先导入吧。" else "今天没课 🎉")
        } else {
            today.forEach { course ->
                val done = sectionEnd(course.endSection) < now
                val c = card(if (done) theme.ghost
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
            sectionTitle("明日预告")
            tomorrow.forEach { courseCard(it, tomorrowWeek) }
        }

        // 取件码：授权后读手机短信自动提取 + 粘贴提取（淘宝/拼多多无个人接口，不直连账号）
        sectionTitle("取件码")
        content.addView(text(
            "点「短信自动提取」授权后，App 读取手机里的快递短信自动提取取件码，" +
                "新取件短信到达也会自动提取。只识别快递/取件类短信，验证码等普通短信跳过，" +
                "短信内容只在本机处理、不上传。",
            12f, muted).apply { setPadding(dp(4), 0, 0, dp(8)) })
        // 淘宝/拼多多/京东/顺丰官方入口：2x2 平台卡排齐，
        // 每卡平台名 + 「身份码」「包裹」两个小按钮（顺丰无身份码页，用查件）
        data class PlatformEntry(
            val name: String, val color: Int, val idLabel: String,
            val idAction: () -> Unit, val parcelAction: () -> Unit
        )
        val platforms = listOf(
            PlatformEntry("淘宝", Color.parseColor("#FF6A00"), "身份码",
                { openParcel("taobao", "identity") }, { openParcel("taobao") }),
            PlatformEntry("拼多多", Color.parseColor("#E02E24"), "身份码",
                { openParcel("pinduoduo", "identity") }, { openParcel("pinduoduo") }),
            PlatformEntry("京东", Color.parseColor("#E1251B"), "身份码",
                { openParcel("jd", "identity") }, { openParcel("jd") }),
            PlatformEntry("顺丰", Color.parseColor("#3A3A3A"), "查件",
                { openParcel("sf", "identity") }, { openParcel("sf") })
        )
        platforms.chunked(2).forEach { rowPlatforms ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            rowPlatforms.forEachIndexed { idx, pf ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(surface, 16, line)
                    elevation = dp(2).toFloat()
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx == 0) rightMargin = dp(5) else leftMargin = dp(5)
                    }
                }
                val nameRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                nameRow.addView(View(this).apply {
                    background = rounded(pf.color, 5)
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
                        .apply { rightMargin = dp(7) }
                })
                nameRow.addView(text(pf.name, 16f, ink, bold = true))
                cell.addView(nameRow)
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                fun miniBtn(label: String, primary: Boolean, action: () -> Unit) {
                    btnRow.addView(Button(this).apply {
                        text = label; isAllCaps = false; textSize = 13f
                        setTextColor(if (primary) Color.WHITE else ink)
                        background = rounded(
                            if (primary) pf.color else soft, 10)
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                            .apply {
                                if (primary) rightMargin = dp(4)
                                else leftMargin = dp(4)
                            }
                        setOnClickListener { action() }
                    })
                }
                miniBtn(pf.idLabel, true, pf.idAction)
                miniBtn("包裹", false, pf.parcelAction)
                cell.addView(btnRow)
                row.addView(cell)
            }
            content.addView(row)
        }
        content.addView(text(
            "身份码和包裹都在官方页面自己登录出示/查看（支持二维码登录），不跳外部App，App 不保存账号密码。",
            12f, muted).apply { setPadding(dp(4), 0, 0, dp(8)) })
        val pc = card(surface)
        val codes = store.pickupCodes.lines().filter { it.isNotBlank() }
        if (codes.isEmpty()) pc.addView(text("还没有取件码，点短信自动提取或手动添加", 14f, muted))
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
                setTextColor(ink); background = rounded(soft, 10)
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
        content.addView(pc)
        val pickupTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val pickupTools2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        }
        fun pickupTool(row: LinearLayout, label: String, primary: Boolean,
                       action: () -> Unit) {
            row.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 14f
                setTextColor(if (primary) Color.WHITE else ink)
                background = rounded(if (primary) accent else surface, 14, if (primary) null else line)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        pickupTool(pickupTools, "短信自动提取", true) { requestSmsPickup() }
        pickupTool(pickupTools, "粘贴短信提取", false) { showPastePickup() }
        pickupTool(pickupTools2, "手动添加", false) {
            val input = EditText(this@MainActivity).apply {
                hint = "如 3-2-5012 菜鸟驿站"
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
        content.addView(pickupTools)
        content.addView(pickupTools2)
    }



    // ---------- 手机短信自动提取取件码 ----------
    private fun hasSmsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    /** 取件页按钮：没授权先弹系统授权，授权后扫描短信提取。 */
    private fun requestSmsPickup() {
        if (hasSmsPermission()) {
            scanSmsPickup(manual = true)
        } else {
            AlertDialog.Builder(this)
                .setTitle("读取短信自动提取取件码")
                .setMessage("授权后 App 会读取手机里的快递短信，自动提取取件码保存，" +
                    "新取件短信到达也会自动提取。只识别快递/取件类短信，" +
                    "验证码等普通短信跳过，短信内容只在本机处理、不上传。")
                .setPositiveButton("授权") { _, _ ->
                    requestPermissions(
                        arrayOf(Manifest.permission.READ_SMS,
                            Manifest.permission.RECEIVE_SMS),
                        SMS_PERMISSION_REQUEST)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /** 已授权时自动补扫（5 分钟内不重复扫，避免反复渲染时重复读短信）。 */
    private fun maybeAutoScanSms() {
        if (!::store.isInitialized || smsScanning) return
        if (!hasSmsPermission()) return
        if (System.currentTimeMillis() - lastSmsScanAt < 5 * 60 * 1000L) return
        scanSmsPickup(manual = false)
    }

    /** 扫描近 30 天收件箱短信，提取取件码合并保存（去重）。 */
    private fun scanSmsPickup(manual: Boolean) {
        if (smsScanning) return
        smsScanning = true
        lastSmsScanAt = System.currentTimeMillis()
        thread {
            var newCount = 0
            var foundCount = 0
            var error: String? = null
            try {
                val since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
                val uri = Uri.parse("content://sms/inbox")
                    .buildUpon().appendQueryParameter("limit", "500").build()
                val extracted = linkedSetOf<String>()
                contentResolver.query(
                    uri, arrayOf("body", "date"),
                    "date >= ?", arrayOf(since.toString()), "date DESC"
                )?.use { cursor ->
                    val bodyIdx = cursor.getColumnIndex("body")
                    while (cursor.moveToNext()) {
                        val body = if (bodyIdx >= 0) cursor.getString(bodyIdx) else null
                        if (!body.isNullOrBlank()) {
                            extracted.addAll(parsePickupCodesFromSms(body))
                        }
                    }
                }
                foundCount = extracted.size
                val existing = store.pickupCodes.lines().filter { it.isNotBlank() }
                val merged = (extracted + existing).distinct()
                newCount = merged.size - existing.size
                if (newCount > 0) store.pickupCodes = merged.joinToString("\n")
            } catch (e: SecurityException) {
                error = "短信权限被拒绝，请在系统设置里允许南院课表读取短信"
            } catch (e: Exception) {
                error = "读取短信失败：${e.message ?: "未知错误"}"
            }
            runOnUiThread {
                smsScanning = false
                when {
                    error != null -> if (manual) toast(error)
                    newCount > 0 -> {
                        toast("短信自动提取到 $newCount 个新取件码")
                        if (tab == 0) render()
                    }
                    manual && foundCount > 0 ->
                        toast("短信里的 $foundCount 个取件码都已保存")
                    manual ->
                        toast("近30天短信里没找到取件码")
                }
            }
        }
    }

    private fun openParcel(platform: String, mode: String = "parcel") {
        startActivity(android.content.Intent(this, ParcelWebActivity::class.java)
            .putExtra("platform", platform).putExtra("mode", mode))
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
        layout.addView(text(content.chunked(4).joinToString(" "), 20f,
            Color.parseColor("#222222"), bold = true)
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

    private fun showPastePickup() {
        val input = EditText(this).apply {
            hint = "把取件短信或淘宝/拼多多/京东/顺丰通知整段粘贴到这里"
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
                maxLines = 1
                setTextColor(if (active) Color.WHITE else ink)
                background = rounded(if (active) accent else surface, 20, if (active) null else line)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { action() }
            })
        }
        tool("‹ 上一周") { viewedWeek = (week - 1).coerceAtLeast(1); render() }
        tool("回到本周", active = week == current) { viewedWeek = null; render() }
        tool("下一周 ›") { viewedWeek = (week + 1).coerceAtMost(30); render() }
        tool(if (showNonCurrent) "非本周✓" else "非本周", active = showNonCurrent) {
            showNonCurrent = !showNonCurrent
            store.showNonCurrent = showNonCurrent
            render()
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
        // 课表显示节数（设置可改）；有更晚的课时自动撑开，不藏课
        val rows = maxOf(store.displaySections,
            all.maxOfOrNull { it.endSection } ?: 0).coerceIn(4, 12)
        // 每周起始日（设置可改）：周日开头时列序为 日一二三四五六
        val columnOrder =
            if (store.weekStartSunday) listOf(7, 1, 2, 3, 4, 5, 6)
            else listOf(1, 2, 3, 4, 5, 6, 7)
        fun displayDate(wd: Int): Calendar {
            val c = dateOf(week, wd)
            if (store.weekStartSunday && wd == 7) {
                c.add(Calendar.DAY_OF_MONTH, -7)
            }
            return c
        }

        // 日期行 + 网格装进同一张卡，上下左右边缘对齐（学超表整块课表）
        val weekCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface, 18, line)
            elevation = dp(2).toFloat()
            setPadding(dp(6), dp(10), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // 日期行：左上角月份 + 星期/日期，今天主题色底白字
        val monday = displayDate(columnOrder.first())
        val sunday = displayDate(columnOrder.last())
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
        for (wd in columnOrder) {
            val date = displayDate(wd)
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
                    background = rounded(accent, 10)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
            })
            dateRow.addView(cell)
        }
        weekCard.addView(dateRow)

        // 主网格：左侧节次+时间，右侧 7 列，课程跨节合并成一块
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val timeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                timeColWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for (section in 1..rows) {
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

        for (wd in columnOrder) {
            val date = displayDate(wd)
            val today = isToday(date)
            val column = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, sectionHeight * rows, 1f)
                if (today) setBackgroundColor(theme.todayBg)
            }
            // 节次分隔线
            for (section in 1..rows) {
                column.addView(View(this).apply {
                    setBackgroundColor(line)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { topMargin = sectionHeight * section - dp(1) }
                })
            }
            // 点空白格加课（预填星期/节次）
            column.setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_UP) {
                    val section = (ev.y / sectionHeight).toInt() + 1
                    if (section in 1..rows) {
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
        weekCard.addView(grid)
        content.addView(weekCard)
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
                if (ghost) theme.ghost else bgColor, 10)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                sectionHeight * (course.endSection - course.startSection + 1) - dp(4)
            ).apply {
                topMargin = sectionHeight * (course.startSection - 1) + dp(2)
                leftMargin = dp(2); rightMargin = dp(2)
            }
            elevation = dp(1).toFloat()
        }
        // 顶部小色点条改为块内顶部圆角色条，留边距不顶出圆角
        block.addView(View(this).apply {
            background = rounded(if (ghost) line else topColor, 3)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(5)).apply {
                setMargins(dp(5), dp(5), 0, 0)
            }
        })
        val label = course.name +
            (if (course.room.isNotEmpty()) "@${course.room}" else "") +
            (if (ghost) "\n非本周" else "")
        block.addView(text(label, 11f, if (ghost) muted else ink).apply {
            setPadding(dp(5), dp(4), dp(5), dp(5))
            setLineSpacing(0f, 1.1f)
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

    // ---------- 设置列表（学超表设置页：分组白卡 + 行 + › / 开关） ----------
    private fun settingGroup(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(surface, 18, line)
        elevation = dp(2).toFloat()
        setPadding(dp(6), dp(6), dp(6), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun groupLabel(s: String) {
        content.addView(text(s, 13f, muted).apply {
            setPadding(dp(6), dp(10), 0, dp(8))
        })
    }

    private fun settingRow(
        group: LinearLayout, label: String, value: String = "",
        labelColor: Int = ink, divider: Boolean = true,
        action: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(15), dp(8), dp(15))
            isClickable = true
            setOnClickListener { action() }
        }
        row.addView(text(label, 16f, labelColor).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (value.isNotEmpty()) {
            row.addView(text(value, 14f, muted).apply {
                setPadding(0, 0, dp(6), 0)
            })
        }
        row.addView(text("›", 20f, muted))
        group.addView(row)
        if (divider) group.addView(View(this).apply {
            setBackgroundColor(line)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { leftMargin = dp(12); rightMargin = dp(12) }
        })
    }

    /** 自定义开关（主题色药丸），点按切换。 */
    private fun switchView(checked: Boolean, onToggle: (Boolean) -> Unit): View {
        val track = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(30))
        }
        fun paint(on: Boolean) {
            track.background = rounded(if (on) accent else line, 15)
            track.removeAllViews()
            track.addView(View(this).apply {
                background = rounded(Color.WHITE, 13)
                elevation = dp(2).toFloat()
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26)).apply {
                    gravity = Gravity.CENTER_VERTICAL or
                        (if (on) Gravity.END else Gravity.START)
                    leftMargin = dp(2); rightMargin = dp(2)
                }
            })
        }
        var state = checked
        paint(state)
        track.setOnClickListener {
            state = !state
            paint(state)
            onToggle(state)
        }
        return track
    }

    private fun switchRow(
        group: LinearLayout, label: String, checked: Boolean,
        divider: Boolean = true, onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        row.addView(text(label, 16f, ink).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(switchView(checked, onToggle))
        group.addView(row)
        if (divider) group.addView(View(this).apply {
            setBackgroundColor(line)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { leftMargin = dp(12); rightMargin = dp(12) }
        })
    }

    private fun pickTermStart() {
        val cal = store.termStartMonday()
        android.app.DatePickerDialog(this, { _, y, m, d ->
            store.termStart = "%04d-%02d-%02d".format(y, m + 1, d)
            viewedWeek = null
            toast("已设置，当前第${store.computedWeek()}周")
            render()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun calibrateWeekDialog() {
        val input = EditText(this).apply {
            hint = "如 17"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.computedWeek().toString())
            setPadding(dp(16), dp(12), dp(16), dp(12))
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

    private fun termNameDialog() {
        val input = EditText(this).apply {
            setText(store.termLabel)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this).setTitle("学期名称")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) { store.termLabel = v; render() }
            }.setNegativeButton("取消", null).show()
    }

    /** 个性换肤：主题列表带配色预览，点选即时生效。 */
    private fun showThemePicker() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("个性换肤")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("关闭", null)
            .create()
        Themes.all.forEach { t ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(t.bg, 16, t.line)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    store.themeId = t.id
                    theme = t
                    dialog.dismiss()
                    applyTheme()
                    toast("已换成「${t.name}」")
                }
            }
            // 配色预览：强调色圆点 + 课程块色点
            listOf(t.accent, t.palette[0].second, t.palette[1].second,
                t.palette[2].second).forEach { color ->
                row.addView(View(this).apply {
                    background = rounded(color, 11)
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                        .apply { rightMargin = dp(6) }
                })
            }
            row.addView(text(t.name, 16f, t.ink, bold = true).apply {
                setPadding(dp(6), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (t.id == theme.id) {
                row.addView(text("✓ 使用中", 14f, t.accent, bold = true))
            }
            list.addView(row)
        }
        dialog.show()
    }

    /** 上课时间：12 节逐节可改，保存后周课表/今日/导出都用新作息。 */
    private fun showSectionTimes() {
        val times = store.sectionTimes()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val starts = mutableListOf<EditText>()
        val ends = mutableListOf<EditText>()
        fun timeField(value: String): EditText = EditText(this).apply {
            setText(value)
            inputType = InputType.TYPE_CLASS_DATETIME or
                InputType.TYPE_DATETIME_VARIATION_TIME
            gravity = Gravity.CENTER
            background = rounded(soft, 10)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        times.forEachIndexed { i, (start, end) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            row.addView(text("第${i + 1}节", 15f, ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val sField = timeField(start)
            val eField = timeField(end)
            starts.add(sField); ends.add(eField)
            row.addView(sField)
            row.addView(text(" – ", 15f, muted))
            row.addView(eField)
            form.addView(row)
        }
        fun normalize(v: String): String? {
            val m = Regex("^([0-9]{1,2}):([0-9]{2})\\$").find(v.trim())
                ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h !in 0..23 || min !in 0..59) return null
            return "%02d:%02d".format(h, min)
        }
        AlertDialog.Builder(this)
            .setTitle("上课时间")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("保存") { _, _ ->
                val parsed = starts.indices.map { i ->
                    val s = normalize(starts[i].text.toString())
                    val e = normalize(ends[i].text.toString())
                    if (s == null || e == null) null else s to e
                }
                if (parsed.any { it == null }) {
                    toast("时间格式不对，要像 08:20 这样填")
                } else {
                    store.saveSectionTimes(parsed.filterNotNull())
                    toast("上课时间已保存")
                    render()
                }
            }
            .setNeutralButton("恢复默认") { _, _ ->
                store.resetSectionTimes()
                toast("已恢复南宁学院默认作息")
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 添加桌面小组件：能请求系统弹窗就直接弹，不能就给手动步骤。 */
    private fun requestPinWidget() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = AppWidgetManager.getInstance(this)
            if (manager.isRequestPinAppWidgetSupported) {
                val ok = manager.requestPinAppWidget(
                    ComponentName(this, TodayWidgetProvider::class.java),
                    null, null)
                if (ok) {
                    toast("按系统弹窗确认添加今日课表小组件")
                    return
                }
            }
        }
        AlertDialog.Builder(this)
            .setTitle("添加桌面小组件")
            .setMessage("长按手机桌面空白处 → 小组件（插件）→ 找到「南院课表」" +
                "→ 把「今日课表」拖到桌面。之后每天自动显示当天课程。")
            .setPositiveButton("知道了", null)
            .show()
    }

    // ---------- 课表设置页（对照超表设置页） ----------
    private fun renderSettings() {
        titleView.text = "课表设置"
        subtitleView.text = "（${store.termLabel}）"
        val startStr = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
            .format(store.termStartMonday().time)
        val times = store.sectionTimes()

        groupLabel("课表设置（${store.termLabel}）")
        val g1 = settingGroup()
        settingRow(g1, "上课时间",
            "${times.first().first} 起 · ${times.size}节") { showSectionTimes() }
        settingRow(g1, "设置开学日期", startStr) { pickTermStart() }
        settingRow(g1, "校准当前周", "第${store.computedWeek()}周") {
            calibrateWeekDialog()
        }
        settingRow(g1, "学期名称", store.termLabel, divider = false) {
            termNameDialog()
        }
        content.addView(g1)

        groupLabel("通用设置")
        val g2 = settingGroup()
        settingRow(g2, "课表显示节数", "${store.displaySections}节") {
            val options = arrayOf("8节（上午+下午）", "10节（含晚自习前段）",
                "12节（全天）")
            val values = listOf(8, 10, 12)
            AlertDialog.Builder(this)
                .setTitle("课表显示节数")
                .setSingleChoiceItems(options,
                    values.indexOf(store.displaySections).coerceAtLeast(0)
                ) { dialog, which ->
                    store.displaySections = values[which]
                    dialog.dismiss()
                    render()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        settingRow(g2, "每周起始日",
            if (store.weekStartSunday) "周日" else "周一") {
            val options = arrayOf("周一", "周日")
            AlertDialog.Builder(this)
                .setTitle("每周起始日")
                .setSingleChoiceItems(options,
                    if (store.weekStartSunday) 1 else 0
                ) { dialog, which ->
                    store.weekStartSunday = which == 1
                    dialog.dismiss()
                    render()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        switchRow(g2, "显示非本周课程", showNonCurrent) { on ->
            showNonCurrent = on
            store.showNonCurrent = on
        }
        settingRow(g2, "个性换肤", theme.name) { showThemePicker() }
        settingRow(g2, "添加桌面小组件", divider = false) { requestPinWidget() }
        content.addView(g2)

        groupLabel("其他")
        val g3 = settingGroup()
        settingRow(g3, "检查更新",
            "v${Updater.currentVersionName(this)}") {
            Updater.check(this, manual = true)
        }
        settingRow(g3, "清除账号和密码",
            labelColor = Color.parseColor("#D9534F"), divider = false) {
            store.clearAccount()
            toast("已清除")
        }
        content.addView(g3)
        content.addView(text("有新版会在应用内直接下载安装，不用去网页下载。",
            12f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
    }

    // ---------- 生活 / 我的 ----------
    // ---------- 考试 / 成绩：一目了然 + 导出 ----------
    private val red = Color.rgb(220, 38, 38)

    private fun isFailed(g: Grade): Boolean {
        val num = g.score.toDoubleOrNull()
        return (num != null && num < 60) || g.score.contains("不合格") ||
            g.score.contains("不及格") || g.score.contains("未通过")
    }

    /** 解析考试时间里的日期，如 2027-01-05(09:00-11:00) / 2027-01-05 09:00。 */
    private fun examDate(e: Exam): Calendar? {
        val m = Regex("""(\d{4})[-/](\d{1,2})[-/](\d{1,2})""").find(e.time) ?: return null
        return Calendar.getInstance().apply {
            set(m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1,
                m.groupValues[3].toInt(), 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun examClock(e: Exam): String {
        val range = Regex("""(\d{1,2}:\d{2})\s*[-~至]\s*(\d{1,2}:\d{2})""").find(e.time)
        if (range != null) return "${range.groupValues[1]}-${range.groupValues[2]}"
        return Regex("""\d{1,2}:\d{2}""").find(e.time)?.value ?: ""
    }

    /** 距考试还有几天（按日期算，今天=0）。 */
    private fun examDaysLeft(e: Exam): Int? {
        val d = examDate(e) ?: return null
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return ((d.timeInMillis - today.timeInMillis) / 86400000L).toInt()
    }

    private fun countdownLabel(days: Int?): String = when {
        days == null -> ""
        days < 0 -> "已结束"
        days == 0 -> "就是今天！"
        days == 1 -> "明天考"
        else -> "还有 $days 天"
    }

    private fun fmtNum(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format(Locale.CHINA, "%.2f", v).trimEnd('0').trimEnd('.')

    /** 总学分 / 通过学分 / 平均绩点（学分加权）/ 不合格门数。 */
    private fun gradeSummary(grades: List<Grade>): List<Pair<String, String>> {
        var totalCredit = 0.0; var passCredit = 0.0
        var weighted = 0.0; var weightedCredit = 0.0
        var pointSum = 0.0; var pointCount = 0; var failed = 0
        for (g in grades) {
            val credit = g.credit.toDoubleOrNull()
            val point = g.point.toDoubleOrNull()
            if (credit != null) {
                totalCredit += credit
                if (!isFailed(g)) passCredit += credit
            }
            if (point != null) {
                pointSum += point; pointCount++
                if (credit != null && credit > 0) {
                    weighted += point * credit; weightedCredit += credit
                }
            }
            if (isFailed(g)) failed++
        }
        val avg = when {
            weightedCredit > 0 -> weighted / weightedCredit
            pointCount > 0 -> pointSum / pointCount
            else -> null
        }
        return listOf(
            "总学分" to fmtNum(totalCredit),
            "通过学分" to fmtNum(passCredit),
            "平均绩点" to (avg?.let { String.format(Locale.CHINA, "%.2f", it) } ?: "—"),
            "不合格" to "$failed 门"
        )
    }

    private fun examExportText(exams: List<Exam>): String {
        val sb = StringBuilder("📝 我的考试安排（共 ${exams.size} 门）\n")
        val week = listOf("", "周日", "周一", "周二", "周三", "周四", "周五", "周六")
        for (e in exams) {
            val d = examDate(e)
            val dateStr = if (d != null)
                "${d.get(Calendar.MONTH) + 1}月${d.get(Calendar.DAY_OF_MONTH)}日" +
                    "（${week[d.get(Calendar.DAY_OF_WEEK)]}）"
            else e.time
            sb.append("\n【${e.course}】${countdownLabel(examDaysLeft(e))}\n")
            sb.append("🕐 $dateStr ${examClock(e)}\n".trimEnd() + "\n")
            if (e.room.isNotEmpty()) sb.append("📍 地点：${e.room}\n")
            if (e.seat.isNotEmpty()) sb.append("💺 座位：${e.seat}\n")
        }
        sb.append("\n—— 南院课表导出，以教务系统为准")
        return sb.toString()
    }

    private fun gradeExportText(grades: List<Grade>): String {
        val sb = StringBuilder("🎓 我的成绩单（共 ${grades.size} 门）\n")
        sb.append(gradeSummary(grades).joinToString(" · ") { "${it.first} ${it.second}" } + "\n")
        grades.groupBy { it.term.ifEmpty { "其他" } }
            .entries.sortedByDescending { it.key }
            .forEach { (term, list) ->
                sb.append("\n【$term】\n")
                for (g in list) {
                    sb.append("${g.course}：${g.score}")
                    if (g.credit.isNotEmpty()) sb.append("（学分 ${g.credit}")
                    if (g.point.isNotEmpty()) sb.append(" · 绩点 ${g.point}")
                    if (g.credit.isNotEmpty() || g.point.isNotEmpty()) sb.append("）")
                    if (isFailed(g)) sb.append(" ⚠️不合格")
                    sb.append("\n")
                }
            }
        sb.append("\n—— 南院课表导出，以教务系统为准")
        return sb.toString()
    }

    private fun shareText(title: String, body: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, title)
            putExtra(android.content.Intent.EXTRA_TEXT, body)
        }
        startActivity(android.content.Intent.createChooser(intent, title))
    }

    private fun copyText(label: String, body: String) {
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, body))
        toast("已复制，去微信/QQ粘贴发送")
    }

    /** 分区标题 + 右侧「分享 / 复制」导出按钮（有数据才显示）。 */
    private fun sectionTitleWithExport(
        title: String, exportTitle: String, body: () -> String, hasData: Boolean
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(12), 0, dp(8))
        }
        row.addView(View(this).apply {
            background = rounded(accent, 3)
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(18))
                .apply { rightMargin = dp(8) }
        })
        row.addView(text(title, 17f, ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (hasData) {
            fun pill(label: String, action: () -> Unit) = Button(this).apply {
                text = label; isAllCaps = false; textSize = 13f
                setTextColor(accent); background = rounded(soft, 20, line)
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(38))
                    .apply { leftMargin = dp(8) }
                setOnClickListener { action() }
            }
            row.addView(pill("📤 分享") { shareText(exportTitle, body()) })
            row.addView(pill("📋 复制") { copyText(exportTitle, body()) })
        }
        content.addView(row)
    }

    /** 考试页：考试安排 + 成绩查询，一目了然卡片 + 导出分享。 */
    private fun renderExam() {
        titleView.text = "考试"
        subtitleView.text = "南宁学院 · 正方教务 jw.unn.edu.cn"
        val exams = store.loadExams()
            .sortedWith(compareBy({ examDate(it)?.timeInMillis ?: Long.MAX_VALUE }, { it.time }))
        sectionTitleWithExport("考试安排", "我的考试安排",
            { examExportText(exams) }, exams.isNotEmpty())
        if (exams.isEmpty()) {
            emptyHint("还没导入考试安排。点下面「刷新考试安排」登录教务（扫码或账号密码），" +
                "会自动进入考试信息查询并导入，之后在这里直接看。")
        } else {
            val upcoming = exams.filter { (examDaysLeft(it) ?: 0) >= 0 }
            val next = upcoming.firstOrNull()
            if (next != null) {
                val c = card(soft)
                c.addView(text("⏰ 下一门：${next.course}", 16f, ink, bold = true))
                c.addView(text(
                    "${countdownLabel(examDaysLeft(next))} · ${next.time}" +
                        if (next.room.isNotEmpty()) " · ${next.room}" else "",
                    14f, accent, bold = true).apply { setPadding(0, dp(6), 0, 0) })
                content.addView(c)
            }
            val week = listOf("", "周日", "周一", "周二", "周三", "周四", "周五", "周六")
            exams.forEach { e ->
                val days = examDaysLeft(e)
                val d = examDate(e)
                val ec = card(surface)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                // 左：日期块
                val dateBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = rounded(soft, 14)
                    setPadding(dp(6), dp(10), dp(6), dp(10))
                    layoutParams = LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { rightMargin = dp(14) }
                }
                if (d != null) {
                    dateBox.addView(text("${d.get(Calendar.MONTH) + 1}月", 13f, muted, bold = true))
                    dateBox.addView(text("${d.get(Calendar.DAY_OF_MONTH)}", 26f, accent, bold = true))
                    dateBox.addView(text(week[d.get(Calendar.DAY_OF_WEEK)], 12f, muted))
                } else {
                    dateBox.addView(text("待定", 15f, muted, bold = true))
                }
                row.addView(dateBox)
                // 右：课程 + 时间/地点/座位 + 倒计时
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(text(e.course, 17f, ink, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (days != null) {
                    val urgent = days in 0..3
                    titleRow.addView(text(countdownLabel(days), 12f,
                        if (urgent) Color.WHITE else accent, bold = true).apply {
                        background = rounded(if (urgent) red else soft, 12)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                    })
                }
                info.addView(titleRow)
                val clock = examClock(e)
                if (clock.isNotEmpty() || d == null)
                    info.addView(text("🕐 ${if (clock.isNotEmpty()) clock else e.time}",
                        15f, ink, bold = true).apply { setPadding(0, dp(6), 0, 0) })
                if (e.room.isNotEmpty())
                    info.addView(text("📍 ${e.room}", 15f, muted)
                        .apply { setPadding(0, dp(3), 0, 0) })
                if (e.seat.isNotEmpty())
                    info.addView(text("💺 座位 ${e.seat}", 15f, muted)
                        .apply { setPadding(0, dp(3), 0, 0) })
                row.addView(info)
                ec.addView(row)
                content.addView(ec)
            }
            content.addView(text("考试安排以学校教务系统为准，临考前点下面刷新再查一次最新地点。",
                12f, muted).apply { setPadding(dp(6), 0, dp(6), dp(4)) })
        }

        val grades = store.loadGrades()
        sectionTitleWithExport("成绩查询", "我的成绩单",
            { gradeExportText(grades) }, grades.isNotEmpty())
        if (grades.isEmpty()) {
            emptyHint("还没导入成绩。点下面「刷新成绩」登录教务（扫码或账号密码），" +
                "会自动进入学生成绩查询并导入，之后在这里直接看。")
        } else {
            // 汇总卡：总学分 / 通过学分 / 平均绩点 / 不合格
            val sc = card(soft)
            val sumRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            gradeSummary(grades).forEach { (label, value) ->
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val isBad = label == "不合格" && value != "0 门"
                col.addView(text(value, 20f, if (isBad) red else accent, bold = true))
                col.addView(text(label, 12f, muted).apply { setPadding(0, dp(2), 0, 0) })
                sumRow.addView(col)
            }
            sc.addView(sumRow)
            content.addView(sc)

            grades.groupBy { it.term.ifEmpty { "其他" } }
                .entries.sortedByDescending { it.key }
                .forEach { (term, list) ->
                    val termCredit = list.sumOf { it.credit.toDoubleOrNull() ?: 0.0 }
                    val termFailed = list.count { isFailed(it) }
                    content.addView(text(
                        "$term · ${list.size} 门 · 学分 ${fmtNum(termCredit)}" +
                            if (termFailed > 0) " · 不合格 $termFailed 门" else "",
                        14f, muted, bold = true)
                        .apply { setPadding(dp(6), dp(8), dp(6), dp(4)) })
                    val gc = card(surface)
                    list.forEachIndexed { i, g ->
                        if (i > 0) gc.addView(View(this).apply {
                            setBackgroundColor(line)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 1)
                                .apply { topMargin = dp(8); bottomMargin = dp(8) }
                        })
                        val failed = isFailed(g)
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        val left = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        left.addView(text(g.course, 16f, ink, bold = true))
                        val sub = listOf(
                            if (g.credit.isNotEmpty()) "学分 ${g.credit}" else "",
                            if (g.point.isNotEmpty()) "绩点 ${g.point}" else ""
                        ).filter { it.isNotEmpty() }.joinToString(" · ")
                        if (sub.isNotEmpty()) left.addView(text(sub, 13f, muted)
                            .apply { setPadding(0, dp(3), 0, 0) })
                        row.addView(left)
                        row.addView(text(g.score, 22f,
                            if (failed) red else accent, bold = true))
                        gc.addView(row)
                    }
                    content.addView(gc)
                }
            content.addView(text("成绩以学校教务系统为准，出分后点下面刷新再查一次最新成绩。",
                12f, muted).apply { setPadding(dp(6), 0, dp(6), dp(4)) })
        }
        // 查询只做刷新：导入一次后保存在本地，进考试页直接看上面的列表
        sectionTitle("刷新数据")
        val refreshGroup = settingGroup()
        settingRow(refreshGroup, "🔄 刷新考试安排", "教务") { goExam() }
        settingRow(refreshGroup, "🔄 刷新成绩", "教务", divider = false) { goGrade() }
        content.addView(refreshGroup)
        content.addView(text("导入一次后保存在本机，下次点进考试页直接看，不用再登录查询。",
            12f, muted).apply { setPadding(dp(6), 0, dp(6), dp(4)) })
    }

    private fun renderMine() {
        titleView.text = "生活"
        subtitleView.text = "南宁学院 · 正方教务 jw.unn.edu.cn"
        val c = card(surface)
        c.addView(text("教务导入", 17f, ink, bold = true))
        c.addView(text(
            "微信扫码或账号密码登录教务，自动导入整学期课表。",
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
            background = rounded(soft, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val pwdInput = EditText(this).apply {
            hint = "教务密码（只加密存本机）"
            setText(store.loadPassword())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = rounded(soft, 12)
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

        // 课表设置与主题入口（完整设置页点右上齿轮或这里进入）
        sectionTitle("课表设置与主题")
        val entryGroup = settingGroup()
        settingRow(entryGroup, "课表设置", theme.name) { openSettings() }
        settingRow(entryGroup, "个性换肤", theme.name, divider = false) {
            showThemePicker()
        }
        content.addView(entryGroup)

        sectionTitle("常用工具")
        val toolsGroup = settingGroup()
        settingRow(toolsGroup, "＋ 手动加课") { showAddCourse() }
        settingRow(toolsGroup, "空教室参考") { showFreeRooms() }
        settingRow(toolsGroup, "导出课表（ICS 日历）") { exportIcs() }
        settingRow(toolsGroup, "检查更新",
            "v${Updater.currentVersionName(this)}", divider = false) {
            Updater.check(this, manual = true)
        }
        content.addView(toolsGroup)
        content.addView(text(
            "南院课表 · 开源项目，非学校官方应用。\n课表数据以学校教务系统为准。",
            12f, muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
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

    companion object {
        private const val SMS_PERMISSION_REQUEST = 1001
    }
}
