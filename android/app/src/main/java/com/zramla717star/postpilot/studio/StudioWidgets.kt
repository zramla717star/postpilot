package com.zramla717star.postpilot.studio

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.PostType
import com.zramla717star.postpilot.data.QueueItem
import com.zramla717star.postpilot.data.ScheduleTime
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.data.Selection
import com.zramla717star.postpilot.ui.Pickers
import com.zramla717star.postpilot.ui.QueueManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Shared programmatic UI helpers for the AI Video Studio screens.
 * No new XML layouts and no new view ids: everything is built from
 * the existing PostPilot styles, drawables and colors so the Studio
 * matches the rest of the app (navy/blue on ground, white cards).
 */
object StudioWidgets {

    fun dp(activity: Activity, v: Int): Int =
        (v * activity.resources.displayMetrics.density).toInt()

    /** Hide the soft keyboard and drop focus (v1.3.4). The caption /
     *  hashtags fields keep the keyboard up, and on some phones it
     *  stays drawn over the date/time picker dialog, hiding its
     *  OK/Cancel buttons — the user then cannot confirm a date or
     *  time. Always call this before showing a picker. */
    fun hideKeyboard(activity: Activity) {
        val focus = activity.currentFocus
        val token = focus?.windowToken
            ?: activity.window?.decorView?.windowToken
        if (token != null) {
            val imm = activity.getSystemService(Activity.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            imm?.hideSoftInputFromWindow(token, 0)
        }
        focus?.clearFocus()
    }

    /** Match-parent width, wrap height, optional top margin (dp). */
    fun lp(activity: Activity, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { if (topDp != 0) topMargin = dp(activity, topDp) }

    fun wrapLp(activity: Activity, leftDp: Int = 0, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            if (leftDp != 0) leftMargin = dp(activity, leftDp)
            if (topDp != 0) topMargin = dp(activity, topDp)
        }

    fun weightLp(activity: Activity, leftDp: Int = 0, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (leftDp != 0) leftMargin = dp(activity, leftDp)
            if (topDp != 0) topMargin = dp(activity, topDp)
        }

    fun vstack(activity: Activity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun hstack(activity: Activity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // ---- Text ----

    private fun styledText(activity: Activity, styleRes: Int, text: String): TextView =
        TextView(activity, null, 0, styleRes).apply { this.text = text }

    fun eyebrow(activity: Activity, text: String): TextView =
        styledText(activity, R.style.Eyebrow, text)

    fun screenTitle(activity: Activity, text: String): TextView =
        styledText(activity, R.style.ScreenTitle, text)

    fun sectionTitle(activity: Activity, text: String): TextView =
        styledText(activity, R.style.SectionTitle, text)

    fun fieldLabel(activity: Activity, text: String): TextView =
        styledText(activity, R.style.FieldLabel, text)

    fun body(activity: Activity, text: String): TextView =
        styledText(activity, R.style.BodyText, text)

    fun secondary(activity: Activity, text: String): TextView =
        styledText(activity, R.style.SecondaryText, text)

    fun caption(activity: Activity, text: String): TextView =
        styledText(activity, R.style.CaptionText, text)

    // ---- Buttons ----

    private fun styledButton(
        activity: Activity, styleRes: Int, text: String, onClick: () -> Unit
    ): Button = Button(activity, null, 0, styleRes).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    fun primaryButton(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton, text, onClick)

    fun secondaryButton(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton_Secondary, text, onClick)

    fun ghostButton(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton_Ghost, text, onClick)

    fun smallSecondary(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton_SmallSecondary, text, onClick)

    fun smallGhost(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton_SmallGhost, text, onClick)

    fun smallDanger(activity: Activity, text: String, onClick: () -> Unit): Button =
        styledButton(activity, R.style.PostPilotButton_SmallDanger, text, onClick)

    // ---- Inputs ----

    fun input(
        activity: Activity,
        hint: String,
        initial: String = "",
        multiline: Boolean = false,
        minLines: Int = 1
    ): EditText = EditText(activity, null, 0, R.style.PostPilotInput).apply {
        this.hint = hint
        setText(initial)
        if (multiline) {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP or Gravity.START
            this.minLines = minLines
        } else {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
        }
    }

    // ---- Cards / notes / chips ----

    /** White rounded card (bg_card) with 16dp padding, vertical. */
    fun card(activity: Activity): LinearLayout = vstack(activity).apply {
        setBackgroundResource(R.drawable.bg_card)
        val p = dp(activity, 16)
        setPadding(p, p, p, p)
    }

    /** Soft blue note card (bg_note) with one message. */
    fun noteCard(activity: Activity, text: String): LinearLayout = vstack(activity).apply {
        setBackgroundResource(R.drawable.bg_note)
        val p = dp(activity, 14)
        setPadding(p, p, p, p)
        addView(secondary(activity, text), lp(activity))
    }

    fun chip(activity: Activity, text: String, bgRes: Int, colorRes: Int): TextView =
        TextView(activity).apply {
            this.text = text
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(activity.getColor(colorRes))
            setBackgroundResource(bgRes)
            setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4))
        }

    fun statusChip(activity: Activity, status: ProjectStatus): TextView = when (status) {
        ProjectStatus.DRAFT ->
            chip(activity, "Draft", R.drawable.bg_chip_prepared, R.color.blue)
        ProjectStatus.PROCESSING ->
            chip(activity, "Processing", R.drawable.bg_chip_selected, R.color.navy)
        ProjectStatus.COMPLETED ->
            chip(activity, "Completed", R.drawable.bg_chip_posted, R.color.success_dark)
        ProjectStatus.FAILED ->
            chip(activity, "Failed", R.drawable.bg_chip_failed, R.color.danger)
    }

    /**
     * Single-choice selector rendered as tappable pill chips, wrapped
     * into rows of [perRow]. Selected = navy pill, white text.
     * [options] are value to label pairs.
     */
    fun optionSelector(
        activity: Activity,
        options: List<Pair<String, String>>,
        selected: String,
        perRow: Int = 3,
        onPick: (String) -> Unit
    ): View {
        val container = vstack(activity)
        var current = selected
        fun render() {
            container.removeAllViews()
            options.chunked(perRow).forEachIndexed { rowIdx, rowOptions ->
                val row = hstack(activity)
                rowOptions.forEachIndexed { i, (value, label) ->
                    val isSel = value == current
                    val pill = TextView(activity).apply {
                        text = label
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        minHeight = dp(activity, 44)
                        setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 8), dp(activity, 10))
                        if (isSel) {
                            setBackgroundResource(R.drawable.bg_button)
                            setTextColor(activity.getColor(R.color.white))
                        } else {
                            setBackgroundResource(R.drawable.bg_chip_skipped)
                            setTextColor(activity.getColor(R.color.ink))
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            if (current != value) {
                                current = value
                                render()
                                onPick(value)
                            }
                        }
                    }
                    row.addView(pill, weightLp(activity, leftDp = if (i == 0) 0 else 8))
                }
                // Keep short last rows aligned with the rows above.
                repeat(perRow - rowOptions.size) {
                    row.addView(View(activity), weightLp(activity, leftDp = 8))
                }
                container.addView(row, lp(activity, topDp = if (rowIdx == 0) 0 else 8))
            }
        }
        render()
        return container
    }

    // ---- Formatting ----

    /** 32.4 -> "0:32", 75.0 -> "1:15". */
    fun formatDuration(totalSec: Double): String {
        val s = totalSec.toInt().coerceAtLeast(0)
        return "%d:%02d".format(Locale.US, s / 60, s % 60)
    }

    fun formatDate(millis: Long): String =
        SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(millis))

    val LANGUAGES: List<Pair<String, String>> = listOf(
        "en" to "English",
        "ur" to "Urdu",
        "hi" to "Hindi",
        "ar" to "Arabic",
        "es" to "Spanish"
    )

    fun languageLabel(tag: String): String =
        LANGUAGES.firstOrNull { it.first == tag }?.second ?: tag

    /** Rough spoken duration estimate: ~2.5 words/sec, min 2.5s. */
    fun estimateNarrationSec(text: String): Double {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        return maxOf(2.5, words / 2.5)
    }

    // ---- Dialogs / toast ----

    fun toast(activity: Activity, message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    fun confirmDialog(
        activity: Activity,
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit
    ) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(confirmLabel) { _, _ -> onConfirm() }
            .show()
    }

    fun errorDialog(activity: Activity, title: String, message: String) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    // ---- Images ----

    /**
     * Loads a downsampled thumbnail from [file] into [imageView] off
     * the main thread. Missing/unreadable files leave the view empty
     * (callers show their own placeholder). A tag guards against a
     * recycled view receiving a stale bitmap.
     */
    fun loadThumbnail(imageView: ImageView, file: File?, maxPx: Int = 480) {
        imageView.setImageDrawable(null)
        if (file == null || !file.exists() || file.length() == 0L) {
            imageView.tag = null
            return
        }
        val path = file.absolutePath
        imageView.tag = path
        Thread {
            val bitmap = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(
                    path,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }.getOrNull()
            if (bitmap != null) {
                imageView.post {
                    if (imageView.tag == path) imageView.setImageBitmap(bitmap)
                }
            }
        }.start()
    }

    /** First-frame thumbnail for a video file, same contract as above. */
    fun loadVideoThumbnail(imageView: ImageView, file: File?) {
        imageView.setImageDrawable(null)
        if (file == null || !file.exists() || file.length() == 0L) {
            imageView.tag = null
            return
        }
        val path = file.absolutePath
        imageView.tag = path
        Thread {
            val bitmap = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(path)
                    retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
            if (bitmap != null) {
                imageView.post {
                    if (imageView.tag == path) imageView.setImageBitmap(bitmap)
                }
            }
        }.start()
    }

    // ---- Video preview / export / share ----

    /**
     * Plays [file] in a dialog; tap toggles pause/play. TextureView
     * + MediaPlayer instead of VideoView: VideoView's SurfaceView
     * frames were never presented on the user's phone (voice over
     * the navy background, 11 Dec 2026); TextureView composites
     * like a normal view.
     */
    fun previewVideoDialog(activity: Activity, file: File, title: String) {
        if (!file.exists() || file.length() == 0L) {
            toast(activity, "The video file is missing on this phone.")
            return
        }
        var player: MediaPlayer? = null
        fun releasePlayer() {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
        val textureView = TextureView(activity).apply {
            isClickable = true
            setOnClickListener {
                val p = player ?: return@setOnClickListener
                runCatching { if (p.isPlaying) p.pause() else p.start() }
            }
        }
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture, w: Int, h: Int
            ) {
                releasePlayer()
                val p = MediaPlayer()
                player = p
                runCatching {
                    p.setSurface(Surface(surfaceTexture))
                    p.setDataSource(file.absolutePath)
                    p.isLooping = true
                    p.setOnPreparedListener { it.start() }
                    p.setOnErrorListener { _, _, _ ->
                        toast(activity, "This video could not be played.")
                        true
                    }
                    p.prepareAsync()
                }.onFailure {
                    toast(activity, "This video could not be played.")
                    releasePlayer()
                }
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture, w: Int, h: Int
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                releasePlayer()
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
        val container = FrameLayout(activity).apply {
            setBackgroundColor(activity.getColor(R.color.navy_dark))
            addView(
                textureView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 420)
                )
            )
        }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("Close", null)
            .setOnDismissListener { releasePlayer() }
            .show()
    }

    /**
     * Copies [file] into the phone gallery under Movies/PostPilot via
     * MediaStore. Blocking copy runs on a background thread;
     * [onResult] runs on the main thread with (uri, null) on success
     * or (null, errorMessage) on failure.
     */
    fun exportToGallery(
        activity: Activity,
        file: File,
        displayName: String,
        onResult: (Uri?, String?) -> Unit
    ) {
        Thread {
            var uri: Uri? = null
            var error: String? = null
            try {
                if (!file.exists() || file.length() == 0L) {
                    throw IllegalStateException("The video file is missing on this phone.")
                }
                val resolver = activity.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PostPilot")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
                uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("The gallery refused the video.")
                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not write to the gallery.")
                out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
            } catch (e: Exception) {
                error = e.message ?: "Export failed."
                uri?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                uri = null
            }
            val resultUri = uri
            val resultError = error
            activity.runOnUiThread {
                if (!activity.isFinishing) onResult(resultUri, resultError)
            }
        }.start()
    }

    /** Shares an exported gallery [uri] through the system chooser. */
    fun shareVideo(activity: Activity, uri: Uri, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            activity.startActivity(Intent.createChooser(intent, "Share video"))
        }.onFailure {
            toast(activity, "No app on this phone can share this video.")
        }
    }

    /** Export then share; toast explains where the copy went. */
    fun exportAndShare(activity: Activity, file: File, project: VideoProject) {
        val name = exportFileName(project)
        exportToGallery(activity, file, name) { uri, error ->
            if (uri != null) {
                toast(activity, "Saved to Movies/PostPilot in your gallery.")
                shareVideo(activity, uri, project.title.ifBlank { "PostPilot video" })
            } else {
                toast(activity, error ?: "Export failed.")
            }
        }
    }

    fun exportOnly(activity: Activity, file: File, project: VideoProject) {
        exportToGallery(activity, file, exportFileName(project)) { uri, error ->
            if (uri != null) {
                toast(activity, "Saved to Movies/PostPilot in your gallery.")
            } else {
                toast(activity, error ?: "Export failed.")
            }
        }
    }

    private fun exportFileName(project: VideoProject): String {
        val base = project.title.trim()
            .replace(Regex("[^A-Za-z0-9 _-]"), "")
            .replace(Regex("\\s+"), "_")
            .ifBlank { "postpilot_video" }
        return base + "_" + System.currentTimeMillis() + ".mp4"
    }

    // ---- Send to Publishing Queue ----

    /**
     * The one send-to-queue dialog, reused from the library and the
     * project Preview step. It only ever INSERTS into the publishing
     * queue (Prepared by default); nothing is auto-published. The
     * final MP4 is copied into filesDir/videos/ so the queue owns its
     * own file even if the project is later deleted.
     *
     * [onSent] runs on the main thread after a successful insert.
     */
    fun showSendToQueueDialog(
        activity: Activity,
        manager: QueueManager,
        prefs: SecurePrefs,
        project: VideoProject,
        store: StudioStore,
        onSent: () -> Unit
    ) {
        val finalName = project.finalVideoFileName
        val finalFile = finalName?.let { store.mediaFile(project.id, it) }
        if (finalFile == null || !finalFile.exists() || finalFile.length() == 0L) {
            errorDialog(
                activity, "No finished video",
                "Assemble the video first, then send it to the publishing queue."
            )
            return
        }

        val pad = dp(activity, 20)
        val content = vstack(activity).apply { setPadding(pad, dp(activity, 8), pad, 0) }

        content.addView(fieldLabel(activity, "Caption"), lp(activity))
        val captionInput = input(
            activity, "Caption for the post",
            initial = project.caption.ifBlank {
                listOf(project.hook, project.title)
                    .map { it.trim() }.filter { it.isNotEmpty() }
                    .joinToString("\n")
            },
            multiline = true, minLines = 2
        )
        content.addView(captionInput, lp(activity, topDp = 6))

        content.addView(fieldLabel(activity, "Hashtags"), lp(activity, topDp = 14))
        val hashtagsInput = input(
            activity, "#example #video", initial = project.hashtags
        )
        content.addView(hashtagsInput, lp(activity, topDp = 6))

        // Default schedule: tomorrow 18:00.
        val schedule = Calendar.getInstance().apply {
            timeInMillis = ScheduleTime.defaultScheduleMillis(
                System.currentTimeMillis()
            )
        }
        // Created here so the picker callbacks below can show a
        // past-time error immediately; added to the layout further
        // down, above the dialog buttons, as before.
        val errorText = secondary(activity, "").apply {
            setTextColor(activity.getColor(R.color.danger))
            visibility = View.GONE
        }
        content.addView(fieldLabel(activity, "Post date and time"), lp(activity, topDp = 14))
        val whenText = body(activity, formatDate(schedule.timeInMillis))
        content.addView(whenText, lp(activity, topDp = 6))
        fun refreshWhen() {
            whenText.text = formatDate(schedule.timeInMillis)
            val past = ScheduleTime.pastError(
                schedule.timeInMillis, System.currentTimeMillis()
            )
            if (past != null) {
                errorText.text = past
                errorText.visibility = View.VISIBLE
            } else {
                errorText.visibility = View.GONE
            }
        }
        val pickRow = hstack(activity)
        pickRow.addView(smallSecondary(activity, "Pick date") {
            Pickers.showDatePicker(activity, schedule.timeInMillis) { dayMillis ->
                val day = Calendar.getInstance().apply { timeInMillis = dayMillis }
                schedule.set(Calendar.YEAR, day.get(Calendar.YEAR))
                schedule.set(Calendar.MONTH, day.get(Calendar.MONTH))
                schedule.set(Calendar.DAY_OF_MONTH, day.get(Calendar.DAY_OF_MONTH))
                refreshWhen()
            }
        }, weightLp(activity))
        pickRow.addView(smallSecondary(activity, "Pick time") {
            Pickers.showTimePicker(
                activity,
                schedule.get(Calendar.HOUR_OF_DAY),
                schedule.get(Calendar.MINUTE)
            ) { hour, minute ->
                schedule.set(Calendar.HOUR_OF_DAY, hour)
                schedule.set(Calendar.MINUTE, minute)
                schedule.set(Calendar.SECOND, 0)
                schedule.set(Calendar.MILLISECOND, 0)
                refreshWhen()
            }
        }, weightLp(activity, leftDp = 8))
        content.addView(pickRow, lp(activity, topDp = 8))

        // Privacy must be an explicit choice (same rule as the
        // normal compose screen): no silent default to public.
        // While the audit flag is OFF only "Only me" is possible.
        content.addView(fieldLabel(activity, "Privacy"), lp(activity, topDp = 14))
        val privacyGroup = RadioGroup(activity).apply {
            orientation = RadioGroup.VERTICAL
        }
        fun privacyRadio(label: String): RadioButton = RadioButton(activity).apply {
            text = label
            textSize = 14f
            setTextColor(activity.getColor(R.color.ink))
            minHeight = dp(activity, 48)
        }
        val everyoneRadio = privacyRadio("Everyone (public)")
        val friendsRadio = privacyRadio("Friends")
        val onlyMeRadio = privacyRadio("Only me (private)")
        privacyGroup.addView(everyoneRadio)
        privacyGroup.addView(friendsRadio)
        privacyGroup.addView(onlyMeRadio)
        if (!prefs.auditPassed) {
            everyoneRadio.isEnabled = false
            friendsRadio.isEnabled = false
            onlyMeRadio.isChecked = true
        }
        content.addView(privacyGroup, lp(activity, topDp = 4))
        if (!prefs.auditPassed) {
            content.addView(
                caption(
                    activity,
                    "Public posting is locked until the TikTok audit " +
                        "switch is on in Settings, so this post will be private."
                ),
                lp(activity, topDp = 4)
            )
        }

        content.addView(fieldLabel(activity, "Queue selection"), lp(activity, topDp = 14))
        val radioGroup = RadioGroup(activity).apply {
            orientation = RadioGroup.VERTICAL
        }
        val preparedRadio = RadioButton(activity).apply {
            text = "Prepared (recommended) — saved in the queue, you select it later"
            textSize = 14f
            setTextColor(activity.getColor(R.color.ink))
            minHeight = dp(activity, 48)
        }
        val selectedRadio = RadioButton(activity).apply {
            text = "Selected — PostPilot will post it at the time above"
            textSize = 14f
            setTextColor(activity.getColor(R.color.ink))
            minHeight = dp(activity, 48)
        }
        radioGroup.addView(preparedRadio)
        radioGroup.addView(selectedRadio)
        preparedRadio.isChecked = true
        content.addView(radioGroup, lp(activity, topDp = 4))
        content.addView(
            caption(
                activity,
                "Only Selected posts are published. Prepared posts wait in the " +
                    "queue until you select them."
            ),
            lp(activity, topDp = 4)
        )

        content.addView(errorText, lp(activity, topDp = 10))

        // Cap the scroll area height (v1.3.4): uncapped, the long
        // form made the dialog taller than the screen on her phone
        // and pushed the Cancel / Add to queue buttons off-screen.
        // Capped, the form scrolls inside and the buttons below it
        // are always visible.
        val scroll = ScrollView(activity).apply {
            addView(content)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.60f).toInt()
            )
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Send to Publishing Queue")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add to queue", null)
            .create()
        // Do not pop the keyboard up over the dialog on open, and
        // resize (not cover) when it does appear, so the date/time
        // row and the dialog buttons stay reachable (v1.3.4).
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )

        dialog.setOnShowListener {
            val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            confirm.setOnClickListener {
                val whenMillis = schedule.timeInMillis
                val past = ScheduleTime.pastError(
                    whenMillis, System.currentTimeMillis()
                )
                if (past != null) {
                    // Dialog stays open so she can fix the time.
                    errorText.text = past
                    errorText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val privacyValue = when {
                    everyoneRadio.isChecked -> "PUBLIC_TO_EVERYONE"
                    friendsRadio.isChecked -> "MUTUAL_FOLLOW_FRIENDS"
                    onlyMeRadio.isChecked -> "SELF_ONLY"
                    else -> null
                }
                if (privacyValue == null) {
                    errorText.text = "Choose a privacy setting first."
                    errorText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val captionValue = captionInput.text.toString().trim()
                val hashtagsValue = hashtagsInput.text.toString().trim()
                val selection = if (selectedRadio.isChecked) {
                    Selection.SELECTED
                } else {
                    Selection.PREPARED
                }
                confirm.isEnabled = false
                errorText.visibility = View.GONE

                // Remember the draft caption on the project itself.
                project.caption = captionValue
                project.hashtags = hashtagsValue

                Thread {
                    var copiedName: String? = null
                    var copyError: String? = null
                    try {
                        val videosDir = File(activity.filesDir, "videos").apply { mkdirs() }
                        val name = "video_" + UUID.randomUUID().toString() + ".mp4"
                        val dest = File(videosDir, name)
                        finalFile.inputStream().use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (dest.length() == 0L) {
                            dest.delete()
                            throw IllegalStateException("The video copy came out empty.")
                        }
                        copiedName = name
                        runCatching { store.save(project) }
                    } catch (e: Exception) {
                        copyError = e.message ?: "Could not copy the video into the queue."
                    }
                    val name = copiedName
                    val failure = copyError
                    activity.runOnUiThread {
                        if (activity.isFinishing) {
                            // No queue item will reference the copy.
                            if (name != null) {
                                runCatching {
                                    File(File(activity.filesDir, "videos"), name).delete()
                                }
                            }
                            return@runOnUiThread
                        }
                        if (name == null) {
                            confirm.isEnabled = true
                            errorText.text = failure
                            errorText.visibility = View.VISIBLE
                            return@runOnUiThread
                        }
                        val item = QueueItem(
                            id = UUID.randomUUID().toString(),
                            postType = PostType.VIDEO,
                            caption = captionValue,
                            hashtags = hashtagsValue,
                            videoFileName = name,
                            scheduledAtMillis = whenMillis,
                            selection = selection,
                            privacyLevel = privacyValue
                        )
                        manager.add(item) { addError ->
                            if (activity.isFinishing) return@add
                            if (addError == null) {
                                dialog.dismiss()
                                toast(
                                    activity,
                                    if (selection == Selection.SELECTED) {
                                        "Added to the queue as Selected for " +
                                            formatDate(whenMillis) + "."
                                    } else {
                                        "Added to the queue as Prepared. " +
                                            "Select it when you are ready to post."
                                    }
                                )
                                onSent()
                            } else {
                                // Quota or store error: keep the dialog
                                // open so the user can pick another day,
                                // and remove the unreferenced copy so
                                // retries do not leak video files.
                                runCatching {
                                    File(File(activity.filesDir, "videos"), name).delete()
                                }
                                confirm.isEnabled = true
                                errorText.text = addError
                                errorText.visibility = View.VISIBLE
                            }
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }
}
