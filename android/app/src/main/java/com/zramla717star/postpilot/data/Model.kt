package com.zramla717star.postpilot.data

import org.json.JSONArray
import org.json.JSONObject

/** Post type: one video file, or 1-35 public photo URLs. */
enum class PostType { VIDEO, PICTURES }

/** Queue selection. Only SELECTED posts are ever published. */
enum class Selection { PREPARED, SELECTED, SKIPPED }

/** Publish outcome stored on the queue item. */
enum class PublishState { NONE, QUEUED, PUBLISHING, POSTED, FAILED }

data class QueueItem(
    val id: String,
    val postType: PostType,
    val caption: String,
    val hashtags: String,
    /** Video: file name inside the app-private videos dir. Pictures: unused. */
    val videoFileName: String? = null,
    /** Pictures: public URLs, all on the verified Pages domain. */
    val photoUrls: List<String> = emptyList(),
    /** Epoch millis of the scheduled local time. */
    val scheduledAtMillis: Long,
    val selection: Selection = Selection.PREPARED,
    val publishState: PublishState = PublishState.NONE,
    val publishId: String? = null,
    val publishStatus: String? = null,
    val privacyLevel: String? = null,
    /** Compose-screen choices (v1.0.9, audit UX). Interaction
     *  toggles default OFF (allow* = false -> disable_* = true
     *  in post_info); disclosure defaults OFF. Old items saved
     *  before v1.0.9 read back as all-false. */
    val allowComment: Boolean = false,
    val allowDuet: Boolean = false,
    val allowStitch: Boolean = false,
    val disclosureOn: Boolean = false,
    val disclosureYourBrand: Boolean = false,
    val disclosureBranded: Boolean = false,
    val errorCode: String? = null,
    /** TikTok's own error message for a failed post (from TikTok's
     *  error.message, truncated to 200 chars) — shown on the Queue
     *  card and in History. Never a token, code, key or secret. */
    val errorMessage: String? = null,
    /** Transient-failure retries used by the posting service (max 1). */
    val attempts: Int = 0,
    /** Earliest epoch millis the next publish attempt may run.
     *  0 = use scheduledAtMillis (normal schedule). Set to a future
     *  time for the one automatic transient retry, and to "now" by
     *  an explicit manual Retry. Old queue.json files without this
     *  field read back as 0, so existing queues keep working. */
    val nextAttemptAtMillis: Long = 0,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("postType", postType.name)
        put("caption", caption)
        put("hashtags", hashtags)
        put("videoFileName", videoFileName)
        put("photoUrls", JSONArray(photoUrls))
        put("scheduledAtMillis", scheduledAtMillis)
        put("selection", selection.name)
        put("publishState", publishState.name)
        put("publishId", publishId)
        put("publishStatus", publishStatus)
        put("privacyLevel", privacyLevel)
        put("allowComment", allowComment)
        put("allowDuet", allowDuet)
        put("allowStitch", allowStitch)
        put("disclosureOn", disclosureOn)
        put("disclosureYourBrand", disclosureYourBrand)
        put("disclosureBranded", disclosureBranded)
        put("errorCode", errorCode)
        put("errorMessage", errorMessage)
        put("attempts", attempts)
        put("nextAttemptAtMillis", nextAttemptAtMillis)
        put("createdAtMillis", createdAtMillis)
    }

    companion object {
        fun fromJson(o: JSONObject): QueueItem = QueueItem(
            id = o.optString("id"),
            postType = PostType.valueOf(o.optString("postType", "VIDEO")),
            caption = o.optString("caption"),
            hashtags = o.optString("hashtags"),
            videoFileName = o.optString("videoFileName").ifEmpty { null },
            photoUrls = (0 until o.optJSONArray("photoUrls")?.length().orZero())
                .map { o.optJSONArray("photoUrls")!!.optString(it) },
            scheduledAtMillis = o.optLong("scheduledAtMillis"),
            selection = Selection.valueOf(o.optString("selection", "PREPARED")),
            publishState = PublishState.valueOf(o.optString("publishState", "NONE")),
            publishId = o.optString("publishId").ifEmpty { null },
            publishStatus = o.optString("publishStatus").ifEmpty { null },
            privacyLevel = o.optString("privacyLevel").ifEmpty { null },
            allowComment = o.optBoolean("allowComment", false),
            allowDuet = o.optBoolean("allowDuet", false),
            allowStitch = o.optBoolean("allowStitch", false),
            disclosureOn = o.optBoolean("disclosureOn", false),
            disclosureYourBrand = o.optBoolean("disclosureYourBrand", false),
            disclosureBranded = o.optBoolean("disclosureBranded", false),
            errorCode = o.optString("errorCode").ifEmpty { null },
            errorMessage = o.optString("errorMessage").ifEmpty { null },
            attempts = o.optInt("attempts", 0),
            nextAttemptAtMillis = o.optLong("nextAttemptAtMillis", 0),
            createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
        )

        private fun Int?.orZero(): Int = this ?: 0
    }
}

/** Daily quotas, mirroring the web app: 5 videos AND 5 picture posts per day. */
object Quotas {
    const val MAX_VIDEOS_PER_DAY = 5
    const val MAX_PICTURES_PER_DAY = 5
}
