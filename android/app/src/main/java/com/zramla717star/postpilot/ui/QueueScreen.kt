package com.zramla717star.postpilot.ui

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.Calendar
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.PostType
import com.zramla717star.postpilot.data.PublishState
import com.zramla717star.postpilot.data.QueueItem
import com.zramla717star.postpilot.data.Selection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Queue: hero, today's quotas, then ALL upcoming posts grouped
 *  by day (Today / Tomorrow / date). Tap a card to cycle
 *  Prepared -> Selected -> Skipped. (v1.3.4: previously only
 *  today's posts were rendered, so future-dated posts were
 *  invisible.) */
class QueueScreen(
    private val activity: Activity,
    private val manager: QueueManager,
    private val onOpenStudio: () -> Unit = {}
) {
    private val timeFmt = SimpleDateFormat("EEE d MMM · h:mm a", Locale.getDefault())
    private lateinit var root: View
    private lateinit var listContainer: LinearLayout
    private lateinit var quotaText: TextView
    private lateinit var emptyNote: TextView
    private val listener = { render() }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    fun create(): View {
        root = LayoutInflater.from(activity).inflate(R.layout.screen_queue, null)
        listContainer = root.findViewById(R.id.queue_list)
        quotaText = root.findViewById(R.id.quota_text)
        emptyNote = root.findViewById(R.id.empty_note)

        // AI Video Studio entry card is declared in screen_queue.xml
        // directly under the hero (v1.3.2). It was previously inserted
        // programmatically only if the hero's parent was a LinearLayout,
        // but the hero sits in a FrameLayout, so the card never appeared.
        root.findViewById<View>(R.id.studio_entry).setOnClickListener { onOpenStudio() }
        manager.addListener(listener)
        render()
        return root
    }

    fun destroy() {
        manager.removeListener(listener)
    }

    fun render() {
        if (!::root.isInitialized) return
        val today = manager.todayItems()
        val videos = today.count { it.postType == PostType.VIDEO }
        val pictures = today.count { it.postType == PostType.PICTURES }
        quotaText.text = "Videos $videos/5  ·  Pictures $pictures/5 today"
        // v1.2.0 prototype (visual only): greeting, date eyebrow and the
        // two quota cards mirror the same counts quotaText already had.
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        root.findViewById<TextView>(R.id.queue_greeting).text = when {
            hour < 12 -> "Good morning,\nRamla"
            hour < 17 -> "Good afternoon,\nRamla"
            else -> "Good evening,\nRamla"
        }
        root.findViewById<TextView>(R.id.queue_eyebrow).text =
            SimpleDateFormat("EEEE · d MMM", Locale.getDefault()).format(Date())
        root.findViewById<TextView>(R.id.quota_video_num).text = "$videos / 5"
        root.findViewById<TextView>(R.id.quota_video_small).text = "$videos / 5"
        root.findViewById<ProgressBar>(R.id.quota_video_bar).progress = videos
        root.findViewById<TextView>(R.id.quota_photo_num).text = "$pictures / 5"
        root.findViewById<TextView>(R.id.quota_photo_small).text = "$pictures / 5"
        root.findViewById<ProgressBar>(R.id.quota_photo_bar).progress = pictures
        // Quota cards count today only (unchanged); the list below
        // shows every upcoming post grouped by day (v1.3.4).
        val upcoming = manager.upcomingItems()
        emptyNote.visibility = if (upcoming.isEmpty()) View.VISIBLE else View.GONE
        listContainer.removeAllViews()
        var lastDayStart = Long.MIN_VALUE
        upcoming.forEach { item ->
            val dayStart = dayStartMillis(item.scheduledAtMillis)
            if (dayStart != lastDayStart) {
                lastDayStart = dayStart
                listContainer.addView(dayHeading(dayStart))
            }
            val card = LayoutInflater.from(activity).inflate(R.layout.item_slot, listContainer, false)
            bindSlot(card, item)
            listContainer.addView(card)
        }
    }

    private fun dayStartMillis(millis: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** "Today · Fri 11 Dec" / "Tomorrow · Sat 12 Dec" / "Sun 13 Dec"
     *  (year added when it is not the current year). */
    private fun dayHeading(dayStart: Long): TextView {
        val todayStart = dayStartMillis(System.currentTimeMillis())
        val tomorrowStart = Calendar.getInstance().apply {
            timeInMillis = todayStart
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val datePart = SimpleDateFormat("EEE d MMM", Locale.getDefault())
            .format(Date(dayStart))
        val label = when (dayStart) {
            todayStart -> "Today · $datePart"
            tomorrowStart -> "Tomorrow · $datePart"
            else -> {
                val year = Calendar.getInstance().apply { timeInMillis = dayStart }
                    .get(Calendar.YEAR)
                val thisYear = Calendar.getInstance().get(Calendar.YEAR)
                if (year == thisYear) datePart else "$datePart $year"
            }
        }
        return TextView(activity).apply {
            text = label
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(activity.getColor(R.color.ink))
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.topMargin = dp(14)
            params.bottomMargin = dp(8)
            layoutParams = params
        }
    }

    private fun bindSlot(card: View, item: QueueItem) {
        // v1.2.0 prototype thumb (visual only).
        val thumb = card.findViewById<TextView>(R.id.slot_thumb)
        thumb.text = if (item.postType == PostType.VIDEO) "▶" else "▦"
        thumb.setBackgroundResource(
            if (item.postType == PostType.VIDEO) R.drawable.bg_thumb_video
            else R.drawable.bg_thumb_photo
        )
        card.findViewById<TextView>(R.id.slot_title).text =
            if (item.postType == PostType.VIDEO) "Video post"
            else "Picture post (${item.photoUrls.size} photos)"
        card.findViewById<TextView>(R.id.slot_time).text =
            timeFmt.format(Date(item.scheduledAtMillis))
        card.findViewById<TextView>(R.id.slot_caption).text =
            item.caption.ifBlank { "(no caption)" }
        val tags = card.findViewById<TextView>(R.id.slot_hashtags)
        tags.text = item.hashtags
        tags.visibility = if (item.hashtags.isBlank()) View.GONE else View.VISIBLE
        val status = card.findViewById<TextView>(R.id.slot_status)
        // v1.1.0: status is a colored pill (background per state).
        val (label, bg, color) = when (item.selection) {
            Selection.PREPARED -> Triple("Prepared", R.drawable.bg_chip_prepared, 0xFF0B2545.toInt())
            Selection.SELECTED -> Triple("Selected", R.drawable.bg_chip_selected, 0xFF1B6CA8.toInt())
            Selection.SKIPPED -> Triple("Skipped", R.drawable.bg_chip_skipped, 0xFF5B6B80.toInt())
        }
        status.text = label
        status.setBackgroundResource(bg)
        status.setTextColor(color)
        val result = card.findViewById<TextView>(R.id.slot_result)
        val errorLine = card.findViewById<TextView>(R.id.slot_error)
        val pad = dp(12)
        val padV = dp(6)
        when (item.publishState) {
            PublishState.POSTED -> {
                result.text = "Posted ✓"
                result.setBackgroundResource(R.drawable.bg_chip_posted)
                result.setTextColor(0xFF17603C.toInt())
                result.setPadding(pad, padV, pad, padV)
                errorLine.visibility = View.GONE
            }
            PublishState.FAILED -> {
                // Pill stays short; the full TikTok message goes on its
                // own line below so the row never overflows.
                result.text = "Failed"
                result.setBackgroundResource(R.drawable.bg_chip_failed)
                result.setTextColor(0xFFB3261E.toInt())
                result.setPadding(pad, padV, pad, padV)
                errorLine.text =
                    "${item.errorCode ?: "?"}${item.errorMessage?.let { " — ${it.take(200)}" } ?: ""}"
                errorLine.visibility = View.VISIBLE
            }
            else -> {
                result.text = ""
                result.background = null
                result.setPadding(0, 0, 0, 0)
                errorLine.visibility = View.GONE
            }
        }
        val retry = card.findViewById<View>(R.id.slot_retry)
        retry.visibility = if (item.publishState == PublishState.FAILED) View.VISIBLE else View.GONE
        retry.setOnClickListener { manager.retry(item) }
        card.setOnClickListener { manager.cycleSelection(item) }
        card.findViewById<View>(R.id.slot_delete).setOnClickListener { manager.delete(item) }
    }
}
