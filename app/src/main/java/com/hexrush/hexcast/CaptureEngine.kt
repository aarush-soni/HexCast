package com.hexrush.hexcast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileDescriptor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// What the Studio screen shows and controls while capturing.
// One place the stream is going to (YouTube, Twitch, Kick...).
class LiveTarget(val id: Int, val name: String) {
    var info by mutableStateOf("")
}

object CaptureState {
    // Where the stream is going right now. Used to end one platform only.
    var liveTargets by mutableStateOf<List<LiveTarget>>(emptyList())
    var recording by mutableStateOf(false)
    var live by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var stats by mutableStateOf<String?>(null)

    // Audio mixer (1.0 = 100%). Read live by the audio thread.
    var gameVolume by mutableStateOf(1.0f)
    var micVolume by mutableStateOf(1.0f)
    var gameMuted by mutableStateOf(false)
    var micMuted by mutableStateOf(false)

    // Friends from the voice chat, as one channel in the stream mix.
    var friendsVolume by mutableStateOf(1.0f)
    var friendsMuted by mutableStateOf(false)

    // Screensaver music (plays only while a screensaver is showing).
    var musicVolume by mutableStateOf(0.6f)
    var musicMuted by mutableStateOf(false)

    // Overlay opacity (window alpha), 0.2..0.8. Shared by the app and the
    // overlay itself.
    var overlayOpacity by mutableStateOf(0.7f)

    // Current stream quality (changeable while live) and the last result.
    var liveRes by mutableStateOf("720p")
    var liveFps by mutableStateOf(30)
    var liveKbps by mutableStateOf(3500)
    var qualityMsg by mutableStateOf<String?>(null)

    // Screensaver shown to viewers instead of the screen:
    // "none", "start", "pause" or "end". Turning one on mutes game and mic;
    // going back to "none" puts the mutes back as they were.
    var saverMode by mutableStateOf("none")
    private var savedGameMute = false
    private var savedMicMute = false
    private var savedFriendsMute = false

    val screensaver: Boolean get() = saverMode != "none"

    fun showSaver(mode: String) {
        if (mode == saverMode) return
        val wasOn = saverMode != "none"
        val on = mode != "none"
        if (!wasOn && on) {
            savedGameMute = gameMuted
            savedMicMute = micMuted
            savedFriendsMute = friendsMuted
            gameMuted = true
            micMuted = true
            friendsMuted = true
        } else if (wasOn && !on) {
            gameMuted = savedGameMute
            micMuted = savedMicMute
            friendsMuted = savedFriendsMute
        }
        saverMode = mode
    }

    // Meters, 0..1
    var gameLevel by mutableStateOf(0f)
    var micLevel by mutableStateOf(0f)
    var friendsLevel by mutableStateOf(0f)
}

// A small test overlay: a draggable handle plus a panel that lets touches
// pass through to the game while locked. Used to check whether the overlay
// shows up in the recording.
class TestOverlay(
    private val context: Context,
    private val secure: Boolean
) {
    private val wm =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density

    private var panel: TextView? = null
    private var handle: TextView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var locked = true

    private fun dp(v: Int): Int = (v * density).toInt()

    private fun baseFlags(): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (secure) f = f or WindowManager.LayoutParams.FLAG_SECURE
        return f
    }

    private fun panelText(): String =
        if (locked)
            "HEXCAST OVERLAY TEST\n" +
                "Locked: touches pass through to the game.\n" +
                "If you can see this box in the recording,\n" +
                "the overlay is NOT hidden."
        else
            "HEXCAST OVERLAY TEST\n" +
                "Unlocked: this box blocks touches.\n" +
                "Drag the round handle to move it.\n" +
                "Tap the handle to lock it again."

    fun show() {
        val p = TextView(context).apply {
            text = panelText()
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6191920"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(2), Color.parseColor("#E51E46"))
            }
        }
        val pp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags() or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(160) + dp(52)
            // Android 12+ drops touches that pass through a window that is
            // more than 80% opaque, so keep it at 0.8 or below.
            alpha = 0.8f
        }

        val h = TextView(context).apply {
            text = "🔒"
            textSize = 18f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E51E46"))
            }
        }
        val hp = WindowManager.LayoutParams(
            dp(44),
            dp(44),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(160)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        h.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = hp.x
                    startY = hp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!dragging && (abs(dx) > dp(8) || abs(dy) > dp(8))) {
                        dragging = true
                    }
                    if (dragging) {
                        hp.x = startX + dx
                        hp.y = startY + dy
                        pp.x = hp.x
                        pp.y = hp.y + dp(52)
                        try {
                            wm.updateViewLayout(h, hp)
                            wm.updateViewLayout(p, pp)
                        } catch (e2: Exception) {
                            // overlay already gone
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        locked = !locked
                        pp.flags = if (locked)
                            pp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        else
                            pp.flags and
                                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                        h.text = if (locked) "🔒" else "✋"
                        p.text = panelText()
                        try {
                            wm.updateViewLayout(p, pp)
                        } catch (e2: Exception) {
                            // overlay already gone
                        }
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(p, pp)
        wm.addView(h, hp)
        panel = p
        handle = h
        panelParams = pp
        handleParams = hp
    }

    fun hide() {
        try {
            panel?.let { wm.removeView(it) }
        } catch (e: Exception) {
            // already removed
        }
        try {
            handle?.let { wm.removeView(it) }
        } catch (e: Exception) {
            // already removed
        }
        panel = null
        handle = null
    }
}

class CaptureService : Service() {

    companion object {
        private const val ACTION_START = "com.hexrush.hexcast.CAPTURE_START"
        private const val ACTION_STOP = "com.hexrush.hexcast.CAPTURE_STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_PROJECTION_DATA = "projection_data"
        private const val EXTRA_VERTICAL = "vertical"
        private const val EXTRA_RESOLUTION = "resolution"
        private const val EXTRA_FPS = "fps"
        private const val EXTRA_OVERLAY = "overlay"
        private const val EXTRA_SECURE = "secure"
        private const val EXTRA_AUDIO = "audio"
        private const val EXTRA_STREAM_URL = "stream_url"
        private const val EXTRA_STREAM_KEY = "stream_key"
        private const val EXTRA_SAVE_COPY = "save_copy"
        private const val EXTRA_DEST_NAMES = "dest_names"
        private const val EXTRA_DEST_URLS = "dest_urls"
        private const val EXTRA_DEST_KEYS = "dest_keys"
        private const val EXTRA_STREAM_NAME = "stream_name"
        private const val CHANNEL_ID = "hexcast_capture"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        private var instance: CaptureService? = null

        // Change quality while streaming. Bitrate and fps apply at once;
        // a new resolution restarts the video encoder (with auto-revert).
        fun changeQuality(kbps: Int, fps: Int, res: String) {
            val s = instance
            if (s == null) {
                CaptureState.qualityMsg = "Nothing is running."
            } else {
                s.applyQuality(kbps, fps, res)
            }
        }

        // Bitrate only, cheap enough to call while dragging a slider.
        fun setBitrateLive(kbps: Int) {
            instance?.applyBitrateOnly(kbps)
        }

        // streamUrl == null means "just record a test video".
        fun start(
            context: Context,
            resultCode: Int,
            data: Intent,
            vertical: Boolean,
            resolution: String,
            fps: Int,
            overlay: Boolean,
            secure: Boolean,
            audio: Boolean,
            streamUrl: String?,
            streamKey: String?,
            saveCopy: Boolean,
            extras: List<Destination> = emptyList(),
            streamName: String = ""
        ) {
            val intent = Intent(context, CaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_PROJECTION_DATA, data)
                .putExtra(EXTRA_VERTICAL, vertical)
                .putExtra(EXTRA_RESOLUTION, resolution)
                .putExtra(EXTRA_FPS, fps)
                .putExtra(EXTRA_OVERLAY, overlay)
                .putExtra(EXTRA_SECURE, secure)
                .putExtra(EXTRA_AUDIO, audio)
                .putExtra(EXTRA_STREAM_URL, streamUrl)
                .putExtra(EXTRA_STREAM_KEY, streamKey)
                .putExtra(EXTRA_STREAM_NAME, streamName)
                .putExtra(EXTRA_SAVE_COPY, saveCopy)
                .putExtra(
                    EXTRA_DEST_NAMES,
                    extras.map { it.name }.toTypedArray()
                )
                .putExtra(
                    EXTRA_DEST_URLS,
                    extras.map { it.url }.toTypedArray()
                )
                .putExtra(
                    EXTRA_DEST_KEYS,
                    extras.map { it.key }.toTypedArray()
                )
            context.startForegroundService(intent)
        }

        // End the stream on one platform only; the others keep going.
        fun endTarget(id: Int) {
            instance?.endTargetInternal(id)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, CaptureService::class.java)
                    .setAction(ACTION_STOP)
            )
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    private var active = false
    private var streaming = false
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var pipeline: AvPipeline? = null
    private var rtmp: RtmpPublisher? = null
    private val extraRtmp =
        java.util.concurrent.CopyOnWriteArrayList<RtmpPublisher>()
    private var extraNote = ""
    private val targetOf =
        java.util.concurrent.ConcurrentHashMap<RtmpPublisher, LiveTarget>()
    private var nextTargetId = 1
    private var youtubePub: RtmpPublisher? = null
    private var ytEnded = false
    private var outputPfd: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var outputFile: File? = null
    private var overlay: LiveOverlay? = null
    private var compositor: GlCompositor? = null
    private var endPending = false
    private var capVertical = false
    private var curRes = "720p"
    private var curFps = 30
    private var curKbps = 3500
    private var qualityBusy = false

    private val endRunnable = Runnable {
        finish(null)
        stopSelf()
    }

    private var liveSinceMs = 0L
    private var lastStatsMs = 0L
    private var lastBytes = 0L

    private val statsRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            val now = System.currentTimeMillis()
            val secs = (now - liveSinceMs) / 1000
            val clock = String.format(
                Locale.US, "%02d:%02d:%02d",
                secs / 3600, (secs % 3600) / 60, secs % 60
            )

            val r = rtmp
            if (r == null) {
                CaptureState.stats = "REC $clock"
            } else {
                val bytes = r.sentBytes()
                val dt = (now - lastStatsMs).coerceAtLeast(1L)
                val mbps = (bytes - lastBytes) * 8.0 / 1000.0 / dt
                lastBytes = bytes
                lastStatsMs = now
                CaptureState.stats = String.format(
                    Locale.US,
                    "LIVE %s  |  %.1f Mbps  |  dropped frames: %d",
                    clock,
                    mbps,
                    r.droppedFrames()
                )
            }
            updateTargetInfo()
            handler.postDelayed(this, 2000)
        }
    }

    // ---- several platforms at once ----

    private fun refreshTargets() {
        val list = ArrayList<LiveTarget>()
        rtmp?.let { p -> targetOf[p]?.let { list.add(it) } }
        for (p in extraRtmp) targetOf[p]?.let { list.add(it) }
        CaptureState.liveTargets = list
    }

    private fun updateTargetInfo() {
        for ((p, t) in targetOf) {
            val mb = p.sentBytes() / 1_000_000.0
            t.info = String.format(
                Locale.US, "%s  |  %.0f MB sent  |  dropped frames: %d",
                if (p.isConnected()) "connected" else "reconnecting",
                mb, p.droppedFrames()
            )
        }
    }

    // The main target goes away: the next one takes over its place.
    private fun promoteNext(): Boolean {
        val np = extraRtmp.firstOrNull() ?: return false
        extraRtmp.remove(np)
        rtmp = np
        pipeline?.setPrimary(np)
        return true
    }

    // A platform stopped by itself (lost connection, stream key problem...).
    // If other platforms are still connected, the stream carries on there.
    private fun onTargetDropped(p: RtmpPublisher, label: String, reason: String) {
        if (!active) return
        if (p !== rtmp && !extraRtmp.contains(p)) return
        if (p === rtmp) {
            if (extraRtmp.isEmpty()) {
                finish("The stream stopped. $reason")
                stopSelf()
                return
            }
            promoteNext()
        } else {
            extraRtmp.remove(p)
        }
        targetOf.remove(p)
        if (p === youtubePub) {
            youtubePub = null
            ytEnded = true
            LiveSession.captureEnded()
        }
        StreamReport.append(this, "$label dropped: $reason")
        refreshTargets()
        val left = CaptureState.liveTargets.joinToString(", ") { it.name }
        CaptureState.message =
            "$label disconnected: $reason. Still live on $left."
    }

    // You ended one platform from the app or the bubble.
    private fun endTargetInternal(id: Int) {
        if (!active || !streaming) return
        val all = CaptureState.liveTargets
        val t = all.firstOrNull { it.id == id } ?: return
        if (all.size <= 1) {
            // It is the last one: that is the same as ending the stream.
            requestStop()
            return
        }
        val p = targetOf.entries.firstOrNull { it.value.id == id }?.key
            ?: return
        if (p === rtmp) {
            if (!promoteNext()) return
        } else {
            extraRtmp.remove(p)
        }
        targetOf.remove(p)
        val wasYouTube = p === youtubePub
        if (wasYouTube) {
            youtubePub = null
            ytEnded = true
        }
        Thread { p.close() }.start()
        StreamReport.append(this, "${t.name} ended by you")
        refreshTargets()
        val left = CaptureState.liveTargets.joinToString(", ") { it.name }
        CaptureState.message = "Ended on ${t.name}. Still live on $left."
        if (wasYouTube) LiveSession.captureEnded()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_START -> startCapture(intent)
            ACTION_STOP -> requestStop()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    // END STREAM: show the ending screen for 5 seconds, then stop.
    // A second request while that screen is showing stops immediately.
    private fun requestStop() {
        if (active && streaming && compositor != null &&
            CaptureState.saverMode != "end" && !endPending
        ) {
            endPending = true
            CaptureState.showSaver("end")
            CaptureState.message = "Ending the stream in 5 seconds..."
            handler.postDelayed(endRunnable, 5000)
        } else {
            finish(null)
            stopSelf()
        }
    }

    override fun onDestroy() {
        finish(null)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    // Apps whose sound must not be captured: watching your own stream in
    // the YouTube app on this phone would otherwise be fed back into it.
    private fun excludedUids(): List<Int> {
        val prefs = getSharedPreferences("hexcast_stream", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("exclude_youtube", true)) return emptyList()
        val out = ArrayList<Int>()
        for (pkg in listOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.creator"
        )) {
            try {
                out.add(packageManager.getApplicationInfo(pkg, 0).uid)
            } catch (e: Exception) {
                // not installed or not visible
            }
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun readProjectionData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        else
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA)

    private fun applyBitrateOnly(kbps: Int) {
        val av = pipeline ?: return
        val k = kbps.coerceIn(300, 12000)
        av.setBitrate(k * 1000)
        curKbps = k
        CaptureState.liveKbps = k
    }

    private fun applyQuality(kbps: Int, fps: Int, res: String) {
        val av = pipeline
        val comp = compositor
        if (!active || av == null) {
            CaptureState.qualityMsg = "Nothing is running."
            return
        }
        if (qualityBusy) {
            CaptureState.qualityMsg = "Still applying the last change..."
            return
        }
        qualityBusy = true
        val k = kbps.coerceIn(300, 12000)
        val f = fps.coerceIn(10, 60)
        Thread {
            val notes = ArrayList<String>()
            try {
                if (f != curFps) {
                    if (comp != null) {
                        comp.setFps(f)
                        curFps = f
                        CaptureState.liveFps = f
                        notes.add("$f fps")
                    } else {
                        notes.add("fps cannot change on this phone right now")
                    }
                }
                if (res != curRes) {
                    if (comp == null) {
                        notes.add("resolution cannot change right now")
                    } else {
                        val oldRes = curRes
                        val oldKbps = curKbps
                        val size = videoSize(res, capVertical)
                        val err = av.switchResolution(
                            size.first, size.second, k * 1000, comp
                        )
                        if (err != null) {
                            notes.add(err)
                        } else {
                            curRes = res
                            curKbps = k
                            CaptureState.liveRes = res
                            CaptureState.liveKbps = k
                            // Make sure the new size really produces video.
                            val before = av.videoOutputs()
                            Thread.sleep(3000)
                            if (active && av.videoOutputs() < before + 5) {
                                val os = videoSize(oldRes, capVertical)
                                av.switchResolution(
                                    os.first, os.second, oldKbps * 1000, comp
                                )
                                curRes = oldRes
                                curKbps = oldKbps
                                CaptureState.liveRes = oldRes
                                CaptureState.liveKbps = oldKbps
                                notes.add(
                                    "$res gave no video on this phone, " +
                                        "switched back to $oldRes"
                                )
                            } else {
                                notes.add(res)
                            }
                        }
                    }
                } else if (k != curKbps) {
                    av.setBitrate(k * 1000)
                    curKbps = k
                    CaptureState.liveKbps = k
                    notes.add("$k kbps")
                }
            } catch (e: Exception) {
                notes.add("error: " + (e.localizedMessage ?: e.javaClass.simpleName))
            } finally {
                qualityBusy = false
            }
            CaptureState.qualityMsg =
                if (notes.isEmpty()) "No changes."
                else "Applied: " + notes.joinToString(", ")
        }.start()
    }

    private fun videoSize(res: String, vertical: Boolean): Pair<Int, Int> {
        val h = when (res) {
            "360p" -> 360
            "480p" -> 480
            "1080p" -> 1080
            else -> 720
        }
        val w = (h * 16 / 9) / 2 * 2
        return if (vertical) Pair(h, w) else Pair(w, h)
    }

    private fun videoBitrate(res: String, fps: Int): Int {
        val base = when (res) {
            "360p" -> 800_000
            "480p" -> 1_500_000
            "1080p" -> 6_000_000
            else -> 3_500_000
        }
        return if (fps >= 60) base * 3 / 2 else base
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Screen capture",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(live: Boolean): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(
                if (live) "HexCast is streaming live"
                else "HexCast is capturing your screen"
            )
            .setContentText(
                if (live) "Tap Stop to end the stream."
                else "Tap Stop to finish the recording."
            )
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun openOutput(): FileDescriptor {
        val name = "HexCast_" + (if (streaming) "live_" else "recording_") +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) +
            ".mp4"

        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/HexCast")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException("Could not create the video file.")
            outputUri = uri
            val pfd = contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Could not open the video file.")
            outputPfd = pfd
            return pfd.fileDescriptor
        }

        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        val file = File(dir, name)
        outputFile = file
        val pfd = ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_READ_WRITE or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        )
        outputPfd = pfd
        return pfd.fileDescriptor
    }

    private fun startCapture(intent: Intent) {
        if (active) return
        val wantAudio = intent.getBooleanExtra(EXTRA_AUDIO, false)
        val streamUrl = intent.getStringExtra(EXTRA_STREAM_URL)
        val streamKey = intent.getStringExtra(EXTRA_STREAM_KEY)
        val live = !streamUrl.isNullOrBlank()

        createChannel()
        val notification = buildNotification(live)
        OnStream.init(this)
        OnStream.active = OnStream.STREAM
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                if (wantAudio && Build.VERSION.SDK_INT >= 30) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            CaptureState.message =
                "Could not start the capture service: ${e.localizedMessage}"
            stopSelf()
            return
        }

        active = true
        streaming = live

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = readProjectionData(intent)
        if (data == null) {
            finish("Capture permission data was missing.")
            stopSelf()
            return
        }

        val vertical = intent.getBooleanExtra(EXTRA_VERTICAL, false)
        val res = intent.getStringExtra(EXTRA_RESOLUTION) ?: "720p"
        val fps = intent.getIntExtra(EXTRA_FPS, 30)
        val showOverlay = intent.getBooleanExtra(EXTRA_OVERLAY, false)
        val secure = intent.getBooleanExtra(EXTRA_SECURE, false)
        val saveCopy = intent.getBooleanExtra(EXTRA_SAVE_COPY, false)
        val size = videoSize(res, vertical)
        val bitrate = videoBitrate(res, fps)
        capVertical = vertical
        curRes = res
        curFps = fps
        curKbps = bitrate / 1000
        CaptureState.liveRes = res
        CaptureState.liveFps = fps
        CaptureState.liveKbps = curKbps
        CaptureState.qualityMsg = null
        instance = this

        val destNames =
            intent.getStringArrayExtra(EXTRA_DEST_NAMES) ?: emptyArray()
        val destUrls =
            intent.getStringArrayExtra(EXTRA_DEST_URLS) ?: emptyArray()
        val destKeys =
            intent.getStringArrayExtra(EXTRA_DEST_KEYS) ?: emptyArray()
        extraNote = ""
        targetOf.clear()
        youtubePub = null
        ytEnded = false
        val primaryName = (intent.getStringExtra(EXTRA_STREAM_NAME) ?: "")
            .ifBlank { "Main stream" }

        if (!streamUrl.isNullOrBlank()) {
            val publisher = try {
                RtmpPublisher(streamUrl, streamKey)
            } catch (e: IllegalArgumentException) {
                finish(e.message ?: "The stream address is not valid.")
                stopSelf()
                return
            }
            rtmp = publisher
            targetOf[publisher] = LiveTarget(nextTargetId++, primaryName)
            if (primaryName == "YouTube" && LiveSession.phase != "idle") {
                youtubePub = publisher
            }
            publisher.setListener(object : RtmpPublisher.Listener {
                override fun onDisconnected(reason: String) {
                    handler.post {
                        onTargetDropped(publisher, primaryName, reason)
                    }
                }
            })

            CaptureState.message = "Connecting to the stream server..."

            // Network work must not run on the main thread.
            Thread {
                try {
                    publisher.connect(
                        size.first,
                        size.second,
                        fps,
                        bitrate / 1000
                    )

                    // Connect the extra destinations. If one fails the
                    // stream carries on with the others.
                    val failed = ArrayList<String>()
                    val report = StringBuilder()
                    for (i in destUrls.indices) {
                        val label = destNames.getOrNull(i) ?: "Destination"
                        try {
                            val p = RtmpPublisher(destUrls[i], destKeys[i])
                            val t0 = System.currentTimeMillis()
                            p.setListener(object : RtmpPublisher.Listener {
                                override fun onDisconnected(reason: String) {
                                    val secs =
                                        (System.currentTimeMillis() - t0) / 1000
                                    StreamReport.append(
                                        this@CaptureService,
                                        "$label dropped after ${secs}s: $reason"
                                    )
                                    handler.post {
                                        onTargetDropped(p, label, reason)
                                    }
                                }
                            })
                            p.connect(
                                size.first, size.second, fps, bitrate / 1000
                            )
                            extraRtmp.add(p)
                            targetOf[p] = LiveTarget(nextTargetId++, label)
                            report.append("$label: connected\n")
                        } catch (e: Exception) {
                            val why = e.localizedMessage
                                ?: e.javaClass.simpleName
                            failed.add("$label ($why)")
                            report.append("$label: FAILED to connect - $why\n")
                        }
                    }
                    if (destUrls.isNotEmpty()) {
                        StreamReport.set(this, report.toString().trim())
                    }
                    extraNote =
                        if (extraRtmp.isNotEmpty() || failed.isNotEmpty()) {
                            var s = ""
                            if (extraRtmp.isNotEmpty()) {
                                s += " Also streaming to " +
                                    extraRtmp.size + " more."
                            }
                            if (failed.isNotEmpty()) {
                                s += " Could not connect: " +
                                    failed.joinToString(", ") + "."
                            }
                            s
                        } else ""

                    handler.post {
                        if (active) {
                            refreshTargets()
                            beginCapture(
                                resultCode, data, size, fps, bitrate,
                                wantAudio, showOverlay, secure, saveCopy
                            )
                        } else {
                            publisher.close()
                            extraRtmp.forEach { it.close() }
                            extraRtmp.clear()
                        }
                    }
                } catch (e: Exception) {
                    handler.post {
                        finish(
                            "Could not start the stream: " +
                                (e.localizedMessage ?: e.javaClass.simpleName)
                        )
                        stopSelf()
                    }
                }
            }.start()
        } else {
            beginCapture(
                resultCode, data, size, fps, bitrate,
                wantAudio, showOverlay, secure, true
            )
        }
    }

    private fun beginCapture(
        resultCode: Int,
        data: Intent,
        size: Pair<Int, Int>,
        fps: Int,
        bitrate: Int,
        wantAudio: Boolean,
        showOverlay: Boolean,
        secure: Boolean,
        wantFile: Boolean
    ) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager
            val proj = mpm.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException(
                    "Android did not give a capture session."
                )
            projection = proj

            // Required before creating the virtual display on Android 14+.
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    handler.post {
                        finish("Capture was stopped.")
                        stopSelf()
                    }
                }
            }, handler)

            var mixer: AudioMixer? = null
            var audioNote = "no sound (microphone permission not granted)"
            if (wantAudio) {
                val m = AudioMixer(
                    proj,
                    excludedUids(),
                    { kind -> StreamPrefs.musicFileFor(this, kind) },
                    { rec -> MicSource.apply(this, rec) },
                    { MicSource.release(this) }
                )
                audioNote = m.summary
                if (m.hasSources) {
                    mixer = m
                } else {
                    m.release()
                }
            }

            val fd: FileDescriptor? = if (wantFile) openOutput() else null

            val av = AvPipeline(
                size.first,
                size.second,
                fps,
                bitrate,
                fd,
                mixer,
                rtmp,
                extraRtmp
            )
            pipeline = av
            av.prepare()
            av.start()

            // The compositor lets us swap in the screensaver. If it cannot
            // start on this phone, capture straight into the encoder.
            var target: android.view.Surface = av.inputSurface
            var saverNote = ""
            // A live stream starts on the starting screen.
            val startOnSaver = getSharedPreferences(
                "hexcast_stream", Context.MODE_PRIVATE
            ).getBoolean("start_on_saver", true)
            if (streaming && startOnSaver) CaptureState.showSaver("start")
            try {
                OnStream.init(this)
                val layer = StreamOverlayLayer(
                    {
                        if (liveSinceMs > 0L)
                            System.currentTimeMillis() - liveSinceMs
                        else 0L
                    },
                    {
                        getSharedPreferences(
                            "hexcast_stream", Context.MODE_PRIVATE
                        ).getString("channel_name", "") ?: ""
                    }
                )
                val comp = GlCompositor(
                    av.inputSurface,
                    size.first,
                    size.second,
                    fps,
                    { kind -> buildSaverBitmap(this, kind, size.first, size.second) },
                    { CaptureState.saverMode },
                    layer
                )
                target = comp.start()
                compositor = comp
            } catch (e: Exception) {
                compositor = null
                target = av.inputSurface
                CaptureState.showSaver("none")
                saverNote = " Screensaver is not available on this phone."
            }

            display = proj.createVirtualDisplay(
                "HexCastCapture",
                size.first,
                size.second,
                resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                target,
                null,
                handler
            )

            // Safety net: if the screensaver compositor delivers nothing to
            // the encoder, drop it and capture straight into the encoder.
            if (compositor != null) {
                handler.postDelayed(compositorWatchdog, 4000)
            }

            if (showOverlay) {
                val o = LiveOverlay(HexA11yService.instance ?: this)
                overlay = o
                o.show()
            }

            CaptureState.recording = true
            liveSinceMs = System.currentTimeMillis()
            lastStatsMs = liveSinceMs
            lastBytes = 0L
            if (streaming) {
                CaptureState.live = true
                CaptureState.stats = "LIVE 00:00:00"
            } else {
                CaptureState.stats = "REC 00:00:00"
            }
            handler.postDelayed(statsRunnable, 2000)
            CaptureState.message =
                (if (streaming) "Streaming" else "Recording") +
                    " ${size.first}x${size.second} at $fps fps. " +
                    "Sound: $audioNote.$saverNote$extraNote" +
                    (if (streaming && compositor != null &&
                        CaptureState.saverMode == "start")
                        " Your stream is on the starting screen; turn it " +
                            "off from the overlay when you are ready."
                    else "")

            if (streaming) LiveSession.captureStarted()
            if (streaming) StreamPrefs(this).markGoneLive()
            if (streaming) LiveGuard.begin(this)

            // Twitch chat in the overlay, if Twitch is one of the targets.
            if (streaming) {
                val sp = StreamPrefs(this)
                if (sp.twitchLogin != null &&
                    sp.destinations.any { it.name == "Twitch" && it.enabled }
                ) {
                    TwitchChat.start(sp)
                }
                if (sp.kickLogin != null &&
                    sp.kickChatroomId.isNotBlank() &&
                    sp.destinations.any { it.name == "Kick" && it.enabled }
                ) {
                    KickChat.start(sp)
                }
            }
        } catch (e: Exception) {
            finish(
                "Capture failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
            stopSelf()
        }
    }

    private val compositorWatchdog = Runnable {
        val comp = compositor
        val av = pipeline
        val disp = display
        if (active && comp != null && av != null && disp != null &&
            av.videoOutputs() == 0
        ) {
            try {
                comp.stop()
                compositor = null
                disp.surface = av.inputSurface
                CaptureState.showSaver("none")
                CaptureState.message =
                    "Screensavers are not available on this phone, " +
                        "streaming your screen directly."
            } catch (e: Exception) {
                finish("Screensaver fallback failed: ${e.localizedMessage}")
                stopSelf()
            }
        }
    }

    // Stops everything. error == null means a normal stop.
    private fun finish(errorIn: String?) {
        val error = if (errorIn != null && compositor != null)
            errorIn + " [" + compositor?.diag() + "; " + pipeline?.diag() + "]"
        else errorIn
        if (!active) {
            if (error != null) CaptureState.message = error
            return
        }
        active = false
        endPending = false
        handler.removeCallbacks(compositorWatchdog)
        handler.removeCallbacks(endRunnable)
        handler.removeCallbacks(statsRunnable)
        LiveGuard.end(this)

        try {
            if (instance === this) instance = null
            overlay?.hide()
        } catch (e: Exception) {
            // ignore
        }
        overlay = null

        try {
            display?.release()
        } catch (e: Exception) {
            // ignore
        }
        display = null

        try {
            compositor?.stop()
        } catch (e: Exception) {
            // ignore
        }
        compositor = null
        CaptureState.showSaver("none")

        var savedOk = false
        try {
            savedOk = pipeline?.stop() ?: false
        } catch (e: Exception) {
            savedOk = false
        }
        pipeline = null

        // Say goodbye to the stream server without blocking the screen.
        val publisher = rtmp
        rtmp = null
        val others = extraRtmp.toList()
        extraRtmp.clear()
        if (publisher != null) {
            Thread {
                publisher.close()
                others.forEach { it.close() }
            }.start()
        }

        try {
            projection?.stop()
        } catch (e: Exception) {
            // ignore
        }
        projection = null

        try {
            outputPfd?.close()
        } catch (e: Exception) {
            // ignore
        }
        outputPfd = null

        var hadFile = false
        val uri = outputUri
        if (uri != null) {
            hadFile = true
            try {
                if (savedOk) {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    contentResolver.update(uri, values, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
            } catch (e: Exception) {
                // ignore
            }
        }
        outputUri = null

        val file = outputFile
        if (file != null) {
            hadFile = true
            if (!savedOk) file.delete()
        }
        outputFile = null

        CaptureState.recording = false
        CaptureState.live = false
        CaptureState.stats = null
        CaptureState.gameLevel = 0f
        CaptureState.micLevel = 0f

        val wasStreaming = streaming
        streaming = false

        val copyNote =
            if (hadFile && savedOk) " A copy was saved in Movies/HexCast."
            else ""

        CaptureState.message = when {
            error != null -> error + copyNote
            wasStreaming && LiveSession.broadcastId != null ->
                "Stream ended." + copyNote
            wasStreaming ->
                "Stream ended." + copyNote
            savedOk -> "Saved. Open your Gallery and look in Movies/HexCast."
            else -> "Recording stopped, but no video was saved."
        }

        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // ignore
        }

        TwitchChat.stop()
        KickChat.stop()
        CaptureState.liveTargets = emptyList()
        targetOf.clear()
        if (wasStreaming && !ytEnded) LiveSession.captureEnded()
        ytEnded = false
    }
}
