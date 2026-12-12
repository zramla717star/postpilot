package com.zramla717star.postpilot.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.zramla717star.postpilot.data.PostType
import com.zramla717star.postpilot.data.PublishState
import com.zramla717star.postpilot.data.QueueItem
import com.zramla717star.postpilot.data.QueueStore
import com.zramla717star.postpilot.data.Quotas
import com.zramla717star.postpilot.data.Selection
import com.zramla717star.postpilot.data.MediaFiles
import com.zramla717star.postpilot.data.PublishPolicy
import com.zramla717star.postpilot.data.TikTokApi
import com.zramla717star.postpilot.scheduler.AlarmScheduler
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Plain state holder for the queue (no Architecture Components —
 * the app has zero external dependencies). All store IO runs on a
 * single background thread; listeners run on the main thread.
 */
class QueueManager(context: Context) {
    private val appContext = context.applicationContext
    private val store = QueueStore(appContext)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var items: List<QueueItem> = emptyList()
        private set

    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun notifyListeners() {
        mainHandler.post { listeners.forEach { it() } }
    }

    fun refresh() {
        executor.execute {
            items = store.loadAll()
            notifyListeners()
        }
    }

    /** Today's items, soonest first. */
    fun todayItems(): List<QueueItem> {
        val now = System.currentTimeMillis()
        return store.itemsForDay(items, now).sortedBy { it.scheduledAtMillis }
    }

    /** Everything the Queue screen must show (v1.3.4): all of
     *  today's posts (including Posted) plus every future post,
     *  soonest first. Past posts that never went out (Prepared /
     *  Selected / Skipped / Failed) stay visible too so they can
     *  still be selected, retried or deleted; past Posted posts
     *  live in History only. Before this, the Queue rendered
     *  todayItems() only, so a post scheduled for tomorrow was
     *  invisible and could not be edited or selected. */
    fun upcomingItems(): List<QueueItem> {
        val startToday = startOfTodayMillis()
        return items.filter {
            it.scheduledAtMillis >= startToday ||
                it.publishState != PublishState.POSTED
        }.sortedBy { it.scheduledAtMillis }
    }

    fun countToday(type: PostType): Int =
        store.countForDay(items, System.currentTimeMillis(), type)

    fun quotaLeft(type: PostType): Int {
        val max = if (type == PostType.VIDEO) Quotas.MAX_VIDEOS_PER_DAY else Quotas.MAX_PICTURES_PER_DAY
        return max - countToday(type)
    }

    /** Adds a post. Callback receives an error message, or null on success. */
    fun add(item: QueueItem, onResult: (String?) -> Unit) {
        executor.execute {
            // Quota applies to the day the post is scheduled for,
            // not today: a full today must not block tomorrow's
            // posts, and tomorrow must not exceed its own limit.
            // Count from a fresh load so stale in-memory items
            // cannot skew the check.
            val fresh = store.loadAll()
            val max = if (item.postType == PostType.VIDEO) {
                Quotas.MAX_VIDEOS_PER_DAY
            } else {
                Quotas.MAX_PICTURES_PER_DAY
            }
            val usedThatDay = store.countForDay(fresh, item.scheduledAtMillis, item.postType)
            if (usedThatDay >= max) {
                val what = if (item.postType == PostType.VIDEO) "videos" else "picture posts"
                mainHandler.post {
                    onResult("That day's $what are full (5 max). Pick another day or remove one.")
                }
                return@execute
            }
            store.add(item)
            if (item.selection == Selection.SELECTED) {
                // Absolute epoch time — schedulePost does not take a delay.
                AlarmScheduler.schedulePost(
                    appContext, item.id, PublishPolicy.effectiveAttemptAtMillis(item)
                )
            }
            items = store.loadAll()
            mainHandler.post { onResult(null); notifyListeners() }
        }
    }

    /** Cycles Prepared -> Selected -> Skipped -> Prepared.
     *  Posted/publishing posts cannot be cycled. Selecting a post
     *  arms its alarm at the absolute scheduled time (never "now");
     *  a FAILED post gets no alarm — only manual Retry runs it. */
    fun cycleSelection(item: QueueItem) {
        if (item.publishState == PublishState.POSTED ||
            item.publishState == PublishState.PUBLISHING
        ) return
        val next = when (item.selection) {
            Selection.PREPARED -> Selection.SELECTED
            Selection.SELECTED -> Selection.SKIPPED
            Selection.SKIPPED -> Selection.PREPARED
        }
        executor.execute {
            val updated = item.copy(selection = next, nextAttemptAtMillis = 0)
            store.update(updated)
            if (next == Selection.SELECTED &&
                updated.publishState != PublishState.FAILED
            ) {
                AlarmScheduler.schedulePost(
                    appContext, item.id, updated.scheduledAtMillis
                )
            } else {
                AlarmScheduler.cancelPost(appContext, item.id)
            }
            items = store.loadAll()
            notifyListeners()
        }
    }

    /** Manual retry of a FAILED post (the only way a failed post
     *  runs again — the sweeper never auto-retries FAILED posts):
     *  clears its error, resets the transient retry counter, marks
     *  the next attempt as due now, and schedules an immediate
     *  attempt through the normal posting service. */
    fun retry(item: QueueItem) {
        if (item.publishState != PublishState.FAILED) return
        executor.execute {
            val now = System.currentTimeMillis()
            store.update(item.copy(
                publishState = PublishState.QUEUED,
                selection = Selection.SELECTED,
                errorCode = null,
                errorMessage = null,
                attempts = 0,
                nextAttemptAtMillis = now
            ))
            AlarmScheduler.schedulePost(appContext, item.id, now)
            items = store.loadAll()
            notifyListeners()
        }
    }

    fun delete(item: QueueItem) {
        executor.execute {
            // Never delete a post (or its file) mid-upload.
            val fresh = store.loadAll().find { it.id == item.id } ?: item
            if (fresh.publishState == PublishState.PUBLISHING) {
                items = store.loadAll()
                notifyListeners()
                return@execute
            }
            AlarmScheduler.cancelPost(appContext, item.id)
            store.delete(item.id)
            MediaFiles.cleanupVideoIfUnused(appContext, store, fresh)
            items = store.loadAll()
            notifyListeners()
        }
    }

    fun historyItems(): List<QueueItem> =
        items.filter { it.publishState == PublishState.POSTED || it.publishState == PublishState.FAILED }
            .sortedByDescending { it.scheduledAtMillis }

    /** A photo URL is valid only on the verified Pages domain. */
    fun validatePhotoUrls(urls: List<String>): String? = try {
        TikTokApi.validatePhotoUrls(urls)
        null
    } catch (e: TikTokApi.TikTokApiError) {
        e.message
    }

    companion object {
        fun startOfTodayMillis(): Long {
            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0)
            c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
    }
}
