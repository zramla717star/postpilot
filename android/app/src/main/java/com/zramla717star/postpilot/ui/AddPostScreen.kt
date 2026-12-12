package com.zramla717star.postpilot.ui

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.CaptionIdeas
import com.zramla717star.postpilot.data.Compose
import com.zramla717star.postpilot.data.PostType
import com.zramla717star.postpilot.data.QueueItem
import com.zramla717star.postpilot.data.ScheduleTime
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.data.Selection
import com.zramla717star.postpilot.data.TikTokApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Add a post: video file or photo URLs, caption + hashtags, date/time.
 *  Includes the caption-idea helper (virality, light) and hashtag chips.
 *
 *  v1.0.9 — audit-ready compose screen (TikTok Content Sharing
 *  Guidelines, Required UX Implementation): the creator's nickname
 *  is shown ("Posting as: …"), Privacy Status is a dropdown the
 *  user must choose with NO default, interaction toggles start OFF,
 *  the Music Usage Confirmation is shown, and the Content Disclosure
 *  setting is offered. A preview of the content is shown. Nothing
 *  here changes posting: a post only goes out when the user marks
 *  it Selected and its time arrives. No promotional watermark, logo
 *  or branding is added anywhere. */
class AddPostScreen(
    private val activity: Activity,
    private val manager: QueueManager,
    private val prefs: SecurePrefs,
    private val onDone: () -> Unit
) {
    private lateinit var root: View
    private var postType = PostType.VIDEO
    private var videoFileName: String? = null
    private var dayMillis = QueueManager.startOfTodayMillis()
    private var hour = 0
    private var minute = 0

    private lateinit var captionField: EditText
    private lateinit var hashtagsField: EditText
    private lateinit var photoUrlsField: EditText
    private lateinit var videoLabel: TextView
    private lateinit var errorText: TextView
    private lateinit var saveNote: TextView
    private lateinit var saveBtn: Button
    private lateinit var ideasList: LinearLayout
    private lateinit var pickVideoBtn: Button
    private lateinit var photoUrlsLabel: View

    // Audit UX (v1.0.9).
    private lateinit var postingAs: TextView
    private lateinit var previewImage: ImageView
    private lateinit var previewText: TextView
    private lateinit var privacySpinner: Spinner
    private lateinit var privacyWarning: TextView
    private lateinit var allowCommentBox: CheckBox
    private lateinit var allowDuetBox: CheckBox
    private lateinit var allowStitchBox: CheckBox
    private lateinit var commentNote: TextView
    private lateinit var duetNote: TextView
    private lateinit var stitchNote: TextView
    private lateinit var disclosureSwitch: Switch
    private lateinit var yourBrandBox: CheckBox
    private lateinit var brandedBox: CheckBox
    private lateinit var disclosureNote: TextView
    private lateinit var brandedNote: TextView

    private var privacyOptions: List<String> = emptyList()
    private var privacySelected: String? = null
    private var lastPreviewUrl: String? = null

    /** Called by MainActivity when the video picker returns. */
    var onVideoPicked: ((Uri) -> Unit)? = null

    /** Called by MainActivity when the picker returns without a
     *  usable video, so the failure is shown instead of silently
     *  leaving "No video chosen yet" on screen (v1.2.6). */
    var onVideoPickFailed: ((String) -> Unit)? = null

    /** Guards against an older background copy finishing after a
     *  newer pick and overwriting its state. */
    @Volatile
    private var pickGeneration = 0

    fun create(): View {
        root = LayoutInflater.from(activity).inflate(R.layout.screen_add, null)
        val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, 10) }
        hour = cal.get(Calendar.HOUR_OF_DAY)
        minute = cal.get(Calendar.MINUTE)

        captionField = root.findViewById(R.id.caption)
        hashtagsField = root.findViewById(R.id.hashtags)
        photoUrlsField = root.findViewById(R.id.photo_urls)
        videoLabel = root.findViewById(R.id.video_label)
        errorText = root.findViewById(R.id.error_text)
        saveNote = root.findViewById(R.id.save_note)
        saveBtn = root.findViewById(R.id.save_btn)
        ideasList = root.findViewById(R.id.ideas_list)
        pickVideoBtn = root.findViewById(R.id.pick_video)
        photoUrlsLabel = root.findViewById(R.id.photo_urls)

        postingAs = root.findViewById(R.id.posting_as)
        previewImage = root.findViewById(R.id.preview_image)
        previewText = root.findViewById(R.id.preview_text)
        privacySpinner = root.findViewById(R.id.privacy_spinner)
        privacyWarning = root.findViewById(R.id.privacy_warning)
        allowCommentBox = root.findViewById(R.id.allow_comment)
        allowDuetBox = root.findViewById(R.id.allow_duet)
        allowStitchBox = root.findViewById(R.id.allow_stitch)
        commentNote = root.findViewById(R.id.comment_note)
        duetNote = root.findViewById(R.id.duet_note)
        stitchNote = root.findViewById(R.id.stitch_note)
        disclosureSwitch = root.findViewById(R.id.disclosure_switch)
        yourBrandBox = root.findViewById(R.id.disclosure_your_brand)
        brandedBox = root.findViewById(R.id.disclosure_branded)
        disclosureNote = root.findViewById(R.id.disclosure_note)
        brandedNote = root.findViewById(R.id.branded_note)

        val typeGroup = root.findViewById<RadioGroup>(R.id.type_group)
        typeGroup.setOnCheckedChangeListener { _, checkedId ->
            postType = if (checkedId == R.id.type_pictures) PostType.PICTURES else PostType.VIDEO
            refreshTypeVisibility()
            refreshQuota()
            refreshSaveState()
        }
        pickVideoBtn.setOnClickListener {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "video/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivityForResult(
                Intent.createChooser(intent, "Choose video"),
                MainActivity.REQUEST_PICK_VIDEO
            )
        }
        onVideoPicked = { uri -> copyVideo(uri) }
        onVideoPickFailed = { message -> showPickError(message) }

        root.findViewById<Button>(R.id.caption_ideas_btn).setOnClickListener {
            if (ideasList.childCount > 0) {
                ideasList.removeAllViews()
            } else {
                showIdeas()
            }
        }
        buildHashtagChips()
        root.findViewById<Button>(R.id.pick_date).setOnClickListener { showDatePicker() }
        root.findViewById<Button>(R.id.pick_time).setOnClickListener { showTimePicker() }
        saveBtn.setOnClickListener { save() }

        // Privacy dropdown: placeholder only until creator_info loads.
        rebuildPrivacyAdapter()
        privacySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>, view: View?, position: Int, id: Long
            ) {
                privacySelected = if (position == 0) null else privacyOptions[position - 1]
                refreshSaveState()
            }

            override fun onNothingSelected(parent: AdapterView<*>) {
                privacySelected = null
                refreshSaveState()
            }
        }
        val toggleListener = { _: View -> refreshSaveState() }
        allowCommentBox.setOnClickListener(toggleListener)
        allowDuetBox.setOnClickListener(toggleListener)
        allowStitchBox.setOnClickListener(toggleListener)
        disclosureSwitch.setOnClickListener {
            val on = disclosureSwitch.isChecked
            yourBrandBox.visibility = if (on) View.VISIBLE else View.GONE
            brandedBox.visibility = if (on) View.VISIBLE else View.GONE
            if (!on) {
                yourBrandBox.isChecked = false
                brandedBox.isChecked = false
            }
            refreshSaveState()
        }
        yourBrandBox.setOnClickListener(toggleListener)
        brandedBox.setOnClickListener(toggleListener)

        photoUrlsField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (postType == PostType.PICTURES) loadPhotoPreview(firstPhotoUrl())
            }
        })

        refreshTypeVisibility()
        refreshQuota()
        refreshDateTimeButtons()
        refreshSaveState()
        fetchCreatorInfo()
        return root
    }

    /** Loads creator_info in the background: the nickname for
     *  "Posting as: …", the privacy options for the dropdown, and
     *  which interactions TikTok disabled for this account. Any
     *  failure (offline, expired token, not logged in) falls back
     *  gracefully — composing still works, and the post attempt
     *  itself queries creator_info again. */
    private fun fetchCreatorInfo() {
        Thread {
            try {
                val token = TikTokApi.ensureAccessToken(prefs)
                val info = Compose.parseCreatorInfo(TikTokApi.creatorInfoQuery(token))
                activity.runOnUiThread { applyCreatorInfo(info) }
            } catch (e: Exception) {
                activity.runOnUiThread { applyCreatorInfoFallback() }
            }
        }.start()
    }

    private fun applyCreatorInfo(info: com.zramla717star.postpilot.data.CreatorInfo) {
        postingAs.text = if (info.nickname.isNullOrBlank()) {
            Compose.POSTING_AS_UNKNOWN
        } else {
            "Posting as: ${info.nickname}"
        }
        privacyOptions = info.privacyOptions.ifEmpty { Compose.STANDARD_PRIVACY_OPTIONS }
        rebuildPrivacyAdapter()
        applyInteractionDisabled(info.commentDisabled, info.duetDisabled, info.stitchDisabled)
        refreshSaveState()
    }

    private fun applyCreatorInfoFallback() {
        postingAs.text = Compose.POSTING_AS_UNKNOWN
        privacyOptions = Compose.STANDARD_PRIVACY_OPTIONS
        rebuildPrivacyAdapter()
        refreshSaveState()
    }

    /** Interactions TikTok disabled for this account: force the
     *  toggle OFF, disable its checkbox, and explain why. */
    private fun applyInteractionDisabled(
        commentDisabled: Boolean, duetDisabled: Boolean, stitchDisabled: Boolean
    ) {
        if (commentDisabled) {
            allowCommentBox.isChecked = false
            allowCommentBox.isEnabled = false
            commentNote.text = "Turned off for this account by TikTok"
        }
        if (duetDisabled) {
            allowDuetBox.isChecked = false
            allowDuetBox.isEnabled = false
            duetNote.text = "Turned off for this account by TikTok"
        }
        if (stitchDisabled) {
            allowStitchBox.isChecked = false
            allowStitchBox.isEnabled = false
            stitchNote.text = "Turned off for this account by TikTok"
        }
    }

    private fun rebuildPrivacyAdapter() {
        val items = mutableListOf("Select privacy…")
        items += privacyOptions.map { Compose.privacyDisplayName(it) }
        val adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_item, items
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        privacySpinner.adapter = adapter
        privacySpinner.setSelection(0)
        privacySelected = null
    }

    private fun currentSettings(): com.zramla717star.postpilot.data.ComposeSettings {
        val videoMode = postType == PostType.VIDEO
        return com.zramla717star.postpilot.data.ComposeSettings(
            privacySelected = privacySelected,
            allowComment = allowCommentBox.isChecked,
            allowDuet = allowDuetBox.isChecked && videoMode,
            allowStitch = allowStitchBox.isChecked && videoMode,
            disclosureOn = disclosureSwitch.isChecked,
            yourBrand = yourBrandBox.isChecked,
            brandedContent = brandedBox.isChecked
        )
    }

    /** Enables Save only when the post can actually be saved, and
     *  shows why it cannot yet. The unaudited privacy warning is
     *  shown separately — it does not block saving (the post is
     *  saved as Only me instead). */
    private fun refreshSaveState() {
        val settings = currentSettings()
        val reason = Compose.saveBlockedReason(settings, prefs.auditPassed)
        saveBtn.isEnabled = reason == null
        saveNote.text = reason ?: ""
        privacyWarning.text =
            Compose.unauditedPrivacyWarning(privacySelected, prefs.auditPassed) ?: ""
        disclosureNote.text = if (settings.disclosureOn &&
            !settings.yourBrand && !settings.brandedContent
        ) {
            Compose.DISCLOSURE_REQUIRED_NOTE
        } else {
            ""
        }
        brandedNote.text = if (settings.brandedContent) {
            Compose.BRANDED_LABEL_NOTE_1 + "\n" + Compose.BRANDED_LABEL_NOTE_2
        } else {
            ""
        }
    }

    private fun refreshTypeVisibility() {
        val videoMode = postType == PostType.VIDEO
        pickVideoBtn.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoLabel.visibility = if (videoMode) View.VISIBLE else View.GONE
        photoUrlsField.visibility = if (videoMode) View.GONE else View.VISIBLE
        // Photo posts offer Allow Comment only (no Duet / Stitch).
        allowDuetBox.visibility = if (videoMode) View.VISIBLE else View.GONE
        duetNote.visibility = if (videoMode) View.VISIBLE else View.GONE
        allowStitchBox.visibility = if (videoMode) View.VISIBLE else View.GONE
        stitchNote.visibility = if (videoMode) View.VISIBLE else View.GONE
        if (videoMode) {
            previewImage.visibility = View.GONE
            if (videoFileName != null) showVideoPreview() else previewText.text = ""
        } else {
            loadPhotoPreview(firstPhotoUrl())
        }
    }

    private fun refreshQuota() {
        root.findViewById<TextView>(R.id.quota_text).text =
            "Today: ${manager.countToday(postType)}/5 " +
                "${if (postType == PostType.VIDEO) "videos" else "picture posts"} used."
    }

    private fun refreshDateTimeButtons() {
        val dateFmt = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())
        root.findViewById<Button>(R.id.pick_date).text = dateFmt.format(Date(dayMillis))
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
        }
        root.findViewById<Button>(R.id.pick_time).text =
            SimpleDateFormat("h:mm a", Locale.getDefault()).format(cal.time)
    }

    private fun firstPhotoUrl(): String? =
        photoUrlsField.text.toString().lines().map { it.trim() }
            .firstOrNull { it.isNotEmpty() }

    /** Loads the first photo URL into the preview (background
     *  thread — no third-party image library in this app). A stale
     *  load never overwrites a newer one. */
    private fun loadPhotoPreview(url: String?) {
        if (postType != PostType.PICTURES) return
        if (url.isNullOrBlank() || !url.startsWith("http")) {
            previewImage.visibility = View.GONE
            previewText.text = ""
            lastPreviewUrl = null
            return
        }
        if (url == lastPreviewUrl) return
        lastPreviewUrl = url
        Thread {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                val bitmap = BitmapFactory.decodeStream(conn.inputStream)
                conn.disconnect()
                activity.runOnUiThread {
                    if (url != lastPreviewUrl) return@runOnUiThread
                    if (bitmap != null) {
                        previewImage.setImageBitmap(bitmap)
                        previewImage.visibility = View.VISIBLE
                        previewText.text = ""
                    } else {
                        previewImage.visibility = View.GONE
                        previewText.text = "Could not load preview"
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (url != lastPreviewUrl) return@runOnUiThread
                    previewImage.visibility = View.GONE
                    previewText.text = "Could not load preview"
                }
            }
        }.start()
    }

    private fun showVideoPreview() {
        val name = videoFileName ?: return
        val file = File(activity.filesDir, "videos/$name")
        if (!file.exists()) {
            previewText.text = ""
            return
        }
        val sizeMb = file.length() / (1024.0 * 1024.0)
        val duration = runCatching {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull()?.let { ms -> "%d:%02d".format(ms / 60_000, (ms / 1000) % 60) }
            }
        }.getOrNull()
        previewText.text = "Video: $name • ${"%.1f".format(sizeMb)} MB" +
            (if (duration != null) " • $duration" else "")
    }

    /** Shows a pick/copy failure where the user is actually looking:
     *  the label directly under the "Choose a video" button, plus
     *  the form error text and a toast. Before v1.2.6 the message
     *  only went to error_text at the very bottom of this long
     *  scrolling form, so failures looked like nothing happened. */
    private fun showPickError(message: String) {
        videoFileName = null
        videoLabel.text = message
        errorText.text = message
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    /** Copies the picked video into app storage on a background
     *  thread (v1.2.6). The old version copied synchronously on the
     *  UI thread in onActivityResult — a large video froze the app
     *  and could get the process killed on low-memory phones,
     *  losing the pick — and a null input stream was treated as
     *  success. Now the label shows progress, the copied file is
     *  verified non-empty, partial files are removed on failure,
     *  and every failure is shown to the user. */
    private fun copyVideo(uri: Uri) {
        val generation = ++pickGeneration
        videoLabel.text = "Copying video… please wait"
        errorText.text = ""
        pickVideoBtn.isEnabled = false
        Thread {
            var dest: File? = null
            try {
                val dir = File(activity.filesDir, "videos").apply { mkdirs() }
                val name = "video_${UUID.randomUUID()}.mp4"
                dest = File(dir, name)
                val input = activity.contentResolver.openInputStream(uri)
                    ?: throw IOException("Picker returned an unreadable video")
                input.use { stream ->
                    FileOutputStream(dest).use { out -> stream.copyTo(out) }
                }
                if (!dest.exists() || dest.length() == 0L) {
                    throw IOException("Copied video was empty")
                }
                val sizeMb = dest.length() / (1024.0 * 1024.0)
                activity.runOnUiThread {
                    if (generation != pickGeneration) return@runOnUiThread
                    pickVideoBtn.isEnabled = true
                    videoFileName = name
                    videoLabel.text =
                        "Video saved on this phone (${"%.1f".format(sizeMb)} MB)"
                    errorText.text = ""
                    showVideoPreview()
                }
            } catch (e: Exception) {
                dest?.delete()
                activity.runOnUiThread {
                    if (generation != pickGeneration) return@runOnUiThread
                    pickVideoBtn.isEnabled = true
                    showPickError(
                        "Could not copy that video. Try another file, " +
                            "or choose it from Gallery/Files."
                    )
                }
            }
        }.start()
    }

    private fun showIdeas() {
        ideasList.removeAllViews()
        val topic = captionField.text.toString().ifBlank { "this story" }
        CaptionIdeas.ideasFor(topic).forEach { idea ->
            val card = LayoutInflater.from(activity).inflate(R.layout.item_idea, ideasList, false)
            card.findViewById<TextView>(R.id.idea_caption).text = idea.caption
            card.findViewById<TextView>(R.id.idea_tags).text = idea.hashtags.joinToString(" ")
            card.findViewById<TextView>(R.id.idea_note).text = idea.note
            card.findViewById<Button>(R.id.idea_use).setOnClickListener {
                captionField.setText(idea.caption)
                hashtagsField.setText(idea.hashtags.joinToString(" "))
                ideasList.removeAllViews()
            }
            ideasList.addView(card)
        }
    }

    private fun buildHashtagChips() {
        val container = root.findViewById<LinearLayout>(R.id.hashtag_chips)
        container.removeAllViews()
        CaptionIdeas.SUGGESTED_HASHTAGS.take(4).forEach { tag ->
            val chip = Button(activity).apply {
                text = tag
                // v1.1.0: hashtag chips are light pills, not navy CTAs.
                isAllCaps = false
                minHeight = 48
                minimumHeight = 48
                textSize = 14f
                setBackgroundResource(R.drawable.bg_chip)
                setTextColor(0xFF10233D.toInt())
                val d = activity.resources.displayMetrics.density
                setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
                setOnClickListener {
                    val current = hashtagsField.text.toString()
                    hashtagsField.setText(
                        if (current.contains(tag)) current.replace(tag, "").trim()
                        else (current + " " + tag).trim()
                    )
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 8 }
            container.addView(chip, params)
        }
    }


    // Shared pickers (v1.3.5): explicit dialog theme, OK/Cancel
    // always visible and enabled, AM/PM shown, past days greyed
    // out. See ui/Pickers.kt for the device bug this fixes.
    private fun showDatePicker() {
        Pickers.showDatePicker(activity, dayMillis) { picked ->
            dayMillis = picked
            refreshDateTimeButtons()
        }
    }

    private fun showTimePicker() {
        Pickers.showTimePicker(activity, hour, minute) { h, m ->
            hour = h; minute = m
            refreshDateTimeButtons()
        }
    }

    private fun save() {
        // Audit UX first: the compose choices must be complete
        // before anything else is checked.
        val settings = currentSettings()
        val blocked = Compose.saveBlockedReason(settings, prefs.auditPassed)
        if (blocked != null) {
            errorText.text = blocked
            refreshSaveState()
            return
        }
        // The privacy level that will actually be sent (unaudited:
        // always SELF_ONLY, whatever the user picked).
        val effectivePrivacy =
            Compose.effectivePrivacyLevel(settings.privacySelected, prefs.auditPassed)
                ?: return
        val scheduled = ScheduleTime.combine(dayMillis, hour, minute)
        val caption = captionField.text.toString().trim()
        val hashtags = hashtagsField.text.toString().trim()
        when {
            !ScheduleTime.isFuture(scheduled, System.currentTimeMillis()) -> {
                errorText.text = "That time is in the past. Pick a future date and time."
            }
            postType == PostType.VIDEO && videoFileName == null -> {
                errorText.text = "Choose a video first."
            }
            postType == PostType.PICTURES -> {
                val urls = photoUrlsField.text.toString()
                    .lines().map { it.trim() }.filter { it.isNotEmpty() }
                val urlError = manager.validatePhotoUrls(urls)
                if (urlError != null) {
                    errorText.text = urlError
                } else {
                    saveItem(caption, hashtags, null, urls, scheduled, settings, effectivePrivacy)
                }
            }
            else -> saveItem(
                caption, hashtags, videoFileName, emptyList(), scheduled,
                settings, effectivePrivacy
            )
        }
    }

    private fun saveItem(
        caption: String, hashtags: String, video: String?,
        urls: List<String>, scheduled: Long,
        settings: com.zramla717star.postpilot.data.ComposeSettings,
        effectivePrivacy: String
    ) {
        val item = QueueItem(
            id = UUID.randomUUID().toString(),
            postType = postType,
            caption = caption,
            hashtags = hashtags,
            videoFileName = video,
            photoUrls = urls,
            scheduledAtMillis = scheduled,
            selection = Selection.PREPARED,
            privacyLevel = effectivePrivacy,
            allowComment = settings.allowComment,
            allowDuet = settings.allowDuet,
            allowStitch = settings.allowStitch,
            disclosureOn = settings.disclosureOn,
            disclosureYourBrand = settings.yourBrand,
            disclosureBranded = settings.brandedContent
        )
        manager.add(item) { err ->
            if (err == null) {
                Toast.makeText(activity, "Saved to queue", Toast.LENGTH_SHORT).show()
                onDone()
            } else {
                errorText.text = err
            }
        }
    }
}
