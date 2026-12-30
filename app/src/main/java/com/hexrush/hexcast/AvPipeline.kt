package com.hexrush.hexcast

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.view.Surface
import java.io.FileDescriptor
import com.hexrush.hexcast.voice.FriendsBus
import kotlin.math.abs
import kotlin.math.max

// Reads the game's sound (playback capture) and the microphone, applies the
// mixer volumes from CaptureState, and returns one mixed stereo chunk.
class AudioMixer(
    projection: MediaProjection,
    private val excludeUids: List<Int> = emptyList(),
    // Gives the music file for a screensaver ("start", "pause", "end").
    private val musicFor: ((String) -> String?)? = null,
    // Points the microphone at the chosen input; returns a note for the
    // summary. And lets go of any Bluetooth route when the mixer ends.
    private val micSetup: ((AudioRecord) -> String)? = null,
    private val micTeardown: (() -> Unit)? = null
) {

    companion object {
        const val RATE = 44100
        const val FRAMES = 1024
    }

    private var gameRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private val gameBuf = ShortArray(FRAMES * 2)
    private val micBuf = ShortArray(FRAMES)
    private var levelTick = 0

    var summary: String = ""
        private set

    private var micNote = ""

    init {
        gameRecord = try {
            buildGame(projection)
        } catch (e: Exception) {
            null
        }
        micRecord = try {
            buildMic()
        } catch (e: Exception) {
            null
        }
        val via = if (micNote.isNotEmpty()) " [$micNote]" else ""
        summary = when {
            gameRecord != null && micRecord != null ->
                "game audio + microphone$via"
            gameRecord != null ->
                "game audio only (microphone unavailable)"
            micRecord != null ->
                "microphone only (game audio unavailable)$via"
            else -> "no audio sources"
        }
    }

    val hasSources: Boolean
        get() = gameRecord != null || micRecord != null

    // ----- screensaver music -----
    private var music: MusicTrack? = null
    private var musicKind = ""
    private var musicFade = 0f

    // Called for every audio chunk, after game and mic are mixed in.
    private fun mixMusic(out: ShortArray) {
        val provider = musicFor ?: return
        val mode = CaptureState.saverMode
        val wantKind = if (mode == "none") "" else mode

        // Switch tracks when the screensaver changes (fade out first).
        if (wantKind != musicKind) {
            if (musicFade > 0.02f && music != null) {
                // fade the old one out below
            } else {
                music?.release()
                music = null
                musicKind = wantKind
                if (wantKind.isNotEmpty()) {
                    val path = try { provider(wantKind) } catch (e: Exception) { null }
                    if (path != null) {
                        val t = MusicTrack(path)
                        if (t.ok) music = t else t.release()
                    }
                }
            }
        }

        val m = music ?: return
        val target =
            if (wantKind == musicKind && wantKind.isNotEmpty() &&
                !CaptureState.musicMuted
            ) CaptureState.musicVolume else 0f
        val prev = musicFade
        // about half a second to fade in or out
        val stepSize = 0.05f
        musicFade =
            if (target > musicFade) minOf(target, musicFade + stepSize)
            else maxOf(target, musicFade - stepSize)
        m.mixInto(out, FRAMES, prev, musicFade)
    }

    private fun releaseMusic() {
        music?.release()
        music = null
    }

    private fun buildGame(projection: MediaProjection): AudioRecord? {
        if (Build.VERSION.SDK_INT < 29) return null

        val builder = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
        for (uid in excludeUids) {
            builder.excludeUid(uid)
        }
        val config = builder.build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(
            RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        @Suppress("MissingPermission")
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(max(minBuf, FRAMES * 4 * 4))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        return rec
    }

    @Suppress("MissingPermission")
    private fun buildMic(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuf, FRAMES * 2 * 4)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        try {
            micNote = micSetup?.invoke(rec) ?: ""
        } catch (e: Exception) {
            micNote = "mic choice failed"
        }
        return rec
    }

    fun start() {
        val g = gameRecord
        if (g != null) {
            try {
                g.startRecording()
            } catch (e: Exception) {
                g.release()
                gameRecord = null
            }
        }
        val m = micRecord
        if (m != null) {
            try {
                m.startRecording()
            } catch (e: Exception) {
                m.release()
                micRecord = null
            }
        }
    }

    private fun fill(rec: AudioRecord, buf: ShortArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = rec.read(buf, off, buf.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }

    private fun clamp(v: Float): Short {
        val c = if (v > 32767f) 32767f else if (v < -32768f) -32768f else v
        return c.toInt().toShort()
    }

    // Fills `out` with FRAMES stereo frames. Returns false when there is
    // nothing left to read from.
    fun read(out: ShortArray): Boolean {
        var gotGame = false
        var gotMic = false

        val g = gameRecord
        if (g != null) {
            if (fill(g, gameBuf)) {
                gotGame = true
            } else {
                g.release()
                gameRecord = null
            }
        }
        val m = micRecord
        if (m != null) {
            if (fill(m, micBuf)) {
                gotMic = true
            } else {
                m.release()
                micRecord = null
            }
        }
        if (!gotGame && !gotMic) return false

        val gameGain =
            if (CaptureState.gameMuted) 0f else CaptureState.gameVolume
        val micGain =
            if (CaptureState.micMuted) 0f else CaptureState.micVolume

        var gamePeak = 0
        var micPeak = 0

        for (i in 0 until FRAMES) {
            var l = 0f
            var r = 0f
            if (gotGame) {
                val gl = gameBuf[2 * i].toInt()
                val gr = gameBuf[2 * i + 1].toInt()
                gamePeak = max(gamePeak, max(abs(gl), abs(gr)))
                l += gl * gameGain
                r += gr * gameGain
            }
            if (gotMic) {
                val mv = micBuf[i].toInt()
                micPeak = max(micPeak, abs(mv))
                l += mv * micGain
                r += mv * micGain
            }
            out[2 * i] = clamp(l)
            out[2 * i + 1] = clamp(r)
        }

        // Friends from the voice chat (if you are in a room).
        val friendsGain =
            if (CaptureState.friendsMuted) 0f else CaptureState.friendsVolume
        val friendsPeak = FriendsBus.mixInto(out, FRAMES, friendsGain)

        mixMusic(out)

        levelTick++
        if (levelTick % 4 == 0) {
            CaptureState.gameLevel =
                max(gamePeak / 32768f, CaptureState.gameLevel * 0.6f)
            CaptureState.micLevel =
                max(micPeak / 32768f, CaptureState.micLevel * 0.6f)
            CaptureState.friendsLevel =
                max(friendsPeak, CaptureState.friendsLevel * 0.6f)
        }
        return true
    }

    fun release() {
        releaseMusic()
        try {
            micTeardown?.invoke()
        } catch (e: Exception) {
            // ignore
        }
        try {
            gameRecord?.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            gameRecord?.release()
        } catch (e: Exception) {
            // ignore
        }
        gameRecord = null
        try {
            micRecord?.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            micRecord?.release()
        } catch (e: Exception) {
            // ignore
        }
        micRecord = null
    }
}

// Screen frames -> H.264, mixed audio -> AAC. The result goes to a video
// file, a live RTMP stream, or both.
class AvPipeline(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val videoBitrate: Int,
    private val outputFd: FileDescriptor?,
    private val audio: AudioMixer?,
    @Volatile private var rtmp: RtmpPublisher?,
    // More places to send the same stream to (Twitch, Kick, ...).
    private val extras: List<RtmpPublisher> = emptyList()
) {

    lateinit var inputSurface: Surface
        private set

    // When the main platform goes away, another one takes its place.
    fun setPrimary(p: RtmpPublisher) {
        rtmp = p
    }

    private lateinit var videoCodec: MediaCodec
    private var audioCodec: MediaCodec? = null
    private var muxer: MediaMuxer? = null

    private val muxerLock = Any()

    @Volatile
    private var muxerStarted = false

    @Volatile
    private var running = false

    @Volatile
    private var stopping = false

    @Volatile
    private var stopDeadlineNs = Long.MAX_VALUE

    @Volatile
    private var samplesWritten = 0

    private var expectedTracks = 1
    private var tracksAdded = 0
    private var videoTrack = -1
    private var audioTrack = -1
    private var baseUs = 0L

    private var videoThread: Thread? = null
    private var audioDrainThread: Thread? = null
    private var audioFeedThread: Thread? = null

    private fun videoFormat(w: Int, h: Int, bitrate: Int): MediaFormat {
        val vf = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            w,
            h
        )
        vf.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        )
        vf.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        // YouTube wants a keyframe at least every 4 seconds.
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000L)
        if (rtmp != null) {
            // Live streams want a steady bitrate.
            vf.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            )
        }
        return vf
    }

    // ----- changes while streaming -----

    // New video bitrate (bits per second), applied right away.
    fun setBitrate(bps: Int) {
        try {
            val b = android.os.Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps)
            videoCodec.setParameters(b)
        } catch (e: Exception) {
            // not supported on this encoder; the old rate stays
        }
    }

    // Switches to a new video size without ending the stream. Needs the
    // screensaver compositor (it re-aims the picture at the new encoder) and
    // does not work while a recording copy is also being saved.
    // Returns null when it worked, otherwise a short reason.
    fun switchResolution(
        newW: Int,
        newH: Int,
        bitrate: Int,
        comp: GlCompositor
    ): String? {
        if (muxer != null) {
            return "Resolution cannot change while a recording copy is " +
                "also being saved."
        }
        if (!running || stopping) return "The stream is not running."

        var c: MediaCodec? = null
        var surf: Surface? = null
        try {
            c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            c.configure(
                videoFormat(newW, newH, bitrate),
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE
            )
            surf = c.createInputSurface()
            c.start()
        } catch (e: Exception) {
            try {
                c?.release()
            } catch (e2: Exception) {
                // ignore
            }
            return "This phone cannot encode ${newW}x$newH."
        }
        val newCodec = c ?: return "Encoder did not start."
        val newSurface = surf ?: return "Encoder did not start."

        val err = comp.switchEncoder(newSurface, newW, newH)
        if (err != null) {
            try {
                newCodec.release()
            } catch (e: Exception) {
                // ignore
            }
            return err
        }

        // Let the old encoder finish what it already has, then hand over.
        val oldCodec = videoCodec
        val oldThread = videoThread
        val oldSurface = inputSurface
        try {
            oldCodec.signalEndOfInputStream()
        } catch (e: Exception) {
            // ignore
        }
        try {
            oldThread?.join(2500)
        } catch (e: InterruptedException) {
            // ignore
        }

        videoCodec = newCodec
        inputSurface = newSurface
        vErr = ""
        val vt = Thread { drain(newCodec, true) }
        videoThread = vt
        vt.start()

        try {
            oldCodec.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            oldCodec.release()
        } catch (e: Exception) {
            // ignore
        }
        try {
            oldSurface.release()
        } catch (e: Exception) {
            // ignore
        }
        return null
    }

    fun prepare() {
        val vf = videoFormat(width, height, videoBitrate)

        videoCodec =
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        videoCodec.configure(
            vf,
            null,
            null,
            MediaCodec.CONFIGURE_FLAG_ENCODE
        )
        inputSurface = videoCodec.createInputSurface()

        if (audio != null) {
            val af = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                AudioMixer.RATE,
                2
            )
            af.setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC
            )
            af.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)

            val ac = MediaCodec.createEncoderByType(
                MediaFormat.MIMETYPE_AUDIO_AAC
            )
            ac.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioCodec = ac
            expectedTracks = 2
        }

        if (outputFd != null) {
            muxer = MediaMuxer(
                outputFd,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
        }
    }

    fun start() {
        baseUs = System.nanoTime() / 1000
        running = true

        videoCodec.start()
        audioCodec?.start()
        audio?.start()

        val vt = Thread { drain(videoCodec, true) }
        videoThread = vt
        vt.start()

        val ac = audioCodec
        if (ac != null) {
            val dt = Thread { drain(ac, false) }
            audioDrainThread = dt
            dt.start()

            val ft = Thread { feedAudio(ac) }
            audioFeedThread = ft
            ft.start()
        }
    }

    private fun feedAudio(codec: MediaCodec) {
        val mixer = audio ?: return
        val pcm = ShortArray(AudioMixer.FRAMES * 2)
        val bytes = ByteArray(pcm.size * 2)
        val startUs = System.nanoTime() / 1000
        var frames = 0L

        try {
            while (running) {
                if (!mixer.read(pcm)) break

                for (i in pcm.indices) {
                    val v = pcm[i].toInt()
                    bytes[2 * i] = (v and 0xFF).toByte()
                    bytes[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
                }

                val idx = codec.dequeueInputBuffer(20_000)
                if (idx >= 0) {
                    val buf = codec.getInputBuffer(idx)
                    if (buf != null) {
                        buf.clear()
                        buf.put(bytes)
                        val pts = startUs + frames * 1_000_000L /
                            AudioMixer.RATE
                        codec.queueInputBuffer(idx, 0, bytes.size, pts, 0)
                        frames += AudioMixer.FRAMES
                    }
                }
            }

            val idx = codec.dequeueInputBuffer(200_000)
            if (idx >= 0) {
                val pts = startUs + frames * 1_000_000L / AudioMixer.RATE
                codec.queueInputBuffer(
                    idx,
                    0,
                    0,
                    pts,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
        } catch (e: Exception) {
            // The audio side failed; the video keeps going.
        }
    }

    private fun bytesOf(format: MediaFormat, key: String): ByteArray? {
        val bb = format.getByteBuffer(key) ?: return null
        val d = bb.duplicate()
        val arr = ByteArray(d.remaining())
        d.get(arr)
        return arr
    }

    // Called when an encoder reports its final format (first output).
    private fun onFormat(format: MediaFormat, isVideo: Boolean): Int {
        val r = rtmp
        if (r != null) {
            try {
                if (isVideo) {
                    val sps = bytesOf(format, "csd-0") ?: ByteArray(0)
                    val pps = bytesOf(format, "csd-1") ?: ByteArray(0)
                    r.setVideoConfig(sps + pps)
                    for (x in extras) x.setVideoConfig(sps + pps)
                } else {
                    // AAC-LC, 44.1 kHz, stereo
                    val asc = bytesOf(format, "csd-0")
                        ?: byteArrayOf(0x12, 0x10)
                    r.setAudioConfig(asc)
                    for (x in extras) x.setAudioConfig(asc)
                }
            } catch (e: Exception) {
                CaptureState.message =
                    "Stream setup problem: ${e.localizedMessage}"
            }
        }

        val mx = muxer ?: return 0
        synchronized(muxerLock) {
            if (muxerStarted) return -1
            val t = mx.addTrack(format)
            if (isVideo) videoTrack = t else audioTrack = t
            tracksAdded++
            if (tracksAdded >= expectedTracks) {
                mx.start()
                muxerStarted = true
            }
            return t
        }
    }

    // Waits for the muxer to start. If the audio never shows up, the
    // recording carries on with video only.
    private fun waitForMuxer(): Boolean {
        val mx = muxer ?: return false
        if (muxerStarted) return true
        val t0 = System.nanoTime()
        while (!muxerStarted) {
            if (System.nanoTime() - t0 > 2_000_000_000L) {
                synchronized(muxerLock) {
                    if (!muxerStarted && videoTrack >= 0) {
                        expectedTracks = 1
                        mx.start()
                        muxerStarted = true
                    }
                }
                break
            }
            try {
                Thread.sleep(5)
            } catch (e: InterruptedException) {
                return false
            }
        }
        return muxerStarted
    }

    @Volatile
    private var vFormat = 0

    @Volatile
    private var vOut = 0

    @Volatile
    private var vErr = ""

    fun videoOutputs(): Int = vOut

    fun diag(): String =
        "enc fmt=$vFormat out=$vOut" + (if (vErr.isNotEmpty()) " err=$vErr" else "")

    private fun drain(codec: MediaCodec, isVideo: Boolean) {
        val info = MediaCodec.BufferInfo()
        var trackIndex = -1
        var lastPts = -1L

        try {
            while (true) {
                if (stopping && System.nanoTime() > stopDeadlineNs) break

                val idx = codec.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (isVideo) vFormat++
                    trackIndex = onFormat(codec.outputFormat, isVideo)
                } else if (idx >= 0) {
                    if (isVideo) vOut++
                    val buf = codec.getOutputBuffer(idx)
                    val isConfig =
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0

                    if (buf != null && info.size > 0 && !isConfig &&
                        trackIndex >= 0
                    ) {
                        var pts = info.presentationTimeUs - baseUs
                        if (pts < 0) pts = 0
                        if (pts <= lastPts) pts = lastPts + 1
                        lastPts = pts

                        val r = rtmp
                        var liveBytes: ByteArray? = null
                        if (r != null) {
                            val dup = buf.duplicate()
                            dup.position(info.offset)
                            dup.limit(info.offset + info.size)
                            val arr = ByteArray(info.size)
                            dup.get(arr)
                            liveBytes = arr
                        }
                        val keyFrame = info.flags and
                            MediaCodec.BUFFER_FLAG_KEY_FRAME != 0

                        val mx = muxer
                        if (mx != null && waitForMuxer()) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            info.presentationTimeUs = pts
                            synchronized(muxerLock) {
                                mx.writeSampleData(trackIndex, buf, info)
                                samplesWritten++
                            }
                        }

                        if (r != null && liveBytes != null) {
                            if (isVideo) {
                                r.sendVideo(liveBytes, pts / 1000, keyFrame)
                                for (x in extras) {
                                    x.sendVideo(liveBytes, pts / 1000, keyFrame)
                                }
                            } else {
                                r.sendAudio(liveBytes, pts / 1000)
                                for (x in extras) {
                                    x.sendAudio(liveBytes, pts / 1000)
                                }
                            }
                            samplesWritten++
                        }
                    }

                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    ) {
                        break
                    }
                }
            }
        } catch (e: Exception) {
            // Encoder stopped or failed; stop() will clean up.
            if (isVideo) vErr = e.javaClass.simpleName + ":" + e.message
        }
    }

    // Returns true if something usable was produced.
    fun stop(): Boolean {
        stopping = true
        stopDeadlineNs = System.nanoTime() + 4_000_000_000L
        running = false

        try {
            videoCodec.signalEndOfInputStream()
        } catch (e: Exception) {
            // ignore
        }

        try {
            audioFeedThread?.join(3000)
            videoThread?.join(5000)
            audioDrainThread?.join(5000)
        } catch (e: InterruptedException) {
            // ignore
        }

        audio?.release()

        var ok = samplesWritten > 0
        val mx = muxer
        if (mx != null) {
            try {
                synchronized(muxerLock) {
                    if (muxerStarted) mx.stop() else ok = false
                }
            } catch (e: Exception) {
                ok = false
            }
            try {
                mx.release()
            } catch (e: Exception) {
                // ignore
            }
        }

        try {
            videoCodec.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            videoCodec.release()
        } catch (e: Exception) {
            // ignore
        }
        try {
            audioCodec?.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            audioCodec?.release()
        } catch (e: Exception) {
            // ignore
        }
        try {
            inputSurface.release()
        } catch (e: Exception) {
            // ignore
        }
        return ok
    }
}
