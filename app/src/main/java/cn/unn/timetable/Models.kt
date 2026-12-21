package cn.unn.timetable

data class Course(
    val name: String,
    val teacher: String = "",
    val room: String = "",
    val weekday: Int,          // 1=周一 ... 7=周日
    val startSection: Int,     // 开始节次
    val endSection: Int,       // 结束节次
    val weeks: String = "",    // 如 "1-16周" / "1-8,10-16周(单)"
    val source: String = "manual" // manual / sync
)

data class Grade(
    val course: String,
    val score: String = "",
    val credit: String = "",
    val point: String = "",
    val term: String = ""
)

data class Exam(
    val course: String,
    val time: String = "",
    val room: String = "",
    val seat: String = ""
)

/**
 * 南宁学院节次作息（开始 to 结束），与超级课程表截图一致：
 * 上午 1-4 节、下午 5-8 节、晚上 9-12 节。
 * 学校调整作息时只改这一处。
 */
val SECTION_TIMES: List<Pair<String, String>> = listOf(
    "08:20" to "09:00", // 1
    "09:10" to "09:50", // 2
    "10:10" to "10:50", // 3
    "11:00" to "11:40", // 4
    "14:30" to "15:10", // 5
    "15:20" to "16:00", // 6
    "16:20" to "17:00", // 7
    "17:10" to "17:50", // 8
    "19:00" to "19:40", // 9
    "19:50" to "20:30", // 10
    "20:40" to "21:20", // 11
    "21:30" to "22:10"  // 12
)

fun sectionStart(section: Int): String =
    SECTION_TIMES.getOrNull(section - 1)?.first ?: ""

fun sectionEnd(section: Int): String =
    SECTION_TIMES.getOrNull(section - 1)?.second ?: ""

/** 如 "08:20-09:50"，跨节取首节开始、末节结束。 */
fun courseTimeRange(course: Course): String =
    courseTimeRange(course, SECTION_TIMES)

/** 同上，但用用户在设置里改过的上课时间。 */
fun courseTimeRange(
    course: Course, times: List<Pair<String, String>>
): String {
    val s = times.getOrNull(course.startSection - 1)?.first ?: ""
    val e = times.getOrNull(course.endSection - 1)?.second ?: ""
    return if (s.isEmpty() || e.isEmpty()) "" else "$s-$e"
}

/** weeks 描述里的第一个周次，解析不到返回 1。 */
fun firstWeekOf(course: Course): Int =
    Regex("""(\d+)""").find(course.weeks)?.groupValues?.get(1)?.toIntOrNull() ?: 1

/** 判断某周是否在 weeks 描述内。解析失败时默认显示，避免漏课。 */
fun courseInWeek(course: Course, week: Int): Boolean {
    val raw = course.weeks.replace("周", "").trim()
    if (raw.isEmpty()) return true
    val oddOnly = raw.contains("单")
    val evenOnly = raw.contains("双")
    if (oddOnly && week % 2 == 0) return false
    if (evenOnly && week % 2 == 1) return false
    val cleaned = raw.replace("(单)", "").replace("(双)", "")
        .replace("（单）", "").replace("（双）", "")
    var matched = false
    var parsedAny = false
    for (part in cleaned.split(",", "，")) {
        val p = part.trim()
        if (p.isEmpty()) continue
        val range = Regex("""(\d+)\s*-\s*(\d+)""").find(p)
        if (range != null) {
            parsedAny = true
            val a = range.groupValues[1].toInt()
            val b = range.groupValues[2].toInt()
            if (week in a..b) matched = true
        } else {
            val single = Regex("""(\d+)""").find(p)
            if (single != null) {
                parsedAny = true
                if (single.groupValues[1].toInt() == week) matched = true
            }
        }
    }
    return if (parsedAny) matched else true
}

/** 从短信/通知文本提取取件码：显式取件码、货架号式编码，并猜取件点/来源。 */
fun parsePickupCodes(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val found = linkedSetOf<String>()
    val explicit = Regex(
        """(?:取件码|取货码|提货码|凭取件码|凭码|取件验证码)[:：\s]*([A-Za-z0-9][A-Za-z0-9\-]{2,14})""")
    explicit.findAll(raw).forEach { found.add(it.groupValues[1]) }
    Regex("""\b\d{1,3}-\d{1,3}-\d{3,6}\b""").findAll(raw)
        .forEach { found.add(it.value) }
    Regex("""\b[A-Za-z]\d{3,6}\b""").findAll(raw)
        .forEach { found.add(it.value.uppercase()) }
    // 过滤手机号、日期等误报
    val codes = found.filter {
        it.length in 3..16 && !(it.length == 11 && it.all { ch -> ch.isDigit() })
    }
    if (codes.isEmpty()) return emptyList()
    val pointMatch = Regex(
        """([^\s，。；:：]{2,14}?(?:驿站|快递柜|丰巢柜|代收点|服务站|快递站))""")
        .find(raw)?.groupValues?.get(1)
    val source = listOf("拼多多", "淘宝", "菜鸟", "京东", "顺丰",
        "中通", "圆通", "韵达", "申通", "极兔", "邮政")
        .firstOrNull { raw.contains(it) }
    val suffix = listOfNotNull(pointMatch, source).distinct().joinToString(" · ")
    return codes.map { if (suffix.isEmpty()) it else "$it · $suffix" }
}



/**
 * 从手机短信提取取件码：只处理快递/取件类短信，
 * 验证码、账单、流量等普通短信一律跳过，避免误报和误读隐私短信。
 * 提取结果只保存在本机。
 */
fun parsePickupCodesFromSms(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val pickupKeywords = listOf(
        "取件", "取货", "提货", "快递", "包裹", "驿站", "丰巢",
        "代收", "菜鸟", "妈妈驿站", "快递柜", "待取", "凭码"
    )
    if (pickupKeywords.none { raw.contains(it) }) return emptyList()
    return parsePickupCodes(raw)
}
