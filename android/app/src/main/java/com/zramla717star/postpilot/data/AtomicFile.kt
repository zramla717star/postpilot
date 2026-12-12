package com.zramla717star.postpilot.data

import java.io.File
import java.io.FileOutputStream

/**
 * Crash-safe text file writes (Phase 0): write to a temp file in the
 * same directory, fsync, keep the previous contents as "<name>.bak",
 * then rename over the target. A crash at any point leaves either
 * the old file or the new file intact — never a half-written one.
 * Pure java.io so it can be unit-tested on the JVM.
 */
object AtomicFile {

    fun backupFile(file: File): File = File(file.parentFile, file.name + ".bak")

    /**
     * Atomically replace [file] with [text]. When [backupCurrent] is
     * true and [file] exists, its current contents are first saved
     * to the .bak file (also atomically), so the last good version
     * survives even if the new contents turn out to be unreadable.
     */
    fun writeAtomically(file: File, text: String, backupCurrent: Boolean = true) {
        val dir = file.parentFile
        dir?.mkdirs()
        if (backupCurrent && file.exists() && file.length() > 0) {
            writeTempAndRename(backupFile(file), file.readBytes())
        }
        writeTempAndRename(file, text.toByteArray(Charsets.UTF_8))
    }

    private fun writeTempAndRename(target: File, bytes: ByteArray) {
        val dir = target.parentFile
        dir?.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            // Some filesystems refuse to rename over an existing file.
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IllegalStateException("Could not replace ${target.name}")
            }
        }
    }
}
