package com.zramla717star.postpilot.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID

/**
 * Official TikTok API only (Login Kit + Content Posting API).
 * Mirrors ~/workspace/postpilot/tiktok_api.py (web v2) exactly:
 * OAuth authorize (registered WEB redirect URI) -> the user pastes the
 * code + state from the browser address bar (manual code-paste flow,
 * same as the web app's /auth/callback form) -> code exchange ->
 * refresh rotation (2h access / 180d refresh, new refresh token on
 * every refresh, old one discarded at once) -> creator_info/query
 * before every post -> video Direct Post FILE_UPLOAD (chunked PUT
 * per TikTok's 5–64 MB chunk rules, see planVideoUpload) / photo
 * PULL_FROM_URL (verified domain only) -> status polling
 * until PUBLISH_COMPLETE / failed / timeout. Rate limit: 6 init
 * requests/min per token.
 *
 * No TikTok developer-portal change is needed for login: the app uses
 * the already-registered Web redirect URI, so there is no Android
 * platform, no Play Store URL and no App Link involved. No password
 * is ever involved. Errors carry only TikTok's error code and its
 * message — never a credential, code or token.
 */
object TikTokApi {
    const val AUTHORIZE_URL = "https://www.tiktok.com/v2/auth/authorize/"
    const val API_BASE_URL = "https://open.tiktokapis.com"
    val SCOPES = listOf("user.info.basic", "video.upload", "video.publish")
    // Registered Web redirect URI (TikTok portal, Web platform).
    // After login TikTok lands on this page with ?code=...&state=... and
    // the user pastes both into Settings — no deep link is used.
    const val REDIRECT_URI = "https://zramla717star.github.io/postpilot/"
    const val VERIFIED_PHOTO_BASE = "https://zramla717star.github.io/postpilot/"
    const val MAX_PHOTOS_PER_POST = 35
    const val PHOTO_TITLE_MAX_LEN = 90 // photo-post title limit, UTF-16 runes
    const val PHOTO_DESCRIPTION_MAX_LEN = 4000 // photo-post description limit
    const val ACCESS_TOKEN_TTL_SECONDS = 2 * 60 * 60L       // 2 hours (1 Dec 2026 rules)
    const val REFRESH_TOKEN_TTL_SECONDS = 180 * 24 * 60 * 60L // 180 days
    const val TOKEN_REFRESH_MARGIN_SECONDS = 300L
    const val OAUTH_STATE_TTL_SECONDS = 10 * 60L
    const val STATUS_POLL_INTERVAL_MS = 5_000L
    const val STATUS_POLL_TIMEOUT_MS = 540_000L // 9 min (service budget)
    // TikTok Direct Post FILE_UPLOAD chunk rules (Direct Post
    // reference, last updated 27 Oct 2026; Media Transfer Guide,
    // 4 Aug 2026): each chunk >= 5 MB and <= 64 MB, EXCEPT the final
    // chunk, which may be larger than chunk_size (up to 128 MB) to
    // absorb trailing bytes. Videos under 5 MB are uploaded as a
    // whole, chunk_size = the entire file size. 1..1000 chunks,
    // uploaded sequentially. The old fixed 1 MiB chunk was below
    // the 5 MB minimum, so TikTok rejected video init with
    // invalid_params "The chunk size is invalid" (18 Nov 2026).
    const val VIDEO_CHUNK_MIN_BYTES = 5_242_880L   // 5 MiB
    const val VIDEO_CHUNK_MAX_BYTES = 67_108_864L  // 64 MiB
    const val VIDEO_MULTI_CHUNK_SIZE = 10_000_000L // 10 MB (docs example)

    class TikTokApiError(val code: String, val detail: String = code) : Exception("$code: $detail")

    fun generateState(): String {
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** URL-decodes a pasted value once, safely. TikTok's redirect URL
     *  percent-encodes the authorization code (e.g. %2A for '*', %21
     *  for '!'), and the token request re-encodes it on send — so a
     *  code pasted verbatim is double-encoded (%252A) and TikTok
     *  rejects it as a mismatch. Only decode when a '%' is present, so
     *  an already-decoded value (which may contain a literal '+') is
     *  never corrupted; if decoding throws, the raw value is used. */
    fun safeUrlDecode(value: String): String {
        val trimmed = value.trim()
        if ('%' !in trimmed) return trimmed
        return runCatching { URLDecoder.decode(trimmed, "UTF-8") }.getOrElse { trimmed }
    }

    /** Parses code + state out of what the user pasted. Accepts either
     *  the two separate values, or the FULL redirect URL pasted into
     *  either field (https://.../?code=...&scopes=...&state=...).
     *  Returns the decoded (code, state) pair. */
    fun extractCodeAndState(codeField: String, stateField: String): Pair<String, String> {
        var code = ""
        var state = ""
        for (candidate in listOf(codeField, stateField)) {
            val text = candidate.trim()
            if ("code=" !in text) continue
            val query = text.substringAfter('?', text)
            for (part in query.split('&')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                when (safeUrlDecode(part.substring(0, eq))) {
                    "code" -> if (code.isEmpty()) code = safeUrlDecode(part.substring(eq + 1))
                    "state" -> if (state.isEmpty()) state = safeUrlDecode(part.substring(eq + 1))
                }
            }
        }
        if (code.isEmpty()) code = safeUrlDecode(codeField)
        if (state.isEmpty()) state = safeUrlDecode(stateField)
        return code to state
    }

    fun buildAuthorizeUrl(clientKey: String, state: String): String {
        val params = listOf(
            "client_key" to clientKey,
            "scope" to SCOPES.joinToString(","),
            "response_type" to "code",
            "redirect_uri" to REDIRECT_URI,
            "state" to state
        ).joinToString("&") { (k, v) ->
            "$k=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$AUTHORIZE_URL?$params"
    }

    // ------------------------------------------------------------------ HTTP
    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
    }

    private fun postJson(path: String, payload: JSONObject, accessToken: String? = null): JSONObject {
        val conn = (URL(API_BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 60_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (accessToken != null) setRequestProperty("Authorization", "Bearer $accessToken")
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        return parseResponse(conn, topLevel = false)
    }

    private fun postForm(path: String, fields: Map<String, String>): JSONObject {
        val body = fields.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(API_BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 60_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return parseResponse(conn, topLevel = true)
    }

    private fun parseResponse(conn: HttpURLConnection, topLevel: Boolean): JSONObject {
        val code = runCatching { conn.responseCode }.getOrElse { throw TikTokApiError("network_error", "Could not reach TikTok") }
        val text = readBody(conn)
        conn.disconnect()
        val parsed = runCatching { JSONObject(text) }
            .getOrElse { throw TikTokApiError("bad_response", "Unexpected TikTok response") }
        val err = parsed.optJSONObject("error")
        if (code !in 200..299) {
            throw TikTokApiError(
                err?.optString("code", "http_$code") ?: "http_$code",
                (err?.optString("message") ?: "TikTok request failed").take(200)
            )
        }
        if (err != null && err.optString("code") !in listOf("", "ok")) {
            throw TikTokApiError(err.optString("code"), err.optString("message").take(200))
        }
        if (topLevel) return parsed
        return parsed.optJSONObject("data") ?: JSONObject()
    }

    // ------------------------------------------------------------------ OAuth
    data class TokenResponse(
        val accessToken: String,
        val refreshToken: String,
        val openId: String,
        val scope: String,
        val accessExpiresIn: Long,
        val refreshExpiresIn: Long
    )

    fun exchangeCode(clientKey: String, clientSecret: String, code: String): TokenResponse {
        val data = postForm("/v2/oauth/token/", mapOf(
            "client_key" to clientKey,
            "client_secret" to clientSecret,
            "code" to code,
            "grant_type" to "authorization_code",
            "redirect_uri" to REDIRECT_URI
        ))
        return tokenResponse(data)
    }

    fun refreshToken(clientKey: String, clientSecret: String, oldRefreshToken: String): TokenResponse {
        val data = postForm("/v2/oauth/token/", mapOf(
            "client_key" to clientKey,
            "client_secret" to clientSecret,
            "grant_type" to "refresh_token",
            "refresh_token" to oldRefreshToken
        ))
        return tokenResponse(data)
    }

    private fun tokenResponse(data: JSONObject): TokenResponse {
        val access = data.optString("access_token")
        val refresh = data.optString("refresh_token")
        if (access.isEmpty() || refresh.isEmpty()) {
            throw TikTokApiError("token_exchange_failed", "TikTok returned no tokens")
        }
        return TokenResponse(
            accessToken = access,
            refreshToken = refresh,
            openId = data.optString("open_id"),
            scope = data.optString("scope"),
            accessExpiresIn = data.optLong("expires_in", ACCESS_TOKEN_TTL_SECONDS),
            refreshExpiresIn = data.optLong("refresh_expires_in", REFRESH_TOKEN_TTL_SECONDS)
        )
    }

    /** Returns a usable access token, refreshing first if near expiry.
     *  The NEW refresh token is saved at once; the old one is discarded. */
    fun ensureAccessToken(prefs: SecurePrefs): String {
        val now = System.currentTimeMillis() / 1000
        if (prefs.accessToken.isNotBlank() &&
            now < prefs.accessExpiresAt - TOKEN_REFRESH_MARGIN_SECONDS
        ) return prefs.accessToken
        if (prefs.refreshToken.isBlank() || now >= prefs.refreshExpiresAt) {
            throw TikTokApiError("no_valid_token", "No valid refresh token — log in again via TikTok OAuth")
        }
        val tokens = refreshToken(prefs.clientKey, prefs.clientSecret, prefs.refreshToken)
        prefs.accessToken = tokens.accessToken
        prefs.refreshToken = tokens.refreshToken // old refresh token now invalid — never reused
        prefs.openId = tokens.openId
        prefs.accessExpiresAt = now + tokens.accessExpiresIn
        prefs.refreshExpiresAt = now + tokens.refreshExpiresIn
        return tokens.accessToken
    }

    // ------------------------------------------------------------------ posting
    fun validatePhotoUrls(urls: List<String>): List<String> {
        if (urls.isEmpty()) {
            throw TikTokApiError(
                "url_ownership_unverified",
                "Picture posts need public photo URLs on the verified domain"
            )
        }
        if (urls.size > MAX_PHOTOS_PER_POST) {
            throw TikTokApiError("too_many_photos", "Max $MAX_PHOTOS_PER_POST photos per post")
        }
        urls.forEach { url ->
            if (!url.startsWith(VERIFIED_PHOTO_BASE)) {
                throw TikTokApiError(
                    "url_ownership_unverified",
                    "Photo URL is not on the verified domain"
                )
            }
        }
        return urls
    }

    fun creatorInfoQuery(accessToken: String): JSONObject =
        postJson("/v2/post/publish/creator_info/query/", JSONObject(), accessToken)

    /** Privacy level for post_info. TikTok rejects the content/init
     *  call with invalid_params when privacy_level is missing, so it is
     *  NEVER omitted. While the app is unaudited ([auditPassed] false)
     *  TikTok's Content Sharing Guidelines allow ONLY SELF_ONLY — and
     *  only to a private account — so SELF_ONLY is forced regardless
     *  of what creator_info offers: it offers PUBLIC_TO_EVERYONE even
     *  to unaudited clients, and requesting it is blocked at init with
     *  unaudited_client_can_only_post_to_private_accounts (seen on the
     *  18 Nov 2026 retry, after the account was already private).
     *  After the audit passes, PUBLIC_TO_EVERYONE is preferred when
     *  offered, else the first offered level. */
    fun selectPrivacyLevel(offered: List<String>, auditPassed: Boolean): String = when {
        !auditPassed -> "SELF_ONLY"
        "PUBLIC_TO_EVERYONE" in offered -> "PUBLIC_TO_EVERYONE"
        offered.isNotEmpty() -> offered[0]
        else -> "SELF_ONLY"
    }

    /** Privacy level actually sent for a saved post. While
     *  unaudited it is always SELF_ONLY. When audited, the level
     *  chosen on the compose screen is honoured when it is one of
     *  the options creator_info returned for this account;
     *  otherwise (stale choice, or an old item saved before v1.0.9)
     *  it falls back to selectPrivacyLevel. */
    fun resolvePublishPrivacy(
        savedPrivacy: String?,
        offered: List<String>,
        auditPassed: Boolean
    ): String = when {
        !auditPassed -> "SELF_ONLY"
        savedPrivacy != null && savedPrivacy in offered -> savedPrivacy
        else -> selectPrivacyLevel(offered, true)
    }

    private fun postInfo(item: QueueItem, privacyLevel: String): JSONObject {
        val title = listOf(item.caption.trim(), item.hashtags.trim())
            .filter { it.isNotEmpty() }.joinToString(" ").take(2200)
        return JSONObject().apply {
            put("title", title)
            put("privacy_level", privacyLevel)
            // Interaction toggles from the compose screen (v1.0.9):
            // a toggle OFF means the interaction is disabled.
            put("disable_duet", !item.allowDuet)
            put("disable_comment", !item.allowComment)
            put("disable_stitch", !item.allowStitch)
            // Content disclosure from the compose screen.
            put("brand_content_toggle", item.disclosureOn && item.disclosureBranded)
            put("brand_organic_toggle", item.disclosureOn && item.disclosureYourBrand)
        }
    }

    /** Truncate to at most [max] UTF-16 code units, cutting at the
     *  last word boundary at or before the limit so no word is split.
     *  A surrogate pair is never split at the cut point. */
    fun truncateAtWordBoundary(text: String, max: Int): String {
        val trimmed = text.trim()
        if (trimmed.length <= max) return trimmed
        var cut = trimmed.take(max)
        if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) {
            cut = cut.dropLast(1)
        }
        val lastSpace = cut.lastIndexOf(' ')
        val result = if (lastSpace > 0) cut.substring(0, lastSpace) else cut
        return result.trimEnd()
    }

    /** Photo-post post_info (content/init) follows a DIFFERENT schema
     *  from video posts: title max 90 UTF-16 runes, the full text in
     *  a separate description field (max 4000), and NO disable_duet /
     *  disable_stitch keys. Sending the video shape (objects in
     *  photo_images, a >90-char title, duet/stitch keys) is rejected
     *  with invalid_params ("The request parameter type is
     *  incorrect"). Video posts keep using postInfo() above.
     *  auto_add_music is true: TikTok adds music to the photo post
     *  itself. The API has no music_id for photo posts, so no
     *  specific song can be chosen — TikTok picks the track. */
    private fun photoPostInfo(item: QueueItem, privacyLevel: String): JSONObject {
        val fullText = listOf(item.caption.trim(), item.hashtags.trim())
            .filter { it.isNotEmpty() }.joinToString(" ")
        return JSONObject().apply {
            put("title", truncateAtWordBoundary(fullText, PHOTO_TITLE_MAX_LEN))
            put("description", fullText.take(PHOTO_DESCRIPTION_MAX_LEN))
            put("privacy_level", privacyLevel)
            // Interaction toggle from the compose screen (v1.0.9):
            // photo posts offer Allow Comment only.
            put("disable_comment", !item.allowComment)
            // Content disclosure from the compose screen.
            put("brand_content_toggle", item.disclosureOn && item.disclosureBranded)
            put("brand_organic_toggle", item.disclosureOn && item.disclosureYourBrand)
            put("auto_add_music", true)
        }
    }

    /** One chunk of a video FILE_UPLOAD: inclusive byte range
     *  [startByte, endByte] of a file of [totalBytes] bytes. */
    data class VideoChunk(val index: Int, val startByte: Long, val endByte: Long) {
        val length: Long get() = endByte - startByte + 1
        fun contentRange(totalBytes: Long): String = "bytes $startByte-$endByte/$totalBytes"
    }

    /** The chunk plan for a video FILE_UPLOAD: the chunk_size and
     *  total_chunk_count sent to video/init, plus every chunk's byte
     *  range in upload order. */
    data class VideoUploadPlan(val chunkSize: Long, val totalChunks: Long, val videoSize: Long) {
        /** Non-final chunks are exactly chunkSize bytes; the final
         *  chunk absorbs the remainder (chunkSize + videoSize %
         *  chunkSize, or chunkSize when the size divides evenly) —
         *  the docs' worked example: 50,000,123 bytes, chunk_size
         *  10,000,000, total_chunk_count 5, final chunk 10,000,123. */
        fun chunks(): List<VideoChunk> = (0 until totalChunks.toInt()).map { i ->
            val start = i * chunkSize
            val end = if (i == totalChunks.toInt() - 1) videoSize - 1 else start + chunkSize - 1
            VideoChunk(i, start, end)
        }
    }

    /** Computes the upload plan from the real file size, following
     *  TikTok's chunk rules exactly. A file up to one chunk_size
     *  (10,000,000 bytes) goes as a SINGLE whole-file chunk
     *  (chunk_size = file size — also the rule for videos under
     *  5 MB); larger files are split into 10,000,000-byte chunks,
     *  total_chunk_count = floor(video_size / 10,000,000), the
     *  final chunk absorbing the remainder. This reproduces the
     *  docs' worked example: 50,000,123 bytes -> 5 chunks of
     *  10,000,000 x4 + 10,000,123. (A single chunk of up to 64 MB
     *  would also be legal per the docs, but the plan uses 10 MB
     *  chunks above 10 MB so the init fields match the documented
     *  example.) Pure function — used by initVideo(),
     *  uploadVideoFile() and the JVM harness. */
    fun planVideoUpload(videoSize: Long): VideoUploadPlan {
        require(videoSize > 0) { "videoSize must be positive" }
        if (videoSize <= VIDEO_MULTI_CHUNK_SIZE) {
            return VideoUploadPlan(videoSize, 1, videoSize)
        }
        val total = videoSize / VIDEO_MULTI_CHUNK_SIZE // floor
        return if (total == 1L) {
            // (10 MB, 20 MB): one chunk holding the whole file.
            VideoUploadPlan(videoSize, 1, videoSize)
        } else {
            VideoUploadPlan(VIDEO_MULTI_CHUNK_SIZE, total, videoSize)
        }
    }

    /** Builds the video/init payload WITHOUT sending it — used by
     *  initVideo() and by the JVM harness. chunk_size /
     *  total_chunk_count come from planVideoUpload(videoSize). */
    fun buildVideoInitPayload(item: QueueItem, videoSize: Long, privacyLevel: String): JSONObject {
        val plan = planVideoUpload(videoSize)
        return JSONObject().apply {
            put("post_info", postInfo(item, privacyLevel))
            put("source_info", JSONObject().apply {
                put("source", "FILE_UPLOAD")
                put("video_size", videoSize)
                put("chunk_size", plan.chunkSize)
                put("total_chunk_count", plan.totalChunks)
            })
        }
    }

    private fun initVideo(accessToken: String, item: QueueItem, videoFile: File, privacyLevel: String): JSONObject {
        val payload = buildVideoInitPayload(item, videoFile.length(), privacyLevel)
        return postJson("/v2/post/publish/video/init/", payload, accessToken)
    }

    /** Uploads a video in planVideoUpload() chunks, sequentially,
     *  to the init upload_url (used whole, query params included).
     *  Each PUT sends exactly one chunk with Content-Type video/mp4,
     *  Content-Length = this chunk's byte size, and Content-Range:
     *  bytes {first}-{last}/{total}. TikTok answers 206 per
     *  non-final chunk and 201 once all parts are uploaded; any
     *  non-2xx aborts the post. Bytes are streamed from disk in
     *  256 KiB slices so a 64 MB single chunk never sits in memory.
     *  [openConnection] is injectable so the JVM harness can drive
     *  this exact loop against a recording fake connection (this
     *  VM's sandbox blocks Java loopback TCP, so a local test
     *  server is unreachable from Kotlin); production passes the
     *  default, which opens a real connection. */
    fun uploadVideoFile(
        uploadUrl: String,
        videoFile: File,
        openConnection: (URL) -> HttpURLConnection =
            { url -> url.openConnection() as HttpURLConnection }
    ) {
        val size = videoFile.length()
        val plan = planVideoUpload(size)
        videoFile.inputStream().buffered().use { input ->
            val buf = ByteArray(256 * 1024)
            for (chunk in plan.chunks()) {
                val conn = openConnection(URL(uploadUrl)).apply {
                    requestMethod = "PUT"
                    connectTimeout = 60_000
                    readTimeout = 120_000
                    doOutput = true
                    setRequestProperty("Content-Type", "video/mp4")
                    setRequestProperty("Content-Range", chunk.contentRange(size))
                    setFixedLengthStreamingMode(chunk.length.toInt())
                }
                conn.outputStream.use { out ->
                    var remaining = chunk.length
                    while (remaining > 0) {
                        val want = minOf(buf.size.toLong(), remaining).toInt()
                        val read = input.read(buf, 0, want)
                        if (read <= 0) throw TikTokApiError(
                            "video_read_error", "Video file ended mid-chunk"
                        )
                        out.write(buf, 0, read)
                        remaining -= read
                    }
                }
                val code = runCatching { conn.responseCode }
                    .getOrElse { throw TikTokApiError("network_error", "Video chunk upload failed") }
                conn.disconnect()
                if (code !in 200..299) {
                    throw TikTokApiError("http_$code", "Video chunk upload failed")
                }
            }
        }
    }

    /** Builds the content/init payload for a photo post WITHOUT
     *  sending it — used by initPhoto() and by the JVM harness.
     *  photo_images is list<string> (plain URL strings, NOT
     *  [{"image_url": ...}] objects); is_aigc is true because the
     *  photos are AI-generated. */
    fun buildPhotoInitPayload(item: QueueItem, privacyLevel: String): JSONObject {
        val urls = validatePhotoUrls(item.photoUrls)
        val images = JSONArray()
        urls.forEach { images.put(it) }
        return JSONObject().apply {
            put("post_info", photoPostInfo(item, privacyLevel))
            put("source_info", JSONObject().apply {
                put("source", "PULL_FROM_URL")
                put("photo_cover_index", 0)
                put("photo_images", images)
            })
            put("post_mode", "DIRECT_POST")
            put("media_type", "PHOTO")
            put("is_aigc", true)
        }
    }

    private fun initPhoto(accessToken: String, item: QueueItem, privacyLevel: String): JSONObject {
        return postJson("/v2/post/publish/content/init/", buildPhotoInitPayload(item, privacyLevel), accessToken)
    }

    fun fetchPublishStatus(accessToken: String, publishId: String): JSONObject =
        postJson("/v2/post/publish/status/fetch/",
            JSONObject().put("publish_id", publishId), accessToken)

    /** Polls until PUBLISH_COMPLETE / FAILED / timeout. Returns final status dict. */
    fun pollPublishStatus(accessToken: String, publishId: String): JSONObject {
        val deadline = System.currentTimeMillis() + STATUS_POLL_TIMEOUT_MS
        var last = JSONObject()
        while (System.currentTimeMillis() < deadline) {
            last = fetchPublishStatus(accessToken, publishId)
            val status = last.optString("status", "").uppercase()
            if (status in listOf("PUBLISH_COMPLETE", "FAILED", "PUBLISH_FAILED")) return last
            Thread.sleep(STATUS_POLL_INTERVAL_MS)
        }
        throw TikTokApiError("publish_timeout", "Publish did not finish in time")
    }

    data class PublishResult(val publishId: String, val status: String, val privacyLevel: String?)

    /**
     * Publish one due SELECTED post. Guards: Prepared/Skipped are never sent.
     * Returns publish id, final status and the privacy level TikTok applied
     * (SELF_ONLY before the content audit passes is expected, not a bug).
     */
    fun publishPost(item: QueueItem, prefs: SecurePrefs, videosDir: File): PublishResult {
        if (item.selection != Selection.SELECTED) {
            throw TikTokApiError("not_selected", "Only Selected posts may be published")
        }
        if (!PublishPolicy.isDue(item, System.currentTimeMillis())) {
            throw TikTokApiError("not_due", "Post is not due yet")
        }
        val accessToken = ensureAccessToken(prefs)
        val creator = creatorInfoQuery(accessToken)
        val offered = (0 until (creator.optJSONArray("privacy_level_options")?.length() ?: 0))
            .map { creator.optJSONArray("privacy_level_options")!!.optString(it) }
        // privacy_level is never omitted (see selectPrivacyLevel).
        // The level chosen on the compose screen is honoured when
        // audited and offered; unaudited apps are forced SELF_ONLY
        // regardless of what creator_info offers — see the
        // auditPassed flag.
        val privacyLevel = resolvePublishPrivacy(item.privacyLevel, offered, prefs.auditPassed)
        val publishId: String
        when (item.postType) {
            PostType.VIDEO -> {
                val name = item.videoFileName
                    ?: throw TikTokApiError("no_video", "Video post has no video file")
                val videoFile = File(videosDir, name)
                if (!videoFile.exists()) {
                    throw TikTokApiError("no_video", "Video file not found on this phone")
                }
                val init = initVideo(accessToken, item, videoFile, privacyLevel)
                publishId = init.optString("publish_id")
                val uploadUrl = init.optString("upload_url")
                if (publishId.isEmpty() || uploadUrl.isEmpty()) {
                    throw TikTokApiError("video_init_failed", "Video init returned no publish_id")
                }
                uploadVideoFile(uploadUrl, videoFile)
            }
            PostType.PICTURES -> {
                val init = initPhoto(accessToken, item, privacyLevel)
                publishId = init.optString("publish_id")
                if (publishId.isEmpty()) {
                    throw TikTokApiError("photo_init_failed", "Photo init returned no publish_id")
                }
            }
        }
        val final = pollPublishStatus(accessToken, publishId)
        return PublishResult(
            publishId = publishId,
            status = final.optString("status", "").uppercase(),
            privacyLevel = privacyLevel
        )
    }
}
