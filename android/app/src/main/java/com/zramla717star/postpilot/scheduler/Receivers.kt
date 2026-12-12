package com.zramla717star.postpilot.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fires at a post's scheduled time: hands over to the posting service. */
class PostReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_POST) return
        val itemId = intent.getStringExtra(AlarmScheduler.EXTRA_ITEM_ID) ?: return
        PostService.start(context, itemId)
    }
}

/** Re-schedules all pending Selected posts after a reboot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Thread { AlarmScheduler.rescheduleAll(context) }.start()
    }
}

/** Safety net: every ~15 minutes, starts the service for any due
 *  Selected post whose alarm was missed. FAILED posts are excluded
 *  (manual Retry only) and a post waiting for its one transient
 *  retry is not fired before that retry time. */
class SweeperReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_SWEEP) return
        Thread {
            val store = com.zramla717star.postpilot.data.QueueStore(context)
            val now = System.currentTimeMillis()
            store.loadAll()
                .filter {
                    com.zramla717star.postpilot.data.PublishPolicy
                        .sweeperEligible(it, now)
                }
                .forEach { PostService.start(context, it.id) }
        }.start()
    }
}
