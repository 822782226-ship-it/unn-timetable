package cn.unn.timetable

import android.util.Base64
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.Calendar
import javax.crypto.Cipher

/**
 * 南宁学院正方教务系统（jw.unn.edu.cn / jwglxt）同步客户端。
 *
 * 原理与 NewClass 等开源校园 App 相同：App 在本机直连学校教务，
 * 用学校下发的 RSA 公钥加密密码后登录，再调用教务的课表/成绩/考试接口。
 * 账号密码不经过任何第三方服务器。
 *
 * 注意：正方系统各校配置略有差异，若学校开启验证码或改了接口，
 * 同步可能失败，此时 App 会给出明确报错，手动加课功能不受影响。
 */
class ZhengfangClient(
    private val baseUrl: String = "https://jw.unn.edu.cn"
) {
    private val cookies = linkedMapOf<String, String>()

    data class SyncResult(
        val courses: List<Course>,
        val grades: List<Grade>,
        val exams: List<Exam>
    )

    fun syncAll(studentId: String, password: String): SyncResult {
        login(studentId, password)
        val (xnm, xqm) = currentTerm()
        val courses = fetchCourses(studentId, xnm, xqm)
        val grades = runCatching { fetchGrades(xnm) }.getOrDefault(emptyList())
        val exams = runCatching { fetchExams(xnm, xqm) }.getOrDefault(emptyList())
        return SyncResult(courses, grades, exams)
    }

    /** 当前学年/学期：xqm 3=第一学期，12=第二学期（正方约定）。 */
    private fun currentTerm(): Pair<String, String> {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return when {
            month >= 9 -> year.toString() to "3"
            month == 1 -> (year - 1).toString() to "3"
            else -> (year - 1).toString() to "12"
        }
    }

    private fun login(studentId: String, password: String) {
        val loginPage = request("GET", "/jwglxt/xtgl/login_slogin.html")
        val csrf = Regex("""name="csrftoken"[^>]*value="([^"]+)"""")
            .find(loginPage)?.groupValues?.get(1)
            ?: Regex("""value="([^"]+)"[^>]*name="csrftoken"""")
                .find(loginPage)?.groupValues?.get(1)
            ?: throw IllegalStateException("没拿到登录令牌，教务系统可能改版或需要从一网通办登录")

        val keyJson = JSONObject(request("GET", "/jwglxt/xtgl/login_getPublicKey.html"))
        val modulus = keyJson.optString("modulus")
        val exponent = keyJson.optString("exponent")
        if (modulus.isEmpty() || exponent.isEmpty()) {
            throw IllegalStateException("没拿到教务公钥，无法加密登录")
        }
        val encrypted = rsaEncrypt(password, modulus, exponent)

        val body = form(
            "csrftoken" to csrf,
            "language" to "zh_CN",
            "yhm" to studentId,
            "mm" to encrypted
        )
        val result = request("POST", "/jwglxt/xtgl/login_slogin.html", body)
        if (result.contains("用户名或密码") || result.contains("密码错误")) {
            throw IllegalStateException("学号或密码不正确")
        }
        if (result.contains("验证码") && result.contains("login_slogin")) {
            throw IllegalStateException("教务系统要求验证码，暂时无法自动同步，请先手动加课")
        }
        // 登录成功通常 302 到主页；若仍停在登录页且带错误提示，视为失败
        if (result.contains("login_slogin") && result.contains("tips")) {
            throw IllegalStateException("登录失败，请检查学号密码，或学校教务暂时不可用")
        }
    }

    private fun fetchCourses(studentId: String, xnm: String, xqm: String): List<Course> {
        val body = form("xnm" to xnm, "xqm" to xqm, "kzlx" to "ck")
        val text = request(
            "POST",
            "/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151&su=$studentId",
            body
        )
        val json = JSONObject(text)
        val kbList = json.optJSONArray("kbList") ?: return emptyList()
        val courses = mutableListOf<Course>()
        for (i in 0 until kbList.length()) {
            val o = kbList.getJSONObject(i)
            val sections = o.optString("jcs") // 如 "1-2"
            val start = sections.substringBefore("-").trim().toIntOrNull() ?: 1
            val end = sections.substringAfter("-", sections).trim().toIntOrNull() ?: start
            courses.add(
                Course(
                    name = o.optString("kcmc"),
                    teacher = o.optString("xm"),
                    room = o.optString("cdmc"),
                    weekday = o.optString("xqj").toIntOrNull() ?: 1,
                    startSection = start,
                    endSection = end,
                    weeks = o.optString("zcd"),
                    source = "sync"
                )
            )
        }
        return courses
    }

    private fun fetchGrades(xnm: String): List<Grade> {
        val body = form(
            "xnm" to xnm, "xqm" to "", "_search" to "false",
            "nd" to System.currentTimeMillis().toString(),
            "queryModel.showCount" to "200", "queryModel.currentPage" to "1",
            "queryModel.sortName" to "", "queryModel.sortOrder" to "asc",
            "time" to "0"
        )
        val text = request(
            "POST",
            "/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
            body
        )
        val items = JSONObject(text).optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map {
            val o = items.getJSONObject(it)
            Grade(
                course = o.optString("kcmc"),
                score = o.optString("cj"),
                credit = o.optString("xf"),
                point = o.optString("jd"),
                term = listOf(o.optString("xnmmc"), o.optString("xqmmc"))
                    .filter { s -> s.isNotEmpty() }.joinToString(" ")
            )
        }
    }

    private fun fetchExams(xnm: String, xqm: String): List<Exam> {
        val body = form(
            "xnm" to xnm, "xqm" to xqm, "_search" to "false",
            "nd" to System.currentTimeMillis().toString(),
            "queryModel.showCount" to "100", "queryModel.currentPage" to "1",
            "queryModel.sortName" to "", "queryModel.sortOrder" to "asc",
            "time" to "0"
        )
        val text = request(
            "POST",
            "/jwglxt/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105",
            body
        )
        val items = JSONObject(text).optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map {
            val o = items.getJSONObject(it)
            Exam(
                course = o.optString("kcmc"),
                time = o.optString("kssj"),
                room = o.optString("cdmc"),
                seat = o.optString("zwh")
            )
        }
    }

    private fun rsaEncrypt(plain: String, modulusB64: String, exponentB64: String): String {
        val modulus = BigInteger(1, Base64.decode(modulusB64, Base64.DEFAULT))
        val exponent = BigInteger(1, Base64.decode(exponentB64, Base64.DEFAULT))
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(modulus, exponent))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

    private fun request(method: String, path: String, body: String? = null): String {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.instanceFollowRedirects = false
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android) UnnTimetable/1.0"
        )
        if (cookies.isNotEmpty()) {
            conn.setRequestProperty(
                "Cookie",
                cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
            )
        }
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        // 保存 Cookie（登录会话）
        conn.headerFields["Set-Cookie"]?.forEach { header ->
            val pair = header.substringBefore(";")
            val idx = pair.indexOf('=')
            if (idx > 0) cookies[pair.substring(0, idx).trim()] = pair.substring(idx + 1).trim()
        }
        val code = conn.responseCode
        if (code in 300..399) {
            val location = conn.getHeaderField("Location") ?: return ""
            conn.disconnect()
            val nextPath = when {
                location.startsWith("http") -> location.removePrefix(baseUrl)
                location.startsWith("/") -> location
                else -> "/jwglxt/$location"
            }
            return request("GET", nextPath)
        }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("教务系统返回 $code，请稍后再试")
        }
        return text
    }
}
