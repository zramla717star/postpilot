package com.zramla717star.postpilot.data

import org.json.JSONObject

/** Creator info from /v2/post/publish/creator_info/query/ —
 *  the account a post will go to, its privacy options, and which
 *  interactions TikTok has disabled for it. */
data class CreatorInfo(
    val nickname: String?,
    val privacyOptions: List<String>,
    val commentDisabled: Boolean,
    val duetDisabled: Boolean,
    val stitchDisabled: Boolean
)

/** The compose (Add post) screen's choices, before saving. All
 *  toggles default OFF — the user must turn them on by hand. */
data class ComposeSettings(
    val privacySelected: String? = null,
    val allowComment: Boolean = false,
    val allowDuet: Boolean = false,
    val allowStitch: Boolean = false,
    val disclosureOn: Boolean = false,
    val yourBrand: Boolean = false,
    val brandedContent: Boolean = false
)

/**
 * Pure compose-screen logic for the TikTok Content Posting API
 * audit (Content Sharing Guidelines, Required UX Implementation):
 * the creator's nickname must be shown, Privacy Status must be
 * chosen by the user with NO default, interaction toggles start
 * OFF, the Music Usage Confirmation must be shown, and the Content
 * Disclosure setting must be offered. No Android classes here, so
 * the JVM harness can test this logic directly.
 *
 * Posting itself is unchanged: a post only goes out when the user
 * marks it Selected and its time arrives, and the privacy level
 * that will actually be sent is stored on the saved item.
 */
object Compose {
    /** Fallback privacy options when creator_info cannot be
     *  fetched (offline / expired token). The publish step still
     *  re-checks creator_info and falls back safely. */
    val STANDARD_PRIVACY_OPTIONS = listOf(
        "PUBLIC_TO_EVERYONE",
        "MUTUAL_FOLLOW_FRIENDS",
        "FOLLOWER_OF_CREATOR",
        "SELF_ONLY"
    )

    /** Exact declaration shown on the Add-post screen before saving. */
    const val MUSIC_CONFIRMATION_TEXT =
        "By posting, you agree to TikTok's Music Usage Confirmation and that your sound selection is authorized for commercial use."

    /** Shown when the user picks a public level while unaudited;
     *  the post is still saved, but as SELF_ONLY. */
    const val UNAUDITED_PRIVACY_WARNING =
        "Audit se pehle sirf Only me chalega — TikTok abhi public post rokta hai"

    /** Shown (and saving blocked) when disclosure is ON but neither
     *  brand checkbox is chosen. */
    const val DISCLOSURE_REQUIRED_NOTE =
        "You need to indicate whether your content is your brand or branded content before posting."

    /** Shown (and saving blocked) when Branded content is checked
     *  while the app is unaudited — branded posts cannot be private. */
    const val BRANDED_UNAUDITED_NOTE =
        "Branded content needs public posting, which needs the TikTok audit first."

    /** Shown when Branded content is checked. */
    const val BRANDED_LABEL_NOTE_1 = "Your photo/video will be labelled as a Paid Partnership"
    const val BRANDED_LABEL_NOTE_2 = "Your photo/video will also be labelled as Promotional content"

    const val NO_PRIVACY_NOTE = "Choose a Privacy Status before saving."
    const val POSTING_AS_UNKNOWN = "Posting as: (could not load — check connection)"

    fun parseCreatorInfo(data: JSONObject): CreatorInfo {
        val optionsJson = data.optJSONArray("privacy_level_options")
        val options = (0 until (optionsJson?.length() ?: 0))
            .map { optionsJson!!.optString(it) }
            .filter { it.isNotEmpty() }
        return CreatorInfo(
            nickname = data.optString("creator_nickname").ifEmpty { null },
            privacyOptions = options,
            commentDisabled = data.optBoolean("comment_disabled", false),
            duetDisabled = data.optBoolean("duet_disabled", false),
            stitchDisabled = data.optBoolean("stitch_disabled", false)
        )
    }

    /** Friendly label for a privacy level; unknown values pass through. */
    fun privacyDisplayName(level: String): String = when (level) {
        "PUBLIC_TO_EVERYONE" -> "Everyone"
        "MUTUAL_FOLLOW_FRIENDS" -> "Friends"
        "FOLLOWER_OF_CREATOR" -> "Followers"
        "SELF_ONLY" -> "Only me"
        else -> level
    }

    /** The privacy level that will actually be sent for a saved
     *  post. Null when the user has not chosen one yet. While
     *  unaudited only SELF_ONLY can publish, so any other choice
     *  is saved as SELF_ONLY (the visible selection is kept on
     *  screen, and the warning explains it). */
    fun effectivePrivacyLevel(selected: String?, auditPassed: Boolean): String? {
        if (selected.isNullOrBlank()) return null
        if (!auditPassed) return "SELF_ONLY"
        return selected
    }

    /** Warning shown when the user picks a non-private level while
     *  unaudited; null otherwise. */
    fun unauditedPrivacyWarning(selected: String?, auditPassed: Boolean): String? {
        if (selected.isNullOrBlank() || auditPassed) return null
        if (selected == "SELF_ONLY") return null
        return UNAUDITED_PRIVACY_WARNING
    }

    /** Why the post cannot be saved yet, or null when saving is
     *  allowed. Checked in this order: privacy selection, then
     *  disclosure, then branded-while-unaudited. */
    fun saveBlockedReason(s: ComposeSettings, auditPassed: Boolean): String? {
        if (s.privacySelected.isNullOrBlank()) return NO_PRIVACY_NOTE
        if (s.disclosureOn && !s.yourBrand && !s.brandedContent) return DISCLOSURE_REQUIRED_NOTE
        if (s.brandedContent && !auditPassed) return BRANDED_UNAUDITED_NOTE
        return null
    }
}
