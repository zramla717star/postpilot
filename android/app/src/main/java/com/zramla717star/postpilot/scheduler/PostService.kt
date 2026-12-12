package com.zramla717star.postpilot.scheduler

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.zramla717star.postpilot.data.MediaFiles
import com.zramla717star.postpilot.data.PublishPolicy
import com.zramla717star.postpilot.data.PublishState
import com.zramla717star.postpilot.data.QueueStore
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.data.TikTokApi
import java.io.File

/**
 * Foreground service that publishes one queue item via the official
 * TikTok API. Runs on a worker thread (upload + polling can take
 * minutes). Retries ONCE on a transient failure (5 minutes later),
 * then marks the item FAILED with TikTok's error code and message.
 */
class PostService : Service() {
    companion object {
        const val EXTRA_ITEM_ID = "item_id"
        const val CHANNEL_ID = "postpilot_posting"
        const val NOTIFICATION_ID = 1001

        fun start(context: Context, itemId: String) {
            val intent = Intent(context, PostService::class.java).apply {
                putExtra(EXTRA_ITEM_ID, itemId)
            }
            context.startForegroundService(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val itemId = intent?.getStringExtra(EXTRA_ITEM_ID) ?: return START_NOT_STICKY
        startForeground(NOTIFICATION_ID, buildNotification("Posting to TikTok…"))
        Thread { runPost(itemId); stopSelf(startId) }.start()
        return START_NOT_STICKY
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID, "PostPilot posting", NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("PostPilot Scheduler")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_upload)
            .build()
    }

    private fun runPost(itemId: String) {
        val store = QueueStore(this)
        val prefs = SecurePrefs(this)
        val item = store.loadAll().find { it.id == itemId } ?: return
        if (item.selection.name != "SELECTED") return
        // Terminal/in-flight states never (re)publish automatically:
        // POSTED is done, PUBLISHING is already running, FAILED runs
        // only via the user's manual Retry.
        if (item.publishState == PublishState.POSTED ||
            item.publishState == PublishState.PUBLISHING ||
            item.publishState == PublishState.FAILED
        ) return
        // Strict due-time guard: a post whose time has not arrived
        // is never published early, whatever fired this service.
        // Re-arm its alarm for the correct absolute time instead.
        val now = System.currentTimeMillis()
        if (!PublishPolicy.isDue(item, now)) {
            AlarmScheduler.schedulePost(
                this, itemId, PublishPolicy.effectiveAttemptAtMillis(item)
            )
            return
        }
        store.update(item.copy(publishState = PublishState.PUBLISHING, errorCode = null, errorMessage = null))
        val videosDir = File(filesDir, "videos")
        try {
            val result = TikTokApi.publishPost(item, prefs, videosDir)
            val posted = item.copy(
                publishState = PublishState.POSTED,
                publishId = result.publishId,
                publishStatus = result.status,
                privacyLevel = result.privacyLevel,
                errorCode = null,
                errorMessage = null,
                nextAttemptAtMillis = 0
            )
            store.update(posted)
            // The copied video is no longer needed once posted
            // (kept if another unfinished post references it).
            MediaFiles.cleanupVideoIfUnused(this, store, posted)
        } catch (e: TikTokApi.TikTokApiError) {
            val transient = e.code in listOf("network_error", "publish_timeout") ||
                e.code.startsWith("http_5")
            if (transient && PublishPolicy.shouldAutoRetryTransient(item.attempts)) {
                // The one automatic retry, 5 minutes later. The
                // next-attempt time also stops the sweeper from
                // firing it early.
                val retryAt = System.currentTimeMillis() + AlarmScheduler.RETRY_DELAY_MS
                store.update(item.copy(
                    publishState = PublishState.QUEUED,
                    errorCode = e.code,
                    errorMessage = e.detail.take(200),
                    attempts = item.attempts + 1,
                    nextAttemptAtMillis = retryAt
                ))
                AlarmScheduler.schedulePost(this, itemId, retryAt)
            } else {
                // Permanent failure (or the one retry is used up):
                // stop. No sweeper/alarm will run this again; only
                // manual Retry can. The video file is kept for it.
                store.update(item.copy(
                    publishState = PublishState.FAILED,
                    errorCode = e.code,
                    errorMessage = e.detail.take(200),
                    nextAttemptAtMillis = 0
                ))
            }
        } catch (e: Exception) {
            store.update(item.copy(
                publishState = PublishState.FAILED,
                errorCode = "local_error",
                errorMessage = "Unexpected local error",
                nextAttemptAtMillis = 0
            ))
        }
    }
}
