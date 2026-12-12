package com.zramla717star.postpilot.data

import java.util.Calendar

/**
 * Pure schedule date/time logic (v1.3.5), shared by the Studio
 * send-to-queue dialog and the Add a Post screen. No Android
 * dependencies so it can be unit-tested on the JVM.
 */
object ScheduleTime {

    /** Midnight at the start of the day containing [nowMillis].
     *  Used as the date picker's minDate: normalized to 00:00 so
     *  "today" stays selectable. (A minDate carrying the current
     *  time-of-day makes today invalid on some OEM pickers and
     *  greys out / disables the OK button.) */
    fun startOfDayMillis(nowMillis: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Combine a picked calendar day with a picked time of day. */
    fun combine(dayMillis: Long, hourOfDay: Int, minute: Int): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = dayMillis }
        cal.set(Calendar.HOUR_OF_DAY, hourOfDay)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** A schedule must be strictly in the future. */
    fun isFuture(scheduledMillis: Long, nowMillis: Long): Boolean =
        scheduledMillis > nowMillis

    /** Plain-language rejection for a past schedule, or null if valid. */
    fun pastError(scheduledMillis: Long, nowMillis: Long): String? =
        if (isFuture(scheduledMillis, nowMillis)) null
        else "That time is in the past. Pick a future date and time."

    /** Default schedule: tomorrow at 18:00 local. */
    fun defaultScheduleMillis(nowMillis: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        cal.add(Calendar.DAY_OF_YEAR, 1)
        cal.set(Calendar.HOUR_OF_DAY, 18)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
