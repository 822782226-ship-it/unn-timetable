package cn.unn.timetable

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.Calendar

/** 今日课程桌面小组件（学 WakeUp 小组件）。 */
class TodayWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val store = Store(context)
        val d = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val wd = if (d == Calendar.SUNDAY) 7 else d - 1
        val week = store.computedWeek()
        val courses = store.loadCourses()
            .filter { it.weekday == wd && courseInWeek(it, week) }
            .sortedBy { it.startSection }
        val body = if (courses.isEmpty()) "今天没课"
            else courses.joinToString("\n") {
                "${courseTimeRange(it, store.sectionTimes())} ${it.name}" +
                if (it.room.isNotEmpty()) " @${it.room}" else ""
            }
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_today)
            views.setTextViewText(R.id.widget_title, "今日课表 · 第${week}周")
            views.setTextViewText(R.id.widget_body, body)
            val intent = Intent(context, MainActivity::class.java)
            val pi = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            manager.updateAppWidget(id, views)
        }
    }
}
