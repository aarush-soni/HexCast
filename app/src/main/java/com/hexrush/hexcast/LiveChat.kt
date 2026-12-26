package com.hexrush.hexcast

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Reads the YouTube chat and viewer count of the stream that is live, for
// the overlay. Runs on its own thread so it keeps working while you play.
object LiveChat {

    private val lock = Any()
    private val lines = ArrayList<ChatLine>()

    @Volatile
    var version = 0
        private set

    @Volatile
    private var ytViewers: String = "-"

    @Volatile
    private var twViewers: String = "-"

    @Volatile
    private var ytOn = false

    @Volatile
    private var twOn = false

    @Volatile
    private var kOn = false

    @Volatile
    private var kViewers: String = "-"

    private val extOn: Boolean get() = twOn || kOn

    // Viewers on every platform that is feeding this chat.
    val viewers: String
        get() {
            val many = (if (ytOn) 1 else 0) + (if (twOn) 1 else 0) +
                (if (kOn) 1 else 0) > 1
            val parts = ArrayList<String>()
            if (ytOn) parts.add(if (many) "YT $ytViewers" else ytViewers)
            if (twOn) parts.add(if (many) "TW $twViewers" else twViewers)
            if (kOn) parts.add(if (many) "K $kViewers" else kViewers)
            return if (parts.isEmpty()) "-" else parts.joinToString(" • ")
        }

    val available: Boolean get() = ytOn || extOn

    // Other platforms ("T" = Twitch, "K" = Kick) feed their chat in here.
    fun setSource(src: String, on: Boolean) {
        if (src == "T") twOn = on else kOn = on
        if (!on) {
            if (src == "T") twViewers = "-" else kViewers = "-"
            if (!ytOn && !extOn) synchronized(lock) { lines.clear() }
        }
        version += 1
    }

    fun addExternal(newLines: List<ChatLine>) = add(newLines)

    fun setViewers(src: String, v: String) {
        if (src == "T") twViewers = v else kViewers = v
    }

    fun note(text: String) {
        status = text
        version += 1
    }

    @Volatile
    var status = ""
        private set

    @Volatile
    private var generation = 0

    // Shortest wait between chat checks. YouTube also suggests its own
    // wait with every reply; we never go faster than that.
    @Volatile
    var minIntervalMs = 1000L

    fun snapshot(): List<ChatLine> = synchronized(lock) { ArrayList(lines) }

    fun emptyMessage(): String =
        if (!available)
            "Chat shows here for YouTube streams started with GO LIVE " +
                "from the Schedule tab, and for Twitch when it is a " +
                "destination."
        else if (status.isNotBlank()) status
        else "Waiting for chat messages..."

    private fun add(newLines: List<ChatLine>) {
        if (newLines.isEmpty()) return
        synchronized(lock) {
            lines.addAll(newLines)
            while (lines.size > 60) lines.removeAt(0)
        }
        version += 1
    }

    fun stop() {
        generation += 1
        ytOn = false
        status = ""
        ytViewers = "-"
        synchronized(lock) { lines.clear() }
        version += 1
    }

    // Gets a fresh token on the main thread and waits for it.
    private fun refresh(auth: YouTubeAuthManager, old: String): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        Handler(Looper.getMainLooper()).post {
            auth.refreshAccessToken(old) { fresh ->
                result = fresh
                latch.countDown()
            }
        }
        latch.await(30, TimeUnit.SECONDS)
        return result
    }

    // Last time YouTube answered us properly (chat page, no-chat, pause).
    @Volatile
    private var lastOkAt = 0L

    @Volatile
    private var restarts = 0

    // Kept across a restart so old messages are not shown twice.
    @Volatile
    private var savedChatId: String? = null

    @Volatile
    private var savedPageToken: String? = null

    // How long chat has gone without a good answer, in seconds.
    val staleSeconds: Int
        get() = if (!ytOn || lastOkAt == 0L) 0
        else ((System.currentTimeMillis() - lastOkAt) / 1000).toInt().coerceAtLeast(0)

    val restartCount: Int get() = restarts

    fun start(auth: YouTubeAuthManager, broadcastId: String) {
        stop()
        ytOn = true
        status = "Connecting to chat..."
        restarts = 0
        savedChatId = null
        savedPageToken = null
        version += 1
        launch(auth, broadcastId)
    }

    // Starts the worker that reads chat and the viewer count, plus a
    // watchdog that replaces it if it ever stops getting answers.
    private fun launch(auth: YouTubeAuthManager, broadcastId: String) {
        generation += 1
        val gen = generation
        lastOkAt = System.currentTimeMillis()

        Thread {
            while (generation == gen) {
                try {
                    Thread.sleep(10_000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                if (generation != gen) return@Thread
                if (System.currentTimeMillis() - lastOkAt > 60_000L) {
                    restarts += 1
                    status = "Chat stalled, reconnecting..."
                    version += 1
                    launch(auth, broadcastId)
                    return@Thread
                }
            }
        }.start()

        Thread {
            var chatId: String? = savedChatId
            var chatOff = false
            var pageToken: String? = savedPageToken
            var nextViewersAt = 0L
            var token: String? = null
            var tokenAt = 0L
            var viewerFails = 0

            fun alive() = generation == gen

            fun nap(ms: Long) {
                var left = ms
                while (left > 0 && alive()) {
                    try {
                        Thread.sleep(100)
                    } catch (e: InterruptedException) {
                        return
                    }
                    left -= 100
                }
            }

            // Gets a new sign-in token. Returns false if that failed.
            fun renew(old: String?): Boolean {
                val fresh = refresh(auth, old ?: "")
                if (fresh != null) {
                    token = fresh
                    tokenAt = System.currentTimeMillis()
                    return true
                }
                status = "YouTube sign-in could not be renewed. Retrying..."
                version += 1
                token = null
                return false
            }

            while (alive()) {
                // Anything unexpected must never end this loop, or the chat
                // and the viewer count would freeze for the rest of the
                // stream.
                try {
                    var tok = token ?: auth.accessToken
                    if (tok == null) {
                        status = "YouTube is not connected."
                        nap(5000)
                        continue
                    }
                    if (token == null) {
                        token = tok
                        tokenAt = System.currentTimeMillis()
                    }
                    // Tokens last about an hour: renew before that.
                    if (System.currentTimeMillis() - tokenAt > 40 * 60_000L) {
                        if (renew(tok)) tok = token!! else {
                            nap(5000)
                            tokenAt = System.currentTimeMillis() - 35 * 60_000L
                            continue
                        }
                    }

                    var wait = 4000L

                    if (chatId == null && !chatOff) {
                        val r = YouTubeApi.liveChatId(tok, broadcastId)
                        if (r.code == 401) {
                            if (!renew(tok)) nap(5000)
                            continue
                        }
                        if (r.ok && r.chatId.isNotBlank()) {
                            chatId = r.chatId
                            savedChatId = r.chatId
                        } else if (r.ok) {
                            chatOff = true
                            lastOkAt = System.currentTimeMillis() + 3_600_000L
                            status = "This broadcast has no chat."
                            version += 1
                        } else {
                            status = r.message
                            version += 1
                            nap(10000)
                            continue
                        }
                    }

                    val id = chatId
                    if (id != null && !chatOff) {
                        val page = YouTubeApi.chatMessages(tok, id, pageToken)
                        if (page.code == 401) {
                            if (!renew(tok)) nap(5000)
                            continue
                        } else if (page.ok) {
                            pageToken = page.nextToken
                            savedPageToken = page.nextToken
                            if (status.isNotBlank()) {
                                status = ""
                                version += 1
                            }
                            if (alive()) add(page.lines)
                            lastOkAt = System.currentTimeMillis()
                            wait = page.intervalMs.coerceAtLeast(minIntervalMs)
                        } else if (page.reason == "quotaExceeded" ||
                            page.reason == "rateLimitExceeded"
                        ) {
                            status = "YouTube daily limit reached; chat paused."
                            version += 1
                            lastOkAt = System.currentTimeMillis()
                            wait = 60000L
                        } else if (page.reason == "liveChatEnded" ||
                            page.reason == "liveChatDisabled" ||
                            page.reason == "forbidden"
                        ) {
                            chatOff = true
                            lastOkAt = System.currentTimeMillis() + 3_600_000L
                            status = "Chat is not available (${page.reason})."
                            version += 1
                        } else {
                            status = page.message
                            version += 1
                            wait = 10000L
                        }
                    }

                    val now = System.currentTimeMillis()
                    if (alive() && now >= nextViewersAt) {
                        nextViewersAt = now + 20000L
                        val v = YouTubeApi.concurrentViewers(tok, broadcastId)
                        if (v != null && alive()) {
                            ytViewers = v
                            viewerFails = 0
                        } else if (alive()) {
                            viewerFails += 1
                            // Do not keep showing an old number.
                            if (viewerFails >= 3) ytViewers = "?"
                        }
                    }

                    nap(wait)
                } catch (e: Throwable) {
                    status = "Chat hiccup: " + (e.localizedMessage ?: "error") +
                        ". Retrying..."
                    version += 1
                    nap(5000)
                }
            }
        }.start()
    }
}
