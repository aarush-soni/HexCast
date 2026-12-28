package com.hexrush.hexcast.voice

import org.webrtc.AudioTrackSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max

// Carries your friends' voices from the voice chat into the stream mixer.
// Each friend gets a small buffer. The stream mixer takes one chunk from
// every buffer, turns it into 44.1 kHz, and adds it to the stream sound.
object FriendsBus {

    private const val OUT_RATE = 44100.0
    private const val CAP = 48000          // one second of audio per friend
    private const val PREBUFFER = 1920     // about 40 ms before we start

    private class Ring {
        val buf = ShortArray(CAP)
        var start = 0
        var count = 0
        var rate = 48000
        var frac = 0.0
        var primed = false

        @Synchronized
        fun push(src: ShortArray, n: Int, srcRate: Int) {
            rate = srcRate
            var i = 0
            if (n > CAP) i = n - CAP
            val add = n - i
            val over = count + add - CAP
            if (over > 0) {
                start = (start + over) % CAP
                count -= over
            }
            while (i < n) {
                buf[(start + count) % CAP] = src[i]
                count++
                i++
            }
        }

        fun at(i: Int): Int = buf[(start + i) % CAP].toInt()
    }

    private val rings = ConcurrentHashMap<String, Ring>()

    fun sinkFor(id: String): AudioTrackSink = object : AudioTrackSink {
        override fun onData(
            audioData: ByteBuffer,
            bitsPerSample: Int,
            sampleRate: Int,
            numberOfChannels: Int,
            numberOfFrames: Int,
            absoluteCaptureTimestampMs: Long
        ) {
            if (bitsPerSample != 16 || numberOfFrames <= 0 || numberOfChannels <= 0) return
            val ring = rings.getOrPut(id) { Ring() }
            val bb = audioData.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val total = numberOfFrames * numberOfChannels
            if (bb.remaining() < total * 2) return
            val mono = ShortArray(numberOfFrames)
            if (numberOfChannels == 1) {
                for (i in 0 until numberOfFrames) mono[i] = bb.short
            } else {
                for (i in 0 until numberOfFrames) {
                    var sum = 0
                    for (c in 0 until numberOfChannels) sum += bb.short.toInt()
                    mono[i] = (sum / numberOfChannels).toShort()
                }
            }
            ring.push(mono, numberOfFrames, sampleRate)
        }
    }

    fun drop(id: String) {
        rings.remove(id)
    }

    fun clear() {
        rings.clear()
    }

    // Adds all friends into `out` (stereo, `frames` frames, 44.1 kHz).
    // Returns the loudest sample added (0..1) for the level meter.
    fun mixInto(out: ShortArray, frames: Int, gain: Float): Float {
        if (rings.isEmpty()) return 0f
        val sum = FloatArray(frames)
        var any = false
        for (ring in rings.values) {
            synchronized(ring) {
                val step = ring.rate / OUT_RATE
                val advance = (ring.frac + frames * step).toInt()
                val need = advance + 2
                if (!ring.primed) {
                    if (ring.count >= max(need, PREBUFFER)) ring.primed = true
                }
                if (!ring.primed) return@synchronized
                if (ring.count < need) {
                    ring.primed = false
                    return@synchronized
                }
                for (i in 0 until frames) {
                    val p = ring.frac + i * step
                    val idx = p.toInt()
                    val a = ring.at(idx)
                    val b = ring.at(idx + 1)
                    sum[i] += (a + (b - a) * (p - idx)).toFloat()
                }
                ring.frac = ring.frac + frames * step - advance
                ring.start = (ring.start + advance) % CAP
                ring.count -= advance
                any = true
            }
        }
        if (!any) return 0f
        var peak = 0f
        for (i in 0 until frames) {
            val v = sum[i] * gain
            peak = max(peak, abs(v))
            var l = out[2 * i] + v
            var r = out[2 * i + 1] + v
            if (l > 32767f) l = 32767f else if (l < -32768f) l = -32768f
            if (r > 32767f) r = 32767f else if (r < -32768f) r = -32768f
            out[2 * i] = l.toInt().toShort()
            out[2 * i + 1] = r.toInt().toShort()
        }
        return (peak / 32768f).coerceIn(0f, 1f)
    }
}
