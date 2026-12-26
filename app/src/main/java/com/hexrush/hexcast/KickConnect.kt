package com.hexrush.hexcast

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

// Connects your own Kick account. This is for personal use: you create a
// Kick app, type its Client ID and Client Secret into HexCast's Settings
// (they stay on this phone, never in the code), and HexCast catches the
// approval on a small local page at http://localhost:8765/callback.
object KickConnect {

    const val REDIRECT = "http://localhost:8765/callback"
    private const val PORT = 8765
    private const val SCOPES =
        "user:read channel:read channel:write streamkey:read"
    private const val API = "https://api.kick.com/public/v1"

    private val main = Handler(Looper.getMainLooper())

    private class Resp(val code: Int, val body: String)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun request(
        method: String,
        url: String,
        form: String? = null,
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

    private fun b64url(bytes: ByteArray): String = Base64.encodeToString(
        bytes,
        Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    )

    private fun randomString(n: Int): String {
        val b = ByteArray(n)
        SecureRandom().nextBytes(b)
        return b64url(b)
    }

    private fun short(body: String): String {
        val t = body.trim()
        return if (t.length > 160) t.take(160) + "..." else t
    }

    class Result(
        val name: String,
        val access: String,
        val refresh: String,
        val streamUrl: String,
        val streamKey: String,
        val userId: String,
        val slug: String
    )

    // onUrl: open this address in the browser (main thread).
    // onDone: result, or an error message (main thread).
    fun connect(
        clientId: String,
        clientSecret: String,
        cancel: AtomicBoolean,
        onUrl: (String) -> Unit,
        onDone: (Result?, String?) -> Unit
    ) {
        Thread {
            fun fail(msg: String) {
                main.post { onDone(null, msg) }
            }

            var server: ServerSocket? = null
            try {
                val verifier = randomString(48)
                val challenge = b64url(
                    MessageDigest.getInstance("SHA-256")
                        .digest(verifier.toByteArray())
                )
                val state = randomString(16)

                server = try {
                    ServerSocket(PORT, 1, InetAddress.getByName("127.0.0.1"))
                } catch (e: Exception) {
                    fail("Could not listen on port $PORT. Close other apps " +
                        "using it and try again.")
                    return@Thread
                }
                server.soTimeout = 1000

                val url = "https://id.kick.com/oauth/authorize" +
                    "?client_id=${enc(clientId)}" +
                    "&response_type=code" +
                    "&redirect_uri=${enc(REDIRECT)}" +
                    "&scope=${enc(SCOPES)}" +
                    "&code_challenge=${enc(challenge)}" +
                    "&code_challenge_method=S256" +
                    "&state=${enc(state)}"
                main.post { onUrl(url) }

                // Wait for the browser to come back to us.
                val deadline = System.currentTimeMillis() + 5 * 60 * 1000
                var code: String? = null
                var denied: String? = null
                while (code == null && denied == null) {
                    if (cancel.get()) return@Thread
                    if (System.currentTimeMillis() > deadline) {
                        fail("Timed out waiting for Kick. Try again.")
                        return@Thread
                    }
                    val s = try {
                        server.accept()
                    } catch (e: java.net.SocketTimeoutException) {
                        continue
                    }
                    s.use { sock ->
                        val line = sock.getInputStream().bufferedReader()
                            .readLine() ?: ""
                        // GET /callback?code=...&state=... HTTP/1.1
                        val q = line.substringAfter("?", "")
                            .substringBefore(" ")
                        val params = HashMap<String, String>()
                        for (p in q.split("&")) {
                            val k = p.substringBefore("=")
                            if (k.isNotEmpty()) {
                                params[k] = URLDecoder.decode(
                                    p.substringAfter("=", ""), "UTF-8"
                                )
                            }
                        }
                        val ok = params["code"] != null &&
                            params["state"] == state
                        val page = if (ok)
                            "HexCast is connected to Kick. You can close this tab."
                        else "HexCast could not connect: " +
                            (params["error_description"] ?: params["error"]
                                ?: "unknown")
                        val html = "<html><body style=\"font-family:sans-serif;" +
                            "background:#0D0D12;color:#fff;padding:24px\">" +
                            "<h2>$page</h2></body></html>"
                        val bytes = html.toByteArray()
                        sock.getOutputStream().apply {
                            write(
                                ("HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: text/html; charset=utf-8\r\n" +
                                    "Content-Length: ${bytes.size}\r\n" +
                                    "Connection: close\r\n\r\n").toByteArray()
                            )
                            write(bytes)
                            flush()
                        }
                        if (ok) code = params["code"]
                        else if (params["code"] != null ||
                            params["error"] != null
                        ) {
                            denied = params["error_description"]
                                ?: params["error"] ?: "The state did not match."
                        }
                        // Anything else (like a favicon request): ignore.
                        Unit
                    }
                }
                val d = denied
                if (d != null) {
                    fail("Kick said: $d")
                    return@Thread
                }

                val t = request(
                    "POST", "https://id.kick.com/oauth/token",
                    "grant_type=authorization_code" +
                        "&code=${enc(code!!)}" +
                        "&client_id=${enc(clientId)}" +
                        "&client_secret=${enc(clientSecret)}" +
                        "&redirect_uri=${enc(REDIRECT)}" +
                        "&code_verifier=${enc(verifier)}"
                )
                if (t.code != 200) {
                    fail("Kick refused the sign-in (${t.code}): ${short(t.body)}")
                    return@Thread
                }
                val tj = JSONObject(t.body)
                val access = tj.getString("access_token")
                val refresh = tj.optString("refresh_token", "")

                var name = "your channel"
                var userId = ""
                val u = request(
                    "GET", "$API/users", null,
                    mapOf("Authorization" to "Bearer $access")
                )
                if (u.code == 200) {
                    val arr = JSONObject(u.body).optJSONArray("data")
                    if (arr != null && arr.length() > 0) {
                        name = arr.getJSONObject(0).optString("name", name)
                        userId = arr.getJSONObject(0).opt("user_id")
                            ?.toString() ?: ""
                    }
                }
                // Your stream address and key, so you never paste them.
                var sUrl = ""
                var sKey = ""
                var slug = ""
                val ch = request(
                    "GET", "$API/channels", null,
                    mapOf("Authorization" to "Bearer $access")
                )
                if (ch.code == 200) {
                    val arr = JSONObject(ch.body).optJSONArray("data")
                    slug = arr?.optJSONObject(0)?.optString("slug", "") ?: ""
                    val st = arr?.optJSONObject(0)?.optJSONObject("stream")
                    if (st != null) {
                        sUrl = st.optString("url", "")
                        sKey = st.optString("key", "")
                    }
                }
                if (sUrl.isEmpty() || sKey.isEmpty()) {
                    fail(
                        "Connected, but Kick did not give your stream key " +
                            "(${ch.code}): ${short(ch.body)}"
                    )
                    return@Thread
                }
                main.post {
                    onDone(
                        Result(
                            name, access, refresh, sUrl, sKey, userId, slug
                        ),
                        null
                    )
                }
            } catch (e: Exception) {
                fail(
                    "Kick connection failed: " +
                        (e.localizedMessage ?: e.javaClass.simpleName)
                )
            } finally {
                try { server?.close() } catch (e: Exception) { }
            }
        }.start()
    }

    private fun renew(prefs: StreamPrefs): String? {
        val rt = prefs.kickRefreshToken() ?: return null
        val r = request(
            "POST", "https://id.kick.com/oauth/token",
            "grant_type=refresh_token&refresh_token=${enc(rt)}" +
                "&client_id=${enc(prefs.kickClientId)}" +
                "&client_secret=${enc(prefs.kickClientSecret)}"
        )
        if (r.code != 200) return null
        val j = JSONObject(r.body)
        val a = j.getString("access_token")
        prefs.saveKickTokens(a, j.optString("refresh_token", rt))
        return a
    }

    // Blocking. Current viewers of your Kick stream (0 when offline).
    fun viewerCount(prefs: StreamPrefs): Int? {
        val id = prefs.kickUserId
        if (id.isBlank()) return null
        return try {
            val url = "$API/livestreams?broadcaster_user_id=${enc(id)}"
            var token = prefs.kickAccessToken() ?: renew(prefs) ?: return null
            var r = request(
                "GET", url, null, mapOf("Authorization" to "Bearer $token")
            )
            if (r.code == 401) {
                token = renew(prefs) ?: return null
                r = request(
                    "GET", url, null,
                    mapOf("Authorization" to "Bearer $token")
                )
            }
            if (r.code != 200) return null
            val arr = JSONObject(r.body).optJSONArray("data")
            if (arr != null && arr.length() > 0)
                arr.getJSONObject(0).optInt("viewer_count", 0)
            else 0
        } catch (e: Exception) {
            null
        }
    }

    class Status(
        val live: Boolean,
        val viewers: Int,
        val title: String,
        val category: String
    )

    // Blocking. Whether you are live on Kick right now, with details.
    fun status(prefs: StreamPrefs): Status? {
        val id = prefs.kickUserId
        if (id.isBlank()) return null
        return try {
            val url = "$API/livestreams?broadcaster_user_id=${enc(id)}"
            var token = prefs.kickAccessToken() ?: renew(prefs) ?: return null
            var r = request(
                "GET", url, null, mapOf("Authorization" to "Bearer $token")
            )
            if (r.code == 401) {
                token = renew(prefs) ?: return null
                r = request(
                    "GET", url, null,
                    mapOf("Authorization" to "Bearer $token")
                )
            }
            if (r.code != 200) return null
            val arr = JSONObject(r.body).optJSONArray("data")
            if (arr != null && arr.length() > 0) {
                val o = arr.getJSONObject(0)
                val cat = o.optJSONObject("category")?.optString("name", "") ?: ""
                Status(
                    true, o.optInt("viewer_count", 0),
                    o.optString("stream_title", ""), cat
                )
            } else Status(false, 0, "", "")
        } catch (e: Exception) {
            null
        }
    }

    // Blocking. Sets your Kick stream title. Returns null if it worked.
    fun setTitle(prefs: StreamPrefs, title: String): String? {
        return try {
            var token = prefs.kickAccessToken() ?: renew(prefs)
                ?: return "Connect Kick in Settings first."
            val body = JSONObject().put("stream_title", title.take(140))
                .toString()
            var r = request(
                "PATCH", "$API/channels", null,
                mapOf("Authorization" to "Bearer $token"), body
            )
            if (r.code == 401) {
                token = renew(prefs) ?: return "Kick sign-in expired. " +
                    "Disconnect and connect Kick again."
                r = request(
                    "PATCH", "$API/channels", null,
                    mapOf("Authorization" to "Bearer $token"), body
                )
            }
            if (r.code in 200..299) null
            else if (r.code == 403)
                "Kick did not allow it (403). Disconnect and connect again."
            else "Kick said ${r.code}: ${short(r.body)}"
        } catch (e: Exception) {
            e.localizedMessage ?: "Could not reach Kick."
        }
    }
}
