package com.pulse.messenger.push

import com.pulse.messenger.cloud.NotificationQuietHoursUi
import java.util.Calendar
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationQuietHoursTest {
    @Test
    fun overnightWindowUsesTheDayOnWhichItStarts() {
        val mondayOnly = NotificationQuietHoursUi(
            enabled = true, startTime = "22:00", endTime = "07:00", daysMask = 1
        )
        assertTrue(NotificationQuietHours.isQuietHoursAt(mondayOnly, Calendar.MONDAY, 23 * 60))
        assertTrue(NotificationQuietHours.isQuietHoursAt(mondayOnly, Calendar.TUESDAY, 3 * 60))
        assertFalse(NotificationQuietHours.isQuietHoursAt(mondayOnly, Calendar.TUESDAY, 23 * 60))
        assertFalse(NotificationQuietHours.isQuietHoursAt(mondayOnly, Calendar.SUNDAY, 3 * 60))
    }

    @Test
    fun daytimeWindowStopsAtItsEnd() {
        val weekdays = NotificationQuietHoursUi(
            enabled = true, startTime = "13:30", endTime = "15:00", daysMask = 31
        )
        assertTrue(NotificationQuietHours.isQuietHoursAt(weekdays, Calendar.FRIDAY, 14 * 60))
        assertFalse(NotificationQuietHours.isQuietHoursAt(weekdays, Calendar.FRIDAY, 15 * 60))
        assertFalse(NotificationQuietHours.isQuietHoursAt(weekdays, Calendar.SATURDAY, 14 * 60))
    }

    @Test
    fun callExceptionIsIndependentFromHighPriorityException() {
        val schedule = NotificationQuietHoursUi(allowCalls = false, allowHighPriority = true)
        assertFalse(NotificationQuietHours.isExceptionAllowed(schedule, "incoming_call", 3))
        assertTrue(NotificationQuietHours.isExceptionAllowed(schedule, "new_message", 3))
        assertFalse(NotificationQuietHours.isExceptionAllowed(schedule, "new_message", 2))
    }

    @Test
    fun disabledScheduleNeverSuppresses() {
        val disabled = NotificationQuietHoursUi(enabled = false)
        assertFalse(NotificationQuietHours.isQuietHoursAt(disabled, Calendar.MONDAY, 23 * 60))
    }
}
