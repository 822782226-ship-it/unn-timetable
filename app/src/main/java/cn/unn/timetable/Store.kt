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

    fun computedWeek(): Int {
        if (termStart.isEmpty()) return currentWeek
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
            val start = fmt.parse(termStart)!!.time
            val days = (System.currentTimeMillis() - start) / 86400000L
            (days / 7 + 1).toInt().coerceIn(1, 30)
        } catch (e: Exception) { currentWeek }
    }

    /** 取件码备忘，一行一个。 */
    var pickupCodes: String
        get() = prefs.getString("pickup_codes", "") ?: ""
        set(v) = prefs.edit().putString("pickup_codes", v).apply()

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
