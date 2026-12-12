package com.zramla717star.postpilot.studio

import android.app.Activity
import android.app.AlertDialog
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.graphics.SurfaceTexture
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.ui.QueueManager
import java.io.File

/**
 * One Video Studio project as a step workflow:
 * Setup → Script → Voice → Visuals → Assemble → Preview.
 *
 * Honesty rules: AI script/voice/image/video actions exist only
 * when the user connected that provider in Settings; otherwise the
 * screen says so and the manual / on-device path is offered. The
 * project auto-saves (background thread) on every meaningful edit
 * and step change. All provider/assembly/file work is off the main
 * thread; late callbacks after destroy() are ignored for UI but a
 * finished assembly/generation still saves its result to the store.
 */
class StudioProjectScreen(
    private val activity: Activity,
    private val manager: QueueManager,
    private val prefs: SecurePrefs,
    private val pickImages: ((List<Uri>) -> Unit) -> Unit,
    private val project: VideoProject,
    private val store: StudioStore,
    private val onBack: () -> Unit
) {
    private enum class Step(val label: String) {
        SETUP("Setup"), SCRIPT("Script"), VOICE("Voice"),
        VISUALS("Visuals"), ASSEMBLE("Assemble"), PREVIEW("Preview")
    }

    private enum class VoiceEngine { ON_DEVICE, PROVIDER }

    private var step: Step = Step.SETUP

    @Volatile
    private var destroyed = false

    /** True while assembly runs: step chips and Back/Next disabled. */
    @Volatile
    private var assembling = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var saveScheduled = false

    private lateinit var stepChipsHolder: LinearLayout
    private lateinit var contentHolder: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var backButton: Button
    private lateinit var nextButton: Button
    private lateinit var headerTitle: TextView

    private var onDeviceVoice: OnDeviceVoice? = null
    private var voiceEngine: VoiceEngine =
        if (ProviderConfigs.voice(prefs).isConfigured) {
            VoiceEngine.PROVIDER
        } else {
            VoiceEngine.ON_DEVICE
        }
    private var mediaPlayer: MediaPlayer? = null
    private var previewPlayer: MediaPlayer? = null

    /** Per-scene transient errors (voice generation), keyed by scene id. */
    private val sceneErrors = mutableMapOf<String, String>()
    /** Scene ids with a generation currently running (voice/image/video). */
    private val busyScenes = mutableSetOf<String>()

    fun create(): View {
        val root = StudioWidgets.vstack(activity).apply {
            setBackgroundColor(activity.getColor(R.color.ground))
        }

        // Header: back + project title.
        val header = StudioWidgets.hstack(activity)
        val pad = StudioWidgets.dp(activity, 20)
        header.setPadding(pad, StudioWidgets.dp(activity, 12), pad, 0)
        header.addView(
            StudioWidgets.smallGhost(activity, "← Projects") { leave() },
            StudioWidgets.wrapLp(activity)
        )
        headerTitle = StudioWidgets.sectionTitle(
            activity, project.title.ifBlank { "Untitled project" }
        )
        header.addView(headerTitle, StudioWidgets.weightLp(activity, leftDp = 4))
        root.addView(header, StudioWidgets.lp(activity))

        // Step chips, horizontally scrollable.
        stepChipsHolder = StudioWidgets.hstack(activity)
        stepChipsHolder.setPadding(pad, StudioWidgets.dp(activity, 10), pad, StudioWidgets.dp(activity, 4))
        val chipsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(stepChipsHolder)
        }
        root.addView(chipsScroll, StudioWidgets.lp(activity))

        // Scrolling step content.
        contentHolder = StudioWidgets.vstack(activity)
        contentHolder.setPadding(pad, StudioWidgets.dp(activity, 8), pad, StudioWidgets.dp(activity, 24))
        scrollView = ScrollView(activity).apply {
            isFillViewport = true
            addView(contentHolder)
        }
        root.addView(
            scrollView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        // Bottom Back / Next bar.
        val bottom = StudioWidgets.hstack(activity)
        bottom.setPadding(pad, StudioWidgets.dp(activity, 10), pad, StudioWidgets.dp(activity, 16))
        backButton = StudioWidgets.secondaryButton(activity, "Back") { goBackStep() }
        nextButton = StudioWidgets.primaryButton(activity, "Next") { goNextStep() }
        bottom.addView(backButton, StudioWidgets.weightLp(activity))
        bottom.addView(nextButton, StudioWidgets.weightLp(activity, leftDp = 12))
        root.addView(bottom, StudioWidgets.lp(activity))

        renderStep()
        return root
    }

    fun destroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        stopMediaPlayer()
        releasePreviewPlayer()
        runCatching { onDeviceVoice?.shutdown() }
        onDeviceVoice = null
        // Persist whatever state we have, even mid-assembly.
        // Synchronous: a background save could be lost if the
        // process is killed right after leaving the screen.
        saveNowSync()
    }

    private fun leave() {
        saveNowSync()
        onBack()
    }

    // ---- Threading / saving helpers ----

    private fun ui(block: () -> Unit) {
        activity.runOnUiThread {
            if (!destroyed && !activity.isFinishing) block()
        }
    }

    private fun bg(block: () -> Unit) {
        Thread { block() }.start()
    }

    /** Immediate background save of the whole project. */
    private fun saveNow() {
        bg { runCatching { store.save(project) } }
    }

    /** Synchronous save for leave/destroy, so the last edits are on
     *  disk before the screen (or process) goes away. The project
     *  JSON is small; this never blocks meaningfully. */
    private fun saveNowSync() {
        runCatching { store.save(project) }
    }

    /** Debounced save for text edits (600ms after the last change). */
    private fun scheduleSave() {
        if (saveScheduled) return
        saveScheduled = true
        mainHandler.postDelayed({
            saveScheduled = false
            saveNow()
        }, 600)
    }

    /**
     * Marks a user edit: a FAILED project returns to DRAFT (the error
     * no longer describes the current content) and the project saves.
     */
    private fun markEdited() {
        if (project.status == ProjectStatus.FAILED) {
            project.status = ProjectStatus.DRAFT
            project.errorMessage = null
        }
        scheduleSave()
    }

    /** Wires an EditText so typing updates the model and auto-saves. */
    private fun EditText.onTextChanged(apply: (String) -> Unit): EditText {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                apply(s?.toString() ?: "")
                markEdited()
            }
        })
        return this
    }

    private fun releasePreviewPlayer() {
        runCatching { previewPlayer?.stop() }
        runCatching { previewPlayer?.release() }
        previewPlayer = null
    }

    private fun stopMediaPlayer() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun playAudioFile(file: File) {
        if (!file.exists() || file.length() == 0L) {
            StudioWidgets.toast(activity, "That voice file is missing. Generate it again.")
            return
        }
        stopMediaPlayer()
        runCatching {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stopMediaPlayer() }
                setOnErrorListener { _, _, _ ->
                    StudioWidgets.toast(activity, "This voice file could not be played.")
                    stopMediaPlayer()
                    true
                }
                prepare()
                start()
            }
        }.onFailure {
            StudioWidgets.toast(activity, "This voice file could not be played.")
            stopMediaPlayer()
        }
    }

    // ---- Step navigation ----

    private fun stepDone(s: Step): Boolean = when (s) {
        Step.SETUP -> project.title.isNotBlank() || project.topic.isNotBlank()
        Step.SCRIPT -> project.scenes.isNotEmpty() &&
            project.scenes.all { it.narration.isNotBlank() }
        Step.VOICE -> project.scenes.isNotEmpty() &&
            project.scenes.all { it.voiceFileName != null }
        Step.VISUALS -> project.scenes.isNotEmpty() &&
            project.scenes.all { it.imageFileName != null || it.videoFileName != null }
        Step.ASSEMBLE -> project.finalVideoFileName != null &&
            project.status == ProjectStatus.COMPLETED
        Step.PREVIEW -> false
    }

    private fun renderStepChips() {
        if (!::stepChipsHolder.isInitialized) return
        stepChipsHolder.removeAllViews()
        Step.values().forEachIndexed { index, s ->
            val isCurrent = s == step
            val label = when {
                isCurrent -> "${index + 1}. ${s.label}"
                stepDone(s) -> "✓ ${s.label}"
                else -> "${index + 1}. ${s.label}"
            }
            val pill = TextView(activity).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                minHeight = StudioWidgets.dp(activity, 44)
                setPadding(
                    StudioWidgets.dp(activity, 14), StudioWidgets.dp(activity, 10),
                    StudioWidgets.dp(activity, 14), StudioWidgets.dp(activity, 10)
                )
                if (isCurrent) {
                    setBackgroundResource(R.drawable.bg_button)
                    setTextColor(activity.getColor(R.color.white))
                } else {
                    setBackgroundResource(R.drawable.bg_chip_skipped)
                    setTextColor(activity.getColor(R.color.ink))
                }
                isClickable = !assembling
                isFocusable = true
                setOnClickListener { if (!assembling) goToStep(s) }
            }
            stepChipsHolder.addView(
                pill,
                StudioWidgets.wrapLp(activity, leftDp = if (index == 0) 0 else 8)
            )
            if (index < Step.values().size - 1) {
                stepChipsHolder.addView(
                    StudioWidgets.caption(activity, "›"),
                    StudioWidgets.wrapLp(activity, leftDp = 8)
                )
            }
        }
        backButton.isEnabled = !assembling
        nextButton.isEnabled = !assembling && step != Step.PREVIEW
        nextButton.text = when (step) {
            Step.ASSEMBLE -> "Preview"
            else -> "Next"
        }
        backButton.text = if (step == Step.SETUP) "Projects" else "Back"
    }

    private fun goToStep(target: Step) {
        if (target == step) return
        stopMediaPlayer()
        releasePreviewPlayer()
        step = target
        saveNow()
        renderStep()
    }

    private fun goBackStep() {
        val idx = step.ordinal
        if (idx == 0) leave() else goToStep(Step.values()[idx - 1])
    }

    private fun goNextStep() {
        val idx = step.ordinal
        if (idx < Step.values().size - 1) goToStep(Step.values()[idx + 1])
    }

    private fun renderStep() {
        if (!::contentHolder.isInitialized) return
        headerTitle.text = project.title.ifBlank { "Untitled project" }
        renderStepChips()
        contentHolder.removeAllViews()
        when (step) {
            Step.SETUP -> renderSetup(contentHolder)
            Step.SCRIPT -> renderScript(contentHolder)
            Step.VOICE -> renderVoice(contentHolder)
            Step.VISUALS -> renderVisuals(contentHolder)
            Step.ASSEMBLE -> renderAssemble(contentHolder)
            Step.PREVIEW -> renderPreview(contentHolder)
        }
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    /** Field label + input pair added to [parent]. */
    private fun addField(
        parent: LinearLayout,
        label: String,
        input: EditText,
        topDp: Int = 16
    ) {
        parent.addView(StudioWidgets.fieldLabel(activity, label), StudioWidgets.lp(activity, topDp = topDp))
        parent.addView(input, StudioWidgets.lp(activity, topDp = 6))
    }

    // ================= SETUP =================

    private fun renderSetup(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 1 · SETUP"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "What is this video about?"),
            StudioWidgets.lp(activity, topDp = 2)
        )

        addField(
            parent, "Title",
            StudioWidgets.input(activity, "e.g. My product launch", project.title)
                .onTextChanged {
                    project.title = it
                    headerTitle.text = it.ifBlank { "Untitled project" }
                }
        )
        addField(
            parent, "Topic / product",
            StudioWidgets.input(activity, "e.g. Handmade leather wallet", project.topic)
                .onTextChanged { project.topic = it }
        )
        addField(
            parent, "Description",
            StudioWidgets.input(
                activity, "What should the video say? Key points, offer, audience…",
                project.description, multiline = true, minLines = 3
            ).onTextChanged { project.description = it }
        )

        // Product images grid.
        parent.addView(
            StudioWidgets.fieldLabel(activity, "Product images"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.caption(
                activity,
                "Your own photos. Scenes can reuse them so the product stays the same. " +
                    "Tap an image to remove it."
            ),
            StudioWidgets.lp(activity, topDp = 4)
        )
        if (project.productImages.isEmpty()) {
            val empty = StudioWidgets.vstack(activity).apply {
                setBackgroundResource(R.drawable.bg_upload)
                val p = StudioWidgets.dp(activity, 18)
                setPadding(p, p, p, p)
                gravity = Gravity.CENTER
                addView(
                    StudioWidgets.secondary(activity, "No product images yet"),
                    StudioWidgets.wrapLp(activity)
                )
            }
            parent.addView(empty, StudioWidgets.lp(activity, topDp = 10))
        } else {
            project.productImages.chunked(3).forEach { rowNames ->
                val row = StudioWidgets.hstack(activity)
                rowNames.forEachIndexed { i, name ->
                    val thumb = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundResource(R.drawable.bg_thumb_photo)
                        isClickable = true
                        setOnClickListener {
                            StudioWidgets.confirmDialog(
                                activity, "Remove this image?",
                                "It will be removed from the project. Scenes already " +
                                    "using it keep their copy in the storyboard.",
                                "Remove"
                            ) {
                                project.productImages.remove(name)
                                markEdited()
                                saveNow()
                                renderStep()
                            }
                        }
                    }
                    StudioWidgets.loadThumbnail(thumb, store.mediaFile(project.id, name))
                    row.addView(
                        thumb,
                        LinearLayout.LayoutParams(0, StudioWidgets.dp(activity, 96), 1f)
                            .apply { if (i > 0) leftMargin = StudioWidgets.dp(activity, 8) }
                    )
                }
                repeat(3 - rowNames.size) {
                    row.addView(
                        View(activity),
                        LinearLayout.LayoutParams(0, StudioWidgets.dp(activity, 96), 1f)
                            .apply { leftMargin = StudioWidgets.dp(activity, 8) }
                    )
                }
                parent.addView(row, StudioWidgets.lp(activity, topDp = 10))
            }
        }
        parent.addView(
            StudioWidgets.secondaryButton(activity, "Add images") {
                pickImages { uris -> importProductImages(uris) }
            },
            StudioWidgets.lp(activity, topDp = 12)
        )

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Video format"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                VideoFormat.values().map { it.name to it.label },
                project.format.name, perRow = 3
            ) { value ->
                project.format = VideoFormat.valueOf(value)
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Target duration"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                listOf(15, 30, 45, 60).map { it.toString() to "${it}s" },
                project.targetDurationSec.toString(), perRow = 4
            ) { value ->
                project.targetDurationSec = value.toIntOrNull() ?: 30
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Language"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity, StudioWidgets.LANGUAGES, project.language, perRow = 3
            ) { value ->
                project.language = value
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Voice"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                listOf(
                    VoiceGender.FEMALE.name to "Female voice",
                    VoiceGender.MALE.name to "Male voice"
                ),
                project.voiceGender.name, perRow = 2
            ) { value ->
                project.voiceGender = VoiceGender.valueOf(value)
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                VoiceStyle.values().map { it.name to it.label },
                project.voiceStyle.name, perRow = 3
            ) { value ->
                project.voiceStyle = VoiceStyle.valueOf(value)
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        addField(
            parent, "Consistency notes",
            StudioWidgets.input(
                activity,
                "e.g. Same brown wallet in every scene, plain white background",
                project.consistencyNotes, multiline = true, minLines = 2
            ).onTextChanged { project.consistencyNotes = it },
            topDp = 20
        )
        parent.addView(
            StudioWidgets.caption(
                activity,
                "These notes are sent with every AI image/video request so the " +
                    "product or character stays consistent."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )
    }

    private fun importProductImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        bg {
            var added = 0
            var failed = 0
            for (uri in uris) {
                val name = store.importImage(project.id, uri)
                if (name != null) {
                    project.productImages.add(name)
                    added++
                } else {
                    failed++
                }
            }
            if (added > 0) runCatching { store.save(project) }
            ui {
                when {
                    added > 0 && failed == 0 ->
                        StudioWidgets.toast(activity, "$added image(s) added.")
                    added > 0 ->
                        StudioWidgets.toast(
                            activity, "$added image(s) added, $failed could not be read."
                        )
                    else ->
                        StudioWidgets.toast(
                            activity, "Those images could not be read. Try different photos."
                        )
                }
                if (step == Step.SETUP) renderStep()
            }
        }
    }

    // ================= SCRIPT =================

    private fun renderScript(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 2 · SCRIPT"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "Script and scenes"),
            StudioWidgets.lp(activity, topDp = 2)
        )

        val scriptConfig = ProviderConfigs.script(prefs)
        if (scriptConfig.isConfigured) {
            val hasScenes = project.scenes.isNotEmpty()
            parent.addView(
                StudioWidgets.primaryButton(
                    activity,
                    if (hasScenes) "Regenerate script with AI" else "Generate script with AI"
                ) {
                    if (hasScenes) {
                        StudioWidgets.confirmDialog(
                            activity, "Replace the current script?",
                            "The hook, scenes and call to action will be replaced " +
                                "by a new AI script. Voice and images on old scenes " +
                                "will be removed with them.",
                            "Regenerate"
                        ) { generateScript() }
                    } else {
                        generateScript()
                    }
                },
                StudioWidgets.lp(activity, topDp = 16)
            )
            parent.addView(
                StudioWidgets.caption(
                    activity,
                    "Uses the script provider you connected in Settings. " +
                        "You can edit everything afterwards."
                ),
                StudioWidgets.lp(activity, topDp = 6)
            )
        } else {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "AI script generation is not connected. Add a provider in " +
                        "Settings, or write your script manually below."
                ),
                StudioWidgets.lp(activity, topDp = 16)
            )
        }

        addField(
            parent, "Hook (first line viewers hear)",
            StudioWidgets.input(activity, "e.g. Stop scrolling — watch this", project.hook)
                .onTextChanged { project.hook = it },
            topDp = 20
        )

        parent.addView(
            StudioWidgets.sectionTitle(activity, "Scenes (${project.scenes.size})"),
            StudioWidgets.lp(activity, topDp = 24)
        )
        if (project.scenes.isEmpty()) {
            parent.addView(
                StudioWidgets.secondary(
                    activity,
                    "No scenes yet. Add scenes one by one, or paste a full " +
                        "script below and split it into scenes."
                ),
                StudioWidgets.lp(activity, topDp = 8)
            )
        }
        project.scenes.forEachIndexed { index, scene ->
            parent.addView(scriptSceneCard(index, scene), StudioWidgets.lp(activity, topDp = 12))
        }
        parent.addView(
            StudioWidgets.secondaryButton(activity, "Add scene") {
                project.scenes.add(Scene())
                markEdited()
                saveNow()
                renderStep()
            },
            StudioWidgets.lp(activity, topDp = 12)
        )

        // Split-a-full-script helper.
        val splitCard = StudioWidgets.card(activity)
        splitCard.addView(
            StudioWidgets.sectionTitle(activity, "Split text into scenes"),
            StudioWidgets.lp(activity)
        )
        splitCard.addView(
            StudioWidgets.caption(
                activity,
                "Paste the whole script. Each line becomes a scene " +
                    "(or each sentence, if it is one block of text)."
            ),
            StudioWidgets.lp(activity, topDp = 4)
        )
        val splitInput = StudioWidgets.input(
            activity, "Paste your full script here…", multiline = true, minLines = 4
        )
        splitCard.addView(splitInput, StudioWidgets.lp(activity, topDp = 10))
        splitCard.addView(
            StudioWidgets.secondaryButton(activity, "Split into scenes") {
                val text = splitInput.text.toString().trim()
                if (text.isEmpty()) {
                    StudioWidgets.toast(activity, "Paste some script text first.")
                    return@secondaryButton
                }
                if (project.scenes.isNotEmpty()) {
                    StudioWidgets.confirmDialog(
                        activity, "Replace current scenes?",
                        "The ${project.scenes.size} current scene(s) will be " +
                            "replaced by scenes from this text.",
                        "Replace"
                    ) { applySplit(text) }
                } else {
                    applySplit(text)
                }
            },
            StudioWidgets.lp(activity, topDp = 10)
        )
        parent.addView(splitCard, StudioWidgets.lp(activity, topDp = 20))

        addField(
            parent, "Call to action (last line)",
            StudioWidgets.input(
                activity, "e.g. Order yours today — link in bio", project.callToAction
            ).onTextChanged { project.callToAction = it },
            topDp = 20
        )
    }

    private fun scriptSceneCard(index: Int, scene: Scene): View {
        val card = StudioWidgets.card(activity)
        val header = StudioWidgets.hstack(activity)
        header.addView(
            StudioWidgets.sectionTitle(activity, "Scene ${index + 1}"),
            StudioWidgets.weightLp(activity)
        )
        header.addView(
            StudioWidgets.smallGhost(activity, "↑") { moveScene(index, -1) },
            StudioWidgets.wrapLp(activity)
        )
        header.addView(
            StudioWidgets.smallGhost(activity, "↓") { moveScene(index, 1) },
            StudioWidgets.wrapLp(activity)
        )
        header.addView(
            StudioWidgets.smallDanger(activity, "Delete") {
                StudioWidgets.confirmDialog(
                    activity, "Delete scene ${index + 1}?",
                    "Its narration, image and voice go with it.", "Delete"
                ) {
                    project.scenes.remove(scene)
                    sceneErrors.remove(scene.id)
                    markEdited()
                    saveNow()
                    renderStep()
                }
            },
            StudioWidgets.wrapLp(activity)
        )
        card.addView(header, StudioWidgets.lp(activity))

        addField(
            card, "Narration (spoken line)",
            StudioWidgets.input(
                activity, "What the voice says in this scene",
                scene.narration, multiline = true, minLines = 2
            ).onTextChanged { scene.narration = it },
            topDp = 10
        )
        addField(
            card, "Visual prompt",
            StudioWidgets.input(
                activity, "What viewers see in this scene",
                scene.visualPrompt, multiline = true, minLines = 2
            ).onTextChanged { scene.visualPrompt = it },
            topDp = 12
        )
        card.addView(durationRow(scene), StudioWidgets.lp(activity, topDp = 12))
        return card
    }

    /** "- 4.0s +" duration adjuster shared by Script and Visuals. */
    private fun durationRow(scene: Scene): View {
        val row = StudioWidgets.hstack(activity)
        row.addView(
            StudioWidgets.fieldLabel(activity, "Scene length"),
            StudioWidgets.weightLp(activity)
        )
        val value = StudioWidgets.body(activity, "%.1fs".format(scene.durationSec))
        row.addView(
            StudioWidgets.smallSecondary(activity, "− 0.5s") {
                scene.durationSec = maxOf(1.5, scene.durationSec - 0.5)
                value.text = "%.1fs".format(scene.durationSec)
                markEdited()
                saveNow()
            },
            StudioWidgets.wrapLp(activity)
        )
        row.addView(value, StudioWidgets.wrapLp(activity, leftDp = 10))
        row.addView(
            StudioWidgets.smallSecondary(activity, "+ 0.5s") {
                scene.durationSec = minOf(60.0, scene.durationSec + 0.5)
                value.text = "%.1fs".format(scene.durationSec)
                markEdited()
                saveNow()
            },
            StudioWidgets.wrapLp(activity, leftDp = 10)
        )
        return row
    }

    /** Manual image-positioning controls: which part of the picture
     *  the assembler's crop stays centred on (focusX/focusY 0..1). */
    private fun focusRow(scene: Scene): View {
        val wrap = StudioWidgets.vstack(activity)
        wrap.addView(
            StudioWidgets.fieldLabel(activity, "Picture focus"),
            StudioWidgets.lp(activity)
        )
        val row = StudioWidgets.hstack(activity)
        fun focusButton(label: String, fx: Double?, fy: Double?): View =
            StudioWidgets.smallSecondary(activity, label) {
                if (fx != null) scene.focusX = fx
                if (fy != null) scene.focusY = fy
                markEdited()
                saveNow()
                StudioWidgets.toast(activity, "Picture focus: $label")
            }
        row.addView(focusButton("Left", 0.15, null), StudioWidgets.weightLp(activity))
        row.addView(
            focusButton("Centre", 0.5, 0.5),
            StudioWidgets.weightLp(activity, leftDp = 8)
        )
        row.addView(
            focusButton("Right", 0.85, null),
            StudioWidgets.weightLp(activity, leftDp = 8)
        )
        wrap.addView(row, StudioWidgets.lp(activity, topDp = 6))
        val row2 = StudioWidgets.hstack(activity)
        row2.addView(focusButton("Top", null, 0.15), StudioWidgets.weightLp(activity))
        row2.addView(
            focusButton("Bottom", null, 0.85),
            StudioWidgets.weightLp(activity, leftDp = 8)
        )
        wrap.addView(row2, StudioWidgets.lp(activity, topDp = 8))
        return wrap
    }

    private fun moveScene(index: Int, delta: Int) {
        val target = index + delta
        if (target < 0 || target >= project.scenes.size) return
        val scene = project.scenes.removeAt(index)
        project.scenes.add(target, scene)
        markEdited()
        saveNow()
        renderStep()
    }

    private fun applySplit(text: String) {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val parts = if (lines.size > 1) {
            lines
        } else {
            text.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        }
        if (parts.isEmpty()) {
            StudioWidgets.toast(activity, "No scenes found in that text.")
            return
        }
        project.scenes.clear()
        parts.forEach { part ->
            project.scenes.add(
                Scene(
                    narration = part,
                    durationSec = StudioWidgets.estimateNarrationSec(part)
                )
            )
        }
        markEdited()
        saveNow()
        StudioWidgets.toast(activity, "${parts.size} scene(s) created. Add visual prompts next.")
        renderStep()
    }

    private fun generateScript() {
        val config = ProviderConfigs.script(prefs)
        if (!config.isConfigured) {
            StudioWidgets.toast(activity, "Connect a script provider in Settings first.")
            return
        }
        StudioWidgets.toast(activity, "Asking the AI provider for a script…")
        bg {
            try {
                val result = HttpScriptProvider(config).generateScript(
                    ScriptRequest(
                        title = project.title,
                        topic = project.topic,
                        description = project.description,
                        targetDurationSec = project.targetDurationSec,
                        language = project.language,
                        format = project.format,
                        consistencyNotes = project.consistencyNotes
                    )
                )
                project.hook = result.hook
                if (result.productDescription.isNotBlank()) {
                    project.description = result.productDescription
                }
                project.callToAction = result.callToAction
                project.scenes.clear()
                result.scenes.forEach { draft ->
                    project.scenes.add(
                        Scene(
                            narration = draft.narration,
                            visualPrompt = draft.visualPrompt,
                            durationSec = StudioWidgets.estimateNarrationSec(draft.narration)
                        )
                    )
                }
                if (project.status == ProjectStatus.FAILED) {
                    project.status = ProjectStatus.DRAFT
                    project.errorMessage = null
                }
                runCatching { store.save(project) }
                ui {
                    StudioWidgets.toast(
                        activity, "Script ready — ${result.scenes.size} scene(s). Edit freely."
                    )
                    if (step == Step.SCRIPT) renderStep()
                }
            } catch (e: ProviderException) {
                ui {
                    StudioWidgets.errorDialog(
                        activity, "Script generation failed",
                        e.message ?: "The provider returned an error."
                    )
                }
            } catch (e: Exception) {
                ui {
                    StudioWidgets.errorDialog(
                        activity, "Script generation failed",
                        e.message ?: "Something went wrong. Check the provider in Settings."
                    )
                }
            }
        }
    }

    // ================= VOICE =================

    private fun onDevice(): OnDeviceVoice =
        onDeviceVoice ?: OnDeviceVoice(activity).also { onDeviceVoice = it }

    private fun renderVoice(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 3 · VOICE"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "Voiceover"),
            StudioWidgets.lp(activity, topDp = 2)
        )

        val voiceConfig = ProviderConfigs.voice(prefs)
        if (voiceEngine == VoiceEngine.PROVIDER && !voiceConfig.isConfigured) {
            voiceEngine = VoiceEngine.ON_DEVICE
        }

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Voice engine"),
            StudioWidgets.lp(activity, topDp = 16)
        )
        val engineGroup = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        val onDeviceRadio = RadioButton(activity).apply {
            id = View.generateViewId()
            text = "On-device voice (free, works offline)"
            textSize = 15f
            setTextColor(activity.getColor(R.color.ink))
            minHeight = StudioWidgets.dp(activity, 48)
        }
        val providerRadio = RadioButton(activity).apply {
            id = View.generateViewId()
            text = "AI voice provider (connected in Settings)"
            textSize = 15f
            setTextColor(activity.getColor(R.color.ink))
            minHeight = StudioWidgets.dp(activity, 48)
            isEnabled = voiceConfig.isConfigured
        }
        engineGroup.addView(onDeviceRadio)
        engineGroup.addView(providerRadio)
        if (voiceEngine == VoiceEngine.PROVIDER) {
            providerRadio.isChecked = true
        } else {
            onDeviceRadio.isChecked = true
        }
        engineGroup.setOnCheckedChangeListener { _, checkedId ->
            voiceEngine = if (checkedId == providerRadio.id) {
                VoiceEngine.PROVIDER
            } else {
                VoiceEngine.ON_DEVICE
            }
        }
        parent.addView(engineGroup, StudioWidgets.lp(activity, topDp = 4))
        if (!voiceConfig.isConfigured) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "No AI voice provider is connected. The on-device voice is " +
                        "free and works offline. To use an AI voice, add a voice " +
                        "provider in Settings."
                ),
                StudioWidgets.lp(activity, topDp = 10)
            )
        }

        parent.addView(
            StudioWidgets.fieldLabel(activity, "Voice"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                listOf(
                    VoiceGender.FEMALE.name to "Female voice",
                    VoiceGender.MALE.name to "Male voice"
                ),
                project.voiceGender.name, perRow = 2
            ) { value ->
                project.voiceGender = VoiceGender.valueOf(value)
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity,
                VoiceStyle.values().map { it.name to it.label },
                project.voiceStyle.name, perRow = 3
            ) { value ->
                project.voiceStyle = VoiceStyle.valueOf(value)
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )
        parent.addView(
            StudioWidgets.fieldLabel(activity, "Language"),
            StudioWidgets.lp(activity, topDp = 16)
        )
        parent.addView(
            StudioWidgets.optionSelector(
                activity, StudioWidgets.LANGUAGES, project.language, perRow = 3
            ) { value ->
                project.language = value
                markEdited()
                saveNow()
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        val previewRow = StudioWidgets.hstack(activity)
        previewRow.addView(
            StudioWidgets.secondaryButton(activity, "Preview voice") { previewVoice() },
            StudioWidgets.weightLp(activity)
        )
        previewRow.addView(
            StudioWidgets.primaryButton(activity, "Generate voiceover") {
                generateAllVoices()
            },
            StudioWidgets.weightLp(activity, leftDp = 12)
        )
        parent.addView(previewRow, StudioWidgets.lp(activity, topDp = 20))
        parent.addView(
            StudioWidgets.caption(
                activity,
                "Preview speaks the hook or first scene. Generate creates one " +
                    "voice file per scene."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )

        if (project.scenes.isEmpty()) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "No scenes yet. Write the script first, then come back for voice."
                ),
                StudioWidgets.lp(activity, topDp = 16)
            )
            return
        }
        parent.addView(
            StudioWidgets.sectionTitle(activity, "Scene voices"),
            StudioWidgets.lp(activity, topDp = 24)
        )
        project.scenes.forEachIndexed { index, scene ->
            parent.addView(voiceSceneCard(index, scene), StudioWidgets.lp(activity, topDp = 12))
        }
    }

    private fun voiceSceneCard(index: Int, scene: Scene): View {
        val card = StudioWidgets.card(activity)
        card.addView(
            StudioWidgets.sectionTitle(activity, "Scene ${index + 1}"),
            StudioWidgets.lp(activity)
        )
        card.addView(
            StudioWidgets.secondary(
                activity, scene.narration.ifBlank { "(no narration written yet)" }
            ),
            StudioWidgets.lp(activity, topDp = 4)
        )
        val busy = busyScenes.contains(scene.id)
        val statusText = when {
            busy -> "Generating voice…"
            scene.voiceFileName != null ->
                "Voice ready · " +
                    StudioWidgets.formatDuration(scene.voiceDurationMs / 1000.0)
            else -> "No voice yet"
        }
        card.addView(
            StudioWidgets.caption(activity, statusText).apply {
                if (scene.voiceFileName != null && !busy) {
                    setTextColor(activity.getColor(R.color.success_dark))
                }
            },
            StudioWidgets.lp(activity, topDp = 6)
        )
        sceneErrors[scene.id]?.let { error ->
            card.addView(
                StudioWidgets.secondary(activity, error).apply {
                    setTextColor(activity.getColor(R.color.danger))
                },
                StudioWidgets.lp(activity, topDp = 6)
            )
        }
        val row = StudioWidgets.hstack(activity)
        val playButton = StudioWidgets.smallSecondary(activity, "Play") {
            val name = scene.voiceFileName
            if (name == null) {
                StudioWidgets.toast(activity, "Generate this scene's voice first.")
            } else {
                playAudioFile(store.mediaFile(project.id, name))
            }
        }
        playButton.isEnabled = scene.voiceFileName != null && !busy
        row.addView(playButton, StudioWidgets.weightLp(activity))
        val genButton = StudioWidgets.smallSecondary(
            activity, if (scene.voiceFileName == null) "Generate" else "Regenerate"
        ) { generateSceneVoice(scene) }
        genButton.isEnabled = !busy
        row.addView(genButton, StudioWidgets.weightLp(activity, leftDp = 8))
        card.addView(row, StudioWidgets.lp(activity, topDp = 10))
        return card
    }

    private fun previewText(): String =
        project.scenes.firstOrNull { it.narration.isNotBlank() }?.narration
            ?: project.hook.ifBlank { "Hello, this is your PostPilot voice preview." }

    private fun previewVoice() {
        val text = previewText()
        if (voiceEngine == VoiceEngine.ON_DEVICE) {
            runCatching {
                onDevice().preview(text, project.voiceGender, project.voiceStyle, project.language)
            }.onFailure {
                StudioWidgets.toast(activity, "The on-device voice could not start.")
            }
            return
        }
        val config = ProviderConfigs.voice(prefs)
        if (!config.isConfigured) {
            StudioWidgets.toast(activity, "Connect a voice provider in Settings first.")
            return
        }
        StudioWidgets.toast(activity, "Asking the AI voice provider…")
        bg {
            try {
                val temp = File(activity.cacheDir, "voice_preview.mp3")
                HttpVoiceProvider(config).synthesize(
                    text, project.voiceGender, project.voiceStyle, project.language, temp
                )
                ui { playAudioFile(temp) }
            } catch (e: Exception) {
                ui {
                    StudioWidgets.errorDialog(
                        activity, "Voice preview failed",
                        e.message ?: "The voice provider returned an error."
                    )
                }
            }
        }
    }

    private fun generateAllVoices() {
        val targets = project.scenes.filter { it.narration.isNotBlank() }
        if (targets.isEmpty()) {
            StudioWidgets.toast(activity, "Write scene narration first, then generate voice.")
            return
        }
        targets.forEach { scene -> generateSceneVoice(scene, refreshAfter = true) }
    }

    private fun generateSceneVoice(scene: Scene, refreshAfter: Boolean = true) {
        if (scene.narration.isBlank()) {
            sceneErrors[scene.id] = "Write the narration for this scene first."
            if (step == Step.VOICE) renderStep()
            return
        }
        if (busyScenes.contains(scene.id)) return
        busyScenes.add(scene.id)
        sceneErrors.remove(scene.id)
        if (step == Step.VOICE) renderStep()

        val engine = voiceEngine
        val config = ProviderConfigs.voice(prefs)
        bg {
            var failure: String? = null
            try {
                val ext = if (engine == VoiceEngine.ON_DEVICE) "wav" else "mp3"
                val fileName = "voice_" + scene.id + "." + ext
                val outFile = store.mediaFile(project.id, fileName)
                val durationMs = if (engine == VoiceEngine.ON_DEVICE) {
                    // OnDeviceVoice must be created/used carefully; its
                    // synthesize is blocking and safe off the main thread.
                    val voice = uiCreatedOnDeviceVoice()
                    voice.synthesize(
                        scene.narration, project.voiceGender,
                        project.voiceStyle, project.language, outFile
                    )
                } else {
                    if (!config.isConfigured) {
                        throw ProviderException(
                            "No AI voice provider is connected. Add one in Settings, " +
                                "or use the on-device voice."
                        )
                    }
                    HttpVoiceProvider(config).synthesize(
                        scene.narration, project.voiceGender,
                        project.voiceStyle, project.language, outFile
                    )
                }
                scene.voiceFileName = fileName
                scene.voiceDurationMs = durationMs
                if (scene.durationSec < durationMs / 1000.0) {
                    // Keep the user's minimum; effectiveDurationSec()
                    // already stretches for the voice line.
                }
                runCatching { store.save(project) }
            } catch (e: Exception) {
                failure = e.message ?: "Voice generation failed for this scene."
            }
            val error = failure
            ui {
                busyScenes.remove(scene.id)
                if (error != null) sceneErrors[scene.id] = error
                if (refreshAfter && step == Step.VOICE) renderStep()
                renderStepChips()
            }
            if (destroyed) busyScenes.remove(scene.id)
        }
    }

    /**
     * OnDeviceVoice wraps Android TTS, which prefers creation on a
     * thread with a Looper. Create it on the main thread once and
     * reuse the instance for blocking synthesis.
     */
    private fun uiCreatedOnDeviceVoice(): OnDeviceVoice {
        onDeviceVoice?.let { return it }
        val latch = java.util.concurrent.CountDownLatch(1)
        activity.runOnUiThread {
            if (onDeviceVoice == null) onDeviceVoice = OnDeviceVoice(activity)
            latch.countDown()
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return onDeviceVoice ?: OnDeviceVoice(activity).also { onDeviceVoice = it }
    }

    // ================= VISUALS =================

    private fun renderVisuals(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 4 · VISUALS"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "Storyboard"),
            StudioWidgets.lp(activity, topDp = 2)
        )
        parent.addView(
            StudioWidgets.secondary(
                activity,
                "Give every scene a picture. Your own photos and product " +
                    "images always work; AI images need a connected provider."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )

        val imageConfig = ProviderConfigs.image(prefs)
        val videoConfig = ProviderConfigs.video(prefs)
        if (!imageConfig.isConfigured) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "AI image generation is not connected. Add an image provider " +
                        "in Settings, or choose your own photos for each scene."
                ),
                StudioWidgets.lp(activity, topDp = 14)
            )
        }
        if (!videoConfig.isConfigured) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "AI scene video generation needs a video provider in Settings. " +
                        "Local assembly works without it: scenes become moving " +
                        "pictures with your voiceover."
                ),
                StudioWidgets.lp(activity, topDp = 10)
            )
        }

        if (project.scenes.isEmpty()) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity, "No scenes yet. Write the script first."
                ),
                StudioWidgets.lp(activity, topDp = 16)
            )
            return
        }
        project.scenes.forEachIndexed { index, scene ->
            parent.addView(
                visualSceneCard(index, scene, imageConfig.isConfigured, videoConfig.isConfigured),
                StudioWidgets.lp(activity, topDp = 14)
            )
        }
    }

    private fun visualSceneCard(
        index: Int,
        scene: Scene,
        imageAiReady: Boolean,
        videoAiReady: Boolean
    ): View {
        val card = StudioWidgets.card(activity)
        val header = StudioWidgets.hstack(activity)
        header.addView(
            StudioWidgets.sectionTitle(activity, "Scene ${index + 1}"),
            StudioWidgets.weightLp(activity)
        )
        header.addView(
            StudioWidgets.smallGhost(activity, "↑") { moveScene(index, -1) },
            StudioWidgets.wrapLp(activity)
        )
        header.addView(
            StudioWidgets.smallGhost(activity, "↓") { moveScene(index, 1) },
            StudioWidgets.wrapLp(activity)
        )
        card.addView(header, StudioWidgets.lp(activity))
        card.addView(
            StudioWidgets.secondary(
                activity, scene.narration.ifBlank { "(no narration written yet)" }
            ),
            StudioWidgets.lp(activity, topDp = 4)
        )

        // Thumbnail / placeholder.
        val thumbHeight = when (project.format) {
            VideoFormat.VERTICAL_9_16 -> 300
            VideoFormat.WIDE_16_9 -> 180
            VideoFormat.SQUARE_1_1 -> 240
        }
        val imageFile = scene.imageFileName?.let { store.mediaFile(project.id, it) }
        val videoFile = scene.videoFileName?.let { store.mediaFile(project.id, it) }
        val busy = busyScenes.contains(scene.id)
        if (imageFile != null && imageFile.exists()) {
            val thumb = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_thumb_photo)
            }
            StudioWidgets.loadThumbnail(thumb, imageFile, maxPx = 720)
            card.addView(
                thumb,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, StudioWidgets.dp(activity, thumbHeight)
                ).apply { topMargin = StudioWidgets.dp(activity, 12) }
            )
            card.addView(
                StudioWidgets.caption(
                    activity,
                    if (scene.imageFromAi) "AI-generated image" else "Your image"
                ),
                StudioWidgets.lp(activity, topDp = 6)
            )
        } else if (videoFile != null && videoFile.exists()) {
            val thumb = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_thumb_video)
            }
            StudioWidgets.loadVideoThumbnail(thumb, videoFile)
            card.addView(
                thumb,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, StudioWidgets.dp(activity, thumbHeight)
                ).apply { topMargin = StudioWidgets.dp(activity, 12) }
            )
        } else {
            val placeholder = StudioWidgets.vstack(activity).apply {
                setBackgroundResource(R.drawable.bg_upload)
                gravity = Gravity.CENTER
                addView(
                    StudioWidgets.secondary(activity, "No image yet"),
                    StudioWidgets.wrapLp(activity)
                )
            }
            card.addView(
                placeholder,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, StudioWidgets.dp(activity, 140)
                ).apply { topMargin = StudioWidgets.dp(activity, 12) }
            )
        }
        if (videoFile != null && videoFile.exists()) {
            card.addView(
                StudioWidgets.chip(
                    activity, "AI scene video ready",
                    R.drawable.bg_chip_posted, R.color.success_dark
                ),
                StudioWidgets.wrapLp(activity, topDp = 8)
            )
        }
        if (busy) {
            card.addView(
                StudioWidgets.secondary(activity, "Generating… please wait."),
                StudioWidgets.lp(activity, topDp = 8)
            )
        }
        sceneErrors[scene.id]?.let { error ->
            card.addView(
                StudioWidgets.secondary(activity, error).apply {
                    setTextColor(activity.getColor(R.color.danger))
                },
                StudioWidgets.lp(activity, topDp = 8)
            )
        }

        addField(
            card, "Visual prompt",
            StudioWidgets.input(
                activity, "Describe this scene's picture",
                scene.visualPrompt, multiline = true, minLines = 2
            ).onTextChanged { scene.visualPrompt = it },
            topDp = 12
        )
        card.addView(durationRow(scene), StudioWidgets.lp(activity, topDp = 12))
        card.addView(focusRow(scene), StudioWidgets.lp(activity, topDp = 8))

        val row1 = StudioWidgets.hstack(activity)
        row1.addView(
            StudioWidgets.smallSecondary(activity, "Choose image") {
                pickImages { uris -> importSceneImage(scene, uris) }
            },
            StudioWidgets.weightLp(activity)
        )
        row1.addView(
            StudioWidgets.smallSecondary(activity, "Use product image") {
                pickProductImage(scene)
            },
            StudioWidgets.weightLp(activity, leftDp = 8)
        )
        card.addView(row1, StudioWidgets.lp(activity, topDp = 12))

        val row2 = StudioWidgets.hstack(activity)
        val aiImageButton = StudioWidgets.smallSecondary(activity, "Generate AI image") {
            generateSceneImage(scene)
        }
        aiImageButton.isEnabled = imageAiReady && !busy
        row2.addView(aiImageButton, StudioWidgets.weightLp(activity))
        val removeButton = StudioWidgets.smallDanger(activity, "Remove image") {
            scene.imageFileName = null
            scene.imageFromAi = false
            markEdited()
            saveNow()
            renderStep()
        }
        removeButton.isEnabled = scene.imageFileName != null && !busy
        row2.addView(removeButton, StudioWidgets.weightLp(activity, leftDp = 8))
        card.addView(row2, StudioWidgets.lp(activity, topDp = 8))
        if (!imageAiReady) {
            card.addView(
                StudioWidgets.caption(
                    activity, "Connect an image provider in Settings to enable AI images."
                ),
                StudioWidgets.lp(activity, topDp = 6)
            )
        }

        if (videoAiReady) {
            val videoButton = StudioWidgets.secondaryButton(
                activity,
                if (scene.videoFileName == null) {
                    "Generate AI scene video"
                } else {
                    "Regenerate AI scene video"
                }
            ) { generateSceneVideo(scene) }
            videoButton.isEnabled = !busy
            card.addView(videoButton, StudioWidgets.lp(activity, topDp = 10))
        }
        return card
    }

    private fun importSceneImage(scene: Scene, uris: List<Uri>) {
        val uri = uris.firstOrNull() ?: return
        bg {
            val name = store.importImage(project.id, uri)
            if (name != null) {
                scene.imageFileName = name
                scene.imageFromAi = false
                sceneErrors.remove(scene.id)
                runCatching { store.save(project) }
            }
            ui {
                if (name == null) {
                    StudioWidgets.toast(
                        activity, "That image could not be read. Try a different photo."
                    )
                }
                if (step == Step.VISUALS) renderStep()
                renderStepChips()
            }
        }
    }

    private fun pickProductImage(scene: Scene) {
        if (project.productImages.isEmpty()) {
            StudioWidgets.toast(
                activity, "Add product images in Setup first."
            )
            return
        }
        val pad = StudioWidgets.dp(activity, 20)
        val grid = StudioWidgets.vstack(activity).apply {
            setPadding(pad, StudioWidgets.dp(activity, 8), pad, pad)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Use a product image")
            .setView(ScrollView(activity).apply { addView(grid) })
            .setNegativeButton("Cancel", null)
            .create()
        project.productImages.chunked(3).forEach { rowNames ->
            val row = StudioWidgets.hstack(activity)
            rowNames.forEachIndexed { i, name ->
                val thumb = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_thumb_photo)
                    isClickable = true
                    setOnClickListener {
                        scene.imageFileName = name
                        scene.imageFromAi = false
                        sceneErrors.remove(scene.id)
                        markEdited()
                        saveNow()
                        dialog.dismiss()
                        if (step == Step.VISUALS) renderStep()
                        renderStepChips()
                    }
                }
                StudioWidgets.loadThumbnail(thumb, store.mediaFile(project.id, name))
                row.addView(
                    thumb,
                    LinearLayout.LayoutParams(0, StudioWidgets.dp(activity, 96), 1f)
                        .apply { if (i > 0) leftMargin = StudioWidgets.dp(activity, 8) }
                )
            }
            repeat(3 - rowNames.size) {
                row.addView(
                    View(activity),
                    LinearLayout.LayoutParams(0, StudioWidgets.dp(activity, 96), 1f)
                        .apply { leftMargin = StudioWidgets.dp(activity, 8) }
                )
            }
            grid.addView(row, StudioWidgets.lp(activity, topDp = 8))
        }
        dialog.show()
    }

    private fun fullVisualPrompt(scene: Scene): String {
        val base = scene.visualPrompt.ifBlank { scene.narration }
        val notes = project.consistencyNotes.trim()
        return if (notes.isEmpty()) base else "$base. Consistency: $notes"
    }

    private fun generateSceneImage(scene: Scene) {
        val config = ProviderConfigs.image(prefs)
        if (!config.isConfigured) {
            StudioWidgets.toast(activity, "Connect an image provider in Settings first.")
            return
        }
        if (busyScenes.contains(scene.id)) return
        busyScenes.add(scene.id)
        sceneErrors.remove(scene.id)
        if (step == Step.VISUALS) renderStep()
        bg {
            var failure: String? = null
            try {
                val fileName = "ai_" + scene.id + ".jpg"
                val outFile = store.mediaFile(project.id, fileName)
                HttpImageProvider(config).generateImage(
                    fullVisualPrompt(scene), project.format, outFile
                )
                if (!outFile.exists() || outFile.length() == 0L) {
                    throw ProviderException("The image provider returned no image.")
                }
                scene.imageFileName = fileName
                scene.imageFromAi = true
                runCatching { store.save(project) }
            } catch (e: Exception) {
                failure = e.message ?: "AI image generation failed for this scene."
            }
            val error = failure
            ui {
                busyScenes.remove(scene.id)
                if (error != null) sceneErrors[scene.id] = error
                if (step == Step.VISUALS) renderStep()
                renderStepChips()
            }
            if (destroyed) busyScenes.remove(scene.id)
        }
    }

    private fun generateSceneVideo(scene: Scene) {
        val config = ProviderConfigs.video(prefs)
        if (!config.isConfigured) {
            StudioWidgets.toast(activity, "Connect a video provider in Settings first.")
            return
        }
        if (busyScenes.contains(scene.id)) return
        busyScenes.add(scene.id)
        sceneErrors.remove(scene.id)
        if (step == Step.VISUALS) renderStep()
        StudioWidgets.toast(activity, "Generating AI scene video — this can take a while.")
        bg {
            var failure: String? = null
            try {
                val fileName = "scene_video_" + scene.id + ".mp4"
                val outFile = store.mediaFile(project.id, fileName)
                val reference = scene.imageFileName
                    ?.let { store.mediaFile(project.id, it) }
                    ?.takeIf { it.exists() && it.length() > 0 }
                var lastPercent = -1
                HttpVideoGenerationProvider(config).generateSceneVideo(
                    fullVisualPrompt(scene), reference, project.format,
                    scene.effectiveDurationSec(), outFile
                ) { percent ->
                    if (percent != lastPercent && percent % 10 == 0) {
                        lastPercent = percent
                        ui {
                            StudioWidgets.toast(
                                activity, "Scene video: $percent% generated."
                            )
                        }
                    }
                }
                if (!outFile.exists() || outFile.length() == 0L) {
                    throw ProviderException("The video provider returned no video.")
                }
                scene.videoFileName = fileName
                runCatching { store.save(project) }
            } catch (e: Exception) {
                failure = e.message ?: "AI scene video generation failed."
            }
            val error = failure
            ui {
                busyScenes.remove(scene.id)
                if (error != null) sceneErrors[scene.id] = error
                if (step == Step.VISUALS) renderStep()
                renderStepChips()
            }
            if (destroyed) busyScenes.remove(scene.id)
        }
    }

    // ================= ASSEMBLE =================

    private fun renderAssemble(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 5 · ASSEMBLE"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "Build the video"),
            StudioWidgets.lp(activity, topDp = 2)
        )
        parent.addView(
            StudioWidgets.secondary(
                activity,
                "Assembly happens on this phone: scene pictures move slowly " +
                    "(Ken Burns), AI scene videos play as-is, and each voice " +
                    "line is synced to its scene."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )

        val scenes = project.scenes
        val withVoice = scenes.count { it.voiceFileName != null }
        val withVisual = scenes.count { it.imageFileName != null || it.videoFileName != null }
        val summary = StudioWidgets.card(activity)
        summary.addView(StudioWidgets.sectionTitle(activity, "Summary"), StudioWidgets.lp(activity))
        summary.addView(
            StudioWidgets.secondary(
                activity,
                "Scenes: ${scenes.size}\n" +
                    "Total length: about " +
                    StudioWidgets.formatDuration(project.totalSceneDurationSec()) +
                    " (target ${project.targetDurationSec}s)\n" +
                    "Format: ${project.format.label} " +
                    "(${project.format.width}×${project.format.height})\n" +
                    "Voice: $withVoice of ${scenes.size} scene(s)\n" +
                    "Pictures/videos: $withVisual of ${scenes.size} scene(s)"
            ),
            StudioWidgets.lp(activity, topDp = 8)
        )
        parent.addView(summary, StudioWidgets.lp(activity, topDp = 16))

        val warnings = mutableListOf<String>()
        scenes.forEachIndexed { index, scene ->
            if (scene.imageFileName == null && scene.videoFileName == null) {
                warnings.add("Scene ${index + 1} has no picture or AI video.")
            }
            if (scene.voiceFileName == null) {
                warnings.add("Scene ${index + 1} has no voice (it will be silent).")
            }
            if (scene.narration.isBlank()) {
                warnings.add("Scene ${index + 1} has no narration text.")
            }
        }
        if (warnings.isNotEmpty()) {
            val warnCard = StudioWidgets.vstack(activity).apply {
                setBackgroundResource(R.drawable.bg_note)
                val p = StudioWidgets.dp(activity, 14)
                setPadding(p, p, p, p)
                addView(
                    StudioWidgets.fieldLabel(activity, "Before you assemble"),
                    StudioWidgets.lp(activity)
                )
                warnings.forEach { warning ->
                    addView(
                        StudioWidgets.secondary(activity, "•  $warning"),
                        StudioWidgets.lp(activity, topDp = 4)
                    )
                }
            }
            parent.addView(warnCard, StudioWidgets.lp(activity, topDp = 12))
        }

        if (project.status == ProjectStatus.FAILED && !project.errorMessage.isNullOrBlank()) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "Last assembly failed: ${project.errorMessage}\n" +
                        "Fix the problem (or just retry) and assemble again."
                ),
                StudioWidgets.lp(activity, topDp = 12)
            )
        }
        if (project.status == ProjectStatus.COMPLETED && project.finalVideoFileName != null) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "A finished video already exists. Assembling again replaces it " +
                        "with the current scenes."
                ),
                StudioWidgets.lp(activity, topDp = 12)
            )
        }

        val progressBar = ProgressBar(
            activity, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            visibility = if (assembling) View.VISIBLE else View.GONE
        }
        val stageText = StudioWidgets.secondary(
            activity, if (assembling) "Assembling…" else ""
        ).apply {
            visibility = if (assembling) View.VISIBLE else View.GONE
        }
        parent.addView(progressBar, StudioWidgets.lp(activity, topDp = 20))
        parent.addView(stageText, StudioWidgets.lp(activity, topDp = 8))

        val assembleButton = StudioWidgets.primaryButton(
            activity,
            when {
                assembling -> "Assembling…"
                project.status == ProjectStatus.FAILED -> "Try assembling again"
                project.status == ProjectStatus.COMPLETED -> "Assemble again"
                else -> "Assemble video"
            }
        ) { startAssembly(progressBar, stageText) }
        assembleButton.isEnabled = !assembling && scenes.isNotEmpty()
        parent.addView(assembleButton, StudioWidgets.lp(activity, topDp = 16))
        if (scenes.isEmpty()) {
            parent.addView(
                StudioWidgets.caption(
                    activity, "Add at least one scene in the Script step first."
                ),
                StudioWidgets.lp(activity, topDp = 6)
            )
        }
    }

    private fun startAssembly(progressBar: ProgressBar, stageText: TextView) {
        if (assembling) return
        if (project.scenes.isEmpty()) {
            StudioWidgets.toast(activity, "Add at least one scene first.")
            return
        }
        assembling = true
        project.status = ProjectStatus.PROCESSING
        project.errorMessage = null
        saveNow()
        renderStepChips()
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        stageText.visibility = View.VISIBLE
        stageText.text = "Starting assembly…"
        // Re-render so the button disables and labels update; the new
        // progress views are found again below via fresh references.
        renderStep()
        val freshBar = findProgressBar()
        val freshStage = findStageText()

        bg {
            var failure: String? = null
            var finalFile: File? = null
            try {
                finalFile = VideoAssembler.assemble(
                    activity, project, store
                ) { percent, stage ->
                    ui {
                        (freshBar ?: progressBar).progress = percent.coerceIn(0, 100)
                        (freshStage ?: stageText).text = stage
                    }
                }
            } catch (e: VideoAssembler.AssemblyException) {
                failure = e.message ?: "Assembly failed."
            } catch (e: Exception) {
                failure = e.message ?: "Assembly failed on this phone."
            }

            val result = finalFile
            if (result != null && result.exists() && result.length() > 0) {
                project.finalVideoFileName = result.name
                project.status = ProjectStatus.COMPLETED
                project.errorMessage = null
            } else {
                project.status = ProjectStatus.FAILED
                project.errorMessage = failure
                    ?: "Assembly produced no video file."
            }
            // Save even if the user left the screen: the result must
            // not be lost, and the library will show the true status.
            runCatching { store.save(project) }
            assembling = false
            ui {
                if (project.status == ProjectStatus.COMPLETED) {
                    StudioWidgets.toast(activity, "Video assembled. Preview it now.")
                    step = Step.PREVIEW
                    renderStep()
                } else {
                    StudioWidgets.errorDialog(
                        activity, "Assembly failed",
                        project.errorMessage ?: "Assembly failed."
                    )
                    if (step == Step.ASSEMBLE) renderStep()
                    renderStepChips()
                }
            }
        }
    }

    // The Assemble step re-renders when assembly starts (to disable
    // controls), so progress updates target the fresh views. They are
    // located by type inside the content holder; there is exactly one
    // of each on that step.
    private fun findProgressBar(): ProgressBar? {
        if (!::contentHolder.isInitialized) return null
        for (i in 0 until contentHolder.childCount) {
            val child = contentHolder.getChildAt(i)
            if (child is ProgressBar) return child
        }
        return null
    }

    private fun findStageText(): TextView? {
        if (!::contentHolder.isInitialized) return null
        var seenBar = false
        for (i in 0 until contentHolder.childCount) {
            val child = contentHolder.getChildAt(i)
            if (child is ProgressBar) seenBar = true
            else if (seenBar && child is TextView) return child
        }
        return null
    }

    // ================= PREVIEW =================

    private fun renderPreview(parent: LinearLayout) {
        parent.addView(StudioWidgets.eyebrow(activity, "STEP 6 · PREVIEW"), StudioWidgets.lp(activity))
        parent.addView(
            StudioWidgets.screenTitle(activity, "Preview and send"),
            StudioWidgets.lp(activity, topDp = 2)
        )

        val finalFile = project.finalVideoFileName
            ?.let { store.mediaFile(project.id, it) }
            ?.takeIf { it.exists() && it.length() > 0 }

        if (finalFile == null) {
            parent.addView(
                StudioWidgets.noteCard(
                    activity,
                    "No finished video yet. Assemble the video first, then " +
                        "preview and send it from here."
                ),
                StudioWidgets.lp(activity, topDp = 16)
            )
            parent.addView(
                StudioWidgets.primaryButton(activity, "Go to Assemble") {
                    goToStep(Step.ASSEMBLE)
                },
                StudioWidgets.lp(activity, topDp = 14)
            )
            return
        }

        val videoHeight = when (project.format) {
            VideoFormat.VERTICAL_9_16 -> 480
            VideoFormat.WIDE_16_9 -> 220
            VideoFormat.SQUARE_1_1 -> 360
        }
        // TextureView + MediaPlayer, NOT VideoView: VideoView is a
        // SurfaceView, and inside this scrolling step container some
        // phones never present its frames (voice plays over the navy
        // background — seen on device 11 Dec 2026). TextureView
        // composites like a normal view, so frames always show.
        val videoWidth = (videoHeight * project.format.width) / project.format.height
        val textureView = TextureView(activity).apply {
            setBackgroundColor(activity.getColor(R.color.navy_dark))
            isClickable = true
            setOnClickListener {
                val player = previewPlayer ?: return@setOnClickListener
                runCatching {
                    if (player.isPlaying) player.pause() else player.start()
                }
            }
        }
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture, w: Int, h: Int
            ) {
                if (destroyed) return
                releasePreviewPlayer()
                val player = MediaPlayer()
                previewPlayer = player
                runCatching {
                    player.setSurface(Surface(surfaceTexture))
                    player.setDataSource(finalFile.absolutePath)
                    player.isLooping = true
                    player.setOnPreparedListener { it.start() }
                    player.setOnErrorListener { _, _, _ ->
                        StudioWidgets.toast(activity, "This video could not be played.")
                        true
                    }
                    player.prepareAsync()
                }.onFailure {
                    StudioWidgets.toast(activity, "This video could not be played.")
                    releasePreviewPlayer()
                }
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture, w: Int, h: Int
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                releasePreviewPlayer()
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
        parent.addView(
            textureView,
            LinearLayout.LayoutParams(
                StudioWidgets.dp(activity, videoWidth),
                StudioWidgets.dp(activity, videoHeight)
            ).apply {
                topMargin = StudioWidgets.dp(activity, 16)
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )
        parent.addView(
            StudioWidgets.caption(activity, "Tap the video to pause or play."),
            StudioWidgets.lp(activity, topDp = 6)
        )

        val summary = StudioWidgets.card(activity)
        summary.addView(
            StudioWidgets.sectionTitle(
                activity, project.title.ifBlank { "Untitled project" }
            ),
            StudioWidgets.lp(activity)
        )
        summary.addView(
            StudioWidgets.secondary(
                activity,
                "${project.format.label}  ·  ${project.scenes.size} scene(s)  ·  " +
                    "about " + StudioWidgets.formatDuration(project.totalSceneDurationSec()) +
                    "\nLanguage: ${StudioWidgets.languageLabel(project.language)}  ·  " +
                    "Voice: ${project.voiceGender.name.lowercase().replaceFirstChar { it.uppercase() }} " +
                    project.voiceStyle.label
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )
        parent.addView(summary, StudioWidgets.lp(activity, topDp = 16))

        parent.addView(
            StudioWidgets.primaryButton(activity, "Approve & Send to Publishing Queue") {
                runCatching { previewPlayer?.pause() }
                StudioWidgets.showSendToQueueDialog(
                    activity, manager, prefs, project, store
                ) { leave() }
            },
            StudioWidgets.lp(activity, topDp = 18)
        )
        parent.addView(
            StudioWidgets.caption(
                activity,
                "Sending only adds it to the queue. Nothing is published " +
                    "until a Selected post reaches its time."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )

        val exportRow = StudioWidgets.hstack(activity)
        exportRow.addView(
            StudioWidgets.secondaryButton(activity, "Export to gallery") {
                StudioWidgets.exportOnly(activity, finalFile, project)
            },
            StudioWidgets.weightLp(activity)
        )
        exportRow.addView(
            StudioWidgets.secondaryButton(activity, "Share") {
                StudioWidgets.exportAndShare(activity, finalFile, project)
            },
            StudioWidgets.weightLp(activity, leftDp = 12)
        )
        parent.addView(exportRow, StudioWidgets.lp(activity, topDp = 14))

        parent.addView(
            StudioWidgets.ghostButton(activity, "Back to edit") {
                goToStep(Step.SETUP)
            },
            StudioWidgets.lp(activity, topDp = 10)
        )
    }
}
