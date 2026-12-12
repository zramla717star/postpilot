package com.zramla717star.postpilot.data

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app update checker + battery-exemption helper.
 *
 * Update flow: fetch version.json from the project's GitHub Pages
 * site (the same place the APK is published), compare its
 * versionCode with the installed one, and if newer offer a
 * DownloadManager download of the APK followed by the system
 * installer. No Play Store, no backend, no third-party libraries.
 *
 * Manifest requirements (parent to add):
 *  - android.permission.REQUEST_INSTALL_PACKAGES (installer intent)
 *  - android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
 *    (the ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS intent is
 *    ignored/rejected without it)
 *  - android.permission.INTERNET (already needed by the app)
 */
object UpdateChecker {

    private const val VERSION_URL =
        "https://zramla717star.github.io/postpilot/version.json"
    private const val APK_MIME = "application/vnd.android.package-archive"

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Checks for a newer version. [onStatus] is always called on
     * the main thread with a user-readable message. When a newer
     * version exists an AlertDialog (Download / Later) is shown on
     * [activity].
     */
    fun checkForUpdates(activity: Activity, onStatus: (String) -> Unit) {
        mainHandler.post { onStatus("Checking for updates…") }
        val appContext = activity.applicationContext
        Thread {
            val result = runCatching { fetchVersionInfo() }
            mainHandler.post {
                val info = result.getOrNull()
                if (info == null) {
                    onStatus("Could not check for updates. Check your internet and try again.")
                    return@post
                }
                val installedCode = installedVersionCode(appContext)
                if (info.versionCode <= installedCode) {
                    onStatus(
                        "You have the latest version (${installedVersionName(appContext)})."
                    )
                } else {
                    onStatus("Update available: version ${info.versionName}.")
                    showUpdateDialog(activity, info, onStatus)
                }
            }
        }.start()
    }

    private data class VersionInfo(
        val versionCode: Long,
        val versionName: String,
        val apkUrl: String,
        val notes: String
    )

    private fun fetchVersionInfo(): VersionInfo {
        val url = URL(VERSION_URL + "?t=" + System.currentTimeMillis())
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-cache")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP " + connection.responseCode)
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val apkUrl = json.optString("apkUrl")
            // Only ever download the update APK from the project's
            // own HTTPS Pages site, even if version.json were tampered
            // with. (Android also requires the same signing key to
            // install over the existing app.)
            val parsed = runCatching { URL(apkUrl) }.getOrNull()
            if (parsed == null ||
                !parsed.protocol.equals("https", ignoreCase = true) ||
                !parsed.host.equals("zramla717star.github.io", ignoreCase = true)
            ) {
                throw IllegalStateException("Untrusted apkUrl")
            }
            return VersionInfo(
                versionCode = json.optLong("versionCode", -1L),
                versionName = json.optString("versionName", ""),
                apkUrl = apkUrl,
                notes = json.optString("notes", "")
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun installedVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private fun installedVersionName(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return info.versionName ?: ""
    }

    private fun showUpdateDialog(
        activity: Activity,
        info: VersionInfo,
        onStatus: (String) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val message = buildString {
            append("Version ${info.versionName} is available.")
            if (info.notes.isNotBlank()) {
                append("\n\n")
                append(info.notes)
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Update available")
            .setMessage(message)
            .setPositiveButton("Download") { _, _ ->
                startDownload(activity, info, onStatus)
            }
            .setNegativeButton("Later") { _, _ ->
                onStatus("Update postponed. You can check again any time.")
            }
            .show()
    }

    private fun startDownload(
        activity: Activity,
        info: VersionInfo,
        onStatus: (String) -> Unit
    ) {
        // minSdk 26, so canRequestPackageInstalls() always exists.
        if (!activity.packageManager.canRequestPackageInstalls()) {
            onStatus("Allow PostPilot to install updates, then tap Check again.")
            if (activity.isFinishing || activity.isDestroyed) return
            AlertDialog.Builder(activity)
                .setTitle("Allow installing updates")
                .setMessage(
                    "Android needs your permission before PostPilot can " +
                        "install its own update. Tap Open settings, turn on " +
                        "\"Allow from this source\", then check for updates again."
                )
                .setPositiveButton("Open settings") { _, _ ->
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.packageName)
                    )
                    runCatching { activity.startActivity(intent) }
                        .onFailure {
                            onStatus(
                                "Could not open settings. Allow installs for " +
                                    "PostPilot in Android Settings, then try again."
                            )
                        }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val downloadManager =
            activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(info.apkUrl)).apply {
            setTitle("PostPilot update")
            setDescription("Downloading version ${info.versionName}")
            setMimeType(APK_MIME)
            setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            setDestinationInExternalFilesDir(
                activity,
                Environment.DIRECTORY_DOWNLOADS,
                "postpilot-update-" + info.versionName + ".apk"
            )
        }

        var downloadId = -1L
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val finishedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (finishedId != downloadId) return
                runCatching { context.unregisterReceiver(this) }
                if (isDownloadSuccessful(downloadManager, downloadId)) {
                    val apkUri = downloadManager.getUriForDownloadedFile(downloadId)
                    if (apkUri != null) {
                        onStatus("Download complete. Tap Install to finish updating.")
                        val install = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, APK_MIME)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(install) }
                            .onFailure {
                                onStatus(
                                    "Download complete, but the installer could not " +
                                        "open. Open the APK from your Downloads."
                                )
                            }
                    } else {
                        onStatus("Download finished but the file could not be found. Try again.")
                    }
                } else {
                    onStatus("Update download failed. Check your internet and try again.")
                }
            }
        }
        // Register before enqueue so a fast download can't finish
        // before we are listening.
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            activity.registerReceiver(receiver, filter)
        }
        try {
            downloadId = downloadManager.enqueue(request)
            onStatus("Downloading update…")
        } catch (e: Exception) {
            runCatching { activity.unregisterReceiver(receiver) }
            onStatus("Could not start the download. Check your internet and try again.")
        }
    }

    private fun isDownloadSuccessful(
        downloadManager: DownloadManager,
        downloadId: Long
    ): Boolean {
        var cursor: Cursor? = null
        return try {
            cursor = downloadManager.query(
                DownloadManager.Query().setFilterById(downloadId)
            )
            if (cursor != null && cursor.moveToFirst()) {
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                statusIndex >= 0 &&
                    cursor.getInt(statusIndex) == DownloadManager.STATUS_SUCCESSFUL
            } else {
                false
            }
        } catch (e: Exception) {
            false
        } finally {
            cursor?.close()
        }
    }

    // ------------------------------------------------------------------
    // Battery exemption (scheduled posts must survive Doze)
    // ------------------------------------------------------------------

    fun isBatteryExempt(context: Context): Boolean {
        val powerManager =
            context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestBatteryExemption(activity: Activity) {
        if (isBatteryExempt(activity)) {
            Toast.makeText(
                activity,
                "PostPilot is already allowed to run in the background.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:" + activity.packageName)
        )
        val started = runCatching { activity.startActivity(direct) }.isSuccess
        if (!started) {
            runCatching {
                activity.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                )
            }.onFailure {
                Toast.makeText(
                    activity,
                    "Open Android Settings > Apps > PostPilot > Battery and " +
                        "allow unrestricted background use.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
