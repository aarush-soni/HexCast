package com.hexrush.hexcast

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

// Connects a Twitch account with Twitch's "device code" login: HexCast
// shows a code, you approve it on Twitch, and HexCast reads your stream key.
// The sign-in token is used once and then thrown away. Only your channel
// name and stream key are kept on this phone.
object TwitchConnect {

    // Public client ID of the HexCast app on Twitch (not a secret).
    const val CLIENT_ID = "orh2ep2cx13e089ncf0cvz62r5oxvj"
    const val INGEST_URL = "rtmp://live.twitch.tv/app"
    private const val SCOPE =
        "channel:read:stream_key moderator:read:followers " +
            "channel:manage:broadcast channel:manage:schedule chat:read"

    private val main = Handler(Looper.getMainLooper())

    private class Resp(val code: Int, val body: String)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun request(
        method: String,
        url: String,
        form: String?,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String? = null
    ): Resp {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 15000
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (jsonBody != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(jsonBody.toByteArray()) }
            } else if (form != null) {
                c.doOutput = true
                c.setRequestProperty(
                    "Content-Type", "application/x-www-form-urlencoded"
                )
                c.outputStream.use { it.write(form.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Resp(code, body)
        } finally {
            c.disconnect()
        }
    }

    private fun message(body: String): String = try {
        JSONObject(body).optString("message", "")
    } catch (e: Exception) {
        ""
    }

    class Result(
        val login: String,
        val userId: String,
        val key: String,
        val access: String,
        val refresh: String
    )

    // onCode: show this link and code to the person (main thread).
    // onDone: the result on success, or an error message (main thread).
    fun connect(
        cancel: AtomicBoolean,
        onCode: (String, String) -> Unit,
        onDone: (Result?, String?) -> Unit
    ) {
        Thread {
            fun fail(msg: String) {
                main.post { onDone(null, msg) }
            }

            var token: String? = null
            var refresh = ""
            try {
                val r = request(
                    "POST", "https://id.twitch.tv/oauth2/device",
                    "client_id=${enc(CLIENT_ID)}&scopes=${enc(SCOPE)}"
                )
                if (r.code != 200) {
                    fail(
                        "Twitch refused the request (${r.code}). " +
                            message(r.body)
                    )
                    return@Thread
                }
                val j = JSONObject(r.body)
                val deviceCode = j.getString("device_code")
                val userCode = j.getString("user_code")
                val link = j.getString("verification_uri")
                var interval = maxOf(5, j.optInt("interval", 5))
                val deadline = System.currentTimeMillis() +
                    j.optInt("expires_in", 600) * 1000L

                main.post { onCode(link, userCode) }

                // Wait for the approval on Twitch.
                while (token == null) {
                    if (cancel.get()) return@Thread
                    if (System.currentTimeMillis() > deadline) {
                        fail("The code expired. Try again.")
                        return@Thread
                    }
                    var waited = 0
                    while (waited < interval * 1000 && !cancel.get()) {
                        Thread.sleep(500)
                        waited += 500
                    }
                    if (cancel.get()) return@Thread

                    val t = request(
                        "POST", "https://id.twitch.tv/oauth2/token",
                        "client_id=${enc(CLIENT_ID)}" +
                            "&scopes=${enc(SCOPE)}" +
                            "&device_code=${enc(deviceCode)}" +
                            "&grant_type=" +
                            enc("urn:ietf:params:oauth:grant-type:device_code")
                    )
                    if (t.code == 200) {
                        val tj = JSONObject(t.body)
                        token = tj.getString("access_token")
                        refresh = tj.optString("refresh_token", "")
                    } else {
                        val m = message(t.body)
                        if (m == "authorization_pending") {
                            // keep waiting
                        } else if (m == "slow_down") {
                            interval += 5
                        } else {
                            fail(
                                if (m.isEmpty()) "Twitch said no (${t.code})."
                                else "Twitch said: $m"
                            )
                            return@Thread
                        }
                    }
                }

                val v = request(
                    "GET", "https://id.twitch.tv/oauth2/validate", null,
                    mapOf("Authorization" to "OAuth $token")
                )
                if (v.code != 200) {
                    fail("Could not read your Twitch account (${v.code}).")
                    return@Thread
                }
                val vj = JSONObject(v.body)
                val userId = vj.getString("user_id")
                val login = vj.optString("login", "your channel")

                val k = request(
                    "GET",
                    "https://api.twitch.tv/helix/streams/key" +
                        "?broadcaster_id=${enc(userId)}",
                    null,
                    mapOf(
                        "Authorization" to "Bearer $token",
                        "Client-Id" to CLIENT_ID
                    )
                )
                if (k.code != 200) {
                    fail(
                        "Could not get your stream key (${k.code}). " +
                            message(k.body)
                    )
                    return@Thread
                }
                val arr = JSONObject(k.body).getJSONArray("data")
                val key = if (arr.length() > 0)
                    arr.getJSONObject(0).optString("stream_key", "")
                else ""
                if (key.isEmpty()) {
                    fail("Twitch did not return a stream key.")
                    return@Thread
                }
                main.post {
                    onDone(
                        Result(login, userId, key, token ?: "", refresh),
                        null
                    )
                }
            } catch (e: Exception) {
                fail(
                    "Could not reach Twitch: " +
                        (e.localizedMessage ?: e.javaClass.simpleName)
                )
            }
        }.start()
    }

    // ---------- dashboard ----------

    private fun renew(prefs: StreamPrefs): String? {
        val rt = prefs.twitchRefreshToken() ?: return null
        val r = request(
            "POST", "https://id.twitch.tv/oauth2/token",
            "client_id=${enc(CLIENT_ID)}&grant_type=refresh_token" +
                "&refresh_token=${enc(rt)}"
        )
        if (r.code != 200) return null
        val j = JSONObject(r.body)
        val a = j.getString("access_token")
        prefs.saveTwitchTokens(a, j.optString("refresh_token", rt))
        return a
    }

    private fun authedGet(prefs: StreamPrefs, url: String): Resp? =
        authed(prefs, "GET", url, null)

    // Calls Twitch with the saved sign-in; renews it once if it expired.
    private fun authed(
        prefs: StreamPrefs,
        method: String,
        url: String,
        jsonBody: String?
    ): Resp? {
        var token = prefs.twitchAccessToken() ?: renew(prefs) ?: return null
        var r = request(
            method, url, null,
            mapOf(
                "Authorization" to "Bearer $token",
                "Client-Id" to CLIENT_ID
            ),
            jsonBody
        )
        if (r.code == 401) {
            token = renew(prefs) ?: return r
            r = request(
                method, url, null,
                mapOf(
                    "Authorization" to "Bearer $token",
                    "Client-Id" to CLIENT_ID
                ),
                jsonBody
            )
        }
        return r
    }

    // Turns a Twitch answer into a short sentence (null = it worked).
    private fun problem(r: Resp?): String? {
        if (r == null) return "Connect Twitch in Settings first."
        if (r.code in 200..299) return null
        if (r.code == 401 || r.code == 403) {
            return "Twitch needs a fresh connection (Settings -> " +
                "Disconnect, then connect again)."
        }
        val m = message(r.body)
        return if (m.isEmpty()) "Twitch said ${r.code}." else "Twitch said: $m"
    }

    // Blocking. A sign-in token that works right now, or null.
    fun freshToken(prefs: StreamPrefs): String? {
        val t = prefs.twitchAccessToken()
        if (t != null) {
            val v = request(
                "GET", "https://id.twitch.tv/oauth2/validate", null,
                mapOf("Authorization" to "OAuth $t")
            )
            if (v.code == 200) return t
        }
        return renew(prefs)
    }

    // Blocking. Current viewers of your Twitch stream (0 when offline).
    fun viewerCount(prefs: StreamPrefs): Int? {
        val id = prefs.twitchUserId() ?: return null
        return try {
            val r = authedGet(
                prefs,
                "https://api.twitch.tv/helix/streams?user_id=${enc(id)}"
            ) ?: return null
            if (r.code != 200) return null
            val arr = JSONObject(r.body).getJSONArray("data")
            if (arr.length() > 0) arr.getJSONObject(0).optInt("viewer_count", 0)
            else 0
        } catch (e: Exception) {
            null
        }
    }

    // ---------- title and schedule ----------

    // Blocking. Sets the title shown on your Twitch channel.
    fun setTitle(prefs: StreamPrefs, title: String): String? {
        val id = prefs.twitchUserId() ?: return "Connect Twitch first."
        return try {
            problem(
                authed(
                    prefs, "PATCH",
                    "https://api.twitch.tv/helix/channels" +
                        "?broadcaster_id=${enc(id)}",
                    JSONObject().put("title", title.take(140)).toString()
                )
            )
        } catch (e: Exception) {
            e.localizedMessage ?: "Could not reach Twitch."
        }
    }

    private fun segmentBody(
        title: String,
        start: java.time.Instant
    ): String = JSONObject()
        .put(
            "start_time",
            start.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
        )
        .put("timezone", java.time.ZoneId.systemDefault().id)
        .put("is_recurring", false)
        .put("duration", "240")
        .put("title", title.take(140))
        .toString()

    // Blocking. Adds a stream to your Twitch schedule (calendar only).
    fun scheduleCreate(
        prefs: StreamPrefs,
        ytId: String,
        title: String,
        start: java.time.Instant
    ): String? {
        val id = prefs.twitchUserId() ?: return "Connect Twitch first."
        return try {
            val r = authed(
                prefs, "POST",
                "https://api.twitch.tv/helix/schedule/segment" +
                    "?broadcaster_id=${enc(id)}",
                segmentBody(title, start)
            )
            val err = problem(r)
            if (err == null && r != null) {
                val segs = JSONObject(r.body).getJSONObject("data")
                    .getJSONArray("segments")
                if (segs.length() > 0) {
                    prefs.saveTwitchSegment(
                        ytId, segs.getJSONObject(0).getString("id")
                    )
                }
            }
            err
        } catch (e: Exception) {
            e.localizedMessage ?: "Could not reach Twitch."
        }
    }

    fun scheduleUpdate(
        prefs: StreamPrefs,
        ytId: String,
        title: String,
        start: java.time.Instant
    ): String? {
        val id = prefs.twitchUserId() ?: return "Connect Twitch first."
        val seg = prefs.twitchSegment(ytId)
            ?: return scheduleCreate(prefs, ytId, title, start)
        return try {
            val r = authed(
                prefs, "PATCH",
                "https://api.twitch.tv/helix/schedule/segment" +
                    "?broadcaster_id=${enc(id)}&id=${enc(seg)}",
                segmentBody(title, start)
            )
            if (r != null && r.code == 404) {
                prefs.saveTwitchSegment(ytId, null)
                scheduleCreate(prefs, ytId, title, start)
            } else {
                problem(r)
            }
        } catch (e: Exception) {
            e.localizedMessage ?: "Could not reach Twitch."
        }
    }

    fun scheduleDelete(prefs: StreamPrefs, ytId: String): String? {
        val id = prefs.twitchUserId() ?: return "Connect Twitch first."
        val seg = prefs.twitchSegment(ytId) ?: return null
        return try {
            val r = authed(
                prefs, "DELETE",
                "https://api.twitch.tv/helix/schedule/segment" +
                    "?broadcaster_id=${enc(id)}&id=${enc(seg)}",
                null
            )
            prefs.saveTwitchSegment(ytId, null)
            if (r != null && r.code == 404) null else problem(r)
        } catch (e: Exception) {
            e.localizedMessage ?: "Could not reach Twitch."
        }
    }

    class Stats(
        val name: String,
        val kind: String,
        val followers: Long?,
        val live: Boolean,
        val viewers: Int,
        val title: String,
        val game: String
    )

    // Blocking. Returns stats, or throws with a readable message.
    fun loadStats(prefs: StreamPrefs): Stats {
        val userId = prefs.twitchUserId()
            ?: throw IllegalStateException("Reconnect Twitch to see stats.")
        if (prefs.twitchAccessToken() == null &&
            prefs.twitchRefreshToken() == null
        ) {
            throw IllegalStateException("Reconnect Twitch to see stats.")
        }

        val u = authedGet(prefs, "https://api.twitch.tv/helix/users")
            ?: throw IllegalStateException("Reconnect Twitch to see stats.")
        if (u.code == 401) {
            throw IllegalStateException("Twitch sign-in expired. Reconnect.")
        }
        if (u.code != 200) {
            throw IllegalStateException("Twitch said ${u.code}.")
        }
        val uj = JSONObject(u.body).getJSONArray("data").getJSONObject(0)
        val name = uj.optString("display_name", prefs.twitchLogin ?: "")
        val type = uj.optString("broadcaster_type", "")

        var followers: Long? = null
        val f = authedGet(
            prefs,
            "https://api.twitch.tv/helix/channels/followers" +
                "?broadcaster_id=${enc(userId)}&first=1"
        )
        if (f != null && f.code == 200) {
            followers = JSONObject(f.body).optLong("total", -1)
                .takeIf { it >= 0 }
        }

        var live = false
        var viewers = 0
        var title = ""
        var game = ""
        val s = authedGet(
            prefs,
            "https://api.twitch.tv/helix/streams?user_id=${enc(userId)}"
        )
        if (s != null && s.code == 200) {
            val arr = JSONObject(s.body).getJSONArray("data")
            if (arr.length() > 0) {
                val o = arr.getJSONObject(0)
                live = true
                viewers = o.optInt("viewer_count", 0)
                title = o.optString("title", "")
                game = o.optString("game_name", "")
            }
        }
        if (!live) {
            val c = authedGet(
                prefs,
                "https://api.twitch.tv/helix/channels" +
                    "?broadcaster_id=${enc(userId)}"
            )
            if (c != null && c.code == 200) {
                val arr = JSONObject(c.body).getJSONArray("data")
                if (arr.length() > 0) {
                    title = arr.getJSONObject(0).optString("title", "")
                    game = arr.getJSONObject(0).optString("game_name", "")
                }
            }
        }
        return Stats(name, type, followers, live, viewers, title, game)
    }
}

// What the Home screen shows for Twitch.
object TwitchDash {
    var stats by mutableStateOf<TwitchConnect.Stats?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    fun refresh(prefs: StreamPrefs) {
        if (loading || prefs.twitchLogin == null) return
        loading = true
        error = null
        val main = Handler(Looper.getMainLooper())
        Thread {
            try {
                val s = TwitchConnect.loadStats(prefs)
                main.post { stats = s; loading = false }
            } catch (e: Exception) {
                main.post {
                    error = e.localizedMessage ?: "Could not load Twitch."
                    loading = false
                }
            }
        }.start()
    }

    fun clear() {
        stats = null
        error = null
    }
}
