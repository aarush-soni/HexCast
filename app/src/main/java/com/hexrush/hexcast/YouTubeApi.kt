package com.hexrush.hexcast

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.temporal.ChronoUnit

data class ScheduledStream(
    val id: String,
    val title: String,
    val description: String,
    val startTime: Instant?,
    val privacy: String
)

data class PlaylistItem(
    val id: String,
    val title: String
)

class StreamDetails(
    val title: String,
    val description: String,
    val privacy: String,
    val start: Instant,
    val tags: List<String>,
    val thumbnail: ByteArray?,
    val playlistId: String?
)

// A finished stream (its video on YouTube).
class PastStream(
    val id: String,
    val title: String,
    val description: String,
    val privacy: String,
    val startTime: Instant?,
    val views: String,
    val categoryId: String,
    val tags: List<String>,
    val statusJson: String
)

data class Outcome(
    val code: Int,
    val message: String,
    val streams: List<ScheduledStream> = emptyList(),
    val playlists: List<PlaylistItem> = emptyList(),
    val tags: List<String> = emptyList(),
    val ingestUrl: String = "",
    val ingestKey: String = "",
    val streamId: String = "",
    val past: List<PastStream> = emptyList()
) {
    val ok: Boolean get() = code in 200..299
}

class ChatLine(
    val author: String,
    val text: String,
    val source: String = ""
)

class ChatPage(
    val code: Int,
    val message: String,
    val lines: List<ChatLine> = emptyList(),
    val nextToken: String? = null,
    val intervalMs: Long = 6000,
    val chatId: String = "",
    val reason: String = ""
) {
    val ok: Boolean get() = code == 200
}

internal class HttpResult(val code: Int, val body: String)

// Blocking calls: always run these on a background thread.
object YouTubeApi {

    private const val BASE = "https://www.googleapis.com/youtube/v3"
    private const val UPLOAD_BASE = "https://www.googleapis.com/upload/youtube/v3"
    private const val GAMING_CATEGORY_ID = "20"

    private class VideoMeta(
        val code: Int,
        val categoryId: String,
        val tags: List<String>,
        val error: String
    )

    private fun request(
        token: String,
        method: String,
        url: String,
        jsonBody: JSONObject? = null,
        rawBody: ByteArray? = null,
        rawType: String? = null
    ): HttpResult {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            // A fresh connection every time: an old pooled one can go dead
            // after the phone switches network and then hang.
            conn.setRequestProperty("Connection", "close")

            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=UTF-8"
                )
                conn.outputStream.use {
                    it.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
                }
            } else if (rawBody != null) {
                conn.doOutput = true
                conn.setRequestProperty(
                    "Content-Type",
                    rawType ?: "application/octet-stream"
                )
                conn.setFixedLengthStreamingMode(rawBody.size)
                conn.outputStream.use { it.write(rawBody) }
            }

            val code = conn.responseCode
            val stream =
                if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            HttpResult(code, text)
        } catch (e: Exception) {
            HttpResult(-1, e.localizedMessage ?: "Network error")
        }
    }

    private fun errorText(r: HttpResult): String {
        if (r.code == -1) return "Network problem: ${r.body}"
        var detail = ""
        var reason = ""
        try {
            val err = JSONObject(r.body).getJSONObject("error")
            detail = err.optString("message", "")
            reason = err.optJSONArray("errors")
                ?.optJSONObject(0)?.optString("reason", "") ?: ""
        } catch (e: Exception) {
            // keep blanks
        }
        val tail = if (reason.isBlank()) "" else " ($reason)"
        return if (detail.isBlank()) "YouTube error ${r.code}$tail"
        else "YouTube error ${r.code}: $detail$tail"
    }

    private fun errorReason(r: HttpResult): String = try {
        JSONObject(r.body).getJSONObject("error")
            .optJSONArray("errors")?.optJSONObject(0)
            ?.optString("reason", "") ?: ""
    } catch (e: Exception) {
        ""
    }

    // ---------- Going live from a scheduled stream ----------

    private fun ingestFrom(stream: JSONObject): Outcome? {
        val info = stream.optJSONObject("cdn")
            ?.optJSONObject("ingestionInfo") ?: return null
        val addr = info.optString("ingestionAddress", "")
        val key = info.optString("streamName", "")
        if (addr.isBlank() || key.isBlank()) return null
        return Outcome(
            200, "",
            ingestUrl = addr,
            ingestKey = key,
            streamId = stream.optString("id", "")
        )
    }

    // Finds (or makes) a stream key, attaches it to the broadcast and
    // returns the server address + key to broadcast to.
    fun prepareLive(
        token: String,
        broadcastId: String,
        latency: String
    ): Outcome {
        // 1. Is a stream already attached to this broadcast?
        val b = request(
            token, "GET",
            "$BASE/liveBroadcasts?part=contentDetails&id=$broadcastId"
        )
        if (b.code != 200) return Outcome(b.code, errorText(b))

        var boundId = ""
        var details = JSONObject()
        try {
            val items = JSONObject(b.body).optJSONArray("items")
            if (items == null || items.length() == 0) {
                return Outcome(404, "That scheduled stream no longer exists.")
            }
            details = items.getJSONObject(0)
                .optJSONObject("contentDetails") ?: JSONObject()
            boundId = details.optString("boundStreamId", "")
        } catch (e: Exception) {
            return Outcome(-3, "Could not read the scheduled stream.")
        }

        // Lower the viewer delay: choose the latency mode and turn off the
        // private monitor stream (it adds a testing step and delay).
        var warning = ""
        val latencyBody = JSONObject()
            .put("id", broadcastId)
            .put(
                "contentDetails",
                JSONObject()
                    .put(
                        "monitorStream",
                        JSONObject()
                            .put("enableMonitorStream", false)
                            .put("broadcastStreamDelayMs", 0)
                    )
                    .put("enableDvr", details.optBoolean("enableDvr", true))
                    .put("enableEmbed", details.optBoolean("enableEmbed", true))
                    .put(
                        "recordFromStart",
                        details.optBoolean("recordFromStart", true)
                    )
                    .put("enableAutoStart", false)
                    .put(
                        "enableAutoStop",
                        details.optBoolean("enableAutoStop", false)
                    )
                    .put(
                        "startWithSlate",
                        details.optBoolean("startWithSlate", false)
                    )
                    .put("latencyPreference", latency)
            )
        val lat = request(
            token, "PUT",
            "$BASE/liveBroadcasts?part=contentDetails",
            jsonBody = latencyBody
        )
        if (lat.code !in 200..299) {
            warning = "Could not set low latency, using YouTube's " +
                "default. " + errorText(lat)
        }

        if (boundId.isNotBlank()) {
            val s = request(
                token, "GET",
                "$BASE/liveStreams?part=cdn,status&id=$boundId"
            )
            if (s.code == 200) {
                try {
                    val arr = JSONObject(s.body).optJSONArray("items")
                    if (arr != null && arr.length() > 0) {
                        val found = ingestFrom(arr.getJSONObject(0))
                        if (found != null) {
                            return Outcome(
                                200, warning,
                                ingestUrl = found.ingestUrl,
                                ingestKey = found.ingestKey,
                                streamId = found.streamId
                            )
                        }
                    }
                } catch (e: Exception) {
                    // fall through and pick another stream
                }
            }
        }

        // 2. Reuse one of the channel's reusable RTMP streams, else make one.
        var chosen: Outcome? = null
        val list = request(
            token, "GET",
            "$BASE/liveStreams?part=cdn,status&mine=true&maxResults=50"
        )
        if (list.code != 200) return Outcome(list.code, errorText(list))
        try {
            val arr = JSONObject(list.body).optJSONArray("items")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val st = arr.getJSONObject(i)
                    val type = st.optJSONObject("cdn")
                        ?.optString("ingestionType", "") ?: ""
                    if (type == "rtmp") {
                        chosen = ingestFrom(st)
                        if (chosen != null) break
                    }
                }
            }
        } catch (e: Exception) {
            // make a new one below
        }

        if (chosen == null) {
            val body = JSONObject()
                .put("snippet", JSONObject().put("title", "HexCast stream"))
                .put(
                    "cdn",
                    JSONObject()
                        .put("ingestionType", "rtmp")
                        .put("resolution", "variable")
                        .put("frameRate", "variable")
                )
                .put("contentDetails", JSONObject().put("isReusable", true))
            val made = request(
                token, "POST",
                "$BASE/liveStreams?part=snippet,cdn,contentDetails",
                jsonBody = body
            )
            if (made.code !in 200..299) {
                return Outcome(made.code, errorText(made))
            }
            chosen = try {
                ingestFrom(JSONObject(made.body))
            } catch (e: Exception) {
                null
            }
        }
        val use = chosen
            ?: return Outcome(-3, "YouTube did not give a stream key.")

        // 3. Attach it to the broadcast.
        val bind = request(
            token, "POST",
            "$BASE/liveBroadcasts/bind?id=$broadcastId" +
                "&streamId=${use.streamId}&part=id,contentDetails",
            rawBody = ByteArray(0)
        )
        if (bind.code !in 200..299) return Outcome(bind.code, errorText(bind))

        return Outcome(
            200, warning,
            ingestUrl = use.ingestUrl,
            ingestKey = use.ingestKey,
            streamId = use.streamId
        )
    }

    private fun streamStatus(token: String, streamId: String): String {
        val r = request(
            token, "GET", "$BASE/liveStreams?part=status&id=$streamId"
        )
        if (r.code != 200) return ""
        return try {
            JSONObject(r.body).getJSONArray("items").getJSONObject(0)
                .getJSONObject("status").optString("streamStatus", "")
        } catch (e: Exception) {
            ""
        }
    }

    private fun lifeCycle(token: String, broadcastId: String): String {
        val r = request(
            token, "GET",
            "$BASE/liveBroadcasts?part=status&id=$broadcastId"
        )
        if (r.code != 200) return ""
        return try {
            JSONObject(r.body).getJSONArray("items").getJSONObject(0)
                .getJSONObject("status").optString("lifeCycleStatus", "")
        } catch (e: Exception) {
            ""
        }
    }

    private fun transition(
        token: String,
        broadcastId: String,
        to: String
    ): HttpResult = request(
        token, "POST",
        "$BASE/liveBroadcasts/transition?broadcastStatus=$to" +
            "&id=$broadcastId&part=status",
        rawBody = ByteArray(0)
    )

    // Waits for YouTube to receive our video, then makes the broadcast
    // public. Blocking: can take up to about 90 seconds.
    fun goLive(
        token: String,
        broadcastId: String,
        streamId: String,
        progress: (String) -> Unit,
        cancelled: () -> Boolean
    ): Outcome {
        var active = false
        var last = "unknown"
        for (i in 0 until 45) {
            if (cancelled()) return Outcome(-4, "Cancelled.")
            val st = streamStatus(token, streamId)
            if (st.isNotBlank()) last = st
            progress("Waiting for YouTube to receive the video " +
                "(YouTube says: $last)")
            if (st == "active") {
                active = true
                break
            }
            Thread.sleep(2000)
        }
        if (!active) {
            return Outcome(
                -5,
                "YouTube is not receiving the video (its status: $last). " +
                    "Check your internet, then use TRY AGAIN or end the " +
                    "stream and start again."
            )
        }

        if (cancelled()) return Outcome(-4, "Cancelled.")
        progress("YouTube is receiving video. Going public...")

        var r = transition(token, broadcastId, "live")
        if (r.code !in 200..299 && errorReason(r) == "invalidTransition") {
            // Some broadcasts have to pass through "testing" first.
            progress("Preparing the broadcast (testing step)...")
            val t = transition(token, broadcastId, "testing")
            if (t.code !in 200..299 &&
                errorReason(t) != "redundantTransition"
            ) {
                return Outcome(t.code, "Testing step failed. " + errorText(t))
            }
            var state = ""
            for (i in 0 until 20) {
                if (cancelled()) return Outcome(-4, "Cancelled.")
                state = lifeCycle(token, broadcastId)
                progress("Broadcast state: $state")
                if (state == "testing") break
                Thread.sleep(2000)
            }
            r = transition(token, broadcastId, "live")
            if (r.code !in 200..299) {
                return Outcome(
                    r.code,
                    "Going public failed (broadcast state: $state). " +
                        errorText(r)
                )
            }
        } else if (r.code !in 200..299 &&
            errorReason(r) != "redundantTransition"
        ) {
            return Outcome(r.code, "Going public failed. " + errorText(r))
        }
        return Outcome(200, "You are live on YouTube.")
    }

    // ---------- Live chat and viewers ----------

    fun liveChatId(token: String, broadcastId: String): ChatPage {
        val r = request(
            token, "GET",
            "$BASE/liveBroadcasts?part=snippet&id=$broadcastId"
        )
        if (r.code != 200) return ChatPage(r.code, errorText(r))
        return try {
            val items = JSONObject(r.body).optJSONArray("items")
            val id = if (items != null && items.length() > 0)
                items.getJSONObject(0).getJSONObject("snippet")
                    .optString("liveChatId", "")
            else ""
            ChatPage(200, "", chatId = id)
        } catch (e: Exception) {
            ChatPage(-3, "Could not read the chat id.")
        }
    }

    fun chatMessages(
        token: String,
        chatId: String,
        pageToken: String?
    ): ChatPage {
        var url = "$BASE/liveChat/messages?liveChatId=$chatId" +
            "&part=snippet,authorDetails&maxResults=200"
        if (pageToken != null) {
            url += "&pageToken=" +
                java.net.URLEncoder.encode(pageToken, "UTF-8")
        }
        val r = request(token, "GET", url)
        if (r.code != 200) {
            return ChatPage(r.code, errorText(r), reason = errorReason(r))
        }
        return try {
            val o = JSONObject(r.body)
            val items = o.optJSONArray("items")
            val out = mutableListOf<ChatLine>()
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    val sn = item.optJSONObject("snippet")
                    if (sn != null && sn.optBoolean("hasDisplayContent", true)) {
                        val text = sn.optString("displayMessage", "")
                        if (text.isNotBlank()) {
                            val name = item.optJSONObject("authorDetails")
                                ?.optString("displayName", "") ?: ""
                            out.add(
                                ChatLine(
                                    if (name.isBlank()) "viewer" else name,
                                    text
                                )
                            )
                        }
                    }
                }
            }
            val next = o.optString("nextPageToken", "")
            ChatPage(
                200, "", out,
                if (next.isBlank()) null else next,
                o.optLong("pollingIntervalMillis", 6000)
            )
        } catch (e: Exception) {
            ChatPage(-3, "Could not read chat messages.")
        }
    }

    // Returns the number of people watching now, or null if unknown.
    fun concurrentViewers(token: String, videoId: String): String? {
        val r = request(
            token, "GET",
            "$BASE/videos?part=liveStreamingDetails&id=$videoId"
        )
        if (r.code != 200) return null
        return try {
            val items = JSONObject(r.body).optJSONArray("items")
            if (items == null || items.length() == 0) null
            else items.getJSONObject(0)
                .optJSONObject("liveStreamingDetails")
                ?.optString("concurrentViewers", "")
                ?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    fun endBroadcast(token: String, broadcastId: String): Outcome {
        val r = transition(token, broadcastId, "complete")
        return if (r.code in 200..299) Outcome(r.code, "Broadcast ended.")
        else Outcome(r.code, errorText(r))
    }

    fun listUpcoming(token: String): Outcome {
        val r = request(
            token,
            "GET",
            "$BASE/liveBroadcasts?part=snippet,status" +
                "&broadcastStatus=upcoming&maxResults=25"
        )
        if (r.code != 200) return Outcome(r.code, errorText(r))

        return try {
            val list = mutableListOf<ScheduledStream>()
            val items = JSONObject(r.body).optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    val sn = item.getJSONObject("snippet")
                    val st = item.optJSONObject("status")
                    val startText = sn.optString("scheduledStartTime", "")
                    val start = try {
                        if (startText.isBlank()) null
                        else Instant.parse(startText)
                    } catch (e: Exception) {
                        null
                    }
                    list.add(
                        ScheduledStream(
                            id = item.getString("id"),
                            title = sn.optString("title", "(untitled)"),
                            description = sn.optString("description", ""),
                            startTime = start,
                            privacy = st?.optString("privacyStatus", "") ?: ""
                        )
                    )
                }
            }
            Outcome(200, "", list.sortedBy { it.startTime })
        } catch (e: Exception) {
            Outcome(-3, "Could not read the stream list.")
        }
    }

    fun listPlaylists(token: String): Outcome {
        val r = request(
            token,
            "GET",
            "$BASE/playlists?part=snippet&mine=true&maxResults=50"
        )
        if (r.code != 200) return Outcome(r.code, errorText(r))

        return try {
            val list = mutableListOf<PlaylistItem>()
            val items = JSONObject(r.body).optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    list.add(
                        PlaylistItem(
                            id = item.getString("id"),
                            title = item
                                .getJSONObject("snippet")
                                .optString("title", "(untitled)")
                        )
                    )
                }
            }
            Outcome(200, "", playlists = list)
        } catch (e: Exception) {
            Outcome(-3, "Could not read your playlists.")
        }
    }

    fun createPlaylist(token: String, title: String, privacy: String): Outcome {
        val body = JSONObject()
            .put("snippet", JSONObject().put("title", title))
            .put("status", JSONObject().put("privacyStatus", privacy))
        val r = request(
            token,
            "POST",
            "$BASE/playlists?part=snippet,status",
            jsonBody = body
        )
        if (r.code !in 200..299) return Outcome(r.code, errorText(r))

        return try {
            val id = JSONObject(r.body).getString("id")
            Outcome(200, "", playlists = listOf(PlaylistItem(id, title)))
        } catch (e: Exception) {
            Outcome(-3, "Playlist created, but its ID could not be read.")
        }
    }

    private fun fetchVideoMeta(token: String, id: String): VideoMeta {
        val r = request(token, "GET", "$BASE/videos?part=snippet&id=$id")
        if (r.code != 200) {
            return VideoMeta(
                r.code, GAMING_CATEGORY_ID, emptyList(), errorText(r)
            )
        }
        return try {
            val items = JSONObject(r.body).optJSONArray("items")
            if (items == null || items.length() == 0) {
                VideoMeta(200, GAMING_CATEGORY_ID, emptyList(), "")
            } else {
                val sn = items.getJSONObject(0).getJSONObject("snippet")
                val tagArray = sn.optJSONArray("tags")
                val tagList = mutableListOf<String>()
                if (tagArray != null) {
                    for (i in 0 until tagArray.length()) {
                        tagList.add(tagArray.getString(i))
                    }
                }
                VideoMeta(
                    200,
                    sn.optString("categoryId", GAMING_CATEGORY_ID),
                    tagList,
                    ""
                )
            }
        } catch (e: Exception) {
            VideoMeta(
                -3, GAMING_CATEGORY_ID, emptyList(),
                "Could not read the video details."
            )
        }
    }

    fun fetchTags(token: String, id: String): Outcome {
        val meta = fetchVideoMeta(token, id)
        return Outcome(meta.code, meta.error, tags = meta.tags)
    }

    // Tags, category, thumbnail and playlist: shared by create and edit.
    // Returns a list of things that failed (empty = all good).
    private fun finishUp(
        token: String,
        videoId: String,
        d: StreamDetails,
        categoryId: String
    ): List<String> {
        val warnings = mutableListOf<String>()

        val videoSnippet = JSONObject()
            .put("title", d.title)
            .put("description", d.description)
            .put("categoryId", categoryId)
            .put("tags", JSONArray(d.tags))
        val videoBody = JSONObject()
            .put("id", videoId)
            .put("snippet", videoSnippet)
        val updated = request(
            token,
            "PUT",
            "$BASE/videos?part=snippet",
            jsonBody = videoBody
        )
        if (updated.code !in 200..299) {
            warnings.add("tags/category (${errorText(updated)})")
        }

        val thumb = d.thumbnail
        if (thumb != null) {
            val up = request(
                token,
                "POST",
                "$UPLOAD_BASE/thumbnails/set?videoId=$videoId&uploadType=media",
                rawBody = thumb,
                rawType = "image/jpeg"
            )
            if (up.code !in 200..299) {
                warnings.add("thumbnail (${errorText(up)})")
            }
        }

        val playlistId = d.playlistId
        if (playlistId != null) {
            val itemBody = JSONObject().put(
                "snippet",
                JSONObject()
                    .put("playlistId", playlistId)
                    .put(
                        "resourceId",
                        JSONObject()
                            .put("kind", "youtube#video")
                            .put("videoId", videoId)
                    )
            )
            val add = request(
                token,
                "POST",
                "$BASE/playlistItems?part=snippet",
                jsonBody = itemBody
            )
            if (add.code !in 200..299) {
                warnings.add("adding to playlist (${errorText(add)})")
            }
        }

        return warnings
    }

    fun createBroadcast(token: String, d: StreamDetails): Outcome {
        val snippet = JSONObject()
            .put("title", d.title)
            .put("description", d.description)
            .put(
                "scheduledStartTime",
                d.start.truncatedTo(ChronoUnit.SECONDS).toString()
            )
        val status = JSONObject()
            .put("privacyStatus", d.privacy)
            .put("selfDeclaredMadeForKids", false)
        val body = JSONObject()
            .put("snippet", snippet)
            .put("status", status)

        val created = request(
            token,
            "POST",
            "$BASE/liveBroadcasts?part=snippet,status",
            jsonBody = body
        )
        if (created.code !in 200..299) {
            return Outcome(created.code, errorText(created))
        }

        val id = try {
            JSONObject(created.body).getString("id")
        } catch (e: Exception) {
            return Outcome(200, "Scheduled, but could not read its ID.")
        }

        val warnings = finishUp(token, id, d, GAMING_CATEGORY_ID)

        return if (warnings.isEmpty()) {
            Outcome(200, "Stream scheduled.", streamId = id)
        } else {
            Outcome(
                200,
                "Stream scheduled, but these failed: " +
                    warnings.joinToString("; "),
                streamId = id
            )
        }
    }

    fun updateBroadcast(token: String, id: String, d: StreamDetails): Outcome {
        val snippet = JSONObject()
            .put("title", d.title)
            .put("description", d.description)
            .put(
                "scheduledStartTime",
                d.start.truncatedTo(ChronoUnit.SECONDS).toString()
            )
        val status = JSONObject()
            .put("privacyStatus", d.privacy)
            .put("selfDeclaredMadeForKids", false)
        val body = JSONObject()
            .put("id", id)
            .put("snippet", snippet)
            .put("status", status)

        val r = request(
            token,
            "PUT",
            "$BASE/liveBroadcasts?part=snippet,status",
            jsonBody = body
        )
        if (r.code !in 200..299) return Outcome(r.code, errorText(r))

        // Keep the video's existing category when saving tags.
        val meta = fetchVideoMeta(token, id)
        val warnings = finishUp(token, id, d, meta.categoryId)

        return if (warnings.isEmpty()) {
            Outcome(200, "Changes saved.")
        } else {
            Outcome(
                200,
                "Changes saved, but these failed: " +
                    warnings.joinToString("; ")
            )
        }
    }

    fun deleteBroadcast(token: String, id: String): Outcome {
        val r = request(token, "DELETE", "$BASE/liveBroadcasts?id=$id")
        return if (r.code in 200..299) Outcome(r.code, "")
        else Outcome(r.code, errorText(r))
    }

    // Finished streams, newest first, with their current video details.
    fun listPast(token: String): Outcome {
        val r = request(
            token,
            "GET",
            "$BASE/liveBroadcasts?part=snippet" +
                "&broadcastStatus=completed&maxResults=25"
        )
        if (r.code != 200) return Outcome(r.code, errorText(r))
        return try {
            val ids = ArrayList<String>()
            val items = JSONObject(r.body).optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    ids.add(items.getJSONObject(i).getString("id"))
                }
            }
            if (ids.isEmpty()) return Outcome(200, "", past = emptyList())

            val v = request(
                token,
                "GET",
                "$BASE/videos?part=snippet,status,statistics," +
                    "liveStreamingDetails&maxResults=50&id=" +
                    ids.joinToString(",")
            )
            if (v.code != 200) return Outcome(v.code, errorText(v))

            val out = ArrayList<PastStream>()
            val vids = JSONObject(v.body).optJSONArray("items")
            if (vids != null) {
                for (i in 0 until vids.length()) {
                    val o = vids.getJSONObject(i)
                    val sn = o.optJSONObject("snippet") ?: continue
                    val st = o.optJSONObject("status") ?: JSONObject()
                    val ls = o.optJSONObject("liveStreamingDetails")
                    val timeText = ls?.optString("actualStartTime", "")
                        ?.takeIf { it.isNotBlank() }
                        ?: sn.optString("publishedAt", "")
                    val start = try {
                        if (timeText.isBlank()) null
                        else Instant.parse(timeText)
                    } catch (e: Exception) {
                        null
                    }
                    val tags = ArrayList<String>()
                    val ta = sn.optJSONArray("tags")
                    if (ta != null) {
                        for (k in 0 until ta.length()) tags.add(ta.getString(k))
                    }
                    out.add(
                        PastStream(
                            id = o.getString("id"),
                            title = sn.optString("title", "(untitled)"),
                            description = sn.optString("description", ""),
                            privacy = st.optString("privacyStatus", ""),
                            startTime = start,
                            views = o.optJSONObject("statistics")
                                ?.optString("viewCount", "0") ?: "0",
                            categoryId = sn.optString("categoryId", "20"),
                            tags = tags,
                            statusJson = st.toString()
                        )
                    )
                }
            }
            Outcome(
                200, "",
                past = out.sortedByDescending {
                    it.startTime ?: Instant.EPOCH
                }
            )
        } catch (e: Exception) {
            Outcome(-3, "Could not read your previous streams.")
        }
    }

    // Changes the title, description and visibility of a finished stream.
    fun updateVideo(
        token: String,
        s: PastStream,
        title: String,
        description: String,
        privacy: String
    ): Outcome {
        return try {
            val snippet = JSONObject()
                .put("title", title)
                .put("description", description)
                .put("categoryId", s.categoryId)
            if (s.tags.isNotEmpty()) {
                snippet.put("tags", org.json.JSONArray(s.tags))
            }
            val status = JSONObject(s.statusJson)
            for (k in listOf(
                "uploadStatus", "failureReason", "rejectionReason",
                "madeForKids", "publishAt"
            )) status.remove(k)
            status.put("privacyStatus", privacy)

            val body = JSONObject()
                .put("id", s.id)
                .put("snippet", snippet)
                .put("status", status)
            val r = request(
                token, "PUT", "$BASE/videos?part=snippet,status", body
            )
            if (r.code in 200..299) Outcome(r.code, "")
            else Outcome(r.code, errorText(r))
        } catch (e: Exception) {
            Outcome(-3, "Could not save the changes.")
        }
    }

    // Deletes the video of a finished stream from YouTube.
    fun deleteVideo(token: String, id: String): Outcome {
        val r = request(token, "DELETE", "$BASE/videos?id=$id")
        return if (r.code in 200..299) Outcome(r.code, "")
        else Outcome(r.code, errorText(r))
    }
}
