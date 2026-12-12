package com.zramla717star.postpilot.data

/**
 * Pure publish/retry/cleanup rules (Phase 0 stabilization).
 * Kept free of Android APIs so the logic can be unit-tested on the JVM.
 */
object PublishPolicy {

    /** Earliest time the next attempt may run. A manual Retry sets
     *  nextAttemptAtMillis to "now" (explicit user action); the one
     *  automatic transient retry sets it 5 minutes ahead. Otherwise
     *  the scheduled time rules. */
    fun effectiveAttemptAtMillis(item: QueueItem): Long =
        if (item.nextAttemptAtMillis > 0) item.nextAttemptAtMillis
        else item.scheduledAtMillis

    fun isDue(item: QueueItem, nowMillis: Long): Boolean =
        effectiveAttemptAtMillis(item) <= nowMillis

    /**
     * Automatic publishing (alarm, sweeper, boot/reopen catch-up) is
     * allowed only for a Selected post that is due and has not
     * reached a terminal state. FAILED posts are never auto-retried:
     * only the user's manual Retry can run them again. PUBLISHING
     * posts are never started twice.
     */
    fun canAutoPublish(item: QueueItem, nowMillis: Long): Boolean =
        item.selection == Selection.SELECTED &&
            (item.publishState == PublishState.NONE ||
                item.publishState == PublishState.QUEUED) &&
            isDue(item, nowMillis)

    /** The 15-minute sweeper uses exactly the auto-publish rule. */
    fun sweeperEligible(item: QueueItem, nowMillis: Long): Boolean =
        canAutoPublish(item, nowMillis)

    /** One automatic retry for transient failures, then stop. */
    fun shouldAutoRetryTransient(attemptsUsed: Int): Boolean = attemptsUsed < 1

    /**
     * A copied video file may be deleted only when this post is done
     * with it (posted, or being deleted by the user), it is not
     * currently uploading, and no other unfinished post (pending,
     * scheduled, publishing or failed-awaiting-manual-retry) still
     * references the same file.
     */
    fun canCleanupMedia(item: QueueItem, otherItems: List<QueueItem>): Boolean {
        val name = item.videoFileName ?: return false
        if (item.publishState == PublishState.PUBLISHING) return false
        return otherItems.none {
            it.id != item.id &&
                it.videoFileName == name &&
                it.publishState != PublishState.POSTED
        }
    }
}
