package com.zramla717star.postpilot.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.PublishState
import com.zramla717star.postpilot.data.QueueItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Finished posts with publish ID, TikTok status and privacy note. */
class HistoryScreen(private val activity: Activity, private val manager: QueueManager) {
    private lateinit var root: View
    private lateinit var listContainer: LinearLayout
    private lateinit var emptyNote: TextView
    private val listener = { render() }

    fun create(): View {
        root = LayoutInflater.from(activity).inflate(R.layout.screen_history, null)
        listContainer = root.findViewById(R.id.history_list)
        emptyNote = root.findViewById(R.id.empty_note)
        manager.addListener(listener)
        render()
        return root
    }

    fun destroy() {
        manager.removeListener(listener)
    }

    fun render() {
        if (!::root.isInitialized) return
        val history = manager.historyItems()
        emptyNote.visibility = if (history.isEmpty()) View.VISIBLE else View.GONE
        listContainer.removeAllViews()
        history.forEach { item ->
            val card = LayoutInflater.from(activity).inflate(R.layout.item_history, listContainer, false)
            bindHistory(card, item)
            listContainer.addView(card)
        }
    }

    private fun bindHistory(card: View, item: QueueItem) {
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())
        val status = card.findViewById<TextView>(R.id.hist_status)
        val posted = item.publishState == PublishState.POSTED
        status.text = if (posted) "Posted" else "Failed"
        // v1.1.0: status is a colored pill (padding is in the layout).
        status.setBackgroundResource(
            if (posted) R.drawable.bg_chip_posted else R.drawable.bg_chip_failed
        )
        status.setTextColor(if (posted) 0xFF17603C.toInt() else 0xFFB3261E.toInt())
        card.findViewById<TextView>(R.id.hist_time).text = fmt.format(Date(item.scheduledAtMillis))
        card.findViewById<TextView>(R.id.hist_caption).text =
            item.caption.ifBlank { "(no caption)" }
        val detail = StringBuilder()
        item.publishStatus?.let { detail.append("TikTok status: $it") }
        item.errorCode?.let {
            if (detail.isNotEmpty()) detail.append("\n")
            detail.append("Error: $it")
            item.errorMessage?.let { msg -> detail.append(" — ${msg.take(200)}") }
        }
        card.findViewById<TextView>(R.id.hist_detail).text = detail.toString()
        card.findViewById<TextView>(R.id.hist_privacy).text = when (item.privacyLevel) {
            "SELF_ONLY" -> "Privacy: Private (SELF_ONLY) — the content audit has not passed yet, so TikTok kept this post private. This is expected for a first post, not a bug."
            "PUBLIC_TO_EVERYONE" -> "Privacy: Public"
            null -> ""
            else -> "Privacy: ${item.privacyLevel}"
        }
        val idView = card.findViewById<TextView>(R.id.hist_id)
        idView.text = if (item.publishId != null) "ID: ${item.publishId}" else ""
        card.findViewById<View>(R.id.hist_copy).apply {
            visibility = if (item.publishId != null) View.VISIBLE else View.GONE
            setOnClickListener {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("publish_id", item.publishId ?: ""))
                Toast.makeText(activity, "Publish ID copied", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
