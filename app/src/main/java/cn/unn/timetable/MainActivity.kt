package cn.unn.timetable

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 南院课表：今日课表 / 周课表 / 成绩 / 考试 / 我的。
 * 纯原生 View 程序化 UI，无第三方依赖，浅色清新风格。
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private var tab = 1 // 0取件码 1课表 2学分 3考试 4生活
    private val tabButtons = mutableListOf<Button>()

    private val bg = Color.parseColor("#FFF8E7")
    private val ink = Color.parseColor("#2B2B2B")
    private val muted = Color.parseColor("#8A8578")
    private val accent = Color.parseColor("#FF9F2E")
    private val cardColors = listOf(
        "#FFE3B3", "#CDE7FF", "#D6F2DC", "#FFD9E1", "#E6DCFF",
        "#FFF0B3", "#D2F0EE", "#FFE0CC"
    ).map { Color.parseColor(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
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

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        // 顶栏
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
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        scroll.addView(content)
        root.addView(scroll)

        // 底栏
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
        // Calendar: 周日=1 ... 周六=7；转成 周一=1 ... 周日=7
        val d = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return if (d == Calendar.SUNDAY) 7 else d - 1
    }

    private fun weekdayName(w: Int) = listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")[w]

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

    private fun emptyHint(s: String) {
        val c = card(Color.WHITE)
        c.addView(text(s, 15f, muted))
        content.addView(c)
    }

    private fun courseCard(course: Course, colorIndex: Int, showWeekday: Boolean = false) {
        val c = card(cardColors[colorIndex % cardColors.size])
        val head = if (showWeekday) "${weekdayName(course.weekday)} · " else ""
        c.addView(text("$head${course.name}", 17f, ink, bold = true))
        val meta = mutableListOf<String>()
        meta.add("第${course.startSection}-${course.endSection}节")
        if (course.room.isNotEmpty()) meta.add(course.room)
        if (course.teacher.isNotEmpty()) meta.add(course.teacher)
        if (course.weeks.isNotEmpty()) meta.add(course.weeks)
        c.addView(text(meta.joinToString(" · "), 13f, Color.parseColor("#5C574C")).apply {
            setPadding(0, dp(4), 0, 0)
        })
        c.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(course.name)
                .setMessage(
                    "${weekdayName(course.weekday)} 第${course.startSection}-${course.endSection}节" +
                    (if (course.weeks.isNotEmpty()) "\n周次：${course.weeks}" else "") +
                    (if (course.room.isNotEmpty()) "\n教室：${course.room}" else "") +
                    (if (course.teacher.isNotEmpty()) "\n教师：${course.teacher}" else "")
                )
                .setPositiveButton("知道了", null).show()
        }
        c.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle(course.name)
                .setMessage("删除这门课？")
                .setPositiveButton("删除") { _, _ ->
                    val list = store.loadCourses()
                    list.remove(course)
                    store.saveCourses(list)
                    render()
                }
                .setNegativeButton("取消", null)
                .show()
            true
        }
        content.addView(c)
    }

    // ---------- 取件码 / 首页（视频同款一站式） ----------
    private fun renderHome() {
        titleView.text = "校园助手"
        subtitleView.text = "无广告 · 南宁学院 · 第${store.computedWeek()}周"
        val wd = todayWeekday()
        val today = store.loadCourses()
            .filter { it.weekday == wd && courseInWeek(it, store.computedWeek()) }
            .sortedBy { it.startSection }
        val c = card(Color.WHITE)
        c.addView(text("今日课程", 17f, ink, bold = true))
        c.addView(text(
            if (today.isEmpty()) "今天没课，或还没导入课表"
            else today.joinToString("\n") {
                "${it.startSection}-${it.endSection}节 ${it.name}" +
                if (it.room.isNotEmpty()) " · ${it.room}" else ""
            }, 14f, muted).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(c)
        val pc = card(Color.WHITE)
        pc.addView(text("取件码", 17f, ink, bold = true))
        val codes = store.pickupCodes.lines().filter { it.isNotBlank() }
        if (codes.isEmpty()) pc.addView(text("还没有取件码，点下面添加", 14f, muted)
            .apply { setPadding(0, dp(6), 0, 0) })
        codes.forEach { code ->
            pc.addView(text(code, 20f, ink, bold = true).apply {
                setPadding(0, dp(8), 0, 0)
                setOnLongClickListener {
                    store.pickupCodes = codes.filter { it != code }.joinToString("\n")
                    toast("已删除"); render(); true
                }
            })
        }
        pc.addView(text("长按取件码删除", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(pc)
        val add = Button(this).apply {
            text = "＋ 添加取件码"; isAllCaps = false; textSize = 16f
            setTextColor(Color.WHITE); background = rounded(accent, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
            setOnClickListener {
                val input = EditText(this@MainActivity).apply { hint = "如 3-2-5012 菜鸟驿站" }
                AlertDialog.Builder(this@MainActivity).setTitle("添加取件码")
                    .setView(input)
                    .setPositiveButton("保存") { _, _ ->
                        val v = input.text.toString().trim()
                        if (v.isNotEmpty()) {
                            store.pickupCodes = (codes + v).joinToString("\n")
                            render()
                        }
                    }.setNegativeButton("取消", null).show()
            }
        }
        content.addView(add)
    }

    // ---------- 学分 ----------
    private fun renderCredits() {
        titleView.text = "学分"
        val grades = store.loadGrades()
        val totalCredit = grades.sumOf { it.credit.toDoubleOrNull() ?: 0.0 }
        val weighted = grades.sumOf {
            (it.credit.toDoubleOrNull() ?: 0.0) * (it.point.toDoubleOrNull() ?: 0.0)
        }
        subtitleView.text = if (grades.isEmpty()) "同步成绩后显示"
            else "已修 ${"%.1f".format(totalCredit)} 学分" +
                if (totalCredit > 0) " · 平均绩点 ${"%.2f".format(weighted / totalCredit)}" else ""
        if (grades.isEmpty()) {
            emptyHint("还没有成绩数据。去「生活」登录教务同步课表、成绩、考试。")
            return
        }
        grades.forEachIndexed { i, g ->
            val c = card(cardColors[i % cardColors.size])
            c.addView(text(g.course, 16f, ink, bold = true))
            c.addView(text(
                listOf("成绩 ${g.score}",
                    if (g.credit.isNotEmpty()) "${g.credit} 学分" else "",
                    if (g.point.isNotEmpty()) "绩点 ${g.point}" else "")
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                13f, muted).apply { setPadding(0, dp(4), 0, 0) })
            content.addView(c)
        }
    }

    // ---------- 今日 ----------
    private fun renderToday() {
        val dateStr = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
        titleView.text = "今日课表"
        subtitleView.text = "$dateStr · 第${store.computedWeek()}周" +
            if (store.lastSync.isNotEmpty()) " · 上次同步 ${store.lastSync}" else ""
        val wd = todayWeekday()
        val courses = store.loadCourses()
            .filter { it.weekday == wd && courseInWeek(it, store.computedWeek()) }
            .sortedBy { it.startSection }
        if (courses.isEmpty()) {
            emptyHint("今天没课 🎉\n还没同步课表的话，去「我的」填学号密码同步，或手动加课。")
        } else {
            courses.forEachIndexed { i, c -> courseCard(c, i) }
        }
        // 明日预告
        val tomorrow = if (wd == 7) 1 else wd + 1
        val tCourses = store.loadCourses()
            .filter { it.weekday == tomorrow && courseInWeek(it, store.computedWeek()) }
            .sortedBy { it.startSection }
        if (tCourses.isNotEmpty()) {
            content.addView(text("明日预告", 16f, ink, bold = true).apply {
                setPadding(dp(4), dp(12), 0, dp(8))
            })
            tCourses.forEachIndexed { i, c -> courseCard(c, i + 3) }
        }
    }

    // ---------- 周课表 ----------
    private fun renderWeek() {
        titleView.text = "周课表"
        subtitleView.text = "长按课程可删除"
        // 周次切换
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val minus = Button(this).apply {
            text = "‹ 上一周"; isAllCaps = false
            background = rounded(Color.WHITE, 12)
            setTextColor(ink)
            setOnClickListener {
                if (store.currentWeek > 1) store.currentWeek -= 1
                render()
            }
        }
        val weekLabel = text("第 ${store.currentWeek} 周", 16f, ink, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val plus = Button(this).apply {
            text = "下一周 ›"; isAllCaps = false
            background = rounded(Color.WHITE, 12)
            setTextColor(ink)
            setOnClickListener {
                if (store.currentWeek < 25) store.currentWeek += 1
                render()
            }
        }
        row.addView(minus); row.addView(weekLabel); row.addView(plus)
        content.addView(row)

        val all = store.loadCourses()
        if (all.isEmpty()) {
            emptyHint("课表是空的。去「生活」登录教务一键导入，或手动加课。")
            return
        }
        // 周视图彩色课程块（视频同款）：7 列星期 × 节次行
        val week = store.currentWeek
        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        headerRow.addView(text("", 11f, muted).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        for (wd in 1..7) {
            headerRow.addView(text(weekdayName(wd), 11f,
                if (wd == todayWeekday()) accent else muted, bold = wd == todayWeekday()).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        content.addView(headerRow)
        var section = 1
        while (section <= 12) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
            }
            row.addView(text("$section", 11f, muted).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.MATCH_PARENT)
            })
            for (wd in 1..7) {
                val course = all.firstOrNull {
                    it.weekday == wd && section in it.startSection..it.endSection &&
                    courseInWeek(it, week)
                }
                val cell = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                        .apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
                    textSize = 10f
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    if (course != null && section == course.startSection) {
                        text = course.name + if (course.room.isNotEmpty()) "\n${course.room}" else ""
                        setTextColor(ink)
                        background = rounded(
                            cardColors[(course.name.hashCode() and 0x7fffffff) % cardColors.size], 8)
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle(course.name)
                                .setMessage("${weekdayName(course.weekday)} 第${course.startSection}-${course.endSection}节" +
                                    (if (course.weeks.isNotEmpty()) "\n周次：${course.weeks}" else "") +
                                    (if (course.room.isNotEmpty()) "\n教室：${course.room}" else "") +
                                    (if (course.teacher.isNotEmpty()) "\n教师：${course.teacher}" else ""))
                                .setPositiveButton("知道了", null).show()
                        }
                    } else if (course != null) {
                        background = rounded(
                            cardColors[(course.name.hashCode() and 0x7fffffff) % cardColors.size], 8)
                    } else {
                        background = rounded(Color.WHITE, 8)
                    }
                }
                row.addView(cell)
            }
            content.addView(row)
            section++
        }
        content.addView(text("点课程块看详情 · 长按列表课程可删除", 12f, muted)
            .apply { setPadding(dp(4), dp(10), 0, 0) })
    }

    // ---------- 成绩 ----------
    private fun renderGrades() {
        titleView.text = "成绩"
        subtitleView.text = if (store.lastSync.isNotEmpty()) "上次同步 ${store.lastSync}" else "同步后显示"
        val grades = store.loadGrades()
        if (grades.isEmpty()) {
            emptyHint("还没有成绩数据。去「我的」同步一次。")
            return
        }
        grades.forEachIndexed { i, g ->
            val c = card(Color.WHITE)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(text(g.course, 16f, ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(text(g.score, 18f, accent, bold = true))
            c.addView(row)
            val meta = mutableListOf<String>()
            if (g.credit.isNotEmpty()) meta.add("学分 ${g.credit}")
            if (g.point.isNotEmpty()) meta.add("绩点 ${g.point}")
            if (g.term.isNotEmpty()) meta.add(g.term)
            if (meta.isNotEmpty()) {
                c.addView(text(meta.joinToString(" · "), 13f, muted).apply {
                    setPadding(0, dp(4), 0, 0)
                })
            }
            content.addView(c)
        }
    }

    // ---------- 考试 ----------
    private fun renderExams() {
        titleView.text = "考试"
        subtitleView.text = if (store.lastSync.isNotEmpty()) "上次同步 ${store.lastSync}" else "同步后显示"
        val exams = store.loadExams()
        if (exams.isEmpty()) {
            emptyHint("还没有考试安排。同步后如果学校已排考，会显示在这里。")
            return
        }
        exams.forEachIndexed { i, e ->
            val c = card(cardColors[(i + 2) % cardColors.size])
            c.addView(text(e.course, 17f, ink, bold = true))
            val meta = mutableListOf<String>()
            if (e.time.isNotEmpty()) meta.add(e.time)
            if (e.room.isNotEmpty()) meta.add(e.room)
            if (e.seat.isNotEmpty()) meta.add("座位 ${e.seat}")
            c.addView(text(meta.joinToString(" · "), 13f, Color.parseColor("#5C574C")).apply {
                setPadding(0, dp(4), 0, 0)
            })
            content.addView(c)
        }
    }

    // ---------- 我的 ----------
    private fun renderMine() {
        titleView.text = "我的"
        subtitleView.text = "南宁学院 · 正方教务 jw.unn.edu.cn"
        val c = card(Color.WHITE)
        c.addView(text("教务同步", 17f, ink, bold = true))
        c.addView(text(
            "填学号和教务密码，App 直连学校教务同步课表、成绩、考试。" +
                "密码只加密存在你手机本地，不经过任何第三方服务器。",
            13f, muted
        ).apply { setPadding(0, dp(6), 0, dp(12)) })

        val idInput = EditText(this).apply {
            hint = "学号"
            setText(store.studentId)
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(Color.parseColor("#F5F0E2"), 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val pwdInput = EditText(this).apply {
            hint = "教务密码"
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

        val syncBtn = Button(this).apply {
            text = "同步课表 / 成绩 / 考试"
            isAllCaps = false
            textSize = 16f
            setTextColor(Color.WHITE)
            background = rounded(accent, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(14) }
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
                            tab = 0
                            render()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            isEnabled = true
                            text = "同步课表 / 成绩 / 考试"
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("同步失败")
                                .setMessage(
                                    (e.message ?: "网络或教务系统异常") +
                                        "\n\n可以检查：校园网/流量是否能打开 jw.unn.edu.cn、" +
                                        "学号密码是否正确。同步不了也可以先手动加课。"
                                )
                                .setPositiveButton("知道了", null)
                                .show()
                        }
                    }
                }
            }
        }
        c.addView(syncBtn)

        val scanBtn = Button(this).apply {
            text = "登录教务（扫码 / 账号密码）"
            isAllCaps = false
            textSize = 16f
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#07C160"), 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WebLoginActivity::class.java))
            }
        }
        c.addView(scanBtn)
        c.addView(text(
            "微信扫码或账号密码都能登录：扫码先保存二维码到相册，微信扫一扫选相册图片确认；登录后自动进入教务导入整学期课表。",
            13f, muted
        ).apply { setPadding(0, dp(8), 0, 0) })
        content.addView(c)

        val addBtn = Button(this).apply {
            text = "＋ 手动加课"
            isAllCaps = false
            textSize = 16f
            setTextColor(ink)
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { showAddCourse() }
        }
        content.addView(addBtn)

        val termBtn = Button(this).apply {
            text = if (store.termStart.isEmpty()) "设置开学日期（自动算当前周）"
                   else "开学日期：${store.termStart}（第${store.computedWeek()}周）"
            isAllCaps = false; textSize = 16f; setTextColor(ink)
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                val cal = Calendar.getInstance()
                android.app.DatePickerDialog(this@MainActivity, { _, y, m, d ->
                    store.termStart = "%04d-%02d-%02d".format(y, m + 1, d)
                    toast("已设置，当前第${store.computedWeek()}周")
                    render()
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)).show()
            }
        }
        content.addView(termBtn)

        val exportBtn = Button(this).apply {
            text = "导出课表（ICS 日历）"
            isAllCaps = false; textSize = 16f; setTextColor(ink)
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { exportIcs() }
        }
        content.addView(exportBtn)

        val updateBtn = Button(this).apply {
            text = "检查更新（当前 v${Updater.currentVersionName(this@MainActivity)}）"
            isAllCaps = false
            textSize = 16f
            setTextColor(ink)
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { Updater.check(this@MainActivity, manual = true) }
        }
        content.addView(updateBtn)
        content.addView(text(
            "有新版会在应用内直接下载安装，不用去网页下载。",
            13f, muted
        ).apply { setPadding(dp(4), 0, 0, dp(10)) })

        val clearBtn = Button(this).apply {
            text = "清除账号和密码"
            isAllCaps = false
            setTextColor(Color.parseColor("#D9534F"))
            background = rounded(Color.WHITE, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
            setOnClickListener {
                store.clearAccount()
                toast("已清除")
                render()
            }
        }
        content.addView(clearBtn)

        content.addView(text(
            "南院课表 · 开源项目，非学校官方应用。\n" +
                "课表数据以学校教务系统为准。",
            12f, muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        })
    }

    /** 导出 ICS（学 WakeUp 导出日历）：按节次粗略时间生成每周事件，分享出去导入日历。 */
    private fun exportIcs() {
        val courses = store.loadCourses()
        if (courses.isEmpty()) { toast("课表是空的，先导入"); return }
        val sb = StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//unn-timetable//CN\r\n")
        val days = listOf("", "MO", "TU", "WE", "TH", "FR", "SA", "SU")
        courses.forEachIndexed { i, c ->
            sb.append("BEGIN:VEVENT\r\nUID:unn-$i@unn-timetable\r\n")
            sb.append("SUMMARY:${c.name}\r\n")
            if (c.room.isNotEmpty()) sb.append("LOCATION:${c.room}\r\n")
            sb.append("DESCRIPTION:${c.teacher} ${c.weeks} 第${c.startSection}-${c.endSection}节\r\n")
            sb.append("RRULE:FREQ=WEEKLY;BYDAY=${days[c.weekday]};COUNT=18\r\n")
            sb.append("DTSTART:20260907T080000\r\nDTEND:20260907T094000\r\nEND:VEVENT\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "南院课表.ics")
            putExtra(android.content.Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(android.content.Intent.createChooser(intent, "导出课表 ICS"))
    }

    private fun showAddCourse() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun field(hint: String, number: Boolean = false): EditText {
            val e = EditText(this).apply {
                this.hint = hint
                if (number) inputType = InputType.TYPE_CLASS_NUMBER
            }
            form.addView(e)
            return e
        }
        val name = field("课程名（必填）")
        val weekday = field("星期几 1-7（1=周一）", number = true)
        val start = field("开始节次，如 1", number = true)
        val end = field("结束节次，如 2", number = true)
        val room = field("教室")
        val teacher = field("老师")
        val weeks = field("周次，如 1-16周")
        AlertDialog.Builder(this)
            .setTitle("手动加课")
            .setView(form)
            .setPositiveButton("添加") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isEmpty()) {
                    toast("课程名不能为空")
                    return@setPositiveButton
                }
                val wd = weekday.text.toString().toIntOrNull()?.coerceIn(1, 7) ?: 1
                val s = start.text.toString().toIntOrNull() ?: 1
                val e2 = end.text.toString().toIntOrNull() ?: s
                val list = store.loadCourses()
                list.add(
                    Course(
                        name = n,
                        teacher = teacher.text.toString().trim(),
                        room = room.text.toString().trim(),
                        weekday = wd,
                        startSection = s,
                        endSection = maxOf(s, e2),
                        weeks = weeks.text.toString().trim(),
                        source = "manual"
                    )
                )
                store.saveCourses(list)
                toast("已添加")
                tab = 1
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(s: String) =
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
