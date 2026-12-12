package com.zramla717star.postpilot.data

import android.content.Context
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets live ONLY on this phone, encrypted with a key held in the
 * AndroidKeyStore (hardware-backed where the phone supports it).
 * Values are AES-256-GCM encrypted and stored Base64 in private
 * SharedPreferences. No client key, client secret, code or token is
 * ever logged. The TikTok password is never asked for or stored —
 * OAuth only.
 */
class SecurePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("postpilot_secrets", Context.MODE_PRIVATE)
    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        val alias = "postpilot_master_key"
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherText.size)
        iv.copyInto(combined)
        cipherText.copyInto(combined, iv.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val iv = combined.copyOfRange(0, 12)
            val cipherText = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.getOrElse { "" }
    }

    private fun getSecret(key: String): String = decrypt(prefs.getString(key, "") ?: "")
    private fun setSecret(key: String, value: String) {
        prefs.edit().putString(key, encrypt(value)).apply()
    }

    var clientKey: String
        get() = getSecret("client_key")
        set(v) = setSecret("client_key", v)

    var clientSecret: String
        get() = getSecret("client_secret")
        set(v) = setSecret("client_secret", v)

    var accessToken: String
        get() = getSecret("access_token")
        set(v) = setSecret("access_token", v)

    var refreshToken: String
        get() = getSecret("refresh_token")
        set(v) = setSecret("refresh_token", v)

    var openId: String
        get() = getSecret("open_id")
        set(v) = setSecret("open_id", v)

    var accessExpiresAt: Long
        get() = prefs.getLong("access_expires_at", 0)
        set(v) = prefs.edit().putLong("access_expires_at", v).apply()

    var refreshExpiresAt: Long
        get() = prefs.getLong("refresh_expires_at", 0)
        set(v) = prefs.edit().putLong("refresh_expires_at", v).apply()

    var oauthState: String
        get() = getSecret("oauth_state")
        set(v) = setSecret("oauth_state", v)

    var oauthStateCreatedAt: Long
        get() = prefs.getLong("oauth_state_created_at", 0)
        set(v) = prefs.edit().putLong("oauth_state_created_at", v).apply()

    /** Whether TikTok has passed the Content Posting API audit for
     *  this app. NOT a secret — a plain on-device flag, default false.
     *  While false, every post is sent SELF_ONLY (unaudited clients
     *  may only post private, to a private account); the user flips it
     *  ON in Settings only after TikTok approves the audit. */
    var auditPassed: Boolean
        get() = prefs.getBoolean("audit_passed", false)
        set(v) = prefs.edit().putBoolean("audit_passed", v).apply()


    // ---- AI Video Studio provider configs (Phase 2) ----
    // Base URLs and model names are plain values; API keys are
    // encrypted exactly like the TikTok secrets. No key is ever
    // hardcoded in source — the user enters her own in Settings.
    var scriptProviderUrl: String
        get() = prefs.getString("script_provider_url", "") ?: ""
        set(v) = prefs.edit().putString("script_provider_url", v).apply()
    var scriptProviderKey: String
        get() = getSecret("script_provider_key")
        set(v) = setSecret("script_provider_key", v)
    var scriptProviderModel: String
        get() = prefs.getString("script_provider_model", "") ?: ""
        set(v) = prefs.edit().putString("script_provider_model", v).apply()

    var voiceProviderUrl: String
        get() = prefs.getString("voice_provider_url", "") ?: ""
        set(v) = prefs.edit().putString("voice_provider_url", v).apply()
    var voiceProviderKey: String
        get() = getSecret("voice_provider_key")
        set(v) = setSecret("voice_provider_key", v)
    var voiceProviderModel: String
        get() = prefs.getString("voice_provider_model", "") ?: ""
        set(v) = prefs.edit().putString("voice_provider_model", v).apply()

    var imageProviderUrl: String
        get() = prefs.getString("image_provider_url", "") ?: ""
        set(v) = prefs.edit().putString("image_provider_url", v).apply()
    var imageProviderKey: String
        get() = getSecret("image_provider_key")
        set(v) = setSecret("image_provider_key", v)
    var imageProviderModel: String
        get() = prefs.getString("image_provider_model", "") ?: ""
        set(v) = prefs.edit().putString("image_provider_model", v).apply()

    var videoProviderUrl: String
        get() = prefs.getString("video_provider_url", "") ?: ""
        set(v) = prefs.edit().putString("video_provider_url", v).apply()
    var videoProviderKey: String
        get() = getSecret("video_provider_key")
        set(v) = setSecret("video_provider_key", v)
    var videoProviderModel: String
        get() = prefs.getString("video_provider_model", "") ?: ""
        set(v) = prefs.edit().putString("video_provider_model", v).apply()

    fun clearTokens() {
        prefs.edit()
            .remove("access_token").remove("refresh_token").remove("open_id")
            .remove("access_expires_at").remove("refresh_expires_at")
            .apply()
    }

    fun clearOAuthState() {
        prefs.edit().remove("oauth_state").remove("oauth_state_created_at").apply()
    }

    fun isConfigured(): Boolean = clientKey.isNotBlank() && clientSecret.isNotBlank()
    fun isConnected(): Boolean = accessToken.isNotBlank() && refreshToken.isNotBlank()
}
