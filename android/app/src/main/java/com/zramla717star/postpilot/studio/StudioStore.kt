package com.zramla717star.postpilot.studio

import android.content.Context
import android.net.Uri
import com.zramla717star.postpilot.data.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import java.io.File

/**
 * Local persistence for AI Video Studio projects. Same safety rules
 * as QueueStore (Phase 0): atomic writes with a .bak of the last
 * good file, corrupt files quarantined instead of silently wiped,
 * one process-wide lock. Media lives in filesDir/studio/<id>/.
 * Synchronous API — callers use a background thread for IO.
 */
class StudioStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "studio_projects.json")
    private val studioDir = File(appContext.filesDir, "studio")

    fun projectDir(projectId: String): File =
        File(studioDir, projectId).apply { mkdirs() }

    fun mediaFile(projectId: String, fileName: String): File =
        File(projectDir(projectId), File(fileName).name)

    fun loadAll(): List<VideoProject> = synchronized(LOCK) { loadAllLocked() }

    private fun loadAllLocked(): List<VideoProject> {
        parse(file)?.let { return it }
        val backup = AtomicFile.backupFile(file)
        parse(backup)?.let { projects ->
            runCatching {
                AtomicFile.writeAtomically(file, backup.readText(), backupCurrent = false)
            }
            return projects
        }
        quarantineIfCorrupt(file)
        quarantineIfCorrupt(backup)
        return emptyList()
    }

    private fun parse(f: File): List<VideoProject>? {
        if (!f.exists()) return null
        return try {
            val text = f.readText()
            if (text.isBlank()) return emptyList()
            val arr = JSONArray(text)
            (0 until arr.length()).map { VideoProject.fromJson(arr.getJSONObject(it)) }
        } catch (e: JSONException) {
            null
        }
    }

    private fun quarantineIfCorrupt(f: File) {
        if (f.exists() && f.length() > 0 && parse(f) == null) {
            runCatching {
                f.renameTo(File(f.parentFile, f.name + ".corrupt-" + System.currentTimeMillis()))
            }
        }
    }

    private fun saveAllLocked(projects: List<VideoProject>) {
        val arr = JSONArray()
        projects.forEach { arr.put(it.toJson()) }
        AtomicFile.writeAtomically(file, arr.toString())
    }

    /** Insert or replace one project (matched by id). */
    fun save(project: VideoProject) {
        synchronized(LOCK) {
            project.updatedAtMillis = System.currentTimeMillis()
            val all = loadAllLocked().toMutableList()
            val idx = all.indexOfFirst { it.id == project.id }
            if (idx >= 0) all[idx] = project else all.add(0, project)
            saveAllLocked(all)
        }
    }

    fun find(projectId: String): VideoProject? =
        loadAll().firstOrNull { it.id == projectId }

    /** Deletes the project record and its whole media directory. */
    fun delete(projectId: String) {
        synchronized(LOCK) {
            saveAllLocked(loadAllLocked().filterNot { it.id == projectId })
        }
        runCatching { File(studioDir, projectId).deleteRecursively() }
    }

    /**
     * Copies a picked image into the project dir. Returns the stored
     * file name, or null when the copy failed (caller shows an error;
     * never fail silently — the v1.2.6 picker lesson).
     */
    fun importImage(projectId: String, uri: Uri): String? {
        val name = "img_" + System.currentTimeMillis() + "_" +
            (0..9999).random() + ".jpg"
        val dest = mediaFile(projectId, name)
        return try {
            val input = appContext.contentResolver.openInputStream(uri) ?: return null
            input.use { stream ->
                dest.outputStream().use { out -> stream.copyTo(out) }
            }
            if (dest.length() == 0L) {
                dest.delete()
                null
            } else name
        } catch (e: Exception) {
            runCatching { dest.delete() }
            null
        }
    }

    companion object {
        private val LOCK = Any()
    }
}
