package com.hexrush.hexcast

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat

// Plays one audio file (MP3, AAC, WAV, OGG...) as 44.1 kHz stereo and loops
// it forever. Decodes a little at a time, so long songs use almost no memory.
class MusicTrack(path: String) {

    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()

    private var srcRate = 44100
    private var srcChannels = 2
    private var inputDone = false

    // Decoded source frames waiting to be used (interleaved shorts).
    private var chunk = ShortArray(0)
    private var chunkFrames = 0
    private var chunkPos = 0

    // Linear resampler state: output = a + (b - a) * t
    private var aL = 0f
    private var aR = 0f
    private var bL = 0f
    private var bR = 0f
    private var t = 0f
    private var step = 1f
    private var primed = false

    @Volatile
    var ok = false
        private set

    init {
        try {
            extractor.setDataSource(path)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    track = i
                    fmt = f
                    break
                }
            }
            if (track >= 0 && fmt != null) {
                extractor.selectTrack(track)
                srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                srcChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val c = MediaCodec.createDecoderByType(
                    fmt.getString(MediaFormat.KEY_MIME)!!
                )
                c.configure(fmt, null, null, 0)
                c.start()
                codec = c
                step = srcRate.toFloat() / AudioMixer.RATE
                ok = true
            }
        } catch (e: Exception) {
            ok = false
        }
    }

    private fun restart() {
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        codec?.flush()
        inputDone = false
    }

    // Decodes the next piece of audio into `chunk`. False if nothing came.
    private fun refill(): Boolean {
        val c = codec ?: return false
        var tries = 0
        while (tries < 300) {
            tries++
            if (!inputDone) {
                val i = c.dequeueInputBuffer(0)
                if (i >= 0) {
                    val b = c.getInputBuffer(i)!!
                    val n = extractor.readSampleData(b, 0)
                    if (n < 0) {
                        c.queueInputBuffer(
                            i, 0, 0, 0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = c.dequeueOutputBuffer(info, 5000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = c.outputFormat
                srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                step = srcRate.toFloat() / AudioMixer.RATE
            } else if (o >= 0) {
                val eos = info.flags and
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                var got = false
                if (info.size > 0) {
                    val buf = c.getOutputBuffer(o)!!
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val shorts = buf.order(java.nio.ByteOrder.nativeOrder())
                        .asShortBuffer()
                    val n = shorts.remaining()
                    if (chunk.size < n) chunk = ShortArray(n)
                    shorts.get(chunk, 0, n)
                    chunkFrames = n / srcChannels
                    chunkPos = 0
                    got = chunkFrames > 0
                }
                c.releaseOutputBuffer(o, false)
                if (eos) restart()
                if (got) return true
            }
        }
        return false
    }

    private var lastL = 0f
    private var lastR = 0f

    // Next source frame (at the source sample rate), as floats.
    private fun nextSource() {
        if (chunkPos >= chunkFrames) {
            if (!refill()) {
                // Nothing decoded in time: hold silence rather than stall.
                lastL = 0f
                lastR = 0f
                return
            }
        }
        val base = chunkPos * srcChannels
        val l = chunk[base].toFloat()
        val r = if (srcChannels >= 2) chunk[base + 1].toFloat() else l
        chunkPos++
        lastL = l
        lastR = r
    }

    // Adds `frames` stereo frames of music (times `gain`) into `out`
    // (interleaved shorts). `gainEnd` lets the volume slide smoothly.
    fun mixInto(
        out: ShortArray,
        frames: Int,
        gainStart: Float,
        gainEnd: Float
    ) {
        if (!ok) return
        if (!primed) {
            nextSource(); aL = lastL; aR = lastR
            nextSource(); bL = lastL; bR = lastR
            t = 0f
            primed = true
        }
        for (i in 0 until frames) {
            val g = gainStart + (gainEnd - gainStart) * i / frames
            val l = aL + (bL - aL) * t
            val r = aR + (bR - aR) * t
            var v = out[2 * i] + l * g
            out[2 * i] = clampShort(v)
            v = out[2 * i + 1] + r * g
            out[2 * i + 1] = clampShort(v)
            t += step
            while (t >= 1f) {
                t -= 1f
                aL = bL; aR = bR
                nextSource()
                bL = lastL; bR = lastR
            }
        }
    }

    private fun clampShort(v: Float): Short {
        val c = if (v > 32767f) 32767f else if (v < -32768f) -32768f else v
        return c.toInt().toShort()
    }

    fun release() {
        ok = false
        try { codec?.stop() } catch (e: Exception) { }
        try { codec?.release() } catch (e: Exception) { }
        codec = null
        try { extractor.release() } catch (e: Exception) { }
    }
}
