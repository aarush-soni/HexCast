package com.hexrush.hexcast

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

// Reads your own Twitch chat (and viewer count) into the overlay while you
// stream. Uses Twitch's chat server directly, so it costs no API quota.
object TwitchChat {

    @Volatile
    private var generation = 0

    @Volatile
    private var socket: Socket? = null

    fun stop() {
        generation += 1
        try { socket?.close() } catch (e: Exception) { }
        socket = null
        LiveChat.setSource("T", false)
    }

    fun start(prefs: StreamPrefs) {
        stop()
        val gen = generation
        val login = prefs.twitchLogin ?: return
        LiveChat.setSource("T", true)
        LiveChat.note("Connecting to Twitch chat...")

        // Chat connection (reconnects if it drops).
        Thread {
            while (gen == generation) {
                try {
                    session(prefs, login, gen)
                } catch (e: Exception) {
                    if (gen == generation) {
                        LiveChat.note(
                            "Twitch chat: " +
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

        // Viewer count, every 30 seconds.
        Thread {
            while (gen == generation) {
                val n = TwitchConnect.viewerCount(prefs)
                if (gen == generation && n != null) {
                    LiveChat.setViewers("T", n.toString())
                }
                var left = 30000
                while (left > 0 && gen == generation) {
                    Thread.sleep(100)
                    left -= 100
                }
            }
        }.start()
    }

    private fun session(prefs: StreamPrefs, login: String, gen: Int) {
        val token = TwitchConnect.freshToken(prefs)
            ?: throw IllegalStateException("sign-in expired, reconnect Twitch")
        val s = SSLSocketFactory.getDefault()
            .createSocket("irc.chat.twitch.tv", 6697)
        socket = s
        s.soTimeout = 400_000
        val out = s.getOutputStream()
        fun send(line: String) {
            out.write((line + "\r\n").toByteArray())
            out.flush()
        }
        send("CAP REQ :twitch.tv/tags")
        send("PASS oauth:$token")
        send("NICK ${login.lowercase()}")
        send("JOIN #${login.lowercase()}")

        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
        while (gen == generation) {
            val line = reader.readLine() ?: break
            if (line.startsWith("PING")) {
                send("PONG :tmi.twitch.tv")
                continue
            }
            if (line.contains(" 001 ")) {
                LiveChat.note("")
                continue
            }
            if (line.contains("Login authentication failed") ||
                line.contains("Improperly formatted auth")
            ) {
                throw IllegalStateException(
                    "sign-in refused. Disconnect and connect Twitch again."
                )
            }
            val idx = line.indexOf(" PRIVMSG ")
            if (idx < 0) continue

            var author = ""
            if (line.startsWith("@")) {
                val tags = line.substring(1, line.indexOf(' '))
                for (t in tags.split(";")) {
                    if (t.startsWith("display-name=")) {
                        author = t.substringAfter("=")
                    }
                }
            }
            if (author.isEmpty()) {
                author = line.substringAfter(":", "").substringBefore("!")
            }
            var text = line.substring(idx + 9).substringAfter(" :", "")
            if (text.startsWith("\u0001ACTION ")) {
                text = text.removePrefix("\u0001ACTION ").removeSuffix("\u0001")
            }
            if (text.isNotEmpty() && gen == generation) {
                LiveChat.addExternal(listOf(ChatLine(author, text, "T")))
            }
        }
    }
}
