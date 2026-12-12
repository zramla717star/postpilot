package com.zramla717star.postpilot.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.zramla717star.postpilot.data.PublishPolicy
import com.zramla717star.postpilot.data.PublishState
import com.zramla717star.postpilot.data.QueueStore
import com.zramla717star.postpilot.data.Selection

/**
 * Phone-local scheduling with AlarmManager (no cloud, no WorkManager).
 * One exact alarm per Selected post + an inexact 15-minute sweeper
 * that catches anything missed (reboot, Doze, force-stop).
 * The phone must be ON and ONLINE at post time.
 */
object AlarmScheduler {
    const val ACTION_POST = "com.zramla717star.postpilot.ACTION_POST"
    const val ACTION_SWEEP = "com.zramla717star.postpilot.ACTION_SWEEP"
    const val EXTRA_ITEM_ID = "item_id"
    const val SWEEP_INTERVAL_MS = 15 * 60 * 1000L
    const val RETRY_DELAY_MS = 5 * 60 * 1000L

    private fun alarmManager(context: Context): AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun postIntent(context: Context, itemId: String): PendingIntent {
        val intent = Intent(context, PostReceiver::class.java).apply {
            action = ACTION_POST
            putExtra(EXTRA_ITEM_ID, itemId)
        }
        return PendingIntent.getBroadcast(
            context, itemId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun sweepIntent(context: Context): PendingIntent {
        val intent = Intent(context, SweeperReceiver::class.java).apply { action = ACTION_SWEEP }
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedulePost(context: Context, itemId: String, atMillis: Long) {
        val am = alarmManager(context)
        val triggerAt = maxOf(atMillis, System.currentTimeMillis() + 1_000)
        val pi = postIntent(context, itemId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            am.canScheduleExactAlarms()
        ) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun cancelPost(context: Context, itemId: String) {
        alarmManager(context).cancel(postIntent(context, itemId))
    }

    /** Inexact repeating sweeper alarm (survives Doze windows). */
    fun ensureSweeper(context: Context) {
        alarmManager(context).setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + SWEEP_INTERVAL_MS,
            SWEEP_INTERVAL_MS,
            sweepIntent(context)
        )
    }

    /**
     * Re-arm alarms after reboot / app reopen. Only Selected posts
     * that may still auto-publish (NONE/QUEUED) are armed, each at
     * its absolute effective attempt time — future posts stay in the
     * future (reopening never publishes early), overdue posts are
     * armed for immediate catch-up, and FAILED posts are never
     * re-armed (manual Retry only).
     */
    fun rescheduleAll(context: Context) {
        val store = QueueStore(context)
        store.loadAll()
            .filter {
                it.selection == Selection.SELECTED &&
                    (it.publishState == PublishState.NONE ||
                        it.publishState == PublishState.QUEUED)
            }
            .forEach {
                schedulePost(context, it.id, PublishPolicy.effectiveAttemptAtMillis(it))
            }
        ensureSweeper(context)
    }
}
