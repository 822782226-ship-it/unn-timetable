package cn.unn.timetable

import android.graphics.Color

/**
 * 个性换肤主题（学超级课程表换肤）：整套配色集中在一处，
 * 背景/卡片/文字/强调色/课程块配色一起换，设置里点选即时生效。
 */
data class AppTheme(
    val id: String,
    val name: String,
    val bg: Int,
    val surface: Int,
    val ink: Int,
    val muted: Int,
    val accent: Int,
    val accentDark: Int,
    val soft: Int,
    val line: Int,
    val todayBg: Int,
    val ghost: Int,
    val dark: Boolean = false,
    val palette: List<Pair<Int, Int>>
)

private fun c(hex: String): Int = Color.parseColor(hex)

private fun lightPalette(): List<Pair<Int, Int>> = listOf(
    "#E3E0FF" to "#8B7CF6", "#FFE3EC" to "#F2799F", "#D9F2E2" to "#4CAF7D",
    "#FFF0D6" to "#F5A623", "#D9ECFF" to "#4A90D9", "#FFE8D6" to "#F07D3C",
    "#E2F4F1" to "#2BA8A0", "#F3E2FF" to "#A05CD6"
).map { c(it.first) to c(it.second) }

private fun darkPalette(): List<Pair<Int, Int>> = listOf(
    "#332E52" to "#8B7CF6", "#4A2A3A" to "#F2799F", "#22402F" to "#4CAF7D",
    "#4A3A1E" to "#F5A623", "#22384F" to "#4A90D9", "#4A3222" to "#F07D3C",
    "#1E3A38" to "#2BA8A0", "#3A2A4F" to "#A05CD6"
).map { c(it.first) to c(it.second) }

object Themes {
    val all: List<AppTheme> = listOf(
        AppTheme(
            id = "cream", name = "奶油暖阳",
            bg = c("#FFF8E7"), surface = c("#FFFFFF"), ink = c("#2B2B2B"),
            muted = c("#8A8578"), accent = c("#FF9F2E"), accentDark = c("#F07D3C"),
            soft = c("#F5F0E2"), line = c("#F0E7D3"), todayBg = c("#FFF3DC"),
            ghost = c("#F1EDE2"), palette = lightPalette()
        ),
        AppTheme(
            id = "mint", name = "清新薄荷",
            bg = c("#F2FBF5"), surface = c("#FFFFFF"), ink = c("#1F2D26"),
            muted = c("#7A8B80"), accent = c("#2FBF71"), accentDark = c("#1E9E5A"),
            soft = c("#E6F6EC"), line = c("#DDEEE2"), todayBg = c("#E2F7E9"),
            ghost = c("#EDF3EE"), palette = lightPalette()
        ),
        AppTheme(
            id = "sky", name = "天空蓝",
            bg = c("#F2F7FF"), surface = c("#FFFFFF"), ink = c("#1E2A3A"),
            muted = c("#7C8AA0"), accent = c("#3D8BFD"), accentDark = c("#2B6CB0"),
            soft = c("#E7F0FE"), line = c("#DCE8F7"), todayBg = c("#E1EEFF"),
            ghost = c("#EBF0F7"), palette = lightPalette()
        ),
        AppTheme(
            id = "sakura", name = "樱花粉",
            bg = c("#FFF5F8"), surface = c("#FFFFFF"), ink = c("#33222A"),
            muted = c("#9A7E8A"), accent = c("#F2608C"), accentDark = c("#D94F7C"),
            soft = c("#FFEAF1"), line = c("#F7DCE6"), todayBg = c("#FFE3EC"),
            ghost = c("#F6EDF0"), palette = lightPalette()
        ),
        AppTheme(
            id = "grape", name = "葡萄紫",
            bg = c("#F7F3FF"), surface = c("#FFFFFF"), ink = c("#2A2140"),
            muted = c("#8B82A6"), accent = c("#7C5CD6"), accentDark = c("#6446B8"),
            soft = c("#EFE9FF"), line = c("#E4DBF7"), todayBg = c("#EAE1FF"),
            ghost = c("#F0EBF7"), palette = lightPalette()
        ),
        AppTheme(
            id = "night", name = "深夜模式",
            bg = c("#14161C"), surface = c("#1E212B"), ink = c("#F2F3F7"),
            muted = c("#9AA0AE"), accent = c("#FF9F2E"), accentDark = c("#F07D3C"),
            soft = c("#262B38"), line = c("#2E3342"), todayBg = c("#2A2F3D"),
            ghost = c("#232733"), dark = true, palette = darkPalette()
        )
    )

    fun byId(id: String): AppTheme = all.firstOrNull { it.id == id } ?: all[0]
}
