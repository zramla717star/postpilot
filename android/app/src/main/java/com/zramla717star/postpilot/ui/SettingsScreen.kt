package com.zramla717star.postpilot.ui

import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.SecurePrefs
import com.zramla717star.postpilot.data.TikTokApi
import com.zramla717star.postpilot.data.UpdateChecker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Client Key/Secret entry (encrypted on-device), Connect TikTok
 *  (OAuth in the browser, web redirect) + manual code paste, connection
 *  status, exact-alarm setting.
 *
 *  Login flow (no TikTok portal change needed): Connect TikTok opens
 *  TikTok's own login page in the browser; TikTok then lands on the
 *  registered website https://zramla717star.github.io/postpilot/
 *  with ?code=...&state=... in the address bar. The user copies both
 *  values and pastes them below — exactly the web app's
 *  /auth/callback manual flow. */
class SettingsScreen(
    private val activity: Activity,
    private val prefs: SecurePrefs,
    private val onDisconnect: () -> Unit,
    private val onPasteConnect: (String, String) -> Unit
) {
    private lateinit var root: View
    private lateinit var statusView: TextView
    private lateinit var detailView: TextView
    private val providerSavers = mutableListOf<() -> Unit>()

    fun create(): View {
        root = LayoutInflater.from(activity).inflate(R.layout.screen_settings, null)
        statusView = root.findViewById(R.id.conn_status)
        detailView = root.findViewById(R.id.conn_detail)
        val keyField = root.findViewById<EditText>(R.id.client_key)
        val secretField = root.findViewById<EditText>(R.id.client_secret)
        keyField.setText(prefs.clientKey)
        secretField.setText(prefs.clientSecret)

        root.findViewById<Button>(R.id.save_creds).setOnClickListener {
            prefs.clientKey = keyField.text.toString().trim()
            prefs.clientSecret = secretField.text.toString().trim()
            root.findViewById<TextView>(R.id.saved_note).text = "Saved on this phone (encrypted)."
            refresh()
        }
        root.findViewById<Button>(R.id.disconnect_btn).setOnClickListener {
            prefs.clearTokens()
            Toast.makeText(activity, "Disconnected from TikTok", Toast.LENGTH_SHORT).show()
            refresh()
            onDisconnect()
        }
        root.findViewById<Button>(R.id.connect_btn).setOnClickListener {
            if (!prefs.isConfigured()) {
                Toast.makeText(activity, "Enter your Client Key and Secret first.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            // v1.0.3 fix: tapping Connect TikTok used to generate a NEW
            // state every time, silently killing the link from the
            // previous tap — pasting that older link then failed with
            // "did not match". Now a still-valid pending login is
            // reused: tapping Connect again simply reopens the same
            // login link. A fresh state is made only when none is
            // pending or the pending one has expired (over 10 minutes).
            val nowSec = System.currentTimeMillis() / 1000
            val pending = prefs.oauthState
            val pendingAt = prefs.oauthStateCreatedAt
            val state = if (pending.isNotBlank() &&
                nowSec - pendingAt <= TikTokApi.OAUTH_STATE_TTL_SECONDS
            ) {
                pending
            } else {
                val fresh = TikTokApi.generateState()
                prefs.oauthState = fresh
                prefs.oauthStateCreatedAt = nowSec
                fresh
            }
            val url = TikTokApi.buildAuthorizeUrl(prefs.clientKey, state)
            activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            Toast.makeText(
                activity,
                "Sign in on TikTok, then copy the whole link from the address bar and paste it below.",
                Toast.LENGTH_LONG
            ).show()
            refresh()
        }
        root.findViewById<Button>(R.id.paste_connect_btn).setOnClickListener {
            if (!prefs.isConfigured()) {
                Toast.makeText(activity, "Enter your Client Key and Secret first.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val codeField = root.findViewById<EditText>(R.id.paste_code)
            val stateField = root.findViewById<EditText>(R.id.paste_state)
            // A full redirect link pasted into either box is split into
            // code + state automatically and both boxes are filled in.
            val (code, state) = TikTokApi.extractCodeAndState(
                codeField.text.toString(), stateField.text.toString()
            )
            codeField.setText(code)
            stateField.setText(state)
            onPasteConnect(code, state)
        }
        root.findViewById<Button>(R.id.exact_alarm_btn).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                activity.startActivity(intent)
            } else {
                Toast.makeText(activity, "Exact alarms are on for this Android version.", Toast.LENGTH_SHORT).show()
            }
        }
        // v1.0.6: the audit toggle. While OFF (default), every post is
        // sent SELF_ONLY — unaudited clients may only post private, to
        // a private account. Turn it ON only after TikTok approves the
        // Content Posting API audit for this app.
        val auditCheck = root.findViewById<CheckBox>(R.id.audit_passed_check)
        auditCheck.isChecked = prefs.auditPassed
        auditCheck.setOnCheckedChangeListener { _, checked ->
            prefs.auditPassed = checked
            Toast.makeText(
                activity,
                if (checked) "Audit passed: posts may go out public (if TikTok offers it)."
                else "Audit off: posts go out private (Only me).",
                Toast.LENGTH_SHORT
            ).show()
        }

        // Phase 2: AI Video Studio provider settings. Keys are the
        // user's own, stored encrypted; nothing is hardcoded.
        fun bindProvider(prefix: String, getUrl: () -> String, setUrl: (String) -> Unit,
                         getKey: () -> String, setKey: (String) -> Unit,
                         getModel: () -> String, setModel: (String) -> Unit) {
            val urlId = root.resources.getIdentifier(prefix + "_url", "id", activity.packageName)
            val keyId = root.resources.getIdentifier(prefix + "_key", "id", activity.packageName)
            val modelId = root.resources.getIdentifier(prefix + "_model", "id", activity.packageName)
            root.findViewById<EditText>(urlId).setText(getUrl())
            root.findViewById<EditText>(keyId).setText(getKey())
            root.findViewById<EditText>(modelId).setText(getModel())
            providerSavers.add {
                setUrl(root.findViewById<EditText>(urlId).text.toString().trim())
                setKey(root.findViewById<EditText>(keyId).text.toString().trim())
                setModel(root.findViewById<EditText>(modelId).text.toString().trim())
            }
        }
        bindProvider("script", { prefs.scriptProviderUrl }, { prefs.scriptProviderUrl = it },
            { prefs.scriptProviderKey }, { prefs.scriptProviderKey = it },
            { prefs.scriptProviderModel }, { prefs.scriptProviderModel = it })
        bindProvider("voice", { prefs.voiceProviderUrl }, { prefs.voiceProviderUrl = it },
            { prefs.voiceProviderKey }, { prefs.voiceProviderKey = it },
            { prefs.voiceProviderModel }, { prefs.voiceProviderModel = it })
        bindProvider("image", { prefs.imageProviderUrl }, { prefs.imageProviderUrl = it },
            { prefs.imageProviderKey }, { prefs.imageProviderKey = it },
            { prefs.imageProviderModel }, { prefs.imageProviderModel = it })
        bindProvider("video", { prefs.videoProviderUrl }, { prefs.videoProviderUrl = it },
            { prefs.videoProviderKey }, { prefs.videoProviderKey = it },
            { prefs.videoProviderModel }, { prefs.videoProviderModel = it })
        root.findViewById<Button>(R.id.save_providers).setOnClickListener {
            providerSavers.forEach { it() }
            root.findViewById<TextView>(R.id.providers_note).text =
                "Saved on this phone (keys encrypted). Connected: " + connectedProviders() + "."
        }
        root.findViewById<TextView>(R.id.providers_note).text =
            "Connected: " + connectedProviders() + "."
        root.findViewById<Button>(R.id.check_updates_btn).setOnClickListener {
            val status = root.findViewById<TextView>(R.id.update_status)
            status.text = "Checking for updates…"
            UpdateChecker.checkForUpdates(activity) { msg -> status.text = msg }
        }
        root.findViewById<Button>(R.id.battery_btn).setOnClickListener {
            UpdateChecker.requestBatteryExemption(activity)
        }
        refreshBatteryNote()
        refresh()
        return root
    }

    fun refresh() {
        if (!::root.isInitialized) return
        refreshBatteryNote()
        val connected = prefs.isConnected()
        statusView.text = if (connected) "Connected to TikTok ✓" else "Not connected yet"
        statusView.setTextColor(if (connected) 0xFF1E7D4F.toInt() else 0xFFB7791F.toInt())
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())
        detailView.text = if (connected) {
            "Access token valid until about ${fmt.format(Date(prefs.accessExpiresAt * 1000))}. " +
                "It refreshes itself (2-hour access / 180-day refresh). " +
                "If the refresh ever fails, connect again."
        } else if (prefs.oauthState.isNotBlank() &&
            System.currentTimeMillis() / 1000 - prefs.oauthStateCreatedAt <=
            TikTokApi.OAUTH_STATE_TTL_SECONDS
        ) {
            // v1.0.3: show the pending login so the user can see which
            // link is current and how long it lives.
            "Login link pending — valid until about " +
                "${fmt.format(Date((prefs.oauthStateCreatedAt + TikTokApi.OAUTH_STATE_TTL_SECONDS) * 1000))}. " +
                "Tap Connect TikTok to reopen it, then paste the link below."
        } else ""
        root.findViewById<Button>(R.id.disconnect_btn).visibility =
            if (connected) View.VISIBLE else View.GONE
        root.findViewById<Button>(R.id.connect_btn).isEnabled = prefs.isConfigured()
        root.findViewById<CheckBox>(R.id.audit_passed_check).isChecked = prefs.auditPassed
        val am = activity.getSystemService(Activity.ALARM_SERVICE) as AlarmManager
        val exactOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        root.findViewById<TextView>(R.id.connect_hint).text =
            if (prefs.isConfigured()) "Ready to connect. Tap Connect TikTok, sign in on TikTok's page, then copy the whole link from the address bar and paste it in the first box below — the code and state are filled in for you. No change in the TikTok portal is needed."
            else "Enter your Client Key and Secret above first, then Connect TikTok." +
                if (!exactOk) "\nExact alarms are OFF — allow them below so posts go out on time." else ""
    }

    private fun connectedProviders(): String {
        val names = mutableListOf<String>()
        if (prefs.scriptProviderUrl.isNotBlank() && prefs.scriptProviderKey.isNotBlank()) names.add("script")
        if (prefs.voiceProviderUrl.isNotBlank() && prefs.voiceProviderKey.isNotBlank()) names.add("voice")
        if (prefs.imageProviderUrl.isNotBlank() && prefs.imageProviderKey.isNotBlank()) names.add("image")
        if (prefs.videoProviderUrl.isNotBlank() && prefs.videoProviderKey.isNotBlank()) names.add("video")
        return if (names.isEmpty()) "none (Studio uses manual script, on-device voice, local assembly)"
               else names.joinToString(", ")
    }

    private fun refreshBatteryNote() {
        if (!::root.isInitialized) return
        root.findViewById<TextView>(R.id.battery_note)?.text =
            if (UpdateChecker.isBatteryExempt(activity))
                "Background posting is allowed ✓ Posts should leave on time."
            else "Background posting is not allowed yet — posts may go out late."
    }
}
