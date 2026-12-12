package com.zramla717star.postpilot.studio

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * AI Video Studio data model (Phase 2). Projects live only on this
 * phone: one JSON file (studio_projects.json, atomic writes via
 * AtomicFile like the queue) plus media files in app-private
 * storage under filesDir/studio/<projectId>/. There is no backend
 * and no cloud storage; nothing here pretends otherwise.
 */

enum class ProjectStatus { DRAFT, PROCESSING, COMPLETED, FAILED }

enum class VideoFormat(val label: String, val width: Int, val height: Int) {
    VERTICAL_9_16("9:16 Vertical", 1080, 1920),
    WIDE_16_9("16:9 Wide", 1920, 1080),
    SQUARE_1_1("1:1 Square", 1080, 1080)
}

enum class VoiceGender { FEMALE, MALE }

enum class VoiceStyle(val label: String, val rate: Float, val pitchShift: Float) {
    NATURAL("Natural", 1.0f, 1.0f),
    ENERGETIC("Energetic", 1.12f, 1.06f),
    CALM("Calm", 0.92f, 0.96f),
    PROFESSIONAL("Professional", 0.98f, 0.98f),
    STORYTELLING("Storytelling", 0.95f, 1.02f)
}

/** One storyboard scene: a narration line, its visual, its voice. */
data class Scene(
    val id: String = UUID.randomUUID().toString(),
    /** Spoken line for this scene (script text). */
    var narration: String = "",
    /** Prompt describing the visual for this scene (editable). */
    var visualPrompt: String = "",
    /** Image file name inside the project dir, or null. */
    var imageFileName: String? = null,
    /** True when imageFileName came from an AI image provider. */
    var imageFromAi: Boolean = false,
    /** AI-generated scene video file name, when a video provider made one. */
    var videoFileName: String? = null,
    /** Voice audio file name inside the project dir, or null. */
    var voiceFileName: String? = null,
    /** Measured voice duration; 0 when no voice yet. */
    var voiceDurationMs: Long = 0,
    /** Minimum on-screen duration chosen by the user, seconds. */
    var durationSec: Double = 4.0,
    /** Manual image focus (0=left/top, 0.5=centre, 1=right/bottom)
     *  used by the assembler's centre-crop positioning. */
    var focusX: Double = 0.5,
    var focusY: Double = 0.5
) {
    /** How long the scene stays on screen in the assembled video:
     *  at least the user's duration, and long enough for the voice
     *  line plus a short breath. */
    fun effectiveDurationSec(): Double {
        val voiceSec = if (voiceDurationMs > 0) voiceDurationMs / 1000.0 + 0.35 else 0.0
        return maxOf(durationSec, voiceSec, 1.5)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("narration", narration)
        put("visualPrompt", visualPrompt)
        put("imageFileName", imageFileName)
        put("imageFromAi", imageFromAi)
        put("videoFileName", videoFileName)
        put("voiceFileName", voiceFileName)
        put("voiceDurationMs", voiceDurationMs)
        put("durationSec", durationSec)
        put("focusX", focusX)
        put("focusY", focusY)
    }

    companion object {
        fun fromJson(o: JSONObject): Scene = Scene(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            narration = o.optString("narration"),
            visualPrompt = o.optString("visualPrompt"),
            imageFileName = o.optString("imageFileName").ifEmpty { null },
            imageFromAi = o.optBoolean("imageFromAi", false),
            videoFileName = o.optString("videoFileName").ifEmpty { null },
            voiceFileName = o.optString("voiceFileName").ifEmpty { null },
            voiceDurationMs = o.optLong("voiceDurationMs", 0),
            durationSec = o.optDouble("durationSec", 4.0),
            focusX = o.optDouble("focusX", 0.5).coerceIn(0.0, 1.0),
            focusY = o.optDouble("focusY", 0.5).coerceIn(0.0, 1.0)
        )
    }
}

data class VideoProject(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "",
    var topic: String = "",
    var description: String = "",
    var format: VideoFormat = VideoFormat.VERTICAL_9_16,
    var targetDurationSec: Int = 30,
    /** BCP-47-ish language tag, e.g. "en", "ur", "en-US". */
    var language: String = "en",
    var voiceGender: VoiceGender = VoiceGender.FEMALE,
    var voiceStyle: VoiceStyle = VoiceStyle.NATURAL,
    /** Character/product/visual consistency notes, fed to providers. */
    var consistencyNotes: String = "",
    /** Uploaded product image file names inside the project dir. */
    val productImages: MutableList<String> = mutableListOf(),
    val scenes: MutableList<Scene> = mutableListOf(),
    var hook: String = "",
    var callToAction: String = "",
    var status: ProjectStatus = ProjectStatus.DRAFT,
    /** Assembled MP4 file name inside the project dir, or null. */
    var finalVideoFileName: String? = null,
    var errorMessage: String? = null,
    /** Draft caption/hashtags for Send to Publishing Queue. */
    var caption: String = "",
    var hashtags: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    var updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun totalSceneDurationSec(): Double = scenes.sumOf { it.effectiveDurationSec() }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("topic", topic)
        put("description", description)
        put("format", format.name)
        put("targetDurationSec", targetDurationSec)
        put("language", language)
        put("voiceGender", voiceGender.name)
        put("voiceStyle", voiceStyle.name)
        put("consistencyNotes", consistencyNotes)
        put("productImages", JSONArray(productImages))
        put("scenes", JSONArray().apply { scenes.forEach { put(it.toJson()) } })
        put("hook", hook)
        put("callToAction", callToAction)
        put("status", status.name)
        put("finalVideoFileName", finalVideoFileName)
        put("errorMessage", errorMessage)
        put("caption", caption)
        put("hashtags", hashtags)
        put("createdAtMillis", createdAtMillis)
        put("updatedAtMillis", updatedAtMillis)
    }

    companion object {
        fun fromJson(o: JSONObject): VideoProject {
            val p = VideoProject(
                id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                title = o.optString("title"),
                topic = o.optString("topic"),
                description = o.optString("description"),
                format = runCatching {
                    VideoFormat.valueOf(o.optString("format", "VERTICAL_9_16"))
                }.getOrDefault(VideoFormat.VERTICAL_9_16),
                targetDurationSec = o.optInt("targetDurationSec", 30),
                language = o.optString("language", "en"),
                voiceGender = runCatching {
                    VoiceGender.valueOf(o.optString("voiceGender", "FEMALE"))
                }.getOrDefault(VoiceGender.FEMALE),
                voiceStyle = runCatching {
                    VoiceStyle.valueOf(o.optString("voiceStyle", "NATURAL"))
                }.getOrDefault(VoiceStyle.NATURAL),
                consistencyNotes = o.optString("consistencyNotes"),
                hook = o.optString("hook"),
                callToAction = o.optString("callToAction"),
                status = runCatching {
                    ProjectStatus.valueOf(o.optString("status", "DRAFT"))
                }.getOrDefault(ProjectStatus.DRAFT),
                finalVideoFileName = o.optString("finalVideoFileName").ifEmpty { null },
                errorMessage = o.optString("errorMessage").ifEmpty { null },
                caption = o.optString("caption"),
                hashtags = o.optString("hashtags"),
                createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis()),
                updatedAtMillis = o.optLong("updatedAtMillis", System.currentTimeMillis())
            )
            o.optJSONArray("productImages")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }
                    ?.let { p.productImages.add(it) }
            }
            o.optJSONArray("scenes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { p.scenes.add(Scene.fromJson(it)) }
                }
            }
            return p
        }
    }
}
