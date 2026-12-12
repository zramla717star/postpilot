package com.zramla717star.postpilot.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioFormat
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Local video assembly engine for AI Video Studio. Turns a
 * [VideoProject] (scene images or AI scene videos + optional voice
 * lines) into one playable MP4 entirely on this phone: no backend,
 * no third-party libraries, framework MediaCodec/MediaMuxer only.
 *
 * How it works (Grafika TextureMovieEncoder pattern):
 *  - Video: H.264 encoder fed through its input Surface. Frames are
 *    drawn with GLES20 (textured quad) into an EGL window surface
 *    wrapping the codec surface; timestamps come from
 *    eglPresentationTimeANDROID. Canvas on a codec surface is not
 *    supported, hence real GL.
 *  - Image scenes get a slow Ken Burns zoom (alternating in/out per
 *    scene) with a slight pan, centre-crop filled to the format.
 *  - AI scene-video scenes are sampled frame-by-frame with
 *    [MediaMetadataRetriever.getFrameAtTime] (OPTION_CLOSEST) and
 *    drawn through the same GL path. This was chosen over a
 *    decoder-surface-to-encoder-surface pipeline because it is far
 *    more reliable across devices (rotation and colour conversion
 *    are handled by the retriever, no shared-EGL-context sync).
 *    Limits: it is slow — every output frame is an accurate seek —
 *    so it suits the short clips AI providers return (a few seconds
 *    per scene), not long source videos. If the clip is shorter
 *    than the scene, the last frame is held; if longer, it is cut
 *    at the scene duration. No Ken Burns on video scenes (they
 *    already move); they are centre-crop filled.
 *  - Audio: each scene's voice file (WAV from on-device TTS, MP3
 *    from a provider, anything MediaExtractor can read) is decoded
 *    to PCM16, resampled to 44.1 kHz stereo, and laid onto a PCM
 *    timeline file at the scene's start offset, padded with
 *    silence to the scene's effective duration. The timeline is
 *    encoded to AAC-LC 128 kbps. A silent AAC track is always
 *    included even when no scene has voice, because players and
 *    TikTok handle MP4s with an audio track more reliably.
 *  - Muxing: both encoders are drained as frames/PCM are fed in
 *    timeline order; samples arriving before both encoder formats
 *    are known are buffered briefly and flushed in PTS order once
 *    the muxer starts.
 *
 * [assemble] is blocking and CPU-heavy: call it on a background
 * thread. On failure the partial output is deleted and an
 * [AssemblyException] with a user-readable message is thrown.
 */
object VideoAssembler {

    class AssemblyException(message: String) : Exception(message)

    private const val FPS = 30
    private const val AUDIO_SAMPLE_RATE = 44_100
    private const val AUDIO_CHANNELS = 2
    private const val AUDIO_BIT_RATE = 128_000
    /** Bytes per stereo PCM16 frame. */
    private const val PCM_FRAME_BYTES = AUDIO_CHANNELS * 2
    private const val MAX_PENDING_BYTES = 32L * 1024 * 1024

    /**
     * Assembles [project] into `final_<timestamp>.mp4` inside the
     * project directory and returns that file.
     *
     * [onProgress] receives monotonic 0..100 percentages with a
     * stage label; it is called on the calling (background) thread,
     * so the caller must hop to the UI thread itself.
     * [context] is currently unused (all paths come from [store])
     * and kept for API stability.
     */
    fun assemble(
        context: Context,
        project: VideoProject,
        store: StudioStore,
        onProgress: (percent: Int, stage: String) -> Unit
    ): File {
        val progress = Progress(onProgress)
        validateVisuals(project, store)

        val width = project.format.width
        val height = project.format.height
        val sceneDurations = project.scenes.map { it.effectiveDurationSec() }
        val totalDurationSec = sceneDurations.sum()
        val totalFrames = max(1, (totalDurationSec * FPS).roundToInt())

        // Scene boundaries in frames and in audio samples, derived
        // from cumulative time so rounding never drifts.
        val sceneStartFrame = IntArray(project.scenes.size)
        val sceneEndFrame = IntArray(project.scenes.size)
        val sceneStartSample = LongArray(project.scenes.size)
        val sceneEndSample = LongArray(project.scenes.size)
        var cumSec = 0.0
        for (i in project.scenes.indices) {
            sceneStartFrame[i] = (cumSec * FPS).roundToInt()
            sceneStartSample[i] = (cumSec * AUDIO_SAMPLE_RATE).roundToInt().toLong()
            cumSec += sceneDurations[i]
            sceneEndFrame[i] = (cumSec * FPS).roundToInt()
            sceneEndSample[i] = (cumSec * AUDIO_SAMPLE_RATE).roundToInt().toLong()
        }
        sceneEndFrame[project.scenes.lastIndex] = totalFrames
        // Midpoint of each scene (microseconds), used after muxing
        // to verify the pictures really rendered (not blank frames).
        val sceneMidpointUs = LongArray(project.scenes.size)
        var midCumSec = 0.0
        for (i in project.scenes.indices) {
            sceneMidpointUs[i] =
                ((midCumSec + sceneDurations[i] / 2.0) * 1_000_000.0).toLong()
            midCumSec += sceneDurations[i]
        }

        val projectDir = store.projectDir(project.id)
        val outputFile = File(projectDir, "final_" + System.currentTimeMillis() + ".mp4")
        val pcmFile = File(projectDir, "pcm_tmp_" + System.currentTimeMillis() + ".raw")

        var videoCodec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var inputSurface: Surface? = null
        var egl: EncoderSurface? = null
        var muxer: MediaMuxer? = null
        var muxState: MuxState? = null
        var muxerStopped = false
        var success = false
        try {
            progress.emit(1, "Preparing voices")
            buildPcmTimeline(project, store, pcmFile, sceneStartSample, sceneEndSample, progress)

            val pixels = width.toLong() * height.toLong()
            val videoBitRate = (8_000_000L * pixels / (1080L * 1920L))
                .toInt().coerceIn(2_000_000, 16_000_000)
            // Prefer Main profile / Level 4.2 (covers 1080x1920@30)
            // for decoder compatibility; if this phone's encoder
            // rejects the explicit profile, fall back to its default
            // rather than failing the whole assembly.
            val started = startVideoEncoder(width, height, videoBitRate, withProfile = true)
                ?: startVideoEncoder(width, height, videoBitRate, withProfile = false)
                ?: throw AssemblyException(
                    "This phone could not start video encoding."
                )
            videoCodec = started.first
            inputSurface = started.second

            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNELS
            ).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE)
            }
            audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audioCodec.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioCodec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxState = MuxState(muxer)
            egl = EncoderSurface(inputSurface, width, height)

            progress.emit(10, "Making video")
            encodeAll(
                project, store, egl, videoCodec, audioCodec, muxState, pcmFile,
                sceneStartFrame, sceneEndFrame, totalFrames, progress
            )
            progress.emit(97, "Finishing video")
            // Finalize BEFORE declaring success: MediaMuxer.stop()
            // writes the moov atom, and its failure must fail the
            // assembly instead of leaving a corrupt "completed" MP4.
            if (muxState?.started != true) {
                throw AssemblyException("Video encoding produced no output on this phone.")
            }
            try {
                muxer.stop()
                muxerStopped = true
            } catch (e: Exception) {
                throw AssemblyException(
                    "Could not finish the video file: " +
                        (e.message ?: e.javaClass.simpleName)
                )
            }
            validateOutput(outputFile, width, height, sceneMidpointUs)
            success = true
        } catch (e: AssemblyException) {
            throw e
        } catch (e: Exception) {
            throw AssemblyException(
                "Could not make the video: " + (e.message ?: e.javaClass.simpleName)
            )
        } finally {
            runCatching { egl?.release() }
            runCatching { videoCodec?.stop() }
            runCatching { videoCodec?.release() }
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            // On the success path the muxer was already stopped (and
            // its failure propagated) above. Here we only stop a
            // started muxer on failure paths, best-effort, so cleanup
            // never masks the real error.
            runCatching {
                if (!muxerStopped && muxState?.started == true) muxer?.stop()
            }
            runCatching { muxer?.release() }
            runCatching { inputSurface?.release() }
            runCatching { pcmFile.delete() }
            if (!success) runCatching { outputFile.delete() }
        }
        progress.emit(100, "Done")
        return outputFile
    }

    /**
     * Creates, configures and starts the H.264 surface encoder.
     * Returns codec + input surface, or null (cleaning up after
     * itself) when this phone's encoder rejects the configuration,
     * so the caller can retry with plainer settings.
     */
    private fun startVideoEncoder(
        width: Int, height: Int, bitRate: Int, withProfile: Boolean
    ): Pair<MediaCodec, Surface>? {
        var codec: MediaCodec? = null
        var surface: Surface? = null
        return try {
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, width, height
            ).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                if (withProfile) {
                    setInteger(
                        MediaFormat.KEY_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileMain
                    )
                    setInteger(
                        MediaFormat.KEY_LEVEL,
                        MediaCodecInfo.CodecProfileLevel.AVCLevel42
                    )
                }
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            Pair(codec, surface)
        } catch (e: Exception) {
            runCatching { surface?.release() }
            runCatching { codec?.release() }
            null
        }
    }

    private fun validateVisuals(project: VideoProject, store: StudioStore) {
        if (project.scenes.isEmpty()) {
            throw AssemblyException("Add at least one scene before making the video.")
        }
        val missing = mutableListOf<Int>()
        project.scenes.forEachIndexed { index, scene ->
            val hasVideo = scene.videoFileName
                ?.let { store.mediaFile(project.id, it).isFile } == true
            val hasImage = scene.imageFileName
                ?.let { store.mediaFile(project.id, it).isFile } == true
            if (!hasVideo && !hasImage) missing.add(index + 1)
        }
        if (missing.isNotEmpty()) {
            val label = if (missing.size == 1) {
                "Scene ${missing[0]} is"
            } else {
                "Scenes ${missing.joinToString(", ")} are"
            }
            throw AssemblyException("$label missing a picture or video. Add a visual first.")
        }
    }

    /**
     * Verifies the muxed file is a genuine playable MP4 before the
     * project may be marked COMPLETED: non-empty, an ftyp box,
     * readable duration, exact output dimensions, and both a video
     * (H.264) and an audio (AAC) track present.
     */
    private fun validateOutput(
        file: File, width: Int, height: Int, sceneMidpointUs: LongArray
    ) {
        fun fail(): Nothing = throw AssemblyException(
            "The finished video file could not be verified. Assemble again."
        )
        if (!file.isFile || file.length() <= 0L) fail()
        val header = ByteArray(12)
        val read = runCatching { file.inputStream().use { it.read(header) } }
            .getOrDefault(-1)
        if (read < 12 || String(header, 4, 4, Charsets.US_ASCII) != "ftyp") fail()

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            val outWidth = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0
            val outHeight = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0
            if (durationMs <= 0 || outWidth != width || outHeight != height) fail()

            // Non-blank frame check: extract each scene's midpoint
            // frame (full brightness, away from fade transitions)
            // and sample its pixels. A renderer failure produces
            // uniformly black frames that pass every structural
            // check above while the user sees an empty video with
            // voice — that must fail loudly, never ship as success.
            // Only fail when EVERY sampled scene is blank, so one
            // legitimately dark scene cannot block a good video;
            // frames the retriever cannot return are not counted.
            var sampledScenes = 0
            var blankScenes = 0
            for (midUs in sceneMidpointUs) {
                val frame = runCatching {
                    retriever.getFrameAtTime(
                        midUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                }.getOrNull() ?: continue
                try {
                    sampledScenes++
                    var maxLuminance = 0
                    val stepX = max(1, frame.width / 16)
                    val stepY = max(1, frame.height / 16)
                    var y = stepY / 2
                    while (y < frame.height && maxLuminance <= 12) {
                        var x = stepX / 2
                        while (x < frame.width && maxLuminance <= 12) {
                            val pixel = frame.getPixel(x, y)
                            val luminance = max(
                                max(
                                    android.graphics.Color.red(pixel),
                                    android.graphics.Color.green(pixel)
                                ),
                                android.graphics.Color.blue(pixel)
                            )
                            if (luminance > maxLuminance) maxLuminance = luminance
                            x += stepX
                        }
                        y += stepY
                    }
                    if (maxLuminance <= 12) blankScenes++
                } finally {
                    runCatching { frame.recycle() }
                }
            }
            if (sampledScenes > 0 && blankScenes == sampledScenes) {
                throw AssemblyException(
                    "The video was made but the scene pictures did not " +
                        "appear in it. Assemble again; if it keeps " +
                        "happening, replace the scene pictures."
                )
            }
        } catch (e: AssemblyException) {
            throw e
        } catch (e: Exception) {
            fail()
        } finally {
            runCatching { retriever.release() }
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var hasVideo = false
            var hasAudio = false
            for (i in 0 until extractor.trackCount) {
                when (extractor.getTrackFormat(i)
                    .getString(MediaFormat.KEY_MIME)) {
                    MediaFormat.MIMETYPE_VIDEO_AVC -> hasVideo = true
                    MediaFormat.MIMETYPE_AUDIO_AAC -> hasAudio = true
                }
            }
            if (!hasVideo || !hasAudio) fail()
        } catch (e: AssemblyException) {
            throw e
        } catch (e: Exception) {
            fail()
        } finally {
            runCatching { extractor.release() }
        }
    }

    // ------------------------------------------------------------------
    // Audio timeline
    // ------------------------------------------------------------------

    /**
     * Writes the full PCM timeline (44.1 kHz stereo PCM16) to
     * [pcmFile]: each scene's decoded voice at its start offset,
     * truncated/padded with silence to the scene's sample length.
     * A scene whose voice file is named but missing or unreadable
     * fails loudly — silently shipping a voiceless video the user
     * did not ask for would be worse.
     */
    private fun buildPcmTimeline(
        project: VideoProject,
        store: StudioStore,
        pcmFile: File,
        sceneStartSample: LongArray,
        sceneEndSample: LongArray,
        progress: Progress
    ) {
        val silence = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(pcmFile)).use { out ->
            project.scenes.forEachIndexed { index, scene ->
                val sceneSamples = sceneEndSample[index] - sceneStartSample[index]
                var writtenSamples = 0L
                val voiceName = scene.voiceFileName
                if (voiceName != null) {
                    val voiceFile = store.mediaFile(project.id, voiceName)
                    if (!voiceFile.isFile) {
                        throw AssemblyException(
                            "Scene ${index + 1} voice file is missing. Generate the voice again."
                        )
                    }
                    val stereo = decodeVoiceToStereo44100(voiceFile, index + 1)
                    val voiceSamples = min(sceneSamples, (stereo.size / AUDIO_CHANNELS).toLong())
                    if (voiceSamples > 0) {
                        val bytes = ByteBuffer
                            .allocate((voiceSamples * PCM_FRAME_BYTES).toInt())
                            .order(ByteOrder.LITTLE_ENDIAN)
                        bytes.asShortBuffer().put(stereo, 0, (voiceSamples * AUDIO_CHANNELS).toInt())
                        out.write(bytes.array())
                        writtenSamples = voiceSamples
                    }
                }
                var silenceBytes = (sceneSamples - writtenSamples) * PCM_FRAME_BYTES
                while (silenceBytes > 0) {
                    val chunk = min(silenceBytes, silence.size.toLong()).toInt()
                    out.write(silence, 0, chunk)
                    silenceBytes -= chunk
                }
                progress.emit(
                    1 + (9 * (index + 1)) / project.scenes.size,
                    "Preparing voices"
                )
            }
        }
    }

    /**
     * Decodes a voice file (WAV/MP3/AAC/…) to 44.1 kHz stereo
     * PCM16 samples (interleaved L,R) via MediaExtractor+MediaCodec
     * with linear-interpolation resampling.
     */
    private fun decodeVoiceToStereo44100(file: File, sceneNumber: Int): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            try {
                extractor.setDataSource(file.absolutePath)
            } catch (e: Exception) {
                throw AssemblyException(
                    "Scene $sceneNumber voice could not be read. Generate the voice again."
                )
            }
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = format
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                throw AssemblyException(
                    "Scene $sceneNumber voice could not be read. Generate the voice again."
                )
            }
            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                ?: throw AssemblyException(
                    "Scene $sceneNumber voice could not be read. Generate the voice again."
                )
            var sampleRate = runCatching {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }.getOrDefault(AUDIO_SAMPLE_RATE)
            var channels = runCatching {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }.getOrDefault(1)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            // Decoded audio normalised to PCM16 shorts (little-endian
            // bytes; Android is little-endian on every shipping ABI).
            val pcm = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var stallRounds = 0
            while (!outputDone) {
                var progressed = false
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        progressed = true
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer == null) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            inputBuffer.clear()
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex, 0, size,
                                    max(0L, extractor.sampleTime), 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        progressed = true
                        val outFormat = codec.outputFormat
                        sampleRate = runCatching {
                            outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }.getOrDefault(sampleRate)
                        channels = runCatching {
                            outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }.getOrDefault(channels)
                        pcmEncoding = runCatching {
                            outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT)
                    }
                    outputIndex >= 0 -> {
                        progressed = true
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && info.size > 0) {
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            appendAsPcm16(outputBuffer, pcmEncoding, pcm)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
                if (progressed) {
                    stallRounds = 0
                } else if (++stallRounds > 500) {
                    throw AssemblyException(
                        "Scene $sceneNumber voice could not be decoded. Generate the voice again."
                    )
                }
            }

            val pcmBytes = pcm.toByteArray()
            val shorts = ShortArray(pcmBytes.size / 2)
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer().get(shorts)
            return resampleToStereo44100(shorts, channels, sampleRate)
        } catch (e: AssemblyException) {
            throw e
        } catch (e: Exception) {
            throw AssemblyException(
                "Scene $sceneNumber voice could not be decoded: " +
                    (e.message ?: e.javaClass.simpleName)
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Converts one decoded buffer (16-bit, float, or 8-bit PCM) to PCM16 bytes. */
    private fun appendAsPcm16(buffer: ByteBuffer, pcmEncoding: Int, out: ByteArrayOutputStream) {
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floats = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
                val bytes = ByteBuffer.allocate(floats.remaining() * 2)
                    .order(ByteOrder.LITTLE_ENDIAN)
                val shortView = bytes.asShortBuffer()
                while (floats.hasRemaining()) {
                    val v = (floats.get() * 32767f).roundToInt()
                        .coerceIn(-32768, 32767)
                    shortView.put(v.toShort())
                }
                out.write(bytes.array())
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                while (buffer.hasRemaining()) {
                    val v = ((buffer.get().toInt() and 0xFF) - 128) shl 8
                    out.write(v and 0xFF)
                    out.write((v shr 8) and 0xFF)
                }
            }
            else -> { // PCM 16-bit, the normal decoder output.
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                out.write(bytes)
            }
        }
    }

    private fun resampleToStereo44100(
        shorts: ShortArray,
        channels: Int,
        sampleRate: Int
    ): ShortArray {
        val srcChannels = max(1, channels)
        val srcFrames = shorts.size / srcChannels
        if (srcFrames == 0 || sampleRate <= 0) return ShortArray(0)
        val outFrames = (srcFrames.toLong() * AUDIO_SAMPLE_RATE / sampleRate).toInt()
        val out = ShortArray(outFrames * AUDIO_CHANNELS)
        for (i in 0 until outFrames) {
            val srcPos = i.toDouble() * sampleRate / AUDIO_SAMPLE_RATE
            val idx = min(srcPos.toInt(), srcFrames - 1)
            val frac = (srcPos - idx).toFloat()
            val next = min(idx + 1, srcFrames - 1)
            for (ch in 0 until AUDIO_CHANNELS) {
                val srcCh = if (srcChannels == 1) 0 else min(ch, srcChannels - 1)
                val s0 = shorts[idx * srcChannels + srcCh].toInt()
                val s1 = shorts[next * srcChannels + srcCh].toInt()
                out[i * AUDIO_CHANNELS + ch] =
                    (s0 + (s1 - s0) * frac).roundToInt()
                        .coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // Encode loop
    // ------------------------------------------------------------------

    private fun encodeAll(
        project: VideoProject,
        store: StudioStore,
        egl: EncoderSurface,
        videoCodec: MediaCodec,
        audioCodec: MediaCodec,
        muxState: MuxState,
        pcmFile: File,
        sceneStartFrame: IntArray,
        sceneEndFrame: IntArray,
        totalFrames: Int,
        progress: Progress
    ) {
        val width = project.format.width
        val height = project.format.height
        val totalPcmBytes = pcmFile.length()
        var audioBytesFed = 0L
        val pcmIn = BufferedInputStream(FileInputStream(pcmFile))
        val readBuffer = ByteArray(64 * 1024)

        // Feeds PCM up to [targetBytes] into the AAC encoder,
        // draining its output whenever input buffers run dry so the
        // loop can never deadlock against a full encoder.
        fun feedAudio(targetBytes: Long) {
            var stallRounds = 0
            while (audioBytesFed < targetBytes) {
                val inputIndex = audioCodec.dequeueInputBuffer(10_000)
                if (inputIndex < 0) {
                    drainEncoder(audioCodec, isVideo = false, muxState, waitForEos = false)
                    if (++stallRounds > 1000) {
                        throw AssemblyException("Audio encoding stopped responding. Try again.")
                    }
                    continue
                }
                stallRounds = 0
                val inputBuffer = audioCodec.getInputBuffer(inputIndex)
                    ?: throw AssemblyException("Audio encoding failed on this phone.")
                inputBuffer.clear()
                var toRead = min(
                    inputBuffer.remaining().toLong(),
                    targetBytes - audioBytesFed
                ).toInt()
                toRead -= toRead % PCM_FRAME_BYTES
                if (toRead <= 0) {
                    throw AssemblyException("Audio encoding failed on this phone.")
                }
                var read = 0
                while (read < toRead) {
                    val n = pcmIn.read(readBuffer, read, toRead - read)
                    if (n < 0) break
                    read += n
                }
                if (read < toRead) {
                    // Timeline file shorter than planned (should not
                    // happen): pad with silence rather than fail.
                    java.util.Arrays.fill(readBuffer, read, toRead, 0)
                }
                inputBuffer.put(readBuffer, 0, toRead)
                val ptsUs = (audioBytesFed / PCM_FRAME_BYTES) * 1_000_000L / AUDIO_SAMPLE_RATE
                audioCodec.queueInputBuffer(inputIndex, 0, toRead, ptsUs, 0)
                audioBytesFed += toRead
                drainEncoder(audioCodec, isVideo = false, muxState, waitForEos = false)
            }
        }

        var retriever: MediaMetadataRetriever? = null
        var sceneIsVideo = false
        var sceneVideoDurationUs = 0L
        var textureWidth = 0
        var textureHeight = 0
        var hasTexture = false
        var currentScene = -1

        fun closeSceneVisual() {
            runCatching { retriever?.release() }
            retriever = null
            hasTexture = false
        }

        try {
            var frameIndex = 0
            var sceneIndex = 0
            while (frameIndex < totalFrames) {
                while (sceneIndex < project.scenes.lastIndex &&
                    frameIndex >= sceneEndFrame[sceneIndex]
                ) {
                    sceneIndex++
                }
                val scene = project.scenes[sceneIndex]
                if (sceneIndex != currentScene) {
                    closeSceneVisual()
                    currentScene = sceneIndex
                    val videoFile = scene.videoFileName
                        ?.let { store.mediaFile(project.id, it) }
                        ?.takeIf { it.isFile }
                    if (videoFile != null) {
                        sceneIsVideo = true
                        val r = MediaMetadataRetriever()
                        try {
                            r.setDataSource(videoFile.absolutePath)
                        } catch (e: Exception) {
                            runCatching { r.release() }
                            throw AssemblyException(
                                "Scene ${sceneIndex + 1} video could not be read. " +
                                    "Generate the scene video again."
                            )
                        }
                        retriever = r
                        sceneVideoDurationUs = r.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull()?.times(1000L) ?: 0L
                    } else {
                        sceneIsVideo = false
                        val imageFile = scene.imageFileName
                            ?.let { store.mediaFile(project.id, it) }
                            ?.takeIf { it.isFile }
                            ?: throw AssemblyException(
                                "Scene ${sceneIndex + 1} is missing a picture or video. " +
                                    "Add a visual first."
                            )
                        val bitmap = decodeSceneImage(
                            imageFile, width, height, sceneIndex + 1
                        )
                        textureWidth = bitmap.width
                        textureHeight = bitmap.height
                        egl.uploadBitmap(bitmap)
                        bitmap.recycle()
                        hasTexture = true
                    }
                }

                val sceneFrames = max(1, sceneEndFrame[sceneIndex] - sceneStartFrame[sceneIndex])
                val frameInScene = frameIndex - sceneStartFrame[sceneIndex]
                val t = if (sceneFrames > 1) {
                    frameInScene.toFloat() / (sceneFrames - 1).toFloat()
                } else {
                    0f
                }

                if (sceneIsVideo) {
                    val r = retriever
                        ?: throw AssemblyException(
                            "Scene ${sceneIndex + 1} video could not be read."
                        )
                    var timeUs = frameInScene * 1_000_000L / FPS
                    if (sceneVideoDurationUs > 0) {
                        // Past the clip's end: hold its last frame.
                        timeUs = min(timeUs, max(0L, sceneVideoDurationUs - 1))
                    }
                    val frame = r.getFrameAtTime(
                        timeUs, MediaMetadataRetriever.OPTION_CLOSEST
                    )
                    if (frame != null) {
                        val scaled = scaleDownForUpload(frame, width, height)
                        textureWidth = scaled.width
                        textureHeight = scaled.height
                        egl.uploadBitmap(scaled)
                        if (scaled !== frame) scaled.recycle()
                        frame.recycle()
                        hasTexture = true
                    } else if (!hasTexture) {
                        throw AssemblyException(
                            "Scene ${sceneIndex + 1} video could not be read. " +
                                "Generate the scene video again."
                        )
                    }
                    // frame == null mid-scene: redraw the held texture.
                }

                // Feed audio up to the end of this frame's interval
                // so both encoders advance in timeline order.
                val audioTarget = min(
                    totalPcmBytes,
                    (frameIndex + 1).toLong() * AUDIO_SAMPLE_RATE * PCM_FRAME_BYTES / FPS
                )
                feedAudio(audioTarget - (audioTarget % PCM_FRAME_BYTES))

                val crop = if (sceneIsVideo) {
                    cropRect(
                        textureWidth, textureHeight, width, height, 1f, 0f, 0f,
                        scene.focusX.toFloat(), scene.focusY.toFloat()
                    )
                } else {
                    val zoomIn = sceneIndex % 2 == 0
                    val zoom = if (zoomIn) 1f + 0.12f * t else 1.12f - 0.12f * t
                    val panX = if (zoomIn) -0.015f + 0.03f * t else 0.015f - 0.03f * t
                    val panY = if (zoomIn) 0.01f - 0.02f * t else -0.01f + 0.02f * t
                    cropRect(
                        textureWidth, textureHeight, width, height, zoom, panX, panY,
                        scene.focusX.toFloat(), scene.focusY.toFloat()
                    )
                }
                // Fade-through-black transition at scene boundaries
                // (about 0.27s each side); first/last scene edges are
                // not faded. Hard cuts remain the fallback shape if a
                // scene is too short for the full fade.
                val fadeFrames = 8
                var brightness = 1f
                if (sceneIndex > 0 && frameInScene < fadeFrames) {
                    brightness = min(brightness, (frameInScene + 1).toFloat() / (fadeFrames + 1))
                }
                val framesLeftInScene = sceneFrames - frameInScene
                if (sceneIndex < project.scenes.lastIndex && framesLeftInScene <= fadeFrames) {
                    brightness = min(brightness, framesLeftInScene.toFloat() / (fadeFrames + 1))
                }
                egl.drawFrame(crop, brightness.coerceIn(0f, 1f))
                egl.setPresentationTime(frameIndex * 1_000_000_000L / FPS)
                egl.swapBuffers()
                frameIndex++

                drainEncoder(videoCodec, isVideo = true, muxState, waitForEos = false)
                drainEncoder(audioCodec, isVideo = false, muxState, waitForEos = false)
                progress.emit(
                    10 + (85L * frameIndex / totalFrames).toInt(),
                    "Making video — scene ${sceneIndex + 1} of ${project.scenes.size}"
                )
            }

            // Remaining audio, then end-of-stream on both encoders.
            feedAudio(totalPcmBytes)
            var stallRounds = 0
            while (true) {
                val inputIndex = audioCodec.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val ptsUs = (audioBytesFed / PCM_FRAME_BYTES) *
                        1_000_000L / AUDIO_SAMPLE_RATE
                    audioCodec.queueInputBuffer(
                        inputIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                    break
                }
                drainEncoder(audioCodec, isVideo = false, muxState, waitForEos = false)
                if (++stallRounds > 1000) {
                    throw AssemblyException("Audio encoding stopped responding. Try again.")
                }
            }
            videoCodec.signalEndOfInputStream()

            var videoDone = false
            var audioDone = false
            var lastSampleCount = -1L
            stallRounds = 0
            while (!videoDone || !audioDone) {
                if (!videoDone) {
                    videoDone = drainEncoder(
                        videoCodec, isVideo = true, muxState, waitForEos = true
                    )
                }
                if (!audioDone) {
                    audioDone = drainEncoder(
                        audioCodec, isVideo = false, muxState, waitForEos = true
                    )
                }
                if (muxState.sampleCount != lastSampleCount) {
                    lastSampleCount = muxState.sampleCount
                    stallRounds = 0
                } else if (++stallRounds > 1000) {
                    throw AssemblyException("Video encoding stopped responding. Try again.")
                }
            }
            if (!muxState.started || muxState.sampleCount == 0L) {
                throw AssemblyException("Video encoding produced no output on this phone.")
            }
        } finally {
            closeSceneVisual()
            runCatching { pcmIn.close() }
        }
    }

    /**
     * Drains one encoder into the muxer. Returns true once the
     * encoder's end-of-stream output buffer has been seen.
     */
    private fun drainEncoder(
        codec: MediaCodec,
        isVideo: Boolean,
        muxState: MuxState,
        waitForEos: Boolean
    ): Boolean {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (waitForEos) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    muxState.onFormat(isVideo, codec.outputFormat)
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit // deprecated, ignore
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0 &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    ) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxState.write(isVideo, buffer, info)
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(index, false)
                    if (eos) return true
                }
            }
        }
    }

    /**
     * Owns the muxer lifecycle: tracks are added as encoder formats
     * arrive, the muxer starts when both are known, and samples
     * that arrived early are flushed in PTS order at that point.
     */
    private class MuxState(private val muxer: MediaMuxer) {
        var started = false
            private set
        var sampleCount = 0L
            private set
        private var videoTrack = -1
        private var audioTrack = -1

        private class Pending(
            val isVideo: Boolean,
            val data: ByteArray,
            val info: MediaCodec.BufferInfo
        )

        private val pending = mutableListOf<Pending>()
        private var pendingBytes = 0L

        fun onFormat(isVideo: Boolean, format: MediaFormat) {
            if (isVideo) {
                if (videoTrack < 0) videoTrack = muxer.addTrack(format)
            } else {
                if (audioTrack < 0) audioTrack = muxer.addTrack(format)
            }
            if (!started && videoTrack >= 0 && audioTrack >= 0) {
                muxer.start()
                started = true
                val queued = pending.sortedBy { it.info.presentationTimeUs }
                pending.clear()
                pendingBytes = 0
                for (sample in queued) {
                    muxer.writeSampleData(
                        if (sample.isVideo) videoTrack else audioTrack,
                        ByteBuffer.wrap(sample.data),
                        sample.info
                    )
                    sampleCount++
                }
            }
        }

        fun write(isVideo: Boolean, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (info.size <= 0) return
            if (started) {
                muxer.writeSampleData(
                    if (isVideo) videoTrack else audioTrack, buffer, info
                )
                sampleCount++
            } else {
                val data = ByteArray(info.size)
                buffer.get(data)
                val copy = MediaCodec.BufferInfo().apply {
                    set(0, info.size, info.presentationTimeUs, info.flags)
                }
                pending.add(Pending(isVideo, data, copy))
                pendingBytes += info.size
                if (pendingBytes > MAX_PENDING_BYTES) {
                    throw AssemblyException(
                        "Video encoding failed to start on this phone."
                    )
                }
            }
        }
    }

    /** Monotonic progress reporting; suppresses duplicate percents. */
    private class Progress(
        private val onProgress: (percent: Int, stage: String) -> Unit
    ) {
        private var lastPercent = -1
        private var lastStage = ""

        fun emit(percent: Int, stage: String) {
            val clamped = percent.coerceIn(0, 100)
            if (clamped < lastPercent) return
            if (clamped == lastPercent && stage == lastStage) return
            lastPercent = clamped
            lastStage = stage
            runCatching { onProgress(clamped, stage) }
        }
    }

    // ------------------------------------------------------------------
    // Scene visuals
    // ------------------------------------------------------------------

    /**
     * Centre-crop rectangle in texture UV space (v measured from the
     * top of the bitmap, matching the quad's texcoords), shrunk by
     * [zoom] and shifted by ([panX], [panY]) UV fractions, clamped
     * so the rectangle never leaves the texture.
     * Returns [left, top, width, height].
     */
    private fun cropRect(
        bitmapWidth: Int,
        bitmapHeight: Int,
        frameWidth: Int,
        frameHeight: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
        focusX: Float = 0.5f,
        focusY: Float = 0.5f
    ): FloatArray {
        val bw = max(1, bitmapWidth).toFloat()
        val bh = max(1, bitmapHeight).toFloat()
        val scale = max(frameWidth / bw, frameHeight / bh)
        val rectW = min(1f, (frameWidth / scale) / bw / zoom)
        val rectH = min(1f, (frameHeight / scale) / bh / zoom)
        // Manual focus point (0..1) plus the small Ken Burns pan,
        // clamped so the crop never leaves the texture.
        val centerX = (focusX.coerceIn(0f, 1f) + panX)
            .coerceIn(rectW / 2f, 1f - rectW / 2f)
        val centerY = (focusY.coerceIn(0f, 1f) + panY)
            .coerceIn(rectH / 2f, 1f - rectH / 2f)
        return floatArrayOf(centerX - rectW / 2f, centerY - rectH / 2f, rectW, rectH)
    }

    /**
     * Decodes a scene image downsampled to roughly 2x the target
     * frame (never above a 4096px texture dimension), applying EXIF
     * orientation. Corrupt images fail with the scene number —
     * never silently substituted.
     */
    private fun decodeSceneImage(
        file: File,
        targetWidth: Int,
        targetHeight: Int,
        sceneNumber: Int
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw AssemblyException(
                "Scene $sceneNumber picture could not be read. Replace the picture and try again."
            )
        }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth &&
            bounds.outHeight / (sample * 2) >= targetHeight
        ) {
            sample *= 2
        }
        while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw AssemblyException(
                "Scene $sceneNumber picture could not be read. Replace the picture and try again."
            )
        return applyExifOrientation(file, bitmap)
    }

    private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        } catch (e: Exception) {
            return bitmap
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /**
     * Caps a retrieved video frame at ~1.5x the target frame before
     * GL upload (uploading full 4K frames at 30 fps is wasteful and
     * can exceed texture limits). Returns [bitmap] itself when no
     * scaling is needed; caller recycles both as needed.
     */
    private fun scaleDownForUpload(bitmap: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        val source = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
        val maxW = targetWidth * 3 / 2
        val maxH = targetHeight * 3 / 2
        if (source.width <= maxW && source.height <= maxH) return source
        val scale = min(maxW.toFloat() / source.width, maxH.toFloat() / source.height)
        val scaled = Bitmap.createScaledBitmap(
            source,
            max(1, (source.width * scale).roundToInt()),
            max(1, (source.height * scale).roundToInt()),
            true
        )
        if (source !== bitmap && scaled !== source) source.recycle()
        return scaled
    }

    // ------------------------------------------------------------------
    // EGL / GLES encoder surface (Grafika WindowSurface pattern)
    // ------------------------------------------------------------------

    /**
     * EGL window surface wrapping the video encoder's input Surface,
     * plus a minimal GLES20 textured-quad program. One texture is
     * reused for every scene/frame; [uploadBitmap] replaces its
     * contents, [drawFrame] draws it with a UV crop rectangle.
     */
    private class EncoderSurface(inputSurface: Surface, width: Int, height: Int) {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var program = 0
        private var textureId = 0
        private var aPosition = 0
        private var aTexCoord = 0
        private var uTexMatrix = 0
        private var uTexture = 0
        private var uBrightness = 0

        // Full-screen quad, triangle strip: BL, BR, TL, TR.
        // Texcoords use v=0 at the top because GLUtils uploads the
        // bitmap's top row first; the crop rectangle is therefore
        // expressed with v measured from the top of the image.
        private val positionBuffer: FloatBuffer = floatBufferOf(
            -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f
        )
        private val texCoordBuffer: FloatBuffer = floatBufferOf(
            0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f
        )

        init {
            try {
                setupEgl(inputSurface)
                setupGl(width, height)
            } catch (e: Exception) {
                release()
                throw e
            }
        }

        private fun setupEgl(inputSurface: Surface) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) {
                throw AssemblyException("This phone could not start video encoding.")
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                throw AssemblyException(
                    "This phone could not start video encoding (EGL error ${eglError()})."
                )
            }
            // EGL_RECORDABLE_ANDROID tells the driver frames go to a
            // video encoder; some devices reject it, so fall back to
            // a plain config rather than failing outright.
            val config = chooseConfig(recordable = true)
                ?: chooseConfig(recordable = false)
                ?: throw AssemblyException(
                    "This phone could not start video encoding (no EGL config)."
                )
            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE
            )
            eglContext = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0
            )
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                throw AssemblyException(
                    "This phone could not start video encoding (EGL error ${eglError()})."
                )
            }
            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(
                display, config, inputSurface, surfaceAttribs, 0
            )
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                throw AssemblyException(
                    "This phone could not start video encoding (EGL error ${eglError()})."
                )
            }
            if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) {
                throw AssemblyException(
                    "This phone could not start video encoding (EGL error ${eglError()})."
                )
            }
        }

        private fun chooseConfig(recordable: Boolean): EGLConfig? {
            val attribs = mutableListOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT
            )
            if (recordable) {
                attribs.add(EGL_RECORDABLE_ANDROID)
                attribs.add(1)
            }
            attribs.add(EGL14.EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            val ok = EGL14.eglChooseConfig(
                display, attribs.toIntArray(), 0, configs, 0, 1, numConfigs, 0
            )
            return if (ok && numConfigs[0] > 0) configs[0] else null
        }

        private fun setupGl(width: Int, height: Int) {
            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
            uTexture = GLES20.glGetUniformLocation(program, "uTexture")
            uBrightness = GLES20.glGetUniformLocation(program, "uBrightness")
            if (aPosition < 0 || aTexCoord < 0 || uTexMatrix < 0 || uTexture < 0 ||
                uBrightness < 0) {
                throw AssemblyException("Video encoding failed to start on this phone.")
            }
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            // LINEAR + CLAMP_TO_EDGE keeps non-power-of-two bitmaps
            // valid in ES 2.0 (mipmaps would make them incomplete).
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            checkGlError("setup")
        }

        fun uploadBitmap(bitmap: Bitmap) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            checkGlError("upload")
        }

        /** Draws the current texture cropped to [crop] = [left, top, w, h] UV,
         *  scaled by [brightness] (1 = normal; <1 during transitions). */
        fun drawFrame(crop: FloatArray, brightness: Float = 1f) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            // Column-major texture matrix: scale then translate.
            val texMatrix = FloatArray(16)
            texMatrix[0] = crop[2]
            texMatrix[5] = crop[3]
            texMatrix[10] = 1f
            texMatrix[12] = crop[0]
            texMatrix[13] = crop[1]
            texMatrix[15] = 1f
            GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(uTexture, 0)
            GLES20.glUniform1f(uBrightness, brightness.coerceIn(0f, 1f))

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, positionBuffer)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)
            checkGlError("draw")
        }

        fun setPresentationTime(nanos: Long) {
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, nanos)
        }

        fun swapBuffers() {
            // Some drivers (notably MediaTek) can hand the encoder
            // an unfinished/blank frame if drawing is still queued
            // when buffers swap; finish first. Slight cost per
            // frame, assembly is offline work.
            GLES20.glFinish()
            if (!EGL14.eglSwapBuffers(display, eglSurface)) {
                throw AssemblyException(
                    "Video encoding failed while drawing a frame (EGL error ${eglError()})."
                )
            }
        }

        fun release() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(
                        display, EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                    )
                }
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    runCatching { EGL14.eglDestroySurface(display, eglSurface) }
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    runCatching { EGL14.eglDestroyContext(display, eglContext) }
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                runCatching { EGL14.eglTerminate(display) }
                display = EGL14.EGL_NO_DISPLAY
            }
        }

        private fun eglError(): String =
            "0x" + Integer.toHexString(EGL14.eglGetError())

        private fun checkGlError(stage: String) {
            val error = GLES20.glGetError()
            if (error != GLES20.GL_NO_ERROR) {
                throw AssemblyException(
                    "Video encoding failed ($stage, GL error 0x" +
                        Integer.toHexString(error) + ")."
                )
            }
        }

        private fun createProgram(vertexSource: String, fragmentSource: String): Int {
            val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
            val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            val programId = GLES20.glCreateProgram()
            if (programId == 0) {
                throw AssemblyException("Video encoding failed to start on this phone.")
            }
            GLES20.glAttachShader(programId, vertexShader)
            GLES20.glAttachShader(programId, fragmentShader)
            GLES20.glLinkProgram(programId)
            val status = IntArray(1)
            GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetProgramInfoLog(programId)
                GLES20.glDeleteProgram(programId)
                throw AssemblyException("Video encoding failed to start on this phone: $log")
            }
            GLES20.glDeleteShader(vertexShader)
            GLES20.glDeleteShader(fragmentShader)
            return programId
        }

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            if (shader == 0) {
                throw AssemblyException("Video encoding failed to start on this phone.")
            }
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw AssemblyException("Video encoding failed to start on this phone: $log")
            }
            return shader
        }

        private fun floatBufferOf(vararg values: Float): FloatBuffer {
            val buffer = ByteBuffer.allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            buffer.put(values)
            buffer.position(0)
            return buffer
        }

        companion object {
            /** EGL_RECORDABLE_ANDROID (not in the framework constants). */
            private const val EGL_RECORDABLE_ANDROID = 0x3142

            private const val VERTEX_SHADER = """
                attribute vec4 aPosition;
                attribute vec2 aTexCoord;
                uniform mat4 uTexMatrix;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = aPosition;
                    vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
                }
            """

            private const val FRAGMENT_SHADER = """
                precision mediump float;
                varying vec2 vTexCoord;
                uniform sampler2D uTexture;
                uniform float uBrightness;
                void main() {
                    vec4 c = texture2D(uTexture, vTexCoord);
                    gl_FragColor = vec4(c.rgb * uBrightness, c.a);
                }
            """
        }
    }
}
