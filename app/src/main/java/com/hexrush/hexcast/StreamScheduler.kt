package com.hexrush.hexcast

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant

class StreamScheduler(
    private val activity: ComponentActivity,
    private val auth: YouTubeAuthManager
) {

    // Set by MainActivity so scheduling can also reach Twitch.
    var streamPrefs: StreamPrefs? = null

    private fun twitchOn(): StreamPrefs? {
        val sp = streamPrefs ?: return null
        return if (sp.twitchLogin != null) sp else null
    }

    // Runs a Twitch call off the main thread and shows its result.
    private fun twitchTask(label: String, work: (StreamPrefs) -> String?) {
        val sp = twitchOn() ?: return
        Thread {
            val err = work(sp)
            activity.runOnUiThread {
                sp.twitchNote =
                    if (err == null) "$label: done."
                    else "$label failed: $err"
            }
        }.start()
    }

    var upcoming by mutableStateOf<List<ScheduledStream>>(emptyList())
        private set

    var playlists by mutableStateOf<List<PlaylistItem>>(emptyList())
        private set

    var loading by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    // Goes up by one every time a stream is created or saved successfully.
    // The Schedule screen watches this to clear its form.
    var completedCount by mutableStateOf(0)
        private set

    init {
        LiveSession.onCaptureStarted = { onCaptureStarted() }
        LiveSession.onCaptureEnded = { onCaptureEnded() }
    }

    // Step 1 of "Go Live" on a scheduled stream: get the server address and
    // key from YouTube. launch() then starts the screen capture with them.
    fun startLive(
        stream: ScheduledStream,
        latency: String,
        launch: (url: String, key: String) -> Unit
    ) {
        if (LiveSession.busy || CaptureState.recording) {
            LiveSession.message =
                "Another capture is already running. End it first."
            return
        }
        LiveSession.begin(stream)
        callApi({ token -> YouTubeApi.prepareLive(token, stream.id, latency) }) { out ->
            if (LiveSession.broadcastId != stream.id ||
                LiveSession.phase != "preparing"
            ) {
                return@callApi
            }
            if (out.ok) {
                // Same title on Twitch (if it is one of your destinations).
                val sp = twitchOn()
                if (sp != null && sp.twitchSyncTitle &&
                    sp.destinations.any { it.name == "Twitch" && it.enabled }
                ) {
                    twitchTask("Twitch title") { s ->
                        TwitchConnect.setTitle(s, stream.title)
                    }
                }
                // Same title on Kick (if it is one of your destinations).
                val spk = streamPrefs
                if (spk != null && spk.kickLogin != null &&
                    spk.kickSyncTitle &&
                    spk.destinations.any { it.name == "Kick" && it.enabled }
                ) {
                    Thread {
                        val err = KickConnect.setTitle(spk, stream.title)
                        activity.runOnUiThread {
                            spk.kickNote =
                                if (err == null) "Kick title: done."
                                else "Kick title failed: $err"
                        }
                    }.start()
                }
                LiveSession.streamId = out.streamId
                if (out.message.isNotBlank()) {
                    LiveSession.message = out.message
                }
                LiveSession.phase = "connecting"
                try {
                    launch(out.ingestUrl, out.ingestKey)
                } catch (e: Exception) {
                    LiveSession.reset(
                        "Could not start the capture: " +
                            (e.localizedMessage ?: e.javaClass.simpleName),
                        rearm = true
                    )
                }
            } else {
                LiveSession.reset(out.message, rearm = true)
            }
        }
    }

    // The permission popup was cancelled or capture could not begin.
    fun cancelLive(note: String?) {
        if (LiveSession.phase == "preparing" ||
            LiveSession.phase == "connecting"
        ) {
            LiveSession.reset(note, rearm = true)
        }
    }

    // Tries again to make the broadcast public (video is still flowing).
    fun retryGoLive() {
        if (LiveSession.phase != "waiting" || LiveSession.attempting) return
        LiveSession.message = null
        LiveSession.phase = "connecting"
        onCaptureStarted()
    }

    // Video is flowing: wait for YouTube to see it, then go public.
    private fun onCaptureStarted() {
        val id = LiveSession.broadcastId ?: return
        if (LiveSession.phase != "connecting") return
        LiveSession.phase = "waiting"
        val streamId = LiveSession.streamId
        LiveSession.attempting = true
        LiveSession.detail = "Waiting for YouTube..."

        callApi({ token ->
            YouTubeApi.goLive(
                token, id, streamId,
                { text ->
                    activity.runOnUiThread {
                        if (LiveSession.broadcastId == id) {
                            LiveSession.detail = text
                        }
                    }
                },
                { LiveSession.cancelled || LiveSession.broadcastId != id }
            )
        }) { out ->
            if (LiveSession.broadcastId != id) return@callApi
            LiveSession.attempting = false
            LiveSession.detail = null
            if (out.ok) {
                LiveSession.phase = "live"
                LiveSession.message = out.message
                LiveChat.start(auth, id)
                refresh()
            } else if (out.code != -4) {
                // Still streaming to YouTube, but not public yet.
                LiveSession.message = out.message
            }
        }
    }

    // The capture stopped (user, error or lost connection).
    private fun onCaptureEnded() {
        val id = LiveSession.broadcastId ?: return
        val wasLive = LiveSession.phase == "live"
        LiveSession.cancelled = true
        LiveChat.stop()

        if (!wasLive) {
            val why = CaptureState.message
            val note = if (LiveSession.phase == "waiting")
                "The stream stopped before going public. Your scheduled " +
                    "stream is still waiting on YouTube." +
                    (if (why != null) " Reason: $why" else "")
            else if (why != null) "Stopped: $why"
            else null
            LiveSession.reset(note, rearm = true)
            refresh()
            return
        }

        LiveSession.phase = "ending"
        endBroadcastWithRetry(id, 1)
    }

    // Tries to end the broadcast on YouTube, and tries again a few times
    // if it fails (for example, a slow connection or an expired sign-in).
    private fun endBroadcastWithRetry(id: String, attempt: Int) {
        callApi({ token -> YouTubeApi.endBroadcast(token, id) }) { out ->
            val already = out.message.contains("redundant", true) ||
                out.message.contains("already", true)
            if (out.ok || already) {
                LiveSession.reset("Stream ended on YouTube.")
                refresh()
            } else if (attempt < 6) {
                LiveSession.message =
                    "Ending the stream on YouTube... (try ${attempt + 1} of 6)"
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed({ endBroadcastWithRetry(id, attempt + 1) }, 8000)
            } else {
                LiveSession.reset(
                    "Capture stopped, but YouTube said: ${out.message}. " +
                        "End the stream in YouTube Studio."
                )
                refresh()
            }
        }
    }

    // Runs an API call with the current token. If YouTube answers 401
    // (expired token), it gets a fresh token and tries once more.
    // onDone always runs on the UI thread.
    private fun callApi(
        work: (String) -> Outcome,
        onDone: (Outcome) -> Unit
    ) {
        val token = auth.accessToken
        if (token == null) {
            onDone(Outcome(-2, "Connect YouTube in Settings first."))
            return
        }

        Thread {
            val first = work(token)

            if (first.code == 401) {
                activity.runOnUiThread {
                    auth.refreshAccessToken(token) { fresh ->
                        if (fresh == null) {
                            onDone(
                                Outcome(
                                    401,
                                    "Session expired. Reconnect YouTube " +
                                        "in Settings."
                                )
                            )
                        } else {
                            Thread {
                                val second = work(fresh)
                                activity.runOnUiThread { onDone(second) }
                            }.start()
                        }
                    }
                }
            } else {
                activity.runOnUiThread { onDone(first) }
            }
        }.start()
    }

    fun refresh() {
        loading = true
        callApi({ token -> YouTubeApi.listUpcoming(token) }) { out ->
            loading = false
            if (out.ok) {
                upcoming = out.streams
            } else {
                message = out.message
            }
        }
    }

    // ----- previous streams -----
    var past by mutableStateOf<List<PastStream>>(emptyList())
    var pastLoading by mutableStateOf(false)
    var pastNote by mutableStateOf("")

    fun loadPast() {
        if (pastLoading) return
        pastLoading = true
        pastNote = ""
        callApi({ token -> YouTubeApi.listPast(token) }) { out ->
            pastLoading = false
            if (out.ok) past = out.past else pastNote = out.message
        }
    }

    fun updatePast(
        s: PastStream,
        title: String,
        description: String,
        privacy: String,
        onDone: (String?) -> Unit
    ) {
        callApi({ token ->
            YouTubeApi.updateVideo(token, s, title, description, privacy)
        }) { out ->
            if (out.ok) {
                onDone(null)
                loadPast()
            } else {
                onDone(out.message)
            }
        }
    }

    fun deletePast(id: String, onDone: (String?) -> Unit) {
        callApi({ token -> YouTubeApi.deleteVideo(token, id) }) { out ->
            if (out.ok) {
                past = past.filter { it.id != id }
                onDone(null)
            } else {
                onDone(out.message)
            }
        }
    }

    fun loadPlaylists() {
        callApi({ token -> YouTubeApi.listPlaylists(token) }) { out ->
            if (out.ok) {
                playlists = out.playlists
            } else {
                message = out.message
            }
        }
    }

    fun createPlaylist(
        title: String,
        privacy: String,
        onCreated: (PlaylistItem) -> Unit
    ) {
        message = null
        loading = true
        callApi({ token -> YouTubeApi.createPlaylist(token, title, privacy) }) { out ->
            loading = false
            val item = out.playlists.firstOrNull()
            if (out.ok && item != null) {
                playlists = playlists + item
                message = "Playlist created."
                onCreated(item)
            } else {
                message = out.message
            }
        }
    }

    // Loads the tags of an existing stream (for the edit form).
    fun fetchTags(id: String, onDone: (List<String>) -> Unit) {
        callApi({ token -> YouTubeApi.fetchTags(token, id) }) { out ->
            if (out.ok) {
                onDone(out.tags)
            } else {
                message = out.message
            }
        }
    }

    fun create(
        title: String,
        description: String,
        privacy: String,
        start: Instant,
        tags: List<String>,
        thumbnailUri: Uri?,
        playlistId: String?
    ) {
        message = null
        loading = true

        // Prepared once, on the background thread, only if it is needed.
        val thumbnailBytes: ByteArray? by lazy {
            if (thumbnailUri == null) null
            else ImageUtil.thumbnailJpeg(activity, thumbnailUri)
        }

        callApi({ token ->
            YouTubeApi.createBroadcast(
                token,
                StreamDetails(
                    title = title,
                    description = description,
                    privacy = privacy,
                    start = start,
                    tags = tags,
                    thumbnail = thumbnailBytes,
                    playlistId = playlistId
                )
            )
        }) { out ->
            loading = false
            message = out.message
            if (out.ok) {
                completedCount += 1
                refresh()
                loadPlaylists()
                val sp = twitchOn()
                if (sp != null && sp.twitchSyncSchedule &&
                    out.streamId.isNotBlank()
                ) {
                    twitchTask("Twitch schedule") { s ->
                        TwitchConnect.scheduleCreate(
                            s, out.streamId, title, start
                        )
                    }
                }
            }
        }
    }

    fun update(
        id: String,
        title: String,
        description: String,
        privacy: String,
        start: Instant,
        tags: List<String>,
        thumbnailUri: Uri?,
        playlistId: String?
    ) {
        message = null
        loading = true

        val thumbnailBytes: ByteArray? by lazy {
            if (thumbnailUri == null) null
            else ImageUtil.thumbnailJpeg(activity, thumbnailUri)
        }

        callApi({ token ->
            YouTubeApi.updateBroadcast(
                token,
                id,
                StreamDetails(
                    title = title,
                    description = description,
                    privacy = privacy,
                    start = start,
                    tags = tags,
                    thumbnail = thumbnailBytes,
                    playlistId = playlistId
                )
            )
        }) { out ->
            loading = false
            message = out.message
            if (out.ok) {
                completedCount += 1
                refresh()
                val sp = twitchOn()
                if (sp != null && sp.twitchSyncSchedule) {
                    twitchTask("Twitch schedule") { s ->
                        TwitchConnect.scheduleUpdate(s, id, title, start)
                    }
                }
            }
        }
    }

    fun delete(id: String) {
        message = null
        loading = true
        callApi({ token -> YouTubeApi.deleteBroadcast(token, id) }) { out ->
            loading = false
            if (out.ok) {
                message = "Stream deleted."
                refresh()
                val sp = twitchOn()
                if (sp != null && sp.twitchSyncSchedule) {
                    twitchTask("Twitch schedule") { s ->
                        TwitchConnect.scheduleDelete(s, id)
                    }
                }
            } else {
                message = out.message
            }
        }
    }
}
