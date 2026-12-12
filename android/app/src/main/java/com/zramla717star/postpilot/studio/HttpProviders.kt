package com.zramla717star.postpilot.studio

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Base64
import javax.net.ssl.SSLException
import kotlin.math.roundToInt

/**
 * HTTP implementations of the Studio AI providers.
 *
 * Every provider talks to a user-configured base URL with a
 * user-entered API key (see [ProviderConfig]); nothing is hardcoded
 * to a vendor and no key exists in source. Script, voice and image
 * use the widely mirrored OpenAI-compatible shapes
 * (/chat/completions, /audio/speech, /images/generations), so any
 * compatible gateway works. Video uses the generic async contract
 * documented on [HttpVideoGenerationProvider].
 *
 * All calls are BLOCKING (background thread only) and throw
 * [ProviderException] with a user-readable message on failure.
 * Error messages may carry the HTTP status and the provider's own
 * error text, but never the API key. Nothing here fabricates a
 * result: output files exist only when the provider returned them.
 */

private const val USER_AGENT = "PostPilot/1.3.5"
private const val CONNECT_TIMEOUT_MS = 20_000

// ------------------------------------------------------------------ HTTP core

private fun openConnection(url: String, apiKey: String?, readTimeoutMs: Int): HttpURLConnection {
    val parsed = try {
        URL(url)
    } catch (e: Exception) {
        throw ProviderException("The provider address is not a valid URL. Check it in Settings.")
    }
    // API keys must only ever travel over HTTPS (the manifest also
    // blocks cleartext, but fail with a clear message here instead
    // of a generic network error).
    if (!parsed.protocol.equals("https", ignoreCase = true)) {
        throw ProviderException(
            "The provider address must start with https:// so the API key stays private. Check it in Settings."
        )
    }
    val conn = try {
        parsed.openConnection() as HttpURLConnection
    } catch (e: Exception) {
        throw ProviderException("The provider address is not a valid URL. Check it in Settings.")
    }
    conn.connectTimeout = CONNECT_TIMEOUT_MS
    conn.readTimeout = readTimeoutMs
    // Never follow redirects on a request carrying the API key: a
    // redirect could otherwise forward the Authorization header to
    // a different host. Keyless downloads may still redirect.
    conn.instanceFollowRedirects = apiKey.isNullOrBlank()
    conn.setRequestProperty("User-Agent", USER_AGENT)
    conn.setRequestProperty("Accept", "application/json")
    if (!apiKey.isNullOrBlank()) {
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
    }
    return conn
}

/** Extracts a provider error message from a response body, if any.
 *  The API key is scrubbed out defensively before returning. */
private fun extractErrorMessage(body: String, apiKey: String?): String? {
    val text = body.trim()
    if (text.isEmpty()) return null
    var message: String? = null
    runCatching {
        val root = JSONObject(text)
        val err = root.opt("error")
        message = when (err) {
            is JSONObject -> err.optString("message").ifBlank { err.optString("detail") }
            is String -> err
            else -> root.optString("message").ifBlank { root.optString("detail") }
        }.ifBlank { null }
    }
    if (message == null && !text.startsWith("{") && !text.startsWith("<")) {
        // Plain-text error body; keep a short snippet.
        message = text.take(200)
    }
    var result = message?.trim()?.take(300)?.ifBlank { null } ?: return null
    if (!apiKey.isNullOrBlank()) result = result.replace(apiKey, "***")
    return result
}

private fun httpError(status: Int, body: String, apiKey: String?, what: String): ProviderException {
    val detail = extractErrorMessage(body, apiKey)
    val base = when (status) {
        401, 403 -> "$what was rejected (HTTP $status). Check the API key in Settings."
        404 -> "$what was not found (HTTP 404). Check the provider address and model in Settings."
        429 -> "$what hit the provider rate limit (HTTP 429). Wait a little and try again."
        in 500..599 -> "The provider had a server error (HTTP $status). Try again later."
        else -> "$what failed (HTTP $status)."
    }
    return ProviderException(if (detail != null) "$base Provider said: $detail" else base)
}

private fun networkError(e: Exception, what: String): ProviderException = when (e) {
    is ProviderException -> e
    is UnknownHostException -> ProviderException(
        "$what could not reach the provider. Check the internet connection and the provider address in Settings."
    )
    is SocketTimeoutException -> ProviderException(
        "$what timed out waiting for the provider. Try again."
    )
    is SSLException -> ProviderException(
        "$what failed the secure connection to the provider. Check the provider address in Settings."
    )
    is IOException -> ProviderException("$what failed because of a network problem. Try again.")
    else -> ProviderException("$what failed unexpectedly. Try again.")
}

/** POSTs [body] as JSON and returns the response body text. */
private fun postJson(url: String, apiKey: String, body: JSONObject, readTimeoutMs: Int, what: String): String {
    val conn = openConnection(url, apiKey, readTimeoutMs)
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        val text = readBodyText(conn, status)
        if (status !in 200..299) throw httpError(status, text, apiKey, what)
        return text
    } catch (e: Exception) {
        throw networkError(e, what)
    } finally {
        conn.disconnect()
    }
}

/** POSTs [body] as JSON and returns raw response bytes (audio). */
private fun postJsonForBytes(url: String, apiKey: String, body: JSONObject, readTimeoutMs: Int, what: String): ByteArray {
    val conn = openConnection(url, apiKey, readTimeoutMs)
    try {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("Accept", "audio/*, application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        if (status !in 200..299) {
            throw httpError(status, readBodyText(conn, status), apiKey, what)
        }
        return conn.inputStream.use { it.readBytes() }
    } catch (e: Exception) {
        throw networkError(e, what)
    } finally {
        conn.disconnect()
    }
}

/** GETs JSON text from [url]. */
private fun getJson(url: String, apiKey: String, readTimeoutMs: Int, what: String): String {
    val conn = openConnection(url, apiKey, readTimeoutMs)
    try {
        conn.requestMethod = "GET"
        val status = conn.responseCode
        val text = readBodyText(conn, status)
        if (status !in 200..299) throw httpError(status, text, apiKey, what)
        return text
    } catch (e: Exception) {
        throw networkError(e, what)
    } finally {
        conn.disconnect()
    }
}

private fun readBodyText(conn: HttpURLConnection, status: Int): String {
    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
    return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
}

/**
 * Downloads [url] into [file] (parent dirs created). [apiKey] is
 * only sent when the caller passes it; callers pass it solely for
 * same-host URLs so the key never leaks to a third-party CDN.
 */
private fun downloadToFile(url: String, apiKey: String?, file: File, readTimeoutMs: Int, what: String) {
    val conn = openConnection(url, apiKey, readTimeoutMs)
    try {
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", "*/*")
        val status = conn.responseCode
        if (status !in 200..299) {
            throw httpError(status, readBodyText(conn, status), apiKey, what)
        }
        file.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            file.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
        }
    } catch (e: Exception) {
        file.delete()
        throw networkError(e, what)
    } finally {
        conn.disconnect()
    }
}

/** The API key, but only when [url] is on the same host as [baseUrl]. */
private fun keyIfSameHost(url: String, baseUrl: String, apiKey: String): String? {
    val host = runCatching { URL(url).host }.getOrNull() ?: return null
    val baseHost = runCatching { URL(baseUrl).host }.getOrNull() ?: return null
    return if (host.equals(baseHost, ignoreCase = true)) apiKey else null
}

private fun parseJsonObject(text: String, what: String): JSONObject =
    runCatching { JSONObject(text) }.getOrElse {
        throw ProviderException("$what returned a response PostPilot could not read.")
    }

/** Audio duration in ms via MediaMetadataRetriever, or 0 if unreadable. */
private fun mediaDurationMs(file: File): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
}

private fun requireConfigured(config: ProviderConfig, message: String) {
    if (!config.isConfigured) throw ProviderException(message)
}

private fun aspectRatio(format: VideoFormat): String = when (format) {
    VideoFormat.VERTICAL_9_16 -> "9:16"
    VideoFormat.WIDE_16_9 -> "16:9"
    VideoFormat.SQUARE_1_1 -> "1:1"
}

// ------------------------------------------------------------------ Script

/**
 * Script generation over an OpenAI-compatible chat completions API:
 * POST {base}/chat/completions with a system prompt that demands a
 * bare JSON object {hook, productDescription, scenes:[{narration,
 * visualPrompt}], callToAction}. Default model "gpt-4o-mini" when
 * the user left the model blank.
 */
class HttpScriptProvider(private val config: ProviderConfig) : ScriptProvider {
    override val displayName: String = "AI script provider"
    override fun isConfigured(): Boolean = config.isConfigured

    override fun generateScript(request: ScriptRequest): ScriptResult {
        requireConfigured(config, "AI script provider is not connected. Add it in Settings.")
        val what = "Script generation"
        val sceneCount = maxOf(1, (request.targetDurationSec / 5.0).roundToInt())
        val system = """
            You are an expert short-video scriptwriter for social media.
            Reply ONLY with a single JSON object, no markdown, no code fences, no commentary.
            The JSON must have exactly these fields:
            {"hook": string, "productDescription": string,
             "scenes": [{"narration": string, "visualPrompt": string}],
             "callToAction": string}
            The hook must grab attention within the first 2 seconds.
            Each scene narration is one short spoken line (about 4-6 seconds of speech).
            Each visualPrompt describes the scene visual in detail for an image/video generator,
            keeping characters, product and setting consistent across scenes.
            The callToAction is one short closing line.
        """.trimIndent()
        val user = buildString {
            appendLine("Write a short-video script.")
            if (request.title.isNotBlank()) appendLine("Title: ${request.title.trim()}")
            appendLine("Topic: ${request.topic.trim()}")
            if (request.description.isNotBlank()) {
                appendLine("Description: ${request.description.trim()}")
            }
            appendLine(
                "Target duration: about ${request.targetDurationSec} seconds, " +
                    "so write about $sceneCount scenes (one scene per 4-6 seconds)."
            )
            appendLine(
                "Write the hook, every narration line and the call to action in this language: " +
                    "${request.language}. Visual prompts may be in English."
            )
            appendLine("Video format: ${aspectRatio(request.format)} (${request.format.label}).")
            if (request.consistencyNotes.isNotBlank()) {
                appendLine(
                    "Consistency notes (keep the same character/product/setting in every " +
                        "visual prompt): ${request.consistencyNotes.trim()}"
                )
            }
            appendLine("Hook in the first 2 seconds, call to action at the end.")
        }
        val payload = JSONObject().apply {
            put("model", config.model.trim().ifBlank { "gpt-4o-mini" })
            put("temperature", 0.8)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", system))
                put(JSONObject().put("role", "user").put("content", user))
            })
        }
        val text = postJson(
            "${config.normalizedBase()}/chat/completions",
            config.apiKey, payload, readTimeoutMs = 90_000, what = what
        )
        val root = parseJsonObject(text, what)
        val content = root.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
        if (content.isBlank()) {
            throw ProviderException("The script provider returned an empty script. Try again.")
        }
        return parseScript(content, request)
    }

    private fun parseScript(content: String, request: ScriptRequest): ScriptResult {
        var json = content.trim()
        // Strip markdown code fences if the model added them anyway.
        if (json.startsWith("```")) {
            json = json.removePrefix("```json").removePrefix("```").trim()
            if (json.endsWith("```")) json = json.removeSuffix("```").trim()
        }
        // Tolerate stray prose around the object.
        val start = json.indexOf('{')
        val end = json.lastIndexOf('}')
        if (start >= 0 && end > start) json = json.substring(start, end + 1)
        val obj = runCatching { JSONObject(json) }.getOrElse {
            throw ProviderException("The script provider returned a script PostPilot could not read. Try again.")
        }
        val scenes = mutableListOf<ScriptSceneDraft>()
        val arr = obj.optJSONArray("scenes")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val scene = arr.optJSONObject(i) ?: continue
                val narration = firstNonBlank(
                    scene, "narration", "text", "voiceover", "line", "script"
                )
                if (narration.isBlank()) continue
                val visual = firstNonBlank(
                    scene, "visualPrompt", "visual_prompt", "imagePrompt", "visual", "prompt"
                )
                scenes.add(ScriptSceneDraft(narration, visual))
            }
        }
        if (scenes.isEmpty()) {
            throw ProviderException("The script provider returned no scenes. Try again.")
        }
        return ScriptResult(
            hook = obj.optString("hook").trim().ifBlank { scenes.first().narration },
            productDescription = firstNonBlank(obj, "productDescription", "product_description", "description")
                .ifBlank { request.description.trim() },
            scenes = scenes,
            callToAction = firstNonBlank(obj, "callToAction", "call_to_action", "cta")
        )
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = obj.optString(key).trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }
}

// ------------------------------------------------------------------ Voice

/**
 * Voice synthesis over an OpenAI-compatible speech API:
 * POST {base}/audio/speech {model, input, voice, response_format:
 * "mp3", speed}. Default model "tts-1". Gender + style map to the
 * classic voice names (nova/shimmer/alloy/onyx/echo/fable) that
 * every compatible gateway accepts; putting "model|voice" in the
 * model setting overrides the voice name explicitly.
 */
class HttpVoiceProvider(private val config: ProviderConfig) : VoiceProvider {
    override val displayName: String = "AI voice provider"
    override fun isConfigured(): Boolean = config.isConfigured

    override fun synthesize(
        text: String,
        gender: VoiceGender,
        style: VoiceStyle,
        language: String,
        outFile: File
    ): Long {
        requireConfigured(config, "AI voice provider is not connected. Add it in Settings.")
        if (text.isBlank()) throw ProviderException("There is no text to speak.")
        val what = "Voice generation"
        val modelSetting = config.model.trim()
        val model = modelSetting.substringBefore('|').trim().ifBlank { "tts-1" }
        val voiceOverride = modelSetting.substringAfter('|', "").trim()
        val voice = voiceOverride.ifBlank { voiceName(gender, style) }
        // The speech API has no language field; the model speaks the
        // language of the input text, so [language] is not sent.
        val payload = JSONObject().apply {
            put("model", model)
            put("input", text)
            put("voice", voice)
            put("response_format", "mp3")
            put("speed", style.rate.toDouble().coerceIn(0.7, 1.3))
        }
        val bytes = postJsonForBytes(
            "${config.normalizedBase()}/audio/speech",
            config.apiKey, payload, readTimeoutMs = 120_000, what = what
        )
        if (bytes.isEmpty()) {
            throw ProviderException("The voice provider returned no audio. Try again.")
        }
        // Some gateways answer 200 with a JSON error body instead of audio.
        if (bytes[0] == '{'.code.toByte()) {
            val detail = extractErrorMessage(String(bytes, Charsets.UTF_8), config.apiKey)
            throw ProviderException(
                if (detail != null) "Voice generation failed. Provider said: $detail"
                else "The voice provider returned no audio. Try again."
            )
        }
        outFile.parentFile?.mkdirs()
        try {
            outFile.writeBytes(bytes)
        } catch (e: IOException) {
            throw ProviderException("The voice audio could not be saved on this phone.")
        }
        val durationMs = mediaDurationMs(outFile)
        if (durationMs <= 0) {
            outFile.delete()
            throw ProviderException("The voice provider returned audio PostPilot could not read. Try again.")
        }
        return durationMs
    }

    private fun voiceName(gender: VoiceGender, style: VoiceStyle): String = when (gender) {
        VoiceGender.FEMALE -> when (style) {
            VoiceStyle.NATURAL -> "nova"
            VoiceStyle.ENERGETIC -> "shimmer"
            VoiceStyle.CALM -> "alloy"
            VoiceStyle.PROFESSIONAL -> "nova"
            VoiceStyle.STORYTELLING -> "shimmer"
        }
        VoiceGender.MALE -> when (style) {
            VoiceStyle.NATURAL -> "onyx"
            VoiceStyle.ENERGETIC -> "echo"
            VoiceStyle.CALM -> "onyx"
            VoiceStyle.PROFESSIONAL -> "onyx"
            VoiceStyle.STORYTELLING -> "fable"
        }
    }
}

// ------------------------------------------------------------------ Image

/**
 * Image generation over an OpenAI-compatible images API:
 * POST {base}/images/generations {model, prompt, size, n:1}.
 * Default model "gpt-image-1". Accepts data[0].b64_json or
 * data[0].url and verifies the result really decodes as an image.
 */
class HttpImageProvider(private val config: ProviderConfig) : ImageProvider {
    override val displayName: String = "AI image provider"
    override fun isConfigured(): Boolean = config.isConfigured

    override fun generateImage(prompt: String, format: VideoFormat, outFile: File) {
        requireConfigured(config, "AI image provider is not connected. Add it in Settings.")
        if (prompt.isBlank()) throw ProviderException("There is no image prompt to generate from.")
        val what = "Image generation"
        val size = when (format) {
            VideoFormat.VERTICAL_9_16 -> "1024x1536"
            VideoFormat.WIDE_16_9 -> "1536x1024"
            VideoFormat.SQUARE_1_1 -> "1024x1024"
        }
        val payload = JSONObject().apply {
            put("model", config.model.trim().ifBlank { "gpt-image-1" })
            put("prompt", prompt)
            put("size", size)
            put("n", 1)
        }
        val text = postJson(
            "${config.normalizedBase()}/images/generations",
            config.apiKey, payload, readTimeoutMs = 180_000, what = what
        )
        val root = parseJsonObject(text, what)
        val first = root.optJSONArray("data")?.optJSONObject(0)
            ?: throw ProviderException("The image provider returned no image. Try again.")
        val b64 = first.optString("b64_json").trim()
        val url = first.optString("url").trim()
        outFile.parentFile?.mkdirs()
        when {
            b64.isNotEmpty() -> {
                val raw = b64.substringAfter("base64,", b64)
                val bytes = runCatching { Base64.getDecoder().decode(raw) }.getOrElse {
                    throw ProviderException("The image provider returned an image PostPilot could not read.")
                }
                if (bytes.isEmpty()) {
                    throw ProviderException("The image provider returned no image. Try again.")
                }
                try {
                    outFile.writeBytes(bytes)
                } catch (e: IOException) {
                    throw ProviderException("The image could not be saved on this phone.")
                }
            }
            url.isNotEmpty() -> downloadToFile(
                url,
                keyIfSameHost(url, config.normalizedBase(), config.apiKey),
                outFile, readTimeoutMs = 120_000, what = what
            )
            else -> throw ProviderException("The image provider returned no image. Try again.")
        }
        if (!outFile.exists() || outFile.length() == 0L || !isDecodableImage(outFile)) {
            outFile.delete()
            throw ProviderException("The image provider returned a file that is not a readable image. Try again.")
        }
    }

    private fun isDecodableImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth > 0 && options.outHeight > 0
    }
}

// ------------------------------------------------------------------ Video

/**
 * Scene-video generation over a generic async gateway contract.
 * No vendor is hardcoded; point the base URL at any gateway that
 * implements this shape:
 *
 *   POST {base}/videos/generations
 *   Authorization: Bearer {key}
 *   {
 *     "model": string,                 // user setting, default "video-model"
 *     "prompt": string,
 *     "aspect_ratio": "9:16"|"16:9"|"1:1",
 *     "duration_seconds": int,
 *     "reference_image": "data:image/png;base64,..."  // optional, < 8 MB
 *   }
 *
 * The POST may answer synchronously with a video URL in any of
 * {url, video_url, data[0].url, output.url}, or with a job id in
 * {id, job_id, data[0].id}. With a job id, PostPilot polls
 * GET {base}/videos/generations/{id} every 5 seconds for up to
 * 10 minutes. Poll responses carry status/state
 * (succeeded|completed|done -> URL fields as above;
 * failed|error -> error/message fields) and optionally progress
 * 0-100. The downloaded file must be a non-empty MP4 (ftyp box).
 * If no URL ever comes back, this throws — it never invents a video.
 */
class HttpVideoGenerationProvider(private val config: ProviderConfig) : VideoGenerationProvider {
    override val displayName: String = "AI video provider"
    override fun isConfigured(): Boolean = config.isConfigured

    override fun generateSceneVideo(
        prompt: String,
        referenceImage: File?,
        format: VideoFormat,
        durationSec: Double,
        outFile: File,
        onProgress: (Int) -> Unit
    ) {
        requireConfigured(config, "AI video provider is not connected. Add it in Settings.")
        if (prompt.isBlank()) throw ProviderException("There is no video prompt to generate from.")
        val what = "Video generation"
        val base = config.normalizedBase()
        val payload = JSONObject().apply {
            put("model", config.model.trim().ifBlank { "video-model" })
            put("prompt", prompt)
            put("aspect_ratio", aspectRatio(format))
            put("duration_seconds", durationSec.roundToInt().coerceAtLeast(1))
            referenceDataUri(referenceImage)?.let { put("reference_image", it) }
        }
        reportProgress(onProgress, 2)
        val startedAt = System.currentTimeMillis()
        var response = parseJsonObject(
            postJson("$base/videos/generations", config.apiKey, payload, 180_000, what), what
        )

        while (true) {
            val status = statusOf(response)
            if (status in FAILED_STATES) {
                throw ProviderException(failureMessage(response))
            }
            val url = videoUrlOf(response)
            if (url != null) {
                downloadAndVerify(url, base, outFile, what)
                reportProgress(onProgress, 100)
                return
            }
            if (status in DONE_STATES) {
                throw ProviderException("The video provider did not return a video.")
            }
            val jobId = jobIdOf(response)
                ?: throw ProviderException("The video provider did not return a video.")
            val elapsedMs = System.currentTimeMillis() - startedAt
            if (elapsedMs >= POLL_TIMEOUT_MS) {
                throw ProviderException(
                    "The video provider did not finish in 10 minutes. Try again later."
                )
            }
            reportProgress(onProgress, progressOf(response, elapsedMs))
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw ProviderException("Video generation was cancelled.")
            }
            val encodedId = URLEncoder.encode(jobId, "UTF-8").replace("+", "%20")
            response = parseJsonObject(
                getJson("$base/videos/generations/$encodedId", config.apiKey, 60_000, what), what
            )
        }
    }

    private fun referenceDataUri(referenceImage: File?): String? {
        if (referenceImage == null || !referenceImage.exists()) return null
        val size = referenceImage.length()
        if (size <= 0 || size >= MAX_REFERENCE_BYTES) return null
        val mime = when (referenceImage.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val bytes = runCatching { referenceImage.readBytes() }.getOrNull() ?: return null
        return "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
    }

    private fun statusOf(obj: JSONObject): String =
        obj.optString("status").ifBlank { obj.optString("state") }.trim().lowercase()

    private fun videoUrlOf(obj: JSONObject): String? {
        val candidates = listOf(
            obj.optString("url"),
            obj.optString("video_url"),
            obj.optJSONArray("data")?.optJSONObject(0)?.optString("url").orEmpty(),
            obj.optJSONObject("output")?.optString("url").orEmpty()
        )
        return candidates.firstOrNull { it.trim().startsWith("http") }?.trim()
    }

    private fun jobIdOf(obj: JSONObject): String? {
        val candidates = listOf(
            obj.optString("id"),
            obj.optString("job_id"),
            obj.optJSONArray("data")?.optJSONObject(0)?.optString("id").orEmpty()
        )
        return candidates.firstOrNull { it.isNotBlank() }?.trim()
    }

    private fun failureMessage(obj: JSONObject): String {
        val detail = extractErrorMessage(obj.toString(), config.apiKey)
        return if (detail != null) {
            "The video provider could not make this video. Provider said: $detail"
        } else {
            "The video provider could not make this video. Try a different prompt."
        }
    }

    private fun progressOf(obj: JSONObject, elapsedMs: Long): Int {
        if (obj.has("progress")) {
            val raw = obj.optDouble("progress", -1.0)
            if (raw >= 0) {
                val percent = if (raw in 0.0..1.0 && raw > 0.0) raw * 100 else raw
                return percent.roundToInt().coerceIn(2, 95)
            }
        }
        // No provider progress: estimate against a typical 4-minute job.
        val estimate = (elapsedMs.toDouble() / 240_000.0 * 95).roundToInt()
        return estimate.coerceIn(2, 95)
    }

    private fun downloadAndVerify(url: String, base: String, outFile: File, what: String) {
        downloadToFile(
            url,
            keyIfSameHost(url, base, config.apiKey),
            outFile, readTimeoutMs = 300_000, what = what
        )
        if (!outFile.exists() || outFile.length() == 0L || !hasMp4FtypBox(outFile)) {
            outFile.delete()
            throw ProviderException("The video provider returned a file that is not a readable MP4 video.")
        }
    }

    /** MP4 files carry an "ftyp" box type at bytes 4..7. */
    private fun hasMp4FtypBox(file: File): Boolean {
        if (file.length() < 12) return false
        val header = ByteArray(12)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(-1)
        if (read < 8) return false
        return String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
    }

    private fun reportProgress(onProgress: (Int) -> Unit, percent: Int) {
        // A broken UI callback must not kill a running generation.
        runCatching { onProgress(percent.coerceIn(0, 100)) }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 5_000L
        const val POLL_TIMEOUT_MS = 10 * 60 * 1000L
        const val MAX_REFERENCE_BYTES = 8L * 1024 * 1024
        val DONE_STATES = setOf("succeeded", "completed", "done", "success", "complete")
        val FAILED_STATES = setOf("failed", "error", "cancelled", "canceled")
    }
}
