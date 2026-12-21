package cn.unn.timetable

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 本地存储：课表/成绩/考试存 SharedPreferences；
 * 教务密码用 Android Keystore 的 AES-GCM 加密后只存本机，绝不上传到任何服务器
 * （登录时只发给学校教务系统 jw.unn.edu.cn 本身）。
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("unn_timetable", Context.MODE_PRIVATE)

    var studentId: String
        get() = prefs.getString("student_id", "") ?: ""
        set(v) = prefs.edit().putString("student_id", v).apply()

    var currentWeek: Int
        get() = prefs.getInt("current_week", 1)
        set(v) = prefs.edit().putInt("current_week", v).apply()

    /** 开学日期 yyyy-MM-dd（第1周周一），设了就自动算当前周（学 WakeUp 学期设置）。 */
    var termStart: String
        get() = prefs.getString("term_start", "") ?: ""
        set(v) = prefs.edit().putString("term_start", v).apply()

    /** 学期名称，显示在周课表顶部，可在「生活」里改。 */
    var termLabel: String
        get() = prefs.getString("term_label", "2025-2026 第1学期") ?: "2025-2026 第1学期"
        set(v) = prefs.edit().putString("term_label", v).apply()

    private fun mondayOf(cal: java.util.Calendar): java.util.Calendar {
        val c = cal.clone() as java.util.Calendar
        c.set(java.util.Calendar.HOUR_OF_DAY, 0)
        c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0)
        c.set(java.util.Calendar.MILLISECOND, 0)
        val dow = c.get(java.util.Calendar.DAY_OF_WEEK)
        val offset = if (dow == java.util.Calendar.SUNDAY) -6 else 2 - dow
        c.add(java.util.Calendar.DAY_OF_MONTH, offset)
        return c
    }

    /**
     * 第 1 周周一。用户设过开学日期就用它（自动对齐到周一）；
     * 没设过按学期规律推算：秋季学期取最接近 9 月 1 日的周一，
     * 春季学期取最接近 3 月 1 日的周一。
     * 例：2026-12-21（周一）推算开学 2026-08-31，正好第 17 周，
     * 与超级课程表一致，不再出现手动周次停在第 13 周的问题。
     */
    fun termStartMonday(): java.util.Calendar {
        if (termStart.isNotEmpty()) {
            try {
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                val cal = java.util.Calendar.getInstance()
                cal.time = fmt.parse(termStart)!!
                return mondayOf(cal)
            } catch (e: Exception) { /* 落到推算 */ }
        }
        val now = java.util.Calendar.getInstance()
        val month = now.get(java.util.Calendar.MONTH) + 1
        val year = now.get(java.util.Calendar.YEAR)
        val anchor = java.util.Calendar.getInstance()
        when {
            month >= 8 -> anchor.set(year, java.util.Calendar.SEPTEMBER, 1)
            month == 1 -> anchor.set(year - 1, java.util.Calendar.SEPTEMBER, 1)
            else -> anchor.set(year, java.util.Calendar.MARCH, 1)
        }
        // 最接近锚点的周一
        val monday = mondayOf(anchor)
        val diffDays = (anchor.timeInMillis - monday.timeInMillis) / 86400000L
        if (diffDays >= 4) monday.add(java.util.Calendar.DAY_OF_MONTH, 7)
        return monday
    }

    fun computedWeek(): Int {
        val start = termStartMonday().timeInMillis
        val today = mondayOf(java.util.Calendar.getInstance()).timeInMillis
        val weeks = ((today - start) / (7L * 86400000L)).toInt() + 1
        return weeks.coerceIn(1, 30)
    }

    /** 某周周一的日期（week=1 即开学周）。 */
    fun mondayOfWeek(week: Int): java.util.Calendar {
        val c = termStartMonday()
        c.add(java.util.Calendar.DAY_OF_MONTH, (week - 1) * 7)
        return c
    }

    /** 校准当前周：把本周设为第 week 周，反推开学日期并保存。 */
    fun calibrateCurrentWeek(week: Int) {
        val monday = mondayOf(java.util.Calendar.getInstance())
        monday.add(java.util.Calendar.DAY_OF_MONTH, -(week - 1) * 7)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
        termStart = fmt.format(monday.time)
        currentWeek = week
    }

    /** 取件码备忘，一行一个。 */
    var pickupCodes: String
        get() = prefs.getString("pickup_codes", "") ?: ""
        set(v) = prefs.edit().putString("pickup_codes", v).apply()

    /** 常用取件点，一行一个（如 菜鸟驿站·新工科大楼）。 */
    var pickupPoints: String
        get() = prefs.getString("pickup_points", "") ?: ""
        set(v) = prefs.edit().putString("pickup_points", v).apply()

    /** 菜鸟身份码（用户自己填写，只存本机，可清除）。 */
    var identityCode: String
        get() = prefs.getString("identity_code", "") ?: ""
        set(v) = prefs.edit().putString("identity_code", v).apply()

    /** 个性换肤主题 id，见 Themes。 */
    var themeId: String
        get() = prefs.getString("theme_id", "cream") ?: "cream"
        set(v) = prefs.edit().putString("theme_id", v).apply()

    /** 周课表是否显示非本周课程（设置页开关，与课表页工具按钮同步）。 */
    var showNonCurrent: Boolean
        get() = prefs.getBoolean("show_non_current", false)
        set(v) = prefs.edit().putBoolean("show_non_current", v).apply()

    /** 课表显示节数（8/10/12），有更晚的课时自动撑开。 */
    var displaySections: Int
        get() = prefs.getInt("display_sections", 12)
        set(v) = prefs.edit().putInt("display_sections", v).apply()

    /** 每周起始日：false=周一（默认），true=周日。 */
    var weekStartSunday: Boolean
        get() = prefs.getBoolean("week_start_sunday", false)
        set(v) = prefs.edit().putBoolean("week_start_sunday", v).apply()

    /**
     * 上课时间（设置页可改）：存 "08:20-09:00,09:10-09:50,..." 共 12 节，
     * 没改过或格式不对时用 Models 里的南宁学院默认作息。
     */
    fun sectionTimes(): List<Pair<String, String>> {
        val raw = prefs.getString("section_times", "") ?: ""
        if (raw.isBlank()) return SECTION_TIMES
        val parsed = raw.split(",").mapNotNull {
            val parts = it.trim().split("-")
            if (parts.size == 2 && parts.all { t ->
                    t.matches(Regex("""\d{1,2}:\d{2}"""))
                }) parts[0] to parts[1] else null
        }
        return if (parsed.size == 12) parsed else SECTION_TIMES
    }

    fun saveSectionTimes(times: List<Pair<String, String>>) {
        prefs.edit().putString(
            "section_times",
            times.joinToString(",") { "${it.first}-${it.second}" }
        ).apply()
    }

    fun resetSectionTimes() {
        prefs.edit().remove("section_times").apply()
    }

    var lastSync: String
        get() = prefs.getString("last_sync", "") ?: ""
        set(v) = prefs.edit().putString("last_sync", v).apply()

    fun savePassword(plain: String) {
        if (plain.isEmpty()) {
            prefs.edit().remove("pwd_enc").remove("pwd_iv").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val enc = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("pwd_enc", Base64.encodeToString(enc, Base64.NO_WRAP))
            .putString("pwd_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun loadPassword(): String {
        val enc = prefs.getString("pwd_enc", null) ?: return ""
        val iv = prefs.getString("pwd_iv", null) ?: return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("unn_pwd_key", null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                "unn_pwd_key",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun clearAccount() {
        prefs.edit().remove("student_id").remove("pwd_enc").remove("pwd_iv").apply()
    }

    // ---- 课程 ----
    fun loadCourses(): MutableList<Course> {
        val arr = JSONArray(prefs.getString("courses", "[]") ?: "[]")
        val list = mutableListOf<Course>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                Course(
                    name = o.optString("name"),
                    teacher = o.optString("teacher"),
                    room = o.optString("room"),
                    weekday = o.optInt("weekday", 1),
                    startSection = o.optInt("start", 1),
                    endSection = o.optInt("end", 2),
                    weeks = o.optString("weeks"),
                    source = o.optString("source", "manual")
                )
            )
        }
        return list
    }

    fun saveCourses(courses: List<Course>) {
        val arr = JSONArray()
        for (c in courses) {
            arr.put(JSONObject().apply {
                put("name", c.name); put("teacher", c.teacher); put("room", c.room)
                put("weekday", c.weekday); put("start", c.startSection)
                put("end", c.endSection); put("weeks", c.weeks); put("source", c.source)
            })
        }
        prefs.edit().putString("courses", arr.toString()).apply()
    }

    // ---- 成绩 ----
    fun loadGrades(): List<Grade> {
        val arr = JSONArray(prefs.getString("grades", "[]") ?: "[]")
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Grade(
                o.optString("course"), o.optString("score"), o.optString("credit"),
                o.optString("point"), o.optString("term")
            )
        }
    }

    fun saveGrades(grades: List<Grade>) {
        val arr = JSONArray()
        for (g in grades) arr.put(JSONObject().apply {
            put("course", g.course); put("score", g.score); put("credit", g.credit)
            put("point", g.point); put("term", g.term)
        })
        prefs.edit().putString("grades", arr.toString()).apply()
    }

    // ---- 考试 ----
    fun loadExams(): List<Exam> {
        val arr = JSONArray(prefs.getString("exams", "[]") ?: "[]")
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Exam(
                o.optString("course"), o.optString("time"),
                o.optString("room"), o.optString("seat")
            )
        }
    }

    fun saveExams(exams: List<Exam>) {
        val arr = JSONArray()
        for (e in exams) arr.put(JSONObject().apply {
            put("course", e.course); put("time", e.time)
            put("room", e.room); put("seat", e.seat)
        })
        prefs.edit().putString("exams", arr.toString()).apply()
    }
}
