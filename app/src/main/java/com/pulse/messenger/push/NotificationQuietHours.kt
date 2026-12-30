package com.pulse.messenger.push

import android.content.Context
import com.pulse.messenger.cloud.NotificationQuietHoursUi
import java.util.Calendar
import java.util.TimeZone

/** Local mirror used as a fallback if a push reaches a device before server-side filtering is refreshed. */
object NotificationQuietHours {
    private const val PREFIX = "pulse_notification_quiet_hours_"

    fun readCache(context: Context, userId: String): NotificationQuietHoursUi? {
        val prefs = context.getSharedPreferences(PREFIX + userId, Context.MODE_PRIVATE)
        if (!prefs.contains("enabled")) return null
        return NotificationQuietHoursUi(
            enabled = prefs.getBoolean("enabled", false),
            startTime = prefs.getString("start_time", "22:00") ?: "22:00",
            endTime = prefs.getString("end_time", "07:00") ?: "07:00",
            daysMask = prefs.getInt("days_mask", 127).coerceIn(1, 127),
            allowCalls = prefs.getBoolean("allow_calls", true),
            allowHighPriority = prefs.getBoolean("allow_high_priority", false),
            timeZone = prefs.getString("time_zone", "UTC") ?: "UTC"
        )
    }

    fun cache(context: Context, userId: String, schedule: NotificationQuietHoursUi) {
        context.getSharedPreferences(PREFIX + userId, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", schedule.enabled)
            .putString("start_time", schedule.startTime)
            .putString("end_time", schedule.endTime)
            .putInt("days_mask", schedule.daysMask)
            .putBoolean("allow_calls", schedule.allowCalls)
            .putBoolean("allow_high_priority", schedule.allowHighPriority)
            .putString("time_zone", schedule.timeZone)
            .apply()
    }

    fun shouldSuppress(context: Context, userId: String?, eventType: String, importance: Int): Boolean {
        if (userId.isNullOrBlank()) return false
        val prefs = context.getSharedPreferences(PREFIX + userId, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("enabled", false)) return false
        val schedule = NotificationQuietHoursUi(
            enabled = true,
            startTime = prefs.getString("start_time", "22:00") ?: "22:00",
            endTime = prefs.getString("end_time", "07:00") ?: "07:00",
            daysMask = prefs.getInt("days_mask", 127).coerceIn(1, 127),
            allowCalls = prefs.getBoolean("allow_calls", true),
            allowHighPriority = prefs.getBoolean("allow_high_priority", false),
            timeZone = prefs.getString("time_zone", "UTC") ?: "UTC"
        )
        val quietNow = isQuietHoursNow(schedule)
        if (!quietNow) return false
        val exceptionAllowed = isExceptionAllowed(schedule, eventType, importance)
        return !exceptionAllowed
    }

    internal fun isExceptionAllowed(schedule: NotificationQuietHoursUi, eventType: String, importance: Int): Boolean =
        if (eventType == "incoming_call") schedule.allowCalls else importance >= 3 && schedule.allowHighPriority

    internal fun isQuietHoursAt(schedule: NotificationQuietHoursUi, dayOfWeek: Int, minuteOfDay: Int): Boolean {
        if (!schedule.enabled) return false
        val start = parseMinutes(schedule.startTime) ?: return false
        val end = parseMinutes(schedule.endTime) ?: return false
        if (start == end) return false
        val todayBit = dayBit(dayOfWeek)
        if (start < end) {
            return (schedule.daysMask and todayBit) != 0 && minuteOfDay >= start && minuteOfDay < end
        }
        if (minuteOfDay >= start) return (schedule.daysMask and todayBit) != 0
        if (minuteOfDay < end) {
            val previousDay = previousCalendarDay(dayOfWeek)
            return (schedule.daysMask and dayBit(previousDay)) != 0
        }
        return false
    }

    private fun isQuietHoursNow(schedule: NotificationQuietHoursUi): Boolean {
        val zone = runCatching { TimeZone.getTimeZone(schedule.timeZone) }.getOrDefault(TimeZone.getDefault())
        val calendar = Calendar.getInstance(zone)
        val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        return isQuietHoursAt(schedule, calendar.get(Calendar.DAY_OF_WEEK), minuteOfDay)
    }

    private fun parseMinutes(value: String): Int? {
        val parts = value.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    private fun dayBit(calendarDay: Int): Int = when (calendarDay) {
        Calendar.MONDAY -> 1 shl 0
        Calendar.TUESDAY -> 1 shl 1
        Calendar.WEDNESDAY -> 1 shl 2
        Calendar.THURSDAY -> 1 shl 3
        Calendar.FRIDAY -> 1 shl 4
        Calendar.SATURDAY -> 1 shl 5
        Calendar.SUNDAY -> 1 shl 6
        else -> 0
    }

    private fun previousCalendarDay(day: Int): Int = when (day) {
        Calendar.MONDAY -> Calendar.SUNDAY
        Calendar.SUNDAY -> Calendar.SATURDAY
        else -> day - 1
    }
}
