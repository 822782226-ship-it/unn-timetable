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
