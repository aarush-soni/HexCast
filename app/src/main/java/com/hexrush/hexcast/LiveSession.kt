package com.hexrush.hexcast

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Tracks a scheduled YouTube stream that is being taken live from HexCast.
// The capture service tells us when video starts and stops; the
// StreamScheduler listens and talks to YouTube.
object LiveSession {

    // A scheduled stream chosen on the Schedule tab and waiting on the
    // Studio tab for the user to adjust settings and press GO LIVE.
    var armed by mutableStateOf<ScheduledStream?>(null)

    // idle, preparing, connecting, waiting, live, ending
    var phase by mutableStateOf("idle")
    var broadcastId by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var message by mutableStateOf<String?>(null)

    // Progress text while waiting for YouTube.
    var detail by mutableStateOf<String?>(null)

    // True while the app is talking to YouTube to make the stream public.
    var attempting by mutableStateOf(false)

    var streamId: String = ""
    private var current: ScheduledStream? = null

    // Set when the user stops, so background waiting can give up.
    @Volatile
    var cancelled: Boolean = false

    var onCaptureStarted: (() -> Unit)? = null
    var onCaptureEnded: (() -> Unit)? = null

    val busy: Boolean get() = phase != "idle"

    fun begin(stream: ScheduledStream) {
        cancelled = false
        current = stream
        armed = null
        broadcastId = stream.id
        title = stream.title
        streamId = ""
        message = null
        detail = null
        attempting = false
        phase = "preparing"
    }

    // rearm = put the stream back on the Studio "ready" card so the
    // user can try again.
    fun reset(note: String?, rearm: Boolean = false) {
        cancelled = true
        if (rearm) armed = current
        current = null
        broadcastId = null
        title = ""
        streamId = ""
        detail = null
        attempting = false
        phase = "idle"
        if (note != null) message = note
    }

    // Called by CaptureService (main thread).
    fun captureStarted() {
        onCaptureStarted?.invoke()
    }

    fun captureEnded() {
        onCaptureEnded?.invoke()
    }
}
