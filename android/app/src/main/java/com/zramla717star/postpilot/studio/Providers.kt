package com.zramla717star.postpilot.studio

import com.zramla717star.postpilot.data.SecurePrefs
import java.io.File

/**
 * Provider-independent AI interfaces for the Video Studio.
 *
 * Rules (Phase 2 spec):
 * - No provider is hardcoded and no API key exists in source code.
 *   The user enters a base URL + API key + model in Settings; keys
 *   are stored encrypted in SecurePrefs.
 * - When a provider is not configured, the UI says so plainly and
 *   offers the manual / on-device path. Nothing fabricates an AI
 *   result: a script, image, voice or video exists only when a real
 *   provider (or the on-device TTS engine) actually produced it.
 * - All provider calls are BLOCKING; callers run them on a
 *   background thread and surface [ProviderException] messages.
 */

/** User-entered provider connection. Empty key = not connected. */
data class ProviderConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = ""
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    /** Base URL without a trailing slash, for path joining. */
    fun normalizedBase(): String = baseUrl.trim().trimEnd('/')
}

class ProviderException(message: String) : Exception(message)

data class ScriptRequest(
    val title: String,
    val topic: String,
    val description: String,
    val targetDurationSec: Int,
    val language: String,
    val format: VideoFormat,
    val consistencyNotes: String
)

data class ScriptSceneDraft(val narration: String, val visualPrompt: String)

data class ScriptResult(
    val hook: String,
    val productDescription: String,
    val scenes: List<ScriptSceneDraft>,
    val callToAction: String
)

interface ScriptProvider {
    val displayName: String
    fun isConfigured(): Boolean
    /** Throws ProviderException on any failure. */
    fun generateScript(request: ScriptRequest): ScriptResult
}

interface VoiceProvider {
    val displayName: String
    fun isConfigured(): Boolean
    /**
     * Synthesizes [text] into [outFile] (WAV or MP3 depending on the
     * engine). Returns the audio duration in milliseconds.
     * Throws ProviderException on failure.
     */
    fun synthesize(
        text: String,
        gender: VoiceGender,
        style: VoiceStyle,
        language: String,
        outFile: File
    ): Long
}

interface ImageProvider {
    val displayName: String
    fun isConfigured(): Boolean
    /** Generates one image for [prompt] into [outFile] (JPEG/PNG).
     *  Throws ProviderException on failure. */
    fun generateImage(prompt: String, format: VideoFormat, outFile: File)
}

interface VideoGenerationProvider {
    val displayName: String
    fun isConfigured(): Boolean
    /**
     * Generates one scene video into [outFile] (MP4). [referenceImage]
     * is the scene/product image to preserve, when available.
     * [onProgress] receives 0..100. Throws ProviderException on
     * failure or when the provider returns no video.
     */
    fun generateSceneVideo(
        prompt: String,
        referenceImage: File?,
        format: VideoFormat,
        durationSec: Double,
        outFile: File,
        onProgress: (Int) -> Unit
    )
}

/** Reads the four provider configs from encrypted prefs. */
object ProviderConfigs {
    fun script(prefs: SecurePrefs) = ProviderConfig(
        prefs.scriptProviderUrl, prefs.scriptProviderKey, prefs.scriptProviderModel
    )

    fun voice(prefs: SecurePrefs) = ProviderConfig(
        prefs.voiceProviderUrl, prefs.voiceProviderKey, prefs.voiceProviderModel
    )

    fun image(prefs: SecurePrefs) = ProviderConfig(
        prefs.imageProviderUrl, prefs.imageProviderKey, prefs.imageProviderModel
    )

    fun video(prefs: SecurePrefs) = ProviderConfig(
        prefs.videoProviderUrl, prefs.videoProviderKey, prefs.videoProviderModel
    )
}
