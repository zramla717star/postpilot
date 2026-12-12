package com.zramla717star.postpilot.data

/**
 * Caption + hashtag idea helper (master-virality, applied lightly).
 * Local only: no network, no auto-posting, never changes quotas or
 * the posting flow. It only suggests words the owner can accept,
 * edit or ignore.
 *
 * Rules borrowed from the skill: hook leads with a concrete payoff
 * in the first ~8 words; one clear idea per caption; 3-5 specific
 * hashtags, never #fyp / #viral / #explorepage; no invented numbers
 * (placeholders are flagged, never filled in).
 */
object CaptionIdeas {

    data class Idea(val caption: String, val hashtags: List<String>, val note: String)

    /** Build 3 hook-style caption ideas from the owner's own topic line. */
    fun ideasFor(topic: String): List<Idea> {
        val t = topic.trim().ifEmpty { "this story" }
        return listOf(
            Idea(
                caption = "Nobody tells you this about $t, but it changes everything.",
                hashtags = listOf("#HiddenHistory", "#AmericanHistory", "#DidYouKnow"),
                note = "Curiosity hook — payoff promised in the first line."
            ),
            Idea(
                caption = "The day $t happened, history turned. Here is what really went down.",
                hashtags = listOf("#HistoryTok", "#OnThisDay", "#LearnOnTikTok"),
                note = "Payoff-first hook — a date and a promise, no clickbait."
            ),
            Idea(
                caption = "3 things about $t they never taught you in school.",
                hashtags = listOf("#HistoryFacts", "#HiddenHistory", "#Education"),
                note = "List hook — works when the video really shows 3 things."
            )
        )
    }

    /** Hashtag chips for the Add-post screen. Specific, searchable, no filler. */
    val SUGGESTED_HASHTAGS = listOf(
        "#HiddenHistory", "#AmericanHistory", "#HistoryTok",
        "#OnThisDay", "#DidYouKnow", "#LearnOnTikTok", "#HistoryFacts"
    )
}
