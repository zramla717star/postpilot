package com.zramla717star.postpilot.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.util.Calendar

/**
 * Local JSON queue store (app-private files dir, no cloud).
 * All methods are synchronous — callers must use a background
 * thread (the app does all store IO off the main thread).
 *
 * Phase 0 hardening:
 * - Writes are atomic (temp file + fsync + rename) with the previous
 *   contents kept as queue.json.bak, so a crash mid-write can never
 *   corrupt or lose the queue.
 * - If queue.json is unreadable, the backup is loaded and restored
 *   instead of silently returning an empty queue. If both are
 *   unparseable, the corrupt files are renamed aside (never silently
 *   deleted) so the data can still be recovered by hand.
 * - One process-wide lock: QueueManager, PostService, the sweeper
 *   and rescheduleAll each create their own QueueStore, so an
 *   instance lock could not prevent lost updates between them.
 * The JSON format is unchanged apart from the optional
 * nextAttemptAtMillis field, which old files simply lack.
 */
class QueueStore(context: Context) {
    private val file = File(context.filesDir, "queue.json")

    fun loadAll(): List<QueueItem> = synchronized(LOCK) { loadAllLocked() }

    private fun loadAllLocked(): List<QueueItem> {
        parse(file)?.let { return it }
        val backup = AtomicFile.backupFile(file)
        parse(backup)?.let { items ->
            // Restore the main file from the last good backup without
            // overwriting the backup with the corrupt contents.
            runCatching {
                AtomicFile.writeAtomically(file, backup.readText(), backupCurrent = false)
            }
            return items
        }
        // Nothing readable. Preserve any corrupt bytes for manual
        // recovery instead of letting the next save overwrite them.
        quarantineIfCorrupt(file)
        quarantineIfCorrupt(backup)
        return emptyList()
    }

    /** Parsed items, or null if the file is missing or unparseable. */
    private fun parse(f: File): List<QueueItem>? {
        if (!f.exists()) return null
        return try {
            val text = f.readText()
            if (text.isBlank()) return emptyList()
            val arr = JSONArray(text)
            (0 until arr.length()).map { QueueItem.fromJson(arr.getJSONObject(it)) }
        } catch (e: JSONException) {
            null
        } catch (e: IllegalArgumentException) {
            null // e.g. an unknown enum value in a damaged file
        } catch (e: Exception) {
            null // unreadable right now; backup path decides
        }
    }

    private fun quarantineIfCorrupt(f: File) {
        if (!f.exists() || f.length() == 0L) return
        if (parse(f) != null) return
        val aside = File(f.parentFile, f.name + ".corrupt-" + System.currentTimeMillis())
        runCatching { f.renameTo(aside) }
    }

    fun saveAll(items: List<QueueItem>) = synchronized(LOCK) { saveAllLocked(items) }

    private fun saveAllLocked(items: List<QueueItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        AtomicFile.writeAtomically(file, arr.toString())
    }

    fun add(item: QueueItem) = synchronized(LOCK) {
        saveAllLocked(loadAllLocked() + item)
    }

    fun update(item: QueueItem) = synchronized(LOCK) {
        saveAllLocked(loadAllLocked().map { if (it.id == item.id) item else it })
    }

    fun delete(id: String) = synchronized(LOCK) {
        saveAllLocked(loadAllLocked().filterNot { it.id == id })
    }

    /** Items scheduled on the same calendar day as [dayMillis]. */
    fun itemsForDay(items: List<QueueItem>, dayMillis: Long): List<QueueItem> {
        val cal = Calendar.getInstance().apply { timeInMillis = dayMillis }
        val y = cal.get(Calendar.YEAR)
        val d = cal.get(Calendar.DAY_OF_YEAR)
        return items.filter {
            val c = Calendar.getInstance().apply { timeInMillis = it.scheduledAtMillis }
            c.get(Calendar.YEAR) == y && c.get(Calendar.DAY_OF_YEAR) == d
        }
    }

    /** How many of today's slots of [type] are already used. */
    fun countForDay(items: List<QueueItem>, dayMillis: Long, type: PostType): Int =
        itemsForDay(items, dayMillis).count { it.postType == type }

    companion object {
        private val LOCK = Any()
    }
}
