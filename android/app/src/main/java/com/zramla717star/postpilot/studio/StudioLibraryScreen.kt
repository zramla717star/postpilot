package com.zramla717star.postpilot.studio

import android.app.Activity
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.ui.QueueManager

/**
 * AI Video Studio library: every project on this phone, grouped by
 * status. Tapping a card swaps this screen's container to the
 * project workflow; Back from the project returns here refreshed.
 * Projects are loaded on a background thread and rendered on main.
 */
class StudioLibraryScreen(
    private val activity: Activity,
    private val manager: QueueManager,
    private val prefs: SecurePrefs,
    private val pickImages: ((List<Uri>) -> Unit) -> Unit,
    private val onBack: () -> Unit
) {
    private val store = StudioStore(activity)
    private lateinit var container: FrameLayout
    private var projectScreen: StudioProjectScreen? = null

    @Volatile
    private var destroyed = false

    fun create(): View {
        container = FrameLayout(activity).apply {
            setBackgroundColor(activity.getColor(R.color.ground))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        showLibrary()
        return container
    }

    fun destroy() {
        destroyed = true
        projectScreen?.destroy()
        projectScreen = null
    }

    private fun ui(block: () -> Unit) {
        activity.runOnUiThread {
            if (!destroyed && !activity.isFinishing) block()
        }
    }

    // ---- Library list ----

    private fun showLibrary() {
        projectScreen?.destroy()
        projectScreen = null

        val content = StudioWidgets.vstack(activity)
        val pad = StudioWidgets.dp(activity, 20)
        content.setPadding(pad, StudioWidgets.dp(activity, 12), pad, StudioWidgets.dp(activity, 28))

        val backRow = StudioWidgets.hstack(activity)
        backRow.addView(
            StudioWidgets.smallGhost(activity, "← Back") { onBack() },
            StudioWidgets.wrapLp(activity)
        )
        content.addView(backRow, StudioWidgets.lp(activity))
        content.addView(
            StudioWidgets.eyebrow(activity, "AI VIDEO STUDIO"),
            StudioWidgets.lp(activity, topDp = 4)
        )
        content.addView(
            StudioWidgets.screenTitle(activity, "Video Studio"),
            StudioWidgets.lp(activity, topDp = 2)
        )
        content.addView(
            StudioWidgets.secondary(
                activity,
                "Make a video here, then send it to the publishing queue. " +
                    "Projects stay on this phone."
            ),
            StudioWidgets.lp(activity, topDp = 6)
        )
        content.addView(
            StudioWidgets.primaryButton(activity, "New project") { createProject() },
            StudioWidgets.lp(activity, topDp = 16)
        )

        val listHolder = StudioWidgets.vstack(activity)
        listHolder.addView(
            StudioWidgets.secondary(activity, "Loading projects…"),
            StudioWidgets.lp(activity, topDp = 20)
        )
        content.addView(listHolder, StudioWidgets.lp(activity))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(content)
        }
        container.removeAllViews()
        container.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        Thread {
            val projects = runCatching { store.loadAll() }.getOrDefault(emptyList())
            ui { renderSections(listHolder, projects) }
        }.start()
    }

    private fun renderSections(holder: LinearLayout, projects: List<VideoProject>) {
        holder.removeAllViews()
        if (projects.isEmpty()) {
            holder.addView(
                StudioWidgets.noteCard(
                    activity,
                    "No projects yet. Tap \"New project\" to start your first video."
                ),
                StudioWidgets.lp(activity, topDp = 20)
            )
            return
        }
        val sorted = projects.sortedByDescending { it.updatedAtMillis }
        val sections = listOf(
            ProjectStatus.DRAFT to "Draft Projects",
            ProjectStatus.PROCESSING to "Processing",
            ProjectStatus.COMPLETED to "Completed Videos",
            ProjectStatus.FAILED to "Failed Projects"
        )
        for ((status, title) in sections) {
            val inSection = sorted.filter { it.status == status }
            if (inSection.isEmpty()) continue
            holder.addView(
                StudioWidgets.sectionTitle(activity, title),
                StudioWidgets.lp(activity, topDp = 24)
            )
            for (project in inSection) {
                holder.addView(projectCard(project), StudioWidgets.lp(activity, topDp = 12))
            }
        }
    }

    private fun projectCard(project: VideoProject): View {
        val card = StudioWidgets.card(activity)

        val titleRow = StudioWidgets.hstack(activity)
        titleRow.addView(
            StudioWidgets.sectionTitle(activity, project.title.ifBlank { "Untitled" }),
            StudioWidgets.weightLp(activity)
        )
        titleRow.addView(
            StudioWidgets.statusChip(activity, project.status),
            StudioWidgets.wrapLp(activity, leftDp = 8)
        )
        card.addView(titleRow, StudioWidgets.lp(activity))

        val meta = buildString {
            append(project.format.label)
            append("  ·  ")
            append(project.scenes.size)
            append(if (project.scenes.size == 1) " scene" else " scenes")
            append("  ·  ")
            append(StudioWidgets.formatDuration(project.totalSceneDurationSec()))
            append("\nUpdated ")
            append(StudioWidgets.formatDate(project.updatedAtMillis))
        }
        card.addView(
            StudioWidgets.secondary(activity, meta),
            StudioWidgets.lp(activity, topDp = 6)
        )

        if (project.status == ProjectStatus.FAILED) {
            val error = project.errorMessage
            if (!error.isNullOrBlank()) {
                card.addView(
                    StudioWidgets.secondary(activity, error).apply {
                        setTextColor(activity.getColor(R.color.danger))
                    },
                    StudioWidgets.lp(activity, topDp = 6)
                )
            }
        }

        val finalFile = project.finalVideoFileName?.let { store.mediaFile(project.id, it) }
        val hasFinal = project.status == ProjectStatus.COMPLETED &&
            finalFile != null && finalFile.exists() && finalFile.length() > 0

        val row1 = StudioWidgets.hstack(activity)
        row1.addView(
            StudioWidgets.smallSecondary(activity, "Open") { openProject(project) },
            StudioWidgets.weightLp(activity)
        )
        if (hasFinal && finalFile != null) {
            row1.addView(
                StudioWidgets.smallGhost(activity, "Preview") {
                    StudioWidgets.previewVideoDialog(
                        activity, finalFile,
                        project.title.ifBlank { "Video preview" }
                    )
                },
                StudioWidgets.weightLp(activity, leftDp = 8)
            )
        }
        card.addView(row1, StudioWidgets.lp(activity, topDp = 12))

        if (hasFinal && finalFile != null) {
            val row2 = StudioWidgets.hstack(activity)
            row2.addView(
                StudioWidgets.smallGhost(activity, "Export") {
                    StudioWidgets.exportOnly(activity, finalFile, project)
                },
                StudioWidgets.weightLp(activity)
            )
            row2.addView(
                StudioWidgets.smallGhost(activity, "Share") {
                    StudioWidgets.exportAndShare(activity, finalFile, project)
                },
                StudioWidgets.weightLp(activity, leftDp = 8)
            )
            card.addView(row2, StudioWidgets.lp(activity, topDp = 8))
            card.addView(
                StudioWidgets.secondaryButton(activity, "Send to Publishing Queue") {
                    StudioWidgets.showSendToQueueDialog(
                        activity, manager, prefs, project, store
                    ) { showLibrary() }
                },
                StudioWidgets.lp(activity, topDp = 8)
            )
        }

        card.addView(
            StudioWidgets.smallDanger(activity, "Delete project") {
                StudioWidgets.confirmDialog(
                    activity,
                    "Delete this project?",
                    "\"${project.title.ifBlank { "Untitled" }}\" and all its " +
                        "images, voice files and video will be deleted from this phone.",
                    "Delete"
                ) {
                    Thread {
                        runCatching { store.delete(project.id) }
                        ui {
                            StudioWidgets.toast(activity, "Project deleted.")
                            showLibrary()
                        }
                    }.start()
                }
            },
            StudioWidgets.lp(activity, topDp = 8)
        )

        card.isClickable = true
        card.isFocusable = true
        card.setOnClickListener { openProject(project) }
        return card
    }

    // ---- Navigation ----

    private fun createProject() {
        val project = VideoProject()
        Thread {
            runCatching { store.save(project) }
            ui { openProject(project) }
        }.start()
    }

    private fun openProject(project: VideoProject) {
        val screen = StudioProjectScreen(
            activity, manager, prefs, pickImages, project, store
        ) { showLibrary() }
        projectScreen = screen
        container.removeAllViews()
        container.addView(
            screen.create(),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }
}
