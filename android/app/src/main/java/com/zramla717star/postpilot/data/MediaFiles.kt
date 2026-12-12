package com.zramla717star.postpilot.data

import android.content.Context
import java.io.File

/**
 * Safe cleanup of copied video files (Phase 0). A file is deleted
 * only when [PublishPolicy.canCleanupMedia] allows it: the post is
 * posted or user-deleted, not currently uploading, and no other
 * unfinished post references the same file. Failed posts keep their
 * file so manual Retry can upload it. Call on a background thread.
 */
object MediaFiles {

    fun cleanupVideoIfUnused(context: Context, store: QueueStore, item: QueueItem) {
        val name = item.videoFileName ?: return
        // Only a plain file name inside the videos dir is ever touched.
        if (name.contains('/') || name.contains('\\') || name == "..") return
        val others = store.loadAll().filter { it.id != item.id }
        if (!PublishPolicy.canCleanupMedia(item, others)) return
        runCatching { File(File(context.filesDir, "videos"), name).delete() }
    }
}
