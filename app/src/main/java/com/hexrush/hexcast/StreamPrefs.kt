package com.hexrush.hexcast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.File

object ImageUtil {

    // Loads an image from the phone, scaled so its longest side is
    // at most maxSide pixels.
    fun loadScaled(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }

            var sample = 1
            while (bounds.outWidth / sample > maxSide * 2 ||
                bounds.outHeight / sample > maxSide * 2
            ) {
                sample *= 2
            }

            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt(),
                    (bmp.height * scale).toInt(),
                    true
                )
            } else {
                bmp
            }
        } catch (e: Exception) {
            null
        }
    }

    // Center-crops to 16:9 and scales to 1280x720.
    fun toWideThumbnail(bmp: Bitmap): Bitmap {
        val targetRatio = 16f / 9f
        val ratio = bmp.width.toFloat() / bmp.height
        val cropW: Int
        val cropH: Int
        if (ratio > targetRatio) {
            cropH = bmp.height
            cropW = (bmp.height * targetRatio).toInt()
        } else {
            cropW = bmp.width
            cropH = (bmp.width / targetRatio).toInt()
        }
        val x = (bmp.width - cropW) / 2
        val y = (bmp.height - cropH) / 2
        val cropped = Bitmap.createBitmap(bmp, x, y, cropW, cropH)
        return Bitmap.createScaledBitmap(cropped, 1280, 720, true)
    }

    fun toJpeg(bmp: Bitmap, maxBytes: Int): ByteArray {
        var quality = 92
        var data: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            data = out.toByteArray()
            quality -= 10
        } while (data.size > maxBytes && quality > 30)
        return data
    }

    // YouTube thumbnails: 16:9, JPEG, under 2 MB.
    fun thumbnailJpeg(context: Context, uri: Uri): ByteArray? {
        val bmp = loadScaled(context, uri, 1920) ?: return null
        return toJpeg(toWideThumbnail(bmp), 1_900_000)
    }
}

// An extra place to send the stream to (Twitch, Kick, ...).
class Destination(
    val name: String,
    val url: String,
    val key: String,
    val enabled: Boolean
)

// Stream preferences saved on this phone. They are applied when the
// streaming engine is added.
class StreamPrefs(private val context: Context) {

    companion object {
        // The music file to play under a screensaver ("start", "pause",
        // "end"), or null. Safe to call from the audio thread.
        fun musicFileFor(context: Context, kind: String): String? {
            val p = context.getSharedPreferences(
                "hexcast_stream", Context.MODE_PRIVATE
            )
            val slot = if (p.getBoolean("music_shared", false)) "all" else kind
            val f = File(context.filesDir, "music_$slot.dat")
            return if (f.exists() && f.length() > 0) f.absolutePath else null
        }
    }

    private val prefs =
        context.getSharedPreferences("hexcast_stream", Context.MODE_PRIVATE)

    // ----- private values (tokens, keys, secrets) -----
    // Stored encrypted (see Vault). Older plain copies are upgraded the
    // first time they are read.
    private fun secGet(name: String): String? {
        val enc = prefs.getString("enc_$name", null)
        if (enc != null) return Vault.decrypt(enc)
        val old = prefs.getString(name, null) ?: return null
        secPut(name, old)
        return old
    }

    private fun secPut(name: String, value: String?) {
        val e = prefs.edit().remove(name)
        if (value == null) {
            e.remove("enc_$name")
        } else {
            val enc = Vault.encrypt(value)
            if (enc != null) e.putString("enc_$name", enc)
        }
        e.apply()
    }

    // Show the "Get started" card on Home until the user has gone live once.
    val showGuideCard: Boolean
        get() = !prefs.getBoolean("has_gone_live", false)

    fun markGoneLive() {
        prefs.edit().putBoolean("has_gone_live", true).apply()
    }

    var resolution by mutableStateOf(
        prefs.getString("resolution", "720p") ?: "720p"
    )
        private set

    var fps by mutableStateOf(prefs.getInt("fps", 30))
        private set

    // Custom images for the three screensavers (by kind). A kind with no
    // entry uses the screen HexCast makes from your channel name.
    var saverPaths by mutableStateOf<Map<String, String>>(loadSaverPaths())
        private set

    private fun loadSaverPaths(): Map<String, String> {
        // Older versions had a single screensaver: use it as the start screen.
        val legacy = prefs.getString("screensaver", null)
        if (legacy != null && File(legacy).exists() &&
            prefs.getString("saver_start", null) == null
        ) {
            prefs.edit().putString("saver_start", legacy).apply()
        }
        val out = HashMap<String, String>()
        for (kind in listOf("start", "pause", "end")) {
            val p = prefs.getString("saver_$kind", null)
            if (p != null && File(p).exists()) out[kind] = p
        }
        return out
    }

    fun saverPath(kind: String): String? = saverPaths[kind]

    // ----- extra stream destinations (multistream) -----
    var destinations by mutableStateOf<List<Destination>>(loadDestinations())
        private set

    // Some services (Kick) give an address with no app name at the end;
    // their servers expect "/app". Add it when the path is missing.
    private fun fixIngestUrl(raw: String): String {
        val u = raw.trim()
        val i = u.indexOf("://")
        if (i < 0) return u
        val rest = u.substring(i + 3)
        val slash = rest.indexOf('/')
        return if (slash < 0 || slash == rest.length - 1) {
            u.trimEnd('/') + "/app"
        } else u
    }

    private fun loadDestinations(): List<Destination> {
        val out = ArrayList<Destination>()
        try {
            val arr = org.json.JSONArray(secGet("dests") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Destination(
                        o.getString("name"),
                        fixIngestUrl(o.getString("url")),
                        o.getString("key"),
                        o.optBoolean("on", true)
                    )
                )
            }
        } catch (e: Exception) {
            // start with none
        }
        return out
    }

    private fun saveDestinations(list: List<Destination>) {
        val arr = org.json.JSONArray()
        for (d in list) {
            arr.put(
                org.json.JSONObject()
                    .put("name", d.name)
                    .put("url", d.url)
                    .put("key", d.key)
                    .put("on", d.enabled)
            )
        }
        secPut("dests", arr.toString())
        destinations = list
    }

    // Returns an error message, or null when it was added.
    fun addDestination(name: String, url: String, key: String): String? {
        val n = name.trim().ifEmpty { "Destination" }
        val fixed = fixIngestUrl(url)
        try {
            RtmpPublisher(fixed, key.trim())
        } catch (e: IllegalArgumentException) {
            return e.message ?: "That address is not valid."
        }
        if (key.isBlank()) return "Enter the stream key."
        saveDestinations(
            destinations + Destination(n, fixed, key.trim(), true)
        )
        return null
    }

    // ----- Twitch connection -----
    var twitchLogin by mutableStateOf(prefs.getString("twitch_login", null))
        private set

    // Saves (or replaces) the "Twitch" destination after connecting.
    fun saveTwitch(r: TwitchConnect.Result) {
        val rest = destinations.filter { it.name != "Twitch" }
        saveDestinations(
            rest + Destination("Twitch", TwitchConnect.INGEST_URL, r.key, true)
        )
        prefs.edit()
            .putString("twitch_login", r.login)
            .putString("twitch_user_id", r.userId)
            .apply()
        secPut("twitch_access", r.access)
        secPut("twitch_refresh", r.refresh)
        twitchLogin = r.login
    }

    // ----- Kick connection (personal use: your own Kick app) -----
    var kickClientId by mutableStateOf(prefs.getString("kick_client_id", "") ?: "")
        private set

    var kickClientSecret by mutableStateOf(secGet("kick_client_secret") ?: "")
        private set

    var kickLogin by mutableStateOf(prefs.getString("kick_login", null))
        private set

    var kickSyncTitle by mutableStateOf(prefs.getBoolean("kick_sync_title", true))
        private set

    var kickNote by mutableStateOf<String?>(null)

    var kickUserId by mutableStateOf(prefs.getString("kick_user_id", "") ?: "")
        private set

    var kickSlug by mutableStateOf(prefs.getString("kick_slug", "") ?: "")
        private set

    var kickChatroomId by mutableStateOf(
        prefs.getString("kick_chatroom", "") ?: ""
    )
        private set

    fun updateKickChatroom(id: String) {
        kickChatroomId = id.trim()
        prefs.edit().putString("kick_chatroom", kickChatroomId).apply()
    }

    fun updateKickApp(id: String, secret: String) {
        kickClientId = id.trim()
        kickClientSecret = secret.trim()
        prefs.edit().putString("kick_client_id", kickClientId).apply()
        secPut("kick_client_secret", kickClientSecret)
    }

    fun updateKickSyncTitle(v: Boolean) {
        kickSyncTitle = v
        prefs.edit().putBoolean("kick_sync_title", v).apply()
    }

    fun saveKick(r: KickConnect.Result) {
        val rest = destinations.filter { it.name != "Kick" }
        saveDestinations(
            rest + Destination("Kick", fixIngestUrl(r.streamUrl), r.streamKey, true)
        )
        prefs.edit()
            .putString("kick_login", r.name)
            .putString("kick_user_id", r.userId)
            .putString("kick_slug", r.slug)
            .apply()
        secPut("kick_access", r.access)
        secPut("kick_refresh", r.refresh)
        kickLogin = r.name
        kickUserId = r.userId
        kickSlug = r.slug
    }

    fun kickAccessToken(): String? = secGet("kick_access")
    fun kickRefreshToken(): String? = secGet("kick_refresh")

    fun saveKickTokens(access: String, refresh: String) {
        secPut("kick_access", access)
        secPut("kick_refresh", refresh)
    }

    fun disconnectKick() {
        saveDestinations(destinations.filter { it.name != "Kick" })
        prefs.edit()
            .remove("kick_login")
            .remove("kick_user_id")
            .remove("kick_slug")
            .remove("kick_chatroom")
            .apply()
        secPut("kick_access", null)
        secPut("kick_refresh", null)
        kickLogin = null
        kickUserId = ""
        kickSlug = ""
        kickChatroomId = ""
    }

    // Which Twitch features to use with scheduled YouTube streams.
    var twitchSyncSchedule by mutableStateOf(
        prefs.getBoolean("twitch_sync_schedule", true)
    )
        private set

    var twitchSyncTitle by mutableStateOf(
        prefs.getBoolean("twitch_sync_title", true)
    )
        private set

    fun updateTwitchSyncSchedule(v: Boolean) {
        twitchSyncSchedule = v
        prefs.edit().putBoolean("twitch_sync_schedule", v).apply()
    }

    fun updateTwitchSyncTitle(v: Boolean) {
        twitchSyncTitle = v
        prefs.edit().putBoolean("twitch_sync_title", v).apply()
    }

    // Last result of a Twitch title/schedule update, for the Settings card.
    var twitchNote by mutableStateOf<String?>(null)

    // Remembers which Twitch schedule entry belongs to a YouTube stream.
    fun twitchSegment(ytId: String): String? =
        prefs.getString("tw_seg_$ytId", null)

    fun saveTwitchSegment(ytId: String, seg: String?) {
        val e = prefs.edit()
        if (seg == null) e.remove("tw_seg_$ytId") else e.putString("tw_seg_$ytId", seg)
        e.apply()
    }

    fun twitchUserId(): String? = prefs.getString("twitch_user_id", null)
    fun twitchAccessToken(): String? = secGet("twitch_access")
    fun twitchRefreshToken(): String? = secGet("twitch_refresh")

    fun saveTwitchTokens(access: String, refresh: String) {
        secPut("twitch_access", access)
        secPut("twitch_refresh", refresh)
    }

    fun disconnectTwitch() {
        saveDestinations(destinations.filter { it.name != "Twitch" })
        prefs.edit()
            .remove("twitch_login")
            .remove("twitch_user_id")
            .apply()
        secPut("twitch_access", null)
        secPut("twitch_refresh", null)
        twitchLogin = null
        TwitchDash.clear()
    }

    fun setDestinationEnabled(index: Int, on: Boolean) {
        val list = destinations.toMutableList()
        val d = list.getOrNull(index) ?: return
        list[index] = Destination(d.name, d.url, d.key, on)
        saveDestinations(list)
    }

    fun removeDestination(index: Int) {
        val list = destinations.toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            saveDestinations(list)
        }
    }

    fun enabledDestinations(): List<Destination> =
        destinations.filter { it.enabled }

    // ----- screensaver music -----
    // Slots: "start", "pause", "end", and "all" (one track for every
    // screensaver). The map holds the file names to show.
    var musicNames by mutableStateOf<Map<String, String>>(loadMusicNames())
        private set

    var musicShared by mutableStateOf(prefs.getBoolean("music_shared", false))
        private set

    private fun loadMusicNames(): Map<String, String> {
        val out = HashMap<String, String>()
        for (slot in listOf("start", "pause", "end", "all")) {
            val n = prefs.getString("music_name_$slot", null)
            if (n != null && File(context.filesDir, "music_$slot.dat").exists()) {
                out[slot] = n
            }
        }
        return out
    }

    fun updateMusicShared(value: Boolean) {
        musicShared = value
        prefs.edit().putBoolean("music_shared", value).apply()
    }

    // Copies the chosen audio file into app storage.
    fun saveMusic(slot: String, uri: Uri): Boolean {
        return try {
            var name = "Music"
            context.contentResolver.query(uri, null, null, null, null)?.use {
                val i = it.getColumnIndex(
                    android.provider.OpenableColumns.DISPLAY_NAME
                )
                if (i >= 0 && it.moveToFirst()) name = it.getString(i) ?: name
            }
            val tmp = File(context.filesDir, "music_$slot.tmp")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            } ?: return false
            // Check that it can really be played before keeping it.
            val test = MusicTrack(tmp.absolutePath)
            val playable = test.ok
            test.release()
            if (!playable) {
                tmp.delete()
                return false
            }
            val file = File(context.filesDir, "music_$slot.dat")
            file.delete()
            tmp.renameTo(file)
            prefs.edit().putString("music_name_$slot", name).apply()
            musicNames = musicNames + (slot to name)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun clearMusic(slot: String) {
        File(context.filesDir, "music_$slot.dat").delete()
        musicNames = musicNames - slot
        prefs.edit().remove("music_name_$slot").apply()
    }

    var channelName by mutableStateOf(prefs.getString("channel_name", "") ?: "")
        private set

    fun updateChannelName(value: String) {
        if (value == channelName) return
        channelName = value
        prefs.edit().putString("channel_name", value).apply()
    }

    var vertical by mutableStateOf(prefs.getBoolean("vertical", false))
        private set

    // "screen" = entire screen, "app" = a single app
    var captureMode by mutableStateOf(
        prefs.getString("capture_mode", "screen") ?: "screen"
    )
        private set

    // Live stream test settings (kept on this phone).
    var rtmpUrl by mutableStateOf(prefs.getString("rtmp_url", "") ?: "")
        private set

    var rtmpKey by mutableStateOf(secGet("rtmp_key") ?: "")
        private set

    var saveCopy by mutableStateOf(prefs.getBoolean("save_copy", false))
        private set

    // YouTube viewer delay: "normal", "low" or "ultraLow"
    var latency by mutableStateOf(
        prefs.getString("latency", "low") ?: "low"
    )
        private set

    fun updateLatency(value: String) {
        latency = value
        prefs.edit().putString("latency", value).apply()
    }

    // How quickly chat is checked: "fast", "normal" or "saver"
    var chatSpeed by mutableStateOf(
        prefs.getString("chat_speed", "saver") ?: "saver"
    )
        private set

    private fun applyChatSpeed(value: String) {
        LiveChat.minIntervalMs = when (value) {
            "saver" -> 8000L
            "normal" -> 4000L
            else -> 1000L
        }
    }

    fun updateChatSpeed(value: String) {
        chatSpeed = value
        prefs.edit().putString("chat_speed", value).apply()
        applyChatSpeed(value)
    }

    init {
        applyChatSpeed(chatSpeed)
        CaptureState.overlayOpacity =
            prefs.getFloat("overlay_alpha", 0.7f).coerceIn(0.2f, 0.8f)
    }

    fun updateOverlayOpacity(value: Float) {
        val v = value.coerceIn(0.2f, 0.8f)
        CaptureState.overlayOpacity = v
        prefs.edit().putFloat("overlay_alpha", v).apply()
    }

    // Keep the YouTube app's own sound out of the stream (prevents an echo
    // loop when watching your own stream on this phone).
    // Start live streams on the STARTING screen.
    var startOnSaver by mutableStateOf(prefs.getBoolean("start_on_saver", true))
        private set

    fun updateStartOnSaver(value: Boolean) {
        startOnSaver = value
        prefs.edit().putBoolean("start_on_saver", value).apply()
    }

    var excludeYoutube by mutableStateOf(prefs.getBoolean("exclude_youtube", true))
        private set

    fun updateExcludeYoutube(value: Boolean) {
        excludeYoutube = value
        prefs.edit().putBoolean("exclude_youtube", value).apply()
    }

    var showOverlay by mutableStateOf(prefs.getBoolean("show_overlay", true))
        private set

    fun updateShowOverlay(value: Boolean) {
        showOverlay = value
        prefs.edit().putBoolean("show_overlay", value).apply()
    }

    fun updateRtmpUrl(value: String) {
        rtmpUrl = value
        prefs.edit().putString("rtmp_url", value).apply()
    }

    fun updateRtmpKey(value: String) {
        rtmpKey = value
        secPut("rtmp_key", value.ifEmpty { null })
    }

    fun updateSaveCopy(value: Boolean) {
        saveCopy = value
        prefs.edit().putBoolean("save_copy", value).apply()
    }

    fun updateVertical(value: Boolean) {
        vertical = value
        prefs.edit().putBoolean("vertical", value).apply()
    }

    fun updateCaptureMode(value: String) {
        captureMode = value
        prefs.edit().putString("capture_mode", value).apply()
    }

    fun updateResolution(value: String) {
        resolution = value
        prefs.edit().putString("resolution", value).apply()
    }

    fun updateFps(value: Int) {
        fps = value
        prefs.edit().putInt("fps", value).apply()
    }

    // Copies a (downscaled) version of the chosen image into app storage.
    fun saveSaver(kind: String, uri: Uri): Boolean {
        val bmp = ImageUtil.loadScaled(context, uri, 1920) ?: return false
        return try {
            val file = File(context.filesDir, "saver_$kind.jpg")
            file.writeBytes(ImageUtil.toJpeg(bmp, 3_000_000))
            prefs.edit().putString("saver_$kind", file.absolutePath).apply()
            saverPaths = saverPaths + (kind to file.absolutePath)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun clearSaver(kind: String) {
        saverPaths[kind]?.let { File(it).delete() }
        saverPaths = saverPaths - kind
        prefs.edit().remove("saver_$kind").apply()
    }
}
