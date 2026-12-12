import com.zramla717star.postpilot.data.ScheduleTime
import java.util.Calendar

/** JVM tests for ScheduleTime (v1.3.5 picker fix). Run:
 *  kotlinc ScheduleTime.kt ScheduleTimeTest.kt -include-runtime -d /tmp/st.jar
 *  java -jar /tmp/st.jar  (exit 0 = all pass) */
fun main() {
    var passed = 0
    var failed = 0
    fun check(name: String, cond: Boolean) {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name") }
    }
    fun cal(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        Calendar.getInstance().apply {
            set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    // "Now": Sat 12 Dec 2026, 17:04 local (device report time).
    val now = cal(2026, Calendar.DECEMBER, 12, 17, 4)

    // minDate normalization: start of today, today stays selectable.
    val startToday = ScheduleTime.startOfDayMillis(now)
    check("startOfDay is midnight today", startToday == cal(2026, Calendar.DECEMBER, 12, 0, 0))
    check("startOfDay <= now", startToday <= now)
    check("startOfDay not carrying time-of-day", startToday < now)

    // Future valid, past rejected.
    check("tomorrow 18:00 is future",
        ScheduleTime.isFuture(cal(2026, Calendar.DECEMBER, 13, 18, 0), now))
    check("today 18:00 is future",
        ScheduleTime.isFuture(cal(2026, Calendar.DECEMBER, 12, 18, 0), now))
    check("today 09:00 is past",
        !ScheduleTime.isFuture(cal(2026, Calendar.DECEMBER, 12, 9, 0), now))
    check("yesterday is past",
        !ScheduleTime.isFuture(cal(2026, Calendar.DECEMBER, 11, 18, 0), now))
    check("exactly now is not future", !ScheduleTime.isFuture(now, now))
    check("pastError null for future",
        ScheduleTime.pastError(cal(2026, Calendar.DECEMBER, 13, 18, 0), now) == null)
    check("pastError message for past",
        ScheduleTime.pastError(cal(2026, Calendar.DECEMBER, 12, 9, 0), now)
            ?.contains("past") == true)

    // Combine picked day + picked time.
    val combined = ScheduleTime.combine(
        cal(2026, Calendar.DECEMBER, 13, 0, 0), 18, 30)
    check("combine day+time", combined == cal(2026, Calendar.DECEMBER, 13, 18, 30))
    check("combine zeroes seconds",
        Calendar.getInstance().apply { timeInMillis = combined }
            .get(Calendar.SECOND) == 0)

    // Default: tomorrow 18:00, always future.
    val def = ScheduleTime.defaultScheduleMillis(now)
    check("default is tomorrow 18:00", def == cal(2026, Calendar.DECEMBER, 13, 18, 0))
    check("default is future", ScheduleTime.isFuture(def, now))
    // Late-night now: default still tomorrow 18:00 future.
    val lateNow = cal(2026, Calendar.DECEMBER, 12, 23, 59)
    check("default future late night",
        ScheduleTime.isFuture(ScheduleTime.defaultScheduleMillis(lateNow), lateNow))
    // Month boundary.
    val monthEnd = cal(2026, Calendar.DECEMBER, 31, 20, 0)
    check("default crosses month",
        ScheduleTime.defaultScheduleMillis(monthEnd) ==
            cal(2027, Calendar.JANUARY, 1, 18, 0))

    println("RESULT $passed passed, $failed failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
