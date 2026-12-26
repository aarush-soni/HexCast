package com.hexrush.hexcast

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import org.json.JSONObject
import java.io.DataInputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import javax.net.ssl.SSLSocketFactory

// Reads your own Kick chat (and viewer count) into the overlay while you
// stream. Kick's official API only sends chat to public web servers, so
// this uses the same chat connection Kick's website uses. It is unofficial:
// Kick could change it at any time.
object KickChat {

    private const val HOST = "ws-us2.pusher.com"
    private const val PATH =
        "/app/32cbd69e4b950bf97679?protocol=7&client=js&version=8.4.0&flash=false"

    @Volatile
    private var generation = 0

    @Volatile
    private var socket: Socket? = null

    // ---------- finding the chat room ----------

    // Kick's website protects its channel page, so a hidden browser page
    // (which can pass that check) reads the chat room number once.
    fun lookupChatroom(
        context: Context,
        slug: String,
        onDone: (String?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        main.post {
            val wv = try {
                WebView(context.applicationContext)
            } catch (e: Exception) {
                onDone(null)
                return@post
            }
            wv.settings.javaScriptEnabled = true
            wv.loadUrl("https://kick.com/api/v2/channels/$slug")
            var tries = 0
            val rx = Regex("\"chatroom\"\\s*:\\s*\\{\\s*\"id\"\\s*:\\s*(\\d+)")
            val poll = object : Runnable {
                override fun run() {
                    tries++
                    wv.evaluateJavascript(
                        "(function(){return document.body ? " +
                            "document.body.innerText : ''})()"
                    ) { raw ->
                        val m = rx.find(raw ?: "")
                        if (m != null) {
                            wv.destroy()
                            onDone(m.groupValues[1])
                        } else if (tries >= 20) {
                            wv.destroy()
                            onDone(null)
                        } else {
                            main.postDelayed(this, 1500)
                        }
                    }
                }
            }
            main.postDelayed(poll, 2500)
        }
    }

    // ---------- a tiny WebSocket client ----------

    private class Ws(private val s: Socket) {
        private val input = DataInputStream(s.getInputStream())
        private val out: OutputStream = s.getOutputStream()
        private val rnd = SecureRandom()

        fun handshake() {
            val keyBytes = ByteArray(16)
            rnd.nextBytes(keyBytes)
            val key = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
            out.write(
                ("GET $PATH HTTP/1.1\r\nHost: $HOST\r\n" +
                    "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $key\r\n" +
                    "Sec-WebSocket-Version: 13\r\n" +
                    "Origin: https://kick.com\r\n\r\n").toByteArray()
            )
            out.flush()
            // Read the reply headers (up to the blank line).
            val sb = StringBuilder()
            while (!sb.endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) throw java.io.IOException("closed")
                sb.append(b.toChar())
                if (sb.length > 8192) throw java.io.IOException("bad reply")
            }
            if (!sb.startsWith("HTTP/1.1 101")) {
                throw java.io.IOException(
                    "refused: " + sb.lineSequence().first()
                )
            }
        }

        private fun sendFrame(opcode: Int, payload: ByteArray) {
            val mask = ByteArray(4)
            rnd.nextBytes(mask)
            val len = payload.size
            out.write(0x80 or opcode)
            when {
                len < 126 -> out.write(0x80 or len)
                len < 65536 -> {
                    out.write(0x80 or 126)
                    out.write(len shr 8)
                    out.write(len and 0xFF)
                }
                else -> throw java.io.IOException("too long")
            }
            out.write(mask)
            val masked = ByteArray(len)
            for (i in 0 until len) {
                masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
            out.write(masked)
            out.flush()
        }

        fun sendText(text: String) = sendFrame(1, text.toByteArray())

        // Next text message, or null if the server closed the connection.
        // Throws SocketTimeoutException when nothing arrived in time.
        fun readText(): String? {
            val buf = java.io.ByteArrayOutputStream()
            while (true) {
                val b0 = input.read()
                if (b0 < 0) return null
                val fin = b0 and 0x80 != 0
                val op = b0 and 0x0F
                val b1 = input.read()
                if (b1 < 0) return null
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) len = input.readUnsignedShort().toLong()
                else if (len == 127L) len = input.readLong()
                val payload = ByteArray(len.toInt())
                input.readFully(payload)
                when (op) {
                    8 -> return null
                    9 -> sendFrame(10, payload)
                    1, 0 -> {
                        buf.write(payload)
                        if (fin) return buf.toString("UTF-8")
                    }
                    else -> { /* pong etc. */ }
                }
            }
        }
    }

    // ---------- chat ----------

    fun stop() {
        generation += 1
        try { socket?.close() } catch (e: Exception) { }
        socket = null
        LiveChat.setSource("K", false)
    }

    fun start(prefs: StreamPrefs) {
        stop()
        val gen = generation
        val room = prefs.kickChatroomId
        if (room.isBlank()) return
        LiveChat.setSource("K", true)
        LiveChat.note("Connecting to Kick chat...")

        Thread {
            while (gen == generation) {
                try {
                    session(room, gen)
                } catch (e: Exception) {
                    if (gen == generation) {
                        LiveChat.note(
                            "Kick chat: " +
                                (e.localizedMessage ?: e.javaClass.simpleName)
                        )
                    }
                }
                var left = 5000
                while (left > 0 && gen == generation) {
                    Thread.sleep(100)
                    left -= 100
                }
            }
        }.start()

        Thread {
            while (gen == generation) {
                val n = KickConnect.viewerCount(prefs)
                if (gen == generation && n != null) {
                    LiveChat.setViewers("K", n.toString())
                }
                var left = 30000
                while (left > 0 && gen == generation) {
                    Thread.sleep(100)
                    left -= 100
                }
            }
        }.start()
    }

    private val emote = Regex("\\[emote:\\d+:([^\\]]+)\\]")

    private fun session(room: String, gen: Int) {
        val s = SSLSocketFactory.getDefault().createSocket(HOST, 443)
        socket = s
        s.soTimeout = 45_000
        val ws = Ws(s)
        ws.handshake()
        ws.sendText(
            JSONObject()
                .put("event", "pusher:subscribe")
                .put(
                    "data",
                    JSONObject().put("auth", "")
                        .put("channel", "chatrooms.$room.v2")
                )
                .toString()
        )

        while (gen == generation) {
            var msg: String? = null
            try {
                msg = ws.readText()
            } catch (e: SocketTimeoutException) {
                ws.sendText("{\"event\":\"pusher:ping\",\"data\":{}}")
                continue
            }
            if (msg == null) break

            val j = try { JSONObject(msg) } catch (e: Exception) { continue }
            when (j.optString("event")) {
                "pusher_internal:subscription_succeeded" -> LiveChat.note("")
                "pusher:ping" ->
                    ws.sendText("{\"event\":\"pusher:pong\",\"data\":{}}")
                "App\\Events\\ChatMessageEvent" -> {
                    try {
                        val d = JSONObject(j.getString("data"))
                        val who = d.getJSONObject("sender")
                            .optString("username", "?")
                        val text = d.optString("content", "")
                            .replace(emote, "$1")
                        if (text.isNotEmpty() && gen == generation) {
                            LiveChat.addExternal(
                                listOf(ChatLine(who, text, "K"))
                            )
                        }
                    } catch (e: Exception) {
                        // ignore a message we cannot read
                    }
                }
            }
        }
    }
}
