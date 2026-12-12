package com.zramla717star.postpilot.studio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Free, offline voice using the phone's built-in Android
 * TextToSpeech engine. No account, no key, no network.
 *
 * Threading: the TextToSpeech constructor needs a Looper thread, so
 * the engine is created on the main thread and [synthesize] (called
 * from background threads) waits on a latch for init. [preview] may
 * be called from the main thread: if the engine is not ready yet it
 * kicks off init in the background and returns silently instead of
 * blocking (and deadlocking) the UI thread.
 *
 * Gender: a matching named voice is picked from the engine's voice
 * list when one is identifiable; otherwise pitch separates female
 * (1.15x) from male (0.85x), scaled by the style's pitch shift.
 * Only installed offline voices are selected (network-required and
 * not-installed voices are excluded). Language tries ur -> ur-PK
 * and en -> en-US; an unsupported requested language fails with a
 * message naming it instead of silently using another language.
 *
 * After [shutdown], the next use re-initializes a fresh engine.
 */
class OnDeviceVoice(context: Context) : VoiceProvider {

    private val appContext: Context = context.applicationContext

    override val displayName: String = "On-device voice (free)"

    /** Always "configured": engine availability is checked at use. */
    override fun isConfigured(): Boolean = true

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready: Boolean = false

    /** Bumped on timeout/shutdown so a late init callback discards
     *  its engine instead of resurrecting a shut-down voice. */
    @Volatile
    private var generation: Int = 0

    /** Serializes init/shutdown. Never held by TTS callbacks. */
    private val stateLock = ReentrantLock()

    /** Serializes synthesis: TTS is a single stream. */
    private val synthLock = ReentrantLock()

    // ------------------------------------------------------------------ public

    override fun synthesize(
        text: String,
        gender: VoiceGender,
        style: VoiceStyle,
        language: String,
        outFile: File
    ): Long {
        if (text.isBlank()) throw ProviderException("There is no text to speak.")
        synthLock.withLock {
            val engine = ensureEngine()
            configure(engine, gender, style, language)

            outFile.parentFile?.mkdirs()
            if (outFile.exists()) outFile.delete()

            val utteranceId = "postpilot-" + UUID.randomUUID().toString()
            val latch = CountDownLatch(1)
            val failure = AtomicReference<String?>(null)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) {
                    if (id == utteranceId) latch.countDown()
                }

                @Deprecated("Deprecated in API 21")
                override fun onError(id: String?) {
                    if (id == utteranceId) {
                        failure.set("The on-device voice could not speak this line.")
                        latch.countDown()
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId) {
                        failure.set("The on-device voice could not speak this line (error $errorCode).")
                        latch.countDown()
                    }
                }
            })

            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val result = engine.synthesizeToFile(text, params, outFile, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                throw ProviderException("The on-device voice could not speak this line.")
            }
            val timeoutMs = (30_000L + text.length * 200L).coerceAtMost(600_000L)
            val finished = try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                runCatching { engine.stop() }
                throw ProviderException("Voice generation was cancelled.")
            }
            if (!finished) {
                runCatching { engine.stop() }
                outFile.delete()
                throw ProviderException("The on-device voice took too long. Try a shorter line.")
            }
            failure.get()?.let {
                outFile.delete()
                throw ProviderException(it)
            }
            if (!outFile.exists() || outFile.length() == 0L || !isWavFile(outFile)) {
                outFile.delete()
                throw ProviderException("The on-device voice produced no audio. Try again.")
            }
            val durationMs = mediaDurationMs(outFile)
            if (durationMs <= 0) {
                outFile.delete()
                throw ProviderException("The on-device voice produced audio PostPilot could not read.")
            }
            return durationMs
        }
    }

    /**
     * Speaks [text] aloud right away (QUEUE_FLUSH), non-blocking.
     * Errors are swallowed: the UI already labels this engine, and a
     * failed preview must never crash or hang the screen. If the
     * engine is still initializing, this preview is skipped and the
     * next one will work.
     */
    fun preview(text: String, gender: VoiceGender, style: VoiceStyle, language: String) {
        if (text.isBlank()) return
        try {
            if (!ready) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    kickOffInitAsync()
                    return
                }
                ensureEngine()
            }
            // Don't fight an in-progress synthesis for the stream.
            if (!synthLock.tryLock()) return
            try {
                val engine = tts ?: return
                configure(engine, gender, style, language)
                val params = Bundle().apply {
                    putString(
                        TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID,
                        "postpilot-preview-" + UUID.randomUUID().toString()
                    )
                }
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, params.getString(
                    TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID
                ))
            } finally {
                synthLock.unlock()
            }
        } catch (e: Exception) {
            // Silent by design (see KDoc).
        }
    }

    /** Stops and releases the engine. Idempotent; next use re-inits. */
    fun shutdown() {
        stateLock.withLock {
            generation++
            val engine = tts
            tts = null
            ready = false
            if (engine != null) {
                runCatching { engine.stop() }
                runCatching { engine.shutdown() }
            }
        }
    }

    // ------------------------------------------------------------------ engine

    private fun kickOffInitAsync() {
        Thread {
            runCatching { ensureEngine() }
        }.apply { isDaemon = true }.start()
    }

    /**
     * Returns a ready engine, creating it on the main thread if
     * needed. Must not be called on the main thread before the
     * engine exists (init is posted to the main Looper, so waiting
     * there would deadlock); callers on the main thread use
     * [preview]'s async kick-off instead.
     */
    private fun ensureEngine(): TextToSpeech {
        tts?.let { if (ready) return it }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw ProviderException("On-device voice is still starting. Try again in a moment.")
        }
        stateLock.withLock {
            tts?.let { if (ready) return it }
            val gen = ++generation
            val latch = CountDownLatch(1)
            val initStatus = AtomicReference<Int?>(null)
            Handler(Looper.getMainLooper()).post {
                // Holder because the init callback could, in
                // principle, fire before the constructor returns.
                val holder = AtomicReference<TextToSpeech?>(null)
                fun onInit(status: Int, engine: TextToSpeech?) {
                    if (gen != generation) {
                        // Timed out or shut down meanwhile: discard.
                        runCatching { engine?.shutdown() }
                    } else if (status == TextToSpeech.SUCCESS && engine != null) {
                        tts = engine
                        ready = true
                        initStatus.set(status)
                    } else {
                        initStatus.set(TextToSpeech.ERROR)
                        runCatching { engine?.shutdown() }
                    }
                    latch.countDown()
                }
                try {
                    val engine = TextToSpeech(appContext) { status ->
                        val created = holder.get()
                        if (created == null) {
                            // Synchronous callback: record the status;
                            // the code below finishes the setup and
                            // only then releases the waiting thread.
                            initStatus.set(status)
                        } else {
                            onInit(status, created)
                        }
                    }
                    holder.set(engine)
                    initStatus.get()?.let { status ->
                        // Callback already fired during construction:
                        // settle state, then release the waiter.
                        if (gen != generation) {
                            runCatching { engine.shutdown() }
                        } else if (status == TextToSpeech.SUCCESS) {
                            tts = engine
                            ready = true
                        } else {
                            runCatching { engine.shutdown() }
                        }
                        latch.countDown()
                    }
                } catch (e: Exception) {
                    initStatus.set(TextToSpeech.ERROR)
                    latch.countDown()
                }
            }
            val finished = try {
                latch.await(INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                generation++
                throw ProviderException("Voice generation was cancelled.")
            }
            if (!finished) {
                generation++ // late callback discards its engine
                tts = null
                ready = false
                throw ProviderException("On-device voice is not available on this phone.")
            }
            val engine = tts
            if (initStatus.get() != TextToSpeech.SUCCESS || engine == null || !ready) {
                tts = null
                ready = false
                throw ProviderException("On-device voice is not available on this phone.")
            }
            return engine
        }
    }

    /** Applies language, gender voice/pitch and rate. Throws
     *  [ProviderException] when no usable language exists. */
    private fun configure(
        engine: TextToSpeech,
        gender: VoiceGender,
        style: VoiceStyle,
        language: String
    ) {
        val locale = selectLanguage(engine, language)
        val matchedVoice = pickVoice(engine, locale, gender)
        if (matchedVoice != null) {
            runCatching { engine.voice = matchedVoice }
            engine.setPitch(style.pitchShift.coerceIn(0.5f, 2.0f))
        } else {
            // No identifiable gendered offline voice: still pin an
            // installed offline voice for the language when one is
            // listed, so the engine cannot drift to a network voice
            // (which would break offline use). Pitch splits gender.
            val offline = offlineVoices(engine, locale).firstOrNull()
            if (offline != null) {
                runCatching { engine.voice = offline }
            } else {
                runCatching {
                    engine.defaultVoice?.let {
                        if (it.locale?.language == locale.language &&
                            !it.isNetworkConnectionRequired
                        ) engine.voice = it
                    }
                }
            }
            val base = if (gender == VoiceGender.FEMALE) 1.15f else 0.85f
            engine.setPitch((base * style.pitchShift).coerceIn(0.5f, 2.0f))
        }
        engine.setSpeechRate(style.rate.coerceIn(0.5f, 2.0f))
    }

    private fun selectLanguage(engine: TextToSpeech, language: String): Locale {
        val tag = language.trim().ifBlank { "en" }
        val candidates = LinkedHashSet<Locale>()
        runCatching { Locale.forLanguageTag(tag.replace('_', '-')) }
            .getOrNull()
            ?.takeIf { it.language.isNotEmpty() }
            ?.let { candidates.add(it) }
        when (tag.substringBefore('-').substringBefore('_').lowercase()) {
            "ur" -> candidates.add(Locale("ur", "PK"))
            "en" -> candidates.add(Locale.US)
        }
        candidates.add(Locale(tag.substringBefore('-').substringBefore('_').lowercase()))
        for (candidate in candidates) {
            val result = runCatching { engine.setLanguage(candidate) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (result >= TextToSpeech.LANG_AVAILABLE) return candidate
        }
        // Never silently read e.g. Urdu text with an English voice:
        // a missing requested language is a clear, fixable error.
        throw ProviderException(
            "On-device voice does not support the language \"$language\" on this phone. " +
                "Install that voice in the phone's text-to-speech settings, or connect an AI voice provider."
        )
    }

    /**
     * Finds an identifiable female/male voice for [locale], or null
     * when the engine's names give nothing away (pitch then decides).
     * "female" is checked before "male" because it contains "male".
     */
    /**
     * Installed voices for [locale] that work without a network:
     * network-required voices and voices whose data is not installed
     * yet are excluded, exact-country matches first. This is what
     * makes the on-device engine genuinely offline when the phone
     * has a downloaded voice for the language.
     */
    private fun offlineVoices(engine: TextToSpeech, locale: Locale): List<Voice> {
        val voices = runCatching { engine.voices }.getOrNull() ?: return emptyList()
        return voices
            .filter { it.locale?.language == locale.language }
            .filter { !it.isNetworkConnectionRequired }
            .filter {
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in
                    (runCatching { it.features }.getOrNull() ?: emptySet())
            }
            .sortedByDescending {
                if (it.locale?.country.equals(locale.country, ignoreCase = true)) 1 else 0
            }
    }

    private fun pickVoice(engine: TextToSpeech, locale: Locale, gender: VoiceGender): Voice? =
        offlineVoices(engine, locale).firstOrNull { voiceGenderOf(it.name) == gender }

    private fun voiceGenderOf(name: String?): VoiceGender? {
        val n = name?.lowercase() ?: return null
        return when {
            "female" in n || "woman" in n || "#f" in n || "-f-" in n || "_f_" in n ->
                VoiceGender.FEMALE
            "male" in n || "man" in n || "#m" in n || "-m-" in n || "_m_" in n ->
                VoiceGender.MALE
            else -> null
        }
    }

    private fun isWavFile(file: File): Boolean {
        if (file.length() < 12) return false
        val header = ByteArray(12)
        val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(-1)
        if (read < 12) return false
        return String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
    }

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

    private companion object {
        const val INIT_TIMEOUT_MS = 10_000L
    }
}
