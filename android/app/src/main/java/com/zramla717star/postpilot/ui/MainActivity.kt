package com.zramla717star.postpilot.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.data.TikTokApi
import com.zramla717star.postpilot.scheduler.AlarmScheduler
import com.zramla717star.postpilot.studio.StudioLibraryScreen

/**
 * Single-activity shell: five screens swapped in a container, with a
 * bottom bar. No Jetpack libraries — framework Views only, so the app
 * builds with kotlinc + aapt2 + d8 (see build.sh).
 */
class MainActivity : Activity() {
    companion object {
        const val REQUEST_PICK_VIDEO = 1001
        const val REQUEST_POST_NOTIFICATIONS = 1002
        const val REQUEST_PICK_IMAGES = 1003
    }

    private lateinit var manager: QueueManager
    private lateinit var prefs: SecurePrefs
    private lateinit var container: FrameLayout
    private var currentScreen = ""
    private var queueScreen: QueueScreen? = null
    private var historyScreen: HistoryScreen? = null
    private var addScreen: AddPostScreen? = null
    private var settingsScreen: SettingsScreen? = null
    private var studioScreen: StudioLibraryScreen? = null
    private var imagePickCallback: ((List<Uri>) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        manager = QueueManager(this)
        prefs = SecurePrefs(this)
        container = findViewById(R.id.container)

        findViewById<Button>(R.id.nav_queue).setOnClickListener { showScreen("queue") }
        findViewById<Button>(R.id.nav_add).setOnClickListener { showScreen("add") }
        findViewById<Button>(R.id.nav_history).setOnClickListener { showScreen("history") }
        findViewById<Button>(R.id.nav_settings).setOnClickListener { showScreen("settings") }
        findViewById<Button>(R.id.nav_about).setOnClickListener { showScreen("about") }

        manager.refresh()
        Thread { AlarmScheduler.rescheduleAll(this) }.start()
        requestNotificationPermission()
        showScreen("queue")
    }

    override fun onResume() {
        super.onResume()
        manager.refresh()
        settingsScreen?.refresh()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_POST_NOTIFICATIONS
            )
        }
    }

    private fun showScreen(id: String) {
        queueScreen?.destroy()
        historyScreen?.destroy()
        studioScreen?.destroy()
        queueScreen = null
        historyScreen = null
        addScreen = null
        settingsScreen = null
        studioScreen = null
        container.removeAllViews()
        currentScreen = id
        val view = when (id) {
            "add" -> {
                val screen = AddPostScreen(this, manager, prefs) { showScreen("queue") }
                addScreen = screen
                screen.create()
            }
            "history" -> {
                val screen = HistoryScreen(this, manager)
                historyScreen = screen
                screen.create()
            }
            "settings" -> {
                val screen = SettingsScreen(this, prefs, { showScreen("queue") }) { code, state ->
                    exchangePastedCode(code, state)
                }
                settingsScreen = screen
                screen.create()
            }
            "about" -> LayoutInflater.from(this).inflate(R.layout.screen_about, container, false)
            "studio" -> {
                val screen = StudioLibraryScreen(
                    this, manager, prefs,
                    pickImages = { callback -> pickImages(callback) },
                    onBack = { showScreen("queue") }
                )
                studioScreen = screen
                screen.create()
            }
            else -> {
                val screen = QueueScreen(this, manager) { showScreen("studio") }
                queueScreen = screen
                screen.create()
            }
        }
        container.addView(view)
        updateNav(id)
    }

    /** v1.1.0: marks the active bottom-nav item (navy via the
     *  nav_item_text state list); inactive items stay muted. */
    private fun updateNav(id: String) {
        val nav = mapOf(
            "queue" to R.id.nav_queue,
            "add" to R.id.nav_add,
            "history" to R.id.nav_history,
            "settings" to R.id.nav_settings,
            "about" to R.id.nav_about
        )
        nav.forEach { (key, res) -> findViewById<Button>(res).isSelected = (key == id) }
    }

    @Deprecated("Use Activity Result API in future refactors")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_IMAGES) {
            handleImagePickResult(resultCode, data)
            return
        }
        if (requestCode != REQUEST_PICK_VIDEO) return
        // v1.2.6 fix: a picked video was being dropped silently.
        // Some gallery/file apps return the URI in ClipData instead of
        // data.data, and if the activity was recreated while the
        // picker was open (low-memory phones do this), addScreen is
        // null here because onCreate() landed on the Queue screen —
        // the old code invoked a null callback and the user just saw
        // "No video chosen yet" again with no error. Now: take the
        // URI from wherever the picker put it, recreate the Add
        // screen if needed, and surface a visible error if the
        // picker claimed success but returned nothing.
        val uri: Uri? = data?.data
            ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri != null) {
            // Harmless if the provider does not offer persistable
            // grants (plain ACTION_GET_CONTENT usually does not).
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Temporary grant from the picker is enough; we copy
                // the file into app storage straight away.
            }
            if (addScreen == null) showScreen("add")
            addScreen?.onVideoPicked?.invoke(uri)
        } else if (resultCode == RESULT_OK) {
            if (addScreen == null) showScreen("add")
            addScreen?.onVideoPickFailed?.invoke(
                "The picker did not return a video. Please try again, " +
                    "or choose the video from Gallery/Files."
            )
        }
        // RESULT_CANCELED with no data = user backed out; stay quiet.
    }


    /** Studio image picker (product/scene images, multi-select).
     *  Result routing mirrors the v1.2.6 video-picker fix: URIs may
     *  arrive via ClipData, and the activity may have been recreated
     *  while the picker was open. */
    private fun pickImages(callback: (List<Uri>) -> Unit) {
        imagePickCallback = callback
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(
            Intent.createChooser(intent, "Choose images"), REQUEST_PICK_IMAGES
        )
    }

    private fun handleImagePickResult(resultCode: Int, data: Intent?) {
        val uris = mutableListOf<Uri>()
        data?.data?.let { uris.add(it) }
        data?.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { if (it !in uris) uris.add(it) }
            }
        }
        if (uris.isEmpty() && resultCode != RESULT_OK) {
            imagePickCallback = null
            return // user backed out; stay quiet
        }
        if (studioScreen == null) showScreen("studio")
        val callback = imagePickCallback
        imagePickCallback = null
        if (callback != null) {
            callback(uris)
        } else if (uris.isNotEmpty()) {
            Toast.makeText(
                this,
                "Images picked, but the Studio screen was restarted. Please pick them again.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Exchanges a code + state pasted by the user (manual web-redirect
     *  flow — the same flow as the web app's /auth/callback form).
     *  The one-time state is single-use with a 10-minute expiry and is
     *  compared in constant time, mirroring the web app. Pasted values
     *  are normalized first: a full redirect URL pasted into either
     *  field is split into code + state, and percent-encoded values
     *  (e.g. %2A) are decoded once — a verbatim paste used to reach
     *  TikTok double-encoded (%252A) and was rejected as a mismatch.
     *
     *  v1.0.3 fix: the stored state is NO LONGER wiped before the
     *  check. v1.0.2 called clearOAuthState() first, so one failed
     *  attempt destroyed the pending login and every retry with the
     *  right link failed too. Now the state is cleared only when the
     *  login succeeds (single-use) or when it has expired. The two
     *  failure causes also get different messages: an expired code
     *  (over 10 minutes) vs a state that does not match the current
     *  login (usually a link from an older Connect tap). */
    fun exchangePastedCode(rawCode: String, rawState: String) {
        val (code, state) = TikTokApi.extractCodeAndState(rawCode, rawState)
        if (code.isBlank() || state.isBlank()) {
            Toast.makeText(this, "Paste both the code and the state.", Toast.LENGTH_LONG).show()
            return
        }
        val stored = prefs.oauthState
        val createdAt = prefs.oauthStateCreatedAt
        val now = System.currentTimeMillis() / 1000
        val stateOk = stored.isNotBlank() &&
            java.security.MessageDigest.isEqual(
                stored.toByteArray(Charsets.UTF_8),
                state.toByteArray(Charsets.UTF_8)
            )
        val expired = now - createdAt > TikTokApi.OAUTH_STATE_TTL_SECONDS
        if (!stateOk) {
            // Keep the stored state: the pending login is still valid,
            // so pasting its link now still works.
            Toast.makeText(
                this,
                "That link does not match the current login — it may be from an older Connect tap. Tap Connect TikTok once and paste the new link.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (expired) {
            prefs.clearOAuthState()
            Toast.makeText(
                this,
                "Code expired — over 10 minutes since you tapped Connect TikTok. Tap Connect TikTok again for a fresh code.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Thread {
            try {
                val tokens = TikTokApi.exchangeCode(prefs.clientKey, prefs.clientSecret, code)
                prefs.clearOAuthState() // single-use: consumed by a successful login
                prefs.accessToken = tokens.accessToken
                prefs.refreshToken = tokens.refreshToken
                prefs.openId = tokens.openId
                prefs.accessExpiresAt = now + tokens.accessExpiresIn
                prefs.refreshExpiresAt = now + tokens.refreshExpiresIn
                runOnUiThread {
                    Toast.makeText(this, "TikTok connected ✓", Toast.LENGTH_LONG).show()
                    settingsScreen?.refresh()
                }
            } catch (e: TikTokApi.TikTokApiError) {
                // State is kept: a network failure must not kill the
                // pending login — the same link can be tried again.
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Could not finish login (${e.code}). Please connect again.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }
}
